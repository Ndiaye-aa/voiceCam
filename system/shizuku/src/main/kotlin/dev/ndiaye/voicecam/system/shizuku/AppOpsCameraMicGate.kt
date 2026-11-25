package dev.ndiaye.voicecam.system.shizuku

import dev.ndiaye.voicecam.domain.CameraMicGate
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.ProblemReporter
import dev.ndiaye.voicecam.domain.log.VcLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ShellResult(val exitCode: Int, val output: String) {
    val ok: Boolean get() = exitCode == 0
}

/** Shell privilegiado (uid shell). Implementado com Shizuku; nos testes, um fake. */
interface ShellExecutor {
    val available: StateFlow<Boolean>
    suspend fun exec(vararg command: String): ShellResult
}

/**
 * Marca "restauração pendente" (SDD, seção 9 e ADR-008). Guarda o modo ORIGINAL do usuário.
 * [write] precisa ser durável ao retornar (fsync/commit), porque é feito antes de alterar o sistema.
 */
interface PendingRestoreStore {
    fun read(): String?
    fun write(originalMode: String)
    fun clear()
}

/**
 * Desativa o microfone da câmera Samsung com `appops set <pkg> RECORD_AUDIO ignore` (SDD, seção 7).
 *
 * Transação com compensação:
 * 1. lê o modo atual (`appops get`) — ou reaproveita o da marca pendente, se houver;
 * 2. grava a marca pendente com o modo original (durável);
 * 3. aplica `ignore` e confere;
 * 4. na restauração aplica o modo original, confere e só então apaga a marca.
 */
class AppOpsCameraMicGate(
    private val shell: ShellExecutor,
    private val store: PendingRestoreStore,
    private val problems: ProblemReporter,
    scope: CoroutineScope,
    private val targetPackage: String = CAMERA_PACKAGE,
) : CameraMicGate {

    private val mutex = Mutex()

    /** O microfone está desativado de propósito (gravação em curso). */
    @Volatile private var sessionActive = false

    /** A última restauração falhou: tentar de novo assim que o Shizuku voltar. */
    @Volatile private var retryOnReconnect = false

    init {
        scope.launch {
            var wasAvailable = shell.available.value
            shell.available.collect { up ->
                if (up && retryOnReconnect && store.read() != null) {
                    VcLog.i(TAG, "Shizuku voltou: nova tentativa de restaurar")
                    restore()
                } else if (up && !wasAvailable && sessionActive) {
                    // Controle recuperado no meio da gravação: NÃO restaura agora (a câmera voltaria a
                    // capturar o microfone e o app ficaria surdo ao "parar"). Só limpa o aviso.
                    VcLog.i(TAG, "Shizuku voltou durante a gravação")
                    problems.clear(Problem.CAMERA_MIC_STILL_MUTED)
                }
                if (!up && wasAvailable && sessionActive) {
                    VcLog.w(TAG, "Shizuku caiu durante a gravação")
                    problems.report(Problem.CAMERA_MIC_STILL_MUTED)
                }
                wasAvailable = up
            }
        }
    }

    override suspend fun mute(): Result<Unit> = mutex.withLock {
        runCatching {
            check(shell.available.value) { "Shizuku indisponível" }
            // Nunca sobrescrever um original já salvo: ele é a configuração real do usuário.
            val original = store.read() ?: readMode()
            store.write(original)
            val set = shell.exec("appops", "set", targetPackage, OP, MODE_IGNORE)
            if (!set.ok || readMode() != MODE_IGNORE) {
                // Compensa na hora: volta ao original e apaga a marca.
                shell.exec("appops", "set", targetPackage, OP, original)
                if (AppOpsParser.sameEffect(readMode(), original)) store.clear()
                error("appops set ignore falhou: ${set.output.trim()}")
            }
            sessionActive = true
            VcLog.i(TAG, "microfone da câmera desativado (original=$original)")
        }
    }

    override suspend fun restore(): Result<Unit> = mutex.withLock { restoreLocked() }

    override suspend fun restoreIfPending() {
        mutex.withLock {
            if (store.read() == null) return
            VcLog.w(TAG, "marca pendente encontrada: restaurando")
            if (!shell.available.value) {
                retryOnReconnect = true
                problems.report(Problem.CAMERA_MIC_STILL_MUTED)
                return
            }
            restoreLocked()
        }
    }

    /** Modo atual, para o diagnóstico. null se o Shizuku não estiver disponível. */
    suspend fun currentMode(): String? =
        if (shell.available.value) runCatching { readMode() }.getOrNull() else null

    fun hasPendingRestore(): Boolean = store.read() != null

    private suspend fun restoreLocked(): Result<Unit> {
        val original = store.read()
        if (original == null) {
            sessionActive = false
            return Result.success(Unit)
        }
        return runCatching {
            check(shell.available.value) { "Shizuku indisponível" }
            val set = shell.exec("appops", "set", targetPackage, OP, original)
            check(set.ok) { "appops set $original falhou: ${set.output.trim()}" }
            val now = readMode()
            check(AppOpsParser.sameEffect(now, original)) { "modo após restaurar é $now, esperado $original" }
            store.clear()
            sessionActive = false
            retryOnReconnect = false
            problems.clear(Problem.CAMERA_MIC_STILL_MUTED)
            VcLog.i(TAG, "microfone da câmera restaurado ($original)")
        }.onFailure {
            retryOnReconnect = true
            problems.report(Problem.CAMERA_MIC_STILL_MUTED)
        }
    }

    private suspend fun readMode(): String {
        val r = shell.exec("appops", "get", targetPackage, OP)
        check(r.ok) { "appops get falhou: ${r.output.trim()}" }
        return AppOpsParser.packageMode(r.output, OP)
    }

    companion object {
        const val CAMERA_PACKAGE = "com.sec.android.app.camera"
        const val OP = "RECORD_AUDIO"
        const val MODE_IGNORE = "ignore"
        private const val TAG = "CameraMicGate"
    }
}

/** Interpreta a saída de `appops get <pkg> <op>`. Puro. */
object AppOpsParser {
    private val validModes = setOf("allow", "ignore", "deny", "default", "foreground")

    /**
     * Exemplos de saída:
     * ```
     * Uid mode: RECORD_AUDIO: foreground
     * RECORD_AUDIO: allow; time=+1h2m ago; duration=+5s
     * ```
     * ou `No operations.` (modo padrão). Só o modo de PACOTE interessa: é ele que o `appops set` altera.
     */
    fun packageMode(output: String, op: String): String {
        val line = output.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$op:") }
            ?: return "default"
        val mode = line.removePrefix("$op:").substringBefore(';').trim()
        return mode.takeIf { it in validModes } ?: error("modo desconhecido em: $line")
    }

    /**
     * `appops set ... default` grava o modo padrão da operação, que para RECORD_AUDIO é `allow`
     * (e `appops get` pode então mostrar `allow` em vez de `No operations.`).
     */
    fun sameEffect(a: String, b: String): Boolean {
        fun canon(m: String) = if (m == "default") "allow" else m
        return canon(a) == canon(b)
    }
}
