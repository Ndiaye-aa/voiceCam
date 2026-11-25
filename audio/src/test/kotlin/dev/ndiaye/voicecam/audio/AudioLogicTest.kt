package dev.ndiaye.voicecam.audio

import dev.ndiaye.voicecam.audio.oww.OwwConfig
import dev.ndiaye.voicecam.audio.oww.OwwModels
import dev.ndiaye.voicecam.audio.oww.OwwStream
import dev.ndiaye.voicecam.audio.vosk.VoskCommandConfig
import dev.ndiaye.voicecam.audio.vosk.VoskCommandRecognizer
import dev.ndiaye.voicecam.audio.vosk.VoskEngine
import dev.ndiaye.voicecam.audio.vosk.VoskJson
import dev.ndiaye.voicecam.audio.vosk.VoskWakeWordDetector
import dev.ndiaye.voicecam.domain.VoiceCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Vosk falso: cada quadro traz um roteiro (final?, json). */
private class ScriptedVosk(script: List<Pair<Boolean, String>>) : VoskEngine {
    private val it = script.iterator()
    private var current: Pair<Boolean, String> = false to "{}"
    var resets = 0
    override fun accept(frame: ShortArray, n: Int): Boolean { current = it.next(); return current.first }
    override fun result() = current.second
    override fun partial() = current.second
    override fun reset() { resets++ }
}

private val F = ShortArray(1280)

class VoskJsonTest {
    @Test
    fun `extrai texto e menor confianca`() {
        val json = """{"result":[{"conf":1.0,"end":1.2,"start":0.6,"word":"parar"},{"conf":0.62,"end":1.9,"start":1.2,"word":"gravação"}],"text":"parar gravação"}"""
        val r = VoskJson.parseResult(json)
        assertEquals("parar gravação", r.text)
        assertEquals(0.62f, r.minConfidence)
    }

    @Test
    fun `parcial e escapes unicode`() {
        assertEquals("iniciar gravação", VoskJson.parsePartial("""{"partial" : "iniciar gravação"}"""))
        assertEquals("", VoskJson.parsePartial("{}"))
        assertNull(VoskJson.parseResult("""{"text":""}""").minConfidence)
    }
}

class VoskCommandRecognizerTest {
    @Test
    fun `resultado final com confianca suficiente vira comando`() {
        val r = VoskCommandRecognizer(
            ScriptedVosk(listOf(true to """{"result":[{"conf":0.9,"word":"x"}],"text":"pausar gravação"}""")),
            VoskCommandConfig(stablePartialFrames = 0),
        )
        assertEquals(VoiceCommand.PAUSE, r.accept(F, 1280))
    }

    @Test
    fun `confianca baixa e unk sao descartados`() {
        val r = VoskCommandRecognizer(
            ScriptedVosk(
                listOf(
                    true to """{"result":[{"conf":0.3,"word":"x"}],"text":"parar gravação"}""",
                    true to """{"text":"[unk]"}""",
                ),
            ),
            VoskCommandConfig(minConfidence = 0.7f, stablePartialFrames = 0),
        )
        assertNull(r.accept(F, 1280))
        assertNull(r.accept(F, 1280))
    }

    @Test
    fun `parcial estavel antecipa o comando`() {
        val engine = ScriptedVosk(
            listOf(
                false to """{"partial":"iniciar"}""",
                false to """{"partial":"iniciar gravação"}""",
                false to """{"partial":"iniciar gravação"}""",
            ),
        )
        val r = VoskCommandRecognizer(engine, VoskCommandConfig(stablePartialFrames = 2))
        assertNull(r.accept(F, 1280))
        assertNull(r.accept(F, 1280))
        assertEquals(VoiceCommand.START, r.accept(F, 1280))
    }

    @Test
    fun `parcial que muda nao dispara`() {
        val engine = ScriptedVosk(
            listOf(
                false to """{"partial":"parar gravação"}""",
                false to """{"partial":"pausar gravação"}""",
                false to """{"partial":"parar gravação"}""",
            ),
        )
        val r = VoskCommandRecognizer(engine, VoskCommandConfig(stablePartialFrames = 2))
        repeat(3) { assertNull(r.accept(F, 1280)) }
    }
}

class VoskWakeWordDetectorTest {
    @Test
    fun `detecta a frase no parcial e reseta`() {
        val engine = ScriptedVosk(listOf(false to """{"partial":""}""", false to """{"partial":"ei camera"}"""))
        val d = VoskWakeWordDetector(engine, "ei câmera")
        assertTrue(!d.process(F, 1280))
        assertTrue(d.process(F, 1280))
        assertEquals(1, engine.resets)
    }
}

/** Modelos falsos: o score é o primeiro sample do quadro mais recente, dividido por 1000. */
private class FakeOww : OwwModels {
    var melCalls = 0
    var lastMelInputSize = 0
    override fun melspectrogram(samples: FloatArray): Array<FloatArray> {
        melCalls++; lastMelInputSize = samples.size
        val tag = samples[OwwStream.MEL_CONTEXT] // primeiro sample do quadro novo
        return Array(8) { FloatArray(OwwStream.MEL_BANDS) { tag } }
    }
    override fun embed(mel76: Array<FloatArray>) = FloatArray(OwwStream.EMBEDDING_DIM) { mel76.last()[0] }
    override fun classify(features16: Array<FloatArray>) = features16.last()[0] / 1000f
}

class OwwStreamTest {
    private fun frame(score: Float) = ShortArray(1280).also { it[0] = (score * 1000).toInt().toShort() }

    @Test
    fun `entrega 1280 + 480 amostras ao mel e respeita aquecimento`() {
        val models = FakeOww()
        val s = OwwStream(models, OwwConfig(threshold = 0.5f, refractoryFrames = 0))
        // durante o aquecimento (16 quadros) nem score alto dispara
        repeat(OwwStream.FEATURE_WINDOW) { assertTrue(!s.process(frame(0.9f), 1280)) }
        assertEquals(1280 + 480, models.lastMelInputSize)
        assertTrue(s.process(frame(0.9f), 1280))
        assertEquals(0.9f, s.lastScore, 0.001f)
    }

    @Test
    fun `paciencia e periodo refratario`() {
        val s = OwwStream(FakeOww(), OwwConfig(threshold = 0.5f, patience = 2, refractoryFrames = 3))
        repeat(OwwStream.FEATURE_WINDOW) { s.process(frame(0f), 1280) }
        assertTrue(!s.process(frame(0.8f), 1280)) // 1º acima
        assertTrue(s.process(frame(0.8f), 1280))  // 2º acima -> dispara
        repeat(3) { assertTrue(!s.process(frame(0.8f), 1280)) } // refratário
        assertTrue(!s.process(frame(0.8f), 1280)) // recomeça a contagem de paciência
        assertTrue(s.process(frame(0.8f), 1280))
    }

    @Test
    fun `quadro com tamanho errado e erro de programacao`() {
        assertFailsWith<IllegalArgumentException> { OwwStream(FakeOww()).process(ShortArray(512), 512) }
    }
}
