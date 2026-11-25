package dev.ndiaye.voicecam.audio.vosk

import dev.ndiaye.voicecam.app.voice.CommandText
import dev.ndiaye.voicecam.domain.CommandRecognizer
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.WakeWordDetector
import dev.ndiaye.voicecam.domain.log.VcLog

/** Abstração mínima do `org.vosk.Recognizer`, para testar a lógica de decisão sem a lib nativa. */
interface VoskEngine {
    /** true quando há resultado final (fim de fala detectado). */
    fun accept(frame: ShortArray, n: Int): Boolean
    fun result(): String
    fun partial(): String
    fun reset()
}

data class VoskCommandConfig(
    /** Confiança mínima por palavra (Vosk `conf`). */
    val minConfidence: Float = 0.70f,
    /**
     * Aceitar pelo resultado parcial quando ele forma um comando completo e fica estável por N quadros.
     * Corta a espera pelo fim de fala do Vosk (~0,5 s) e ajuda a cumprir o RNF02 (< 1 s). 0 desliga.
     */
    val stablePartialFrames: Int = 2,
)

/** Estágio 2 (SDD, seção 5): Vosk com gramática restrita, só dentro da janela de comando. */
class VoskCommandRecognizer(
    private val engine: VoskEngine,
    private val config: VoskCommandConfig = VoskCommandConfig(),
) : CommandRecognizer {
    private var lastPartial: VoiceCommand? = null
    private var stableCount = 0

    override fun accept(frame: ShortArray, n: Int): VoiceCommand? {
        if (engine.accept(frame, n)) {
            val json = engine.result()
            val r = VoskJson.parseResult(json)
            val cmd = CommandText.parse(r.text)
            stableCount = 0; lastPartial = null
            if (cmd == null) return null
            if (r.minConfidence != null && r.minConfidence < config.minConfidence) {
                VcLog.d(TAG, "descartado por confiança ${r.minConfidence}: ${r.text}")
                return null
            }
            VcLog.d(TAG, "final: ${r.text} conf=${r.minConfidence}")
            return cmd
        }
        if (config.stablePartialFrames <= 0) return null
        val partial = CommandText.parse(VoskJson.parsePartial(engine.partial()))
        if (partial != null && partial == lastPartial) {
            if (++stableCount >= config.stablePartialFrames) {
                VcLog.d(TAG, "parcial estável: $partial")
                stableCount = 0; lastPartial = null
                return partial
            }
        } else {
            lastPartial = partial
            stableCount = if (partial != null) 1 else 0
            if (partial != null && stableCount >= config.stablePartialFrames) {
                stableCount = 0; lastPartial = null
                return partial
            }
        }
        return null
    }

    override fun reset() {
        engine.reset()
        lastPartial = null
        stableCount = 0
    }

    private companion object {
        const val TAG = "VoskCommand"
    }
}

/**
 * Alternativa ao openWakeWord enquanto o modelo da palavra de ativação não foi treinado (M2a).
 * Usa o Vosk com a gramática ["<frase>", "[unk]"] o tempo todo: funciona, mas gasta mais bateria
 * e tem mais falsos positivos. Serve para desenvolvimento e para o modo de teste.
 */
class VoskWakeWordDetector(
    private val engine: VoskEngine,
    private val phrase: String,
) : WakeWordDetector {
    private val target = CommandText.normalize(phrase)

    override fun process(frame: ShortArray, n: Int): Boolean {
        val final = engine.accept(frame, n)
        val text = if (final) VoskJson.parseResult(engine.result()).text else VoskJson.parsePartial(engine.partial())
        val hit = CommandText.normalize(text).contains(target)
        if (hit) engine.reset()
        return hit
    }

    override fun reset() = engine.reset()
}

/** Parser mínimo dos JSONs do Vosk (sem org.json, para rodar nos testes de JVM). */
internal object VoskJson {
    data class Result(val text: String, val minConfidence: Float?)

    private val textRe = Regex("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val partialRe = Regex("\"partial\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val confRe = Regex("\"conf\"\\s*:\\s*([0-9.eE+-]+)")

    fun parseResult(json: String): Result {
        val text = textRe.find(json)?.groupValues?.get(1)?.let(::unescape).orEmpty()
        val conf = confRe.findAll(json).mapNotNull { it.groupValues[1].toFloatOrNull() }.minOrNull()
        return Result(text, conf)
    }

    fun parsePartial(json: String): String =
        partialRe.find(json)?.groupValues?.get(1)?.let(::unescape).orEmpty()

    private fun unescape(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val nx = s[i + 1]) {
                    'u' -> if (i + 5 < s.length) {
                        sb.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 6; continue
                    }
                    'n' -> { sb.append('\n'); i += 2; continue }
                    else -> { sb.append(nx); i += 2; continue }
                }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}
