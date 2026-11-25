package dev.ndiaye.voicecam.app.voice

import dev.ndiaye.voicecam.domain.VoiceCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrameRingBufferTest {
    @Test
    fun `mantem os ultimos N quadros em ordem`() {
        val rb = FrameRingBuffer(capacity = 3, frameSize = 2)
        for (i in 1..5) rb.push(shortArrayOf(i.toShort(), 0), 2)
        val seen = mutableListOf<Int>()
        rb.forEach { f, _ -> seen += f[0].toInt() }
        assertEquals(listOf(3, 4, 5), seen)
    }

    @Test
    fun `copia o quadro e respeita n`() {
        val rb = FrameRingBuffer(2, 4)
        val src = shortArrayOf(7, 7, 7, 7)
        rb.push(src, 2)
        src[0] = 9
        val (f, n) = rb.get(0)
        assertEquals(7, f[0].toInt())
        assertEquals(2, n)
        rb.clear()
        assertEquals(0, rb.size)
    }
}

class CommandTextTest {
    @Test
    fun `gramatica tem as 4 frases e unk`() {
        assertEquals(
            """["iniciar gravação", "pausar gravação", "continuar gravação", "parar gravação", "[unk]"]""",
            CommandText.grammarJson(),
        )
    }

    @Test
    fun `parse tolera acentos, caixa e espacos`() {
        assertEquals(VoiceCommand.START, CommandText.parse("iniciar gravação"))
        assertEquals(VoiceCommand.STOP, CommandText.parse("  PARAR   gravacao "))
        assertEquals(VoiceCommand.PAUSE, CommandText.parse("pausar gravação"))
        assertEquals(VoiceCommand.RESUME, CommandText.parse("continuar gravação"))
    }

    @Test
    fun `fala fora da gramatica nao vira comando`() {
        assertNull(CommandText.parse("[unk]"))
        assertNull(CommandText.parse(""))
        assertNull(CommandText.parse("parar"))
        assertNull(CommandText.parse("iniciar gravação parar gravação"))
    }
}
