package dev.ndiaye.voicecam.system.shizuku

import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * UserService do Shizuku (SDD, seção 10: `PrivilegedShell`). O Shizuku instancia esta classe num
 * processo próprio com uid shell; o app fala com ela por Binder (AIDL).
 *
 * Só executa comandos da lista permitida: mesmo sendo uso pessoal, um binder com poderes de ADB
 * não deve aceitar comandos arbitrários.
 */
class PrivilegedShellService : IPrivilegedShell.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: Array<String>): String {
        if (!isAllowed(command)) return "126\ncomando não permitido: ${command.joinToString(" ")}"
        return try {
            val p = ProcessBuilder(*command).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                "124\ntempo esgotado"
            } else {
                "${p.exitValue()}\n$out"
            }
        } catch (t: Throwable) {
            "127\n${t.message}"
        }
    }

    companion object {
        private val modes = setOf("allow", "ignore", "deny", "default", "foreground")

        /** `appops get|set <pacote> RECORD_AUDIO [modo]` — nada além disso. */
        fun isAllowed(c: Array<String>): Boolean = when {
            c.size == 4 && c[0] == "appops" && c[1] == "get" && c[3] == "RECORD_AUDIO" -> true
            c.size == 5 && c[0] == "appops" && c[1] == "set" && c[3] == "RECORD_AUDIO" && c[4] in modes -> true
            else -> false
        }
    }
}
