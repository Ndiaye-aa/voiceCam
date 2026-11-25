package dev.ndiaye.voicecam

import android.app.Application
import android.content.Context
import dev.ndiaye.voicecam.audio.VoiceEngineFactory
import dev.ndiaye.voicecam.camera.samsung.SamsungCameraController
import dev.ndiaye.voicecam.camera.samsung.SamsungCameraStateObserver
import dev.ndiaye.voicecam.domain.log.VcLog
import dev.ndiaye.voicecam.service.FileLogSink
import dev.ndiaye.voicecam.service.NotificationProblemReporter
import dev.ndiaye.voicecam.service.SettingsStore
import dev.ndiaye.voicecam.service.VibrationFeedback
import dev.ndiaye.voicecam.service.VoiceCamGraph
import dev.ndiaye.voicecam.service.VoiceCamGraphProvider
import dev.ndiaye.voicecam.service.VoiceCamRuntime
import dev.ndiaye.voicecam.system.shizuku.AppOpsCameraMicGate
import dev.ndiaye.voicecam.system.shizuku.SharedPrefsPendingRestoreStore
import dev.ndiaye.voicecam.system.shizuku.ShizukuShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** Injeção de dependências manual (SDD, seção 10: `:app`). */
class AppGraph(context: Context, override val log: FileLogSink) : VoiceCamGraph {
    override val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override val settings = SettingsStore(context)
    override val runtime = VoiceCamRuntime()
    override val problems = NotificationProblemReporter(context)
    override val feedback = VibrationFeedback(context)
    override val shizuku = ShizukuShell(context)
    override val micGate = AppOpsCameraMicGate(shizuku, SharedPrefsPendingRestoreStore(context), problems, appScope)
    override val cameraController = SamsungCameraController()
    override val cameraObserver = SamsungCameraStateObserver(appScope, Dispatchers.IO)
    override val voiceFactory = VoiceEngineFactory(context)
}

class VoiceCamApplication : Application(), VoiceCamGraphProvider {
    override lateinit var graph: VoiceCamGraph
        private set

    override fun onCreate() {
        super.onCreate()
        val log = FileLogSink(File(filesDir, "logs"))
        VcLog.sink = log
        val g = AppGraph(this, log)
        graph = g
        g.shizuku.start()
        g.cameraObserver.start()
        // Travamento anterior? Restaura antes de qualquer outra coisa (SDD, seção 9).
        g.appScope.launch { g.micGate.restoreIfPending() }
        VcLog.i("App", "VoiceCam ${BuildConfig.VERSION_NAME} iniciado")
    }
}
