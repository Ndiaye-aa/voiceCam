package dev.ndiaye.voicecam.audio.vosk

import org.vosk.Model
import org.vosk.Recognizer
import java.io.Closeable

/** [VoskEngine] sobre a biblioteca nativa. O [Model] pode ser compartilhado; o Recognizer, não. */
class NativeVoskEngine(model: Model, sampleRate: Float, grammarJson: String) : VoskEngine, Closeable {
    private val recognizer = Recognizer(model, sampleRate, grammarJson).apply { setWords(true) }

    override fun accept(frame: ShortArray, n: Int): Boolean = recognizer.acceptWaveForm(frame, n)
    override fun result(): String = recognizer.result
    override fun partial(): String = recognizer.partialResult
    override fun reset() = recognizer.reset()
    override fun close() = recognizer.close()
}
