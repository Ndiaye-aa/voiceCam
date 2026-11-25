package dev.ndiaye.voicecam.audio.oww

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Implementação de [OwwModels] com ONNX Runtime. Modelos:
 * - melspectrogram.onnx e embedding_model.onnx: genéricos do openWakeWord (release v0.5.1);
 * - wakeword.onnx: modelo treinado para a palavra de ativação (M2a, ver tools/wakeword).
 */
class OnnxOwwModels(
    melspec: ByteArray,
    embedding: ByteArray,
    wakeword: ByteArray,
) : OwwModels, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1) // bateria: inferência pequena, uma thread basta
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val melSession = env.createSession(melspec, opts)
    private val embSession = env.createSession(embedding, opts)
    private val wwSession = env.createSession(wakeword, opts)

    override fun melspectrogram(samples: FloatArray): Array<FloatArray> {
        val out = run(melSession, samples, longArrayOf(1, samples.size.toLong()))
        // saída [1, 1, frames, 32]
        val frames = out.size / OwwStream.MEL_BANDS
        return Array(frames) { f ->
            FloatArray(OwwStream.MEL_BANDS) { b -> out[f * OwwStream.MEL_BANDS + b] / 10f + 2f }
        }
    }

    override fun embed(mel76: Array<FloatArray>): FloatArray {
        val flat = FloatArray(OwwStream.MEL_WINDOW * OwwStream.MEL_BANDS)
        mel76.forEachIndexed { i, row -> System.arraycopy(row, 0, flat, i * OwwStream.MEL_BANDS, OwwStream.MEL_BANDS) }
        return run(embSession, flat, longArrayOf(1, OwwStream.MEL_WINDOW.toLong(), OwwStream.MEL_BANDS.toLong(), 1))
    }

    override fun classify(features16: Array<FloatArray>): Float {
        val flat = FloatArray(OwwStream.FEATURE_WINDOW * OwwStream.EMBEDDING_DIM)
        features16.forEachIndexed { i, row ->
            System.arraycopy(row, 0, flat, i * OwwStream.EMBEDDING_DIM, OwwStream.EMBEDDING_DIM)
        }
        return run(wwSession, flat, longArrayOf(1, OwwStream.FEATURE_WINDOW.toLong(), OwwStream.EMBEDDING_DIM.toLong()))[0]
    }

    private fun run(session: OrtSession, data: FloatArray, shape: LongArray): FloatArray {
        val inputName = session.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                val buf = (result.get(0) as OnnxTensor).floatBuffer
                return FloatArray(buf.remaining()).also { buf.get(it) }
            }
        }
    }

    override fun close() {
        melSession.close()
        embSession.close()
        wwSession.close()
        opts.close()
    }
}
