package dev.ndiaye.voicecam.audio

import dev.ndiaye.voicecam.app.voice.PipelineConfig
import dev.ndiaye.voicecam.app.voice.PipelineOutput
import dev.ndiaye.voicecam.app.voice.VoiceCommandPipeline
import dev.ndiaye.voicecam.domain.log.VcLog
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlin.math.abs

/** Nível do áudio, para a tela de diagnóstico e para a sonda do E1. */
data class AudioLevel(
    val peak: Int = 0,
    /** null = desconhecido; true = o sistema está entregando silêncio ao app. */
    val silenced: Boolean? = null,
    val inCommandWindow: Boolean = false,
)

/**
 * Laço de captura: lê quadros de 80 ms do microfone e alimenta o [VoiceCommandPipeline].
 * Roda numa thread de captura dedicada (o chamador escolhe o dispatcher).
 */
class AudioPipeline(
    private val capture: MicrophoneCapture,
    private val pipeline: VoiceCommandPipeline,
    private val config: PipelineConfig = PipelineConfig(),
) {
    private val _level = MutableStateFlow(AudioLevel())
    val level: StateFlow<AudioLevel> = _level.asStateFlow()

    suspend fun run(onOutput: (PipelineOutput) -> Unit) {
        val n = config.frameSamples
        val frame = ShortArray(n)
        val probeEvery = 1_000 / config.frameMs // ~1 s
        var count = 0
        var peakAcc = 0
        var lastSilenced: Boolean? = null

        capture.open(n)
        try {
            while (currentCoroutineContext().isActive) {
                val got = capture.read(frame, n)
                if (got < 0) {
                    VcLog.e(TAG, "AudioRecord.read retornou $got")
                    break
                }
                val out = pipeline.process(frame, got)
                if (out != PipelineOutput.Listening) onOutput(out)

                for (i in 0 until got) peakAcc = maxOf(peakAcc, abs(frame[i].toInt()))
                if (++count % probeEvery == 0) {
                    val silenced = capture.isClientSilenced()
                    if (silenced != lastSilenced) {
                        VcLog.i(TAG, "isClientSilenced=$silenced")
                        lastSilenced = silenced
                    }
                    _level.value = AudioLevel(peakAcc, silenced, pipeline.isInCommandWindow)
                    peakAcc = 0
                }
            }
        } finally {
            capture.close()
            pipeline.reset()
        }
    }

    private companion object {
        const val TAG = "AudioPipeline"
    }
}
