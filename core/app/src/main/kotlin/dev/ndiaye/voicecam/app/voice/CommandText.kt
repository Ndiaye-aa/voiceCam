package dev.ndiaye.voicecam.app.voice

import dev.ndiaye.voicecam.domain.VoiceCommand
import java.text.Normalizer

/** Frases da gramática (SDD, seção 5) e o mapeamento texto -> comando. Puro, testável na JVM. */
object CommandText {
    const val UNK = "[unk]"

    val phrases: Map<String, VoiceCommand> = linkedMapOf(
        "iniciar gravação" to VoiceCommand.START,
        "pausar gravação" to VoiceCommand.PAUSE,
        "continuar gravação" to VoiceCommand.RESUME,
        "parar gravação" to VoiceCommand.STOP,
    )

    /** Gramática no formato JSON aceito pelo Vosk. */
    fun grammarJson(extra: List<String> = emptyList()): String =
        (phrases.keys + extra + UNK).joinToString(prefix = "[", postfix = "]") { "\"$it\"" }

    /** Aceita o texto exato da gramática; tolera acentos e espaços (o modelo pode devolver sem acento). */
    fun parse(text: String): VoiceCommand? {
        val norm = normalize(text)
        if (norm.isEmpty()) return null
        return phrases.entries.firstOrNull { normalize(it.key) == norm }?.value
    }

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
}
