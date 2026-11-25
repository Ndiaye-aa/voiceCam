package dev.ndiaye.voicecam.service

import android.util.Log
import dev.ndiaye.voicecam.domain.log.VcLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log local em arquivo circular (2 arquivos de até [maxBytes]) + logcat.
 * Nada sai do aparelho; a tela de diagnóstico permite exportar.
 */
class FileLogSink(dir: File, private val maxBytes: Long = 1_000_000) : VcLog.Sink {
    private val current = File(dir, "voicecam.log")
    private val previous = File(dir, "voicecam.1.log")
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)

    init { dir.mkdirs() }

    @Synchronized
    override fun write(level: Char, tag: String, message: String, error: Throwable?) {
        when (level) {
            'E' -> Log.e(tag, message, error)
            'W' -> Log.w(tag, message, error)
            'I' -> Log.i(tag, message)
            else -> Log.d(tag, message)
        }
        runCatching {
            if (current.length() > maxBytes) {
                previous.delete()
                current.renameTo(previous)
            }
            current.appendText(
                buildString {
                    append(fmt.format(Date())).append(' ').append(level).append(' ').append(tag).append(": ").append(message)
                    error?.let { append(" | ").append(it.javaClass.simpleName).append(": ").append(it.message) }
                    append('\n')
                },
            )
        }
    }

    /** Conteúdo dos dois arquivos, do mais antigo ao mais novo. */
    @Synchronized
    fun readAll(): String = listOf(previous, current).filter { it.exists() }.joinToString("") { it.readText() }
}
