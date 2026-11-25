package dev.ndiaye.voicecam.app.voice

import dev.ndiaye.voicecam.domain.CommandRecognizer
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.WakeWordDetector

data class PipelineConfig(
    val sampleRate: Int = 16_000,
    val frameMs: Int = 80,
    /** Janela de comando após a palavra de ativação (SDD: 3 s). */
    val commandWindowMs: Int = 3_000,
    /**
     * Áudio anterior à detecção entregue ao reconhecedor de comandos. Cobre quem fala
     * "Ei câmera, iniciar gravação" sem pausa: o detector só dispara depois do fim da palavra,
     * e o início do comando já passou.
     */
    val prerollMs: Int = 400,
) {
    val frameSamples: Int get() = sampleRate * frameMs / 1000
    val windowFrames: Int get() = commandWindowMs / frameMs
    val prerollFrames: Int get() = prerollMs / frameMs
}

sealed interface PipelineOutput {
    data object Listening : PipelineOutput
    data object WakeDetected : PipelineOutput
    data class Command(val command: VoiceCommand) : PipelineOutput
    data object WindowExpired : PipelineOutput
}

/**
 * Reconhecimento em dois estágios (SDD, seção 5): o detector leve fica sempre ligado e o
 * reconhecedor de comandos só trabalha durante a janela aberta pela palavra de ativação.
 *
 * Não é thread-safe: deve ser alimentado por uma única thread de captura.
 */
class VoiceCommandPipeline(
    private val wake: WakeWordDetector,
    private val recognizer: CommandRecognizer,
    private val config: PipelineConfig = PipelineConfig(),
) {
    private enum class Stage { WAKE, COMMAND }

    private var stage = Stage.WAKE
    private var framesLeft = 0
    private val preroll = FrameRingBuffer(config.prerollFrames.coerceAtLeast(1), config.frameSamples)

    val isInCommandWindow: Boolean get() = stage == Stage.COMMAND

    fun process(frame: ShortArray, n: Int): PipelineOutput = when (stage) {
        Stage.WAKE -> {
            preroll.push(frame, n)
            if (wake.process(frame, n)) {
                stage = Stage.COMMAND
                framesLeft = config.windowFrames
                recognizer.reset()
                var early: VoiceCommand? = null
                if (config.prerollFrames > 0) {
                    preroll.forEach { f, len -> if (early == null) early = recognizer.accept(f, len) }
                }
                preroll.clear()
                early?.let { finishWindow(); PipelineOutput.Command(it) } ?: PipelineOutput.WakeDetected
            } else {
                PipelineOutput.Listening
            }
        }

        Stage.COMMAND -> {
            val command = recognizer.accept(frame, n)
            framesLeft--
            when {
                command != null -> { finishWindow(); PipelineOutput.Command(command) }
                framesLeft <= 0 -> { finishWindow(); PipelineOutput.WindowExpired }
                else -> PipelineOutput.Listening
            }
        }
    }

    fun reset() {
        finishWindow()
        preroll.clear()
    }

    private fun finishWindow() {
        stage = Stage.WAKE
        framesLeft = 0
        recognizer.reset()
        wake.reset()
    }
}
