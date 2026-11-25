package dev.ndiaye.voicecam.app.voice

import dev.ndiaye.voicecam.domain.CommandRecognizer
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.WakeWordDetector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Quadros sintéticos: o primeiro sample identifica o "conteúdo" do quadro. */
private fun frame(tag: Int, size: Int = 1280) = ShortArray(size).also { it[0] = tag.toShort() }

private const val SILENCE = 0
private const val WAKE = 1
private const val CMD_PART = 2
private const val CMD_END = 3

private class ScriptedWake : WakeWordDetector {
    var resets = 0
    override fun process(frame: ShortArray, n: Int) = frame[0].toInt() == WAKE
    override fun reset() { resets++ }
}

/** Reconhece "iniciar" quando vê CMD_PART seguido de CMD_END. */
private class ScriptedRecognizer : CommandRecognizer {
    val seen = mutableListOf<Int>()
    var resets = 0
    private var sawPart = false
    override fun accept(frame: ShortArray, n: Int): VoiceCommand? {
        val tag = frame[0].toInt()
        seen += tag
        if (tag == CMD_PART) sawPart = true
        return if (tag == CMD_END && sawPart) VoiceCommand.START else null
    }
    override fun reset() { resets++; sawPart = false; seen.clear() }
}

class VoiceCommandPipelineTest {
    private val wake = ScriptedWake()
    private val recognizer = ScriptedRecognizer()
    private val config = PipelineConfig(prerollMs = 240) // 3 quadros
    private val pipeline = VoiceCommandPipeline(wake, recognizer, config)

    private fun feed(vararg tags: Int) = tags.map { pipeline.process(frame(it), 1280) }

    @Test
    fun `sem palavra de ativacao o reconhecedor nunca trabalha`() {
        val out = feed(*IntArray(50) { CMD_PART })
        assertTrue(out.all { it == PipelineOutput.Listening })
        assertTrue(recognizer.seen.isEmpty())
    }

    @Test
    fun `palavra de ativacao e comando na janela`() {
        val out = feed(SILENCE, WAKE, SILENCE, CMD_PART, CMD_END)
        assertEquals(PipelineOutput.WakeDetected, out[1])
        assertEquals(PipelineOutput.Command(VoiceCommand.START), out[4])
        assertTrue(!pipeline.isInCommandWindow)
        assertTrue(wake.resets >= 1)
    }

    @Test
    fun `comando colado na palavra de ativacao e recuperado pelo preroll`() {
        // O comando começou antes do detector disparar (detector com atraso de um quadro).
        val delayedWake = object : WakeWordDetector {
            var prev = SILENCE
            override fun process(frame: ShortArray, n: Int): Boolean {
                val fire = prev == WAKE
                prev = frame[0].toInt()
                return fire
            }
        }
        val p = VoiceCommandPipeline(delayedWake, recognizer, config)
        p.process(frame(WAKE), 1280)
        p.process(frame(CMD_PART), 1280) // aqui o detector dispara; CMD_PART já está no preroll
        val out = p.process(frame(CMD_END), 1280)
        assertEquals(PipelineOutput.Command(VoiceCommand.START), out)
    }

    @Test
    fun `janela expira em 3 s`() {
        feed(WAKE)
        val out = feed(*IntArray(config.windowFrames) { SILENCE })
        assertEquals(PipelineOutput.WindowExpired, out.last())
        assertTrue(out.dropLast(1).all { it == PipelineOutput.Listening })
        assertTrue(!pipeline.isInCommandWindow)
        // depois de expirar, fala de comando sem palavra de ativação é ignorada
        assertTrue(feed(CMD_PART, CMD_END).all { it == PipelineOutput.Listening })
    }

    @Test
    fun `cada janela comeca com o reconhecedor limpo`() {
        feed(WAKE, CMD_PART)
        feed(*IntArray(config.windowFrames) { SILENCE })
        val resetsBefore = recognizer.resets
        feed(WAKE)
        assertTrue(recognizer.resets > resetsBefore)
        // CMD_PART da janela anterior não vale: só CMD_END não forma comando
        assertNull((feed(CMD_END).single() as? PipelineOutput.Command))
    }
}
