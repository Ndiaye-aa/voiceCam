package dev.ndiaye.voicecam.audio.oww

import dev.ndiaye.voicecam.domain.WakeWordDetector

/** Estágio 1 (SDD, seção 5): openWakeWord via ONNX Runtime, sempre ligado. */
class OpenWakeWordDetector(private val stream: OwwStream) : WakeWordDetector {
    val lastScore: Float get() = stream.lastScore
    override fun process(frame: ShortArray, n: Int): Boolean = stream.process(frame, n)
    override fun reset() = stream.reset()
}
