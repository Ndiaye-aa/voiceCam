package dev.ndiaye.voicecam.system.shizuku

import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.ProblemReporter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Simula o `appops` do sistema, incluindo o comportamento de `set default` -> `allow`. */
private class FakeAppOps(var mode: String? = null) : ShellExecutor {
    override val available = MutableStateFlow(true)
    var failSet = false
    val log = mutableListOf<String>()

    override suspend fun exec(vararg command: String): ShellResult {
        check(available.value) { "Shizuku indisponível" }
        log += command.joinToString(" ")
        check(PrivilegedShellService.isAllowed(arrayOf(*command))) { "comando fora da lista: ${command.toList()}" }
        return when (command[1]) {
            "get" -> ShellResult(
                0,
                "Uid mode: RECORD_AUDIO: foreground\n" + (mode?.let { "RECORD_AUDIO: $it; time=+3m ago\n" } ?: "No operations.\n"),
            )
            "set" -> if (failSet) ShellResult(1, "Error: denied") else {
                mode = if (command[4] == "default") "allow" else command[4]
                ShellResult(0, "")
            }
            else -> ShellResult(1, "?")
        }
    }
}

private class MemStore : PendingRestoreStore {
    var value: String? = null
    val writes = mutableListOf<String>()
    override fun read() = value
    override fun write(originalMode: String) { value = originalMode; writes += originalMode }
    override fun clear() { value = null }
}

private class Problems : ProblemReporter {
    val active = mutableSetOf<Problem>()
    override fun report(problem: Problem) { active += problem }
    override fun clear(problem: Problem) { active -= problem }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppOpsCameraMicGateTest {
    private val shell = FakeAppOps()
    private val store = MemStore()
    private val problems = Problems()

    private fun TestScope.gate() = AppOpsCameraMicGate(shell, store, problems, backgroundScope).also { runCurrent() }

    @Test
    fun `desativa e restaura o modo original do usuario`() = runTest {
        shell.mode = "foreground"
        val g = gate()
        assertTrue(g.mute().isSuccess)
        assertEquals("ignore", shell.mode)
        assertEquals("foreground", store.value)
        assertTrue(g.restore().isSuccess)
        assertEquals("foreground", shell.mode)
        assertNull(store.value)
    }

    @Test
    fun `marca pendente e gravada antes de alterar o sistema`() = runTest {
        val g = gate()
        g.mute()
        val firstSet = shell.log.indexOfFirst { it.startsWith("appops set") }
        assertTrue(firstSet > 0)
        assertEquals(listOf("default"), store.writes, "modo original lido antes do set")
    }

    @Test
    fun `modo default e restaurado mesmo virando allow`() = runTest {
        val g = gate() // "No operations." -> default
        g.mute()
        assertTrue(g.restore().isSuccess)
        assertNull(store.value)
    }

    @Test
    fun `nao sobrescreve o original salvo apos um travamento`() = runTest {
        store.value = "deny"   // gravação anterior travou com original=deny
        shell.mode = "ignore"
        val g = gate()
        g.mute()
        assertEquals("deny", store.value)
        g.restore()
        assertEquals("deny", shell.mode)
    }

    @Test
    fun `restoreIfPending recupera de travamento`() = runTest {
        store.value = "allow"; shell.mode = "ignore"
        gate().restoreIfPending()
        assertEquals("allow", shell.mode)
        assertNull(store.value)
    }

    @Test
    fun `restoreIfPending sem marca nao toca no sistema`() = runTest {
        gate().restoreIfPending()
        assertTrue(shell.log.isEmpty())
    }

    @Test
    fun `falha no set compensa e apaga a marca`() = runTest {
        shell.mode = "allow"; shell.failSet = true
        val g = gate()
        assertTrue(g.mute().isFailure)
        assertEquals("allow", shell.mode)
        // o set de compensação também falha neste fake, mas o modo nunca mudou: marca apagada
        assertNull(store.value)
    }

    @Test
    fun `shizuku indisponivel - mute falha sem gravar marca`() = runTest {
        shell.available.value = false
        assertTrue(gate().mute().isFailure)
        assertNull(store.value)
    }

    @Test
    fun `restauracao falha com shizuku parado e e refeita quando ele volta`() = runTest {
        shell.mode = "allow"
        val g = gate()
        g.mute()
        shell.available.value = false
        runCurrent()
        assertTrue(Problem.CAMERA_MIC_STILL_MUTED in problems.active, "aviso persistente ao cair no meio da gravação")
        assertTrue(g.restore().isFailure)
        assertEquals("allow", store.value)

        shell.available.value = true
        runCurrent()
        assertEquals("allow", shell.mode)
        assertNull(store.value)
        assertFalse(Problem.CAMERA_MIC_STILL_MUTED in problems.active)
    }

    @Test
    fun `shizuku oscilando durante a gravacao nao restaura antes da hora`() = runTest {
        shell.mode = "allow"
        val g = gate()
        g.mute()
        shell.available.value = false; runCurrent()
        assertTrue(Problem.CAMERA_MIC_STILL_MUTED in problems.active)
        shell.available.value = true; runCurrent()
        // Restaurar agora deixaria o app surdo ao "parar": continua desativado, aviso limpo.
        assertEquals("ignore", shell.mode)
        assertTrue(g.hasPendingRestore())
        assertFalse(Problem.CAMERA_MIC_STILL_MUTED in problems.active)
        // O "parar" restaura normalmente.
        assertTrue(g.restore().isSuccess)
        assertEquals("allow", shell.mode)
    }
}

class AppOpsParserTest {
    @Test
    fun `le o modo de pacote e ignora o de uid`() {
        assertEquals("ignore", AppOpsParser.packageMode("Uid mode: RECORD_AUDIO: foreground\nRECORD_AUDIO: ignore; time=+1s ago", "RECORD_AUDIO"))
        assertEquals("allow", AppOpsParser.packageMode("RECORD_AUDIO: allow", "RECORD_AUDIO"))
        assertEquals("default", AppOpsParser.packageMode("No operations.", "RECORD_AUDIO"))
        assertEquals("default", AppOpsParser.packageMode("Uid mode: RECORD_AUDIO: foreground", "RECORD_AUDIO"))
    }

    @Test
    fun `modo estranho e erro, nao chute`() {
        assertFailsWith<IllegalStateException> { AppOpsParser.packageMode("RECORD_AUDIO: banana", "RECORD_AUDIO") }
    }

    @Test
    fun `lista permitida do shell privilegiado`() {
        assertTrue(PrivilegedShellService.isAllowed(arrayOf("appops", "get", "com.sec.android.app.camera", "RECORD_AUDIO")))
        assertTrue(PrivilegedShellService.isAllowed(arrayOf("appops", "set", "com.sec.android.app.camera", "RECORD_AUDIO", "ignore")))
        assertFalse(PrivilegedShellService.isAllowed(arrayOf("pm", "uninstall", "x")))
        assertFalse(PrivilegedShellService.isAllowed(arrayOf("appops", "set", "x", "CAMERA", "ignore")))
        assertFalse(PrivilegedShellService.isAllowed(arrayOf("appops", "set", "x", "RECORD_AUDIO", "ignore; rm -rf /")))
    }
}
