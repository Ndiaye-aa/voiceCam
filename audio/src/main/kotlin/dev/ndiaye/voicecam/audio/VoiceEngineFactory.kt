package dev.ndiaye.voicecam.audio

import android.content.Context
import dev.ndiaye.voicecam.app.voice.CommandText
import dev.ndiaye.voicecam.app.voice.PipelineConfig
import dev.ndiaye.voicecam.app.voice.VoiceCommandPipeline
import dev.ndiaye.voicecam.audio.oww.OnnxOwwModels
import dev.ndiaye.voicecam.audio.oww.OpenWakeWordDetector
import dev.ndiaye.voicecam.audio.oww.OwwConfig
import dev.ndiaye.voicecam.audio.oww.OwwStream
import dev.ndiaye.voicecam.audio.vosk.NativeVoskEngine
import dev.ndiaye.voicecam.audio.vosk.VoskCommandConfig
import dev.ndiaye.voicecam.audio.vosk.VoskCommandRecognizer
import dev.ndiaye.voicecam.audio.vosk.VoskWakeWordDetector
import dev.ndiaye.voicecam.domain.WakeWordDetector
import dev.ndiaye.voicecam.domain.log.VcLog
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import java.io.Closeable
import java.io.File

enum class WakeEngine { OPEN_WAKE_WORD, VOSK_FALLBACK }

data class VoiceSettings(
    /** Frase usada pelo fallback Vosk. O modelo openWakeWord já embute a sua própria palavra. */
    val wakePhrase: String = "ei câmera",
    val owwThreshold: Float = 0.5f,
    val voskMinConfidence: Float = 0.70f,
    val pipeline: PipelineConfig = PipelineConfig(),
)

/** Tudo o que o serviço precisa para ouvir; fechar libera os modelos nativos. */
class VoiceStack(
    val pipeline: VoiceCommandPipeline,
    val wakeEngine: WakeEngine,
    val wakeDetector: WakeWordDetector,
    private val closeables: List<Closeable>,
) : Closeable {
    override fun close() = closeables.forEach { runCatching { it.close() } }
}

/**
 * Monta o pipeline de voz a partir dos modelos em `assets/models` (baixados por tools/fetch-models.sh):
 * - `models/vosk-pt/`: modelo pequeno pt-BR do Vosk;
 * - `models/oww/{melspectrogram,embedding_model}.onnx`: genéricos do openWakeWord;
 * - `models/oww/wakeword.onnx`: palavra de ativação treinada (opcional; sem ele usa o fallback Vosk).
 */
class VoiceEngineFactory(private val context: Context) {

    fun hasWakeWordModel(): Boolean = assetExists("$OWW/wakeword.onnx")
    // Modelos novos têm am/final.mdl; o small-pt-0.3 usa o layout antigo, com final.mdl na raiz.
    fun hasVoskModel(): Boolean = assetExists("$VOSK/am/final.mdl") || assetExists("$VOSK/final.mdl")

    fun create(settings: VoiceSettings): VoiceStack {
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val model = Model(unpackVosk().absolutePath)
        val rate = settings.pipeline.sampleRate.toFloat()

        val cmdEngine = NativeVoskEngine(model, rate, CommandText.grammarJson())
        val recognizer = VoskCommandRecognizer(cmdEngine, VoskCommandConfig(minConfidence = settings.voskMinConfidence))
        val closeables = mutableListOf<Closeable>(cmdEngine)

        val (engine, wake) = if (hasWakeWordModel()) {
            val models = OnnxOwwModels(
                melspec = readAsset("$OWW/melspectrogram.onnx"),
                embedding = readAsset("$OWW/embedding_model.onnx"),
                wakeword = readAsset("$OWW/wakeword.onnx"),
            )
            closeables += models
            WakeEngine.OPEN_WAKE_WORD to OpenWakeWordDetector(OwwStream(models, OwwConfig(threshold = settings.owwThreshold)))
        } else {
            VcLog.w(TAG, "wakeword.onnx ausente: usando fallback Vosk para \"${settings.wakePhrase}\"")
            val wakeEngine = NativeVoskEngine(model, rate, """["${settings.wakePhrase}", "${CommandText.UNK}"]""")
            closeables += wakeEngine
            WakeEngine.VOSK_FALLBACK to VoskWakeWordDetector(wakeEngine, settings.wakePhrase)
        }
        closeables += Closeable { model.close() }
        VcLog.i(TAG, "pipeline de voz pronto: wake=$engine")
        return VoiceStack(VoiceCommandPipeline(wake, recognizer, settings.pipeline), engine, wake, closeables)
    }

    /** Copia o modelo Vosk dos assets para filesDir uma vez por versão do app (o Vosk precisa de caminho real). */
    private fun unpackVosk(): File {
        val versionCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        val dest = File(context.filesDir, "vosk-pt")
        val marker = File(dest, ".unpacked-$versionCode")
        if (marker.exists()) return dest
        check(hasVoskModel()) { "modelo Vosk ausente em assets/$VOSK; rode tools/fetch-models.sh" }
        dest.deleteRecursively()
        copyAssetDir(VOSK, dest)
        marker.createNewFile()
        VcLog.i(TAG, "modelo Vosk descompactado em $dest")
        return dest
    }

    private fun copyAssetDir(path: String, dest: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            dest.mkdirs()
            children.forEach { copyAssetDir("$path/$it", File(dest, it)) }
        }
    }

    private fun readAsset(path: String): ByteArray = context.assets.open(path).use { it.readBytes() }

    private fun assetExists(path: String): Boolean =
        runCatching { context.assets.open(path).close() }.isSuccess

    private companion object {
        const val TAG = "VoiceEngineFactory"
        const val VOSK = "models/vosk-pt"
        const val OWW = "models/oww"
    }
}
