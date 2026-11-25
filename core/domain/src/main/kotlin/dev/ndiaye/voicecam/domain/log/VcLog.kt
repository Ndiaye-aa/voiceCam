package dev.ndiaye.voicecam.domain.log

/**
 * Log mínimo e plugável. Os adapters Android instalam um sink que grava em logcat e em arquivo
 * circular local (exportável pela tela de diagnóstico). Nos testes não há sink: as chamadas são no-op.
 */
object VcLog {
    fun interface Sink {
        fun write(level: Char, tag: String, message: String, error: Throwable?)
    }

    @Volatile
    var sink: Sink? = null

    fun d(tag: String, message: String) { sink?.write('D', tag, message, null) }
    fun i(tag: String, message: String) { sink?.write('I', tag, message, null) }
    fun w(tag: String, message: String, error: Throwable? = null) { sink?.write('W', tag, message, error) }
    fun e(tag: String, message: String, error: Throwable? = null) { sink?.write('E', tag, message, error) }
}
