package dev.ndiaye.voicecam.audio.oww

/**
 * As três redes do openWakeWord, isoladas do ONNX Runtime para que a lógica de streaming
 * seja testável na JVM.
 */
interface OwwModels {
    /** PCM16 (como float, sem normalizar) -> quadros mel de 32 bandas, já com a transformação x/10+2. */
    fun melspectrogram(samples: FloatArray): Array<FloatArray>
    /** 76 quadros mel -> embedding de 96 dimensões. */
    fun embed(mel76: Array<FloatArray>): FloatArray
    /** 16 embeddings -> score [0, 1] da palavra de ativação. */
    fun classify(features16: Array<FloatArray>): Float
}

data class OwwConfig(
    val threshold: Float = 0.5f,
    /** Quadros consecutivos acima do limiar exigidos para disparar (reduz falso positivo). */
    val patience: Int = 1,
    /** Quadros ignorados após um disparo ou reset (~1,5 s), para não disparar duas vezes. */
    val refractoryFrames: Int = 19,
)

/**
 * Port fiel do streaming de `openwakeword.utils.AudioFeatures` + `Model.predict`:
 * a cada quadro de 1280 amostras, calcula o mel dos últimos 1280+480 samples, gera um embedding
 * a partir dos últimos 76 quadros mel e classifica a janela dos últimos 16 embeddings.
 */
class OwwStream(private val models: OwwModels, private val config: OwwConfig = OwwConfig()) {
    private val raw = FloatArray(FRAME + MEL_CONTEXT)
    private val mel = ArrayDeque<FloatArray>()
    private val features = ArrayDeque<FloatArray>()
    private var aboveCount = 0
    private var cooldown = 0

    var lastScore: Float = 0f
        private set

    init { reset() }

    fun process(frame: ShortArray, n: Int): Boolean {
        require(n == FRAME) { "openWakeWord espera quadros de $FRAME amostras (80 ms), recebeu $n" }
        // desliza o buffer bruto e anexa o novo quadro
        System.arraycopy(raw, FRAME, raw, 0, MEL_CONTEXT)
        for (i in 0 until FRAME) raw[MEL_CONTEXT + i] = frame[i].toFloat()

        for (m in models.melspectrogram(raw)) push(mel, m, MEL_WINDOW)
        val melWindow = Array(MEL_WINDOW) { mel[mel.size - MEL_WINDOW + it] }
        push(features, models.embed(melWindow), FEATURE_WINDOW)

        lastScore = models.classify(Array(FEATURE_WINDOW) { features[it] })

        if (cooldown > 0) {
            cooldown--
            aboveCount = 0
            return false
        }
        aboveCount = if (lastScore >= config.threshold) aboveCount + 1 else 0
        if (aboveCount >= config.patience) {
            aboveCount = 0
            cooldown = config.refractoryFrames
            return true
        }
        return false
    }

    /** Limpa o contexto (após a janela de comando o áudio não foi visto) e entra em período refratário. */
    fun reset() {
        raw.fill(0f)
        mel.clear()
        repeat(MEL_WINDOW) { mel.addLast(FloatArray(MEL_BANDS) { 1f }) } // igual ao Python: np.ones((76, 32))
        features.clear()
        repeat(FEATURE_WINDOW) { features.addLast(FloatArray(EMBEDDING_DIM)) }
        aboveCount = 0
        // Precisa de 16 embeddings reais antes de confiar no score.
        cooldown = maxOf(config.refractoryFrames, FEATURE_WINDOW)
    }

    private fun push(q: ArrayDeque<FloatArray>, v: FloatArray, max: Int) {
        q.addLast(v)
        while (q.size > max) q.removeFirst()
    }

    companion object {
        const val FRAME = 1280
        const val MEL_CONTEXT = 160 * 3
        const val MEL_BANDS = 32
        const val MEL_WINDOW = 76
        const val EMBEDDING_DIM = 96
        const val FEATURE_WINDOW = 16
    }
}
