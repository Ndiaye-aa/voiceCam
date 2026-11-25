package dev.ndiaye.voicecam.service

import android.content.Context
import dev.ndiaye.voicecam.audio.AudioLevel
import dev.ndiaye.voicecam.audio.VoiceEngineFactory
import dev.ndiaye.voicecam.audio.WakeEngine
import dev.ndiaye.voicecam.camera.samsung.SamsungCameraController
import dev.ndiaye.voicecam.camera.samsung.SamsungCameraStateObserver
import dev.ndiaye.voicecam.domain.StatusFeedback
import dev.ndiaye.voicecam.domain.machine.MachineState
import dev.ndiaye.voicecam.system.shizuku.AppOpsCameraMicGate
import dev.ndiaye.voicecam.system.shizuku.ShizukuShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Grafo de dependências do app (montado em :app, que conhece todas as implementações).
 * Os serviços criados pelo sistema o obtêm pela Application.
 */
interface VoiceCamGraph {
    val appScope: CoroutineScope
    val settings: SettingsStore
    val shizuku: ShizukuShell
    val micGate: AppOpsCameraMicGate
    val cameraController: SamsungCameraController
    val cameraObserver: SamsungCameraStateObserver
    val feedback: StatusFeedback
    val problems: NotificationProblemReporter
    val voiceFactory: VoiceEngineFactory
    val runtime: VoiceCamRuntime
    val log: FileLogSink
}

interface VoiceCamGraphProvider {
    val graph: VoiceCamGraph
}

val Context.voiceCamGraph: VoiceCamGraph
    get() = (applicationContext as VoiceCamGraphProvider).graph

/** Estado ao vivo, observado pela tela de diagnóstico e pelo modo de teste. */
class VoiceCamRuntime {
    val serviceRunning = MutableStateFlow(false)
    val machine = MutableStateFlow(MachineState())
    val audio = MutableStateFlow(AudioLevel())
    val wakeEngine = MutableStateFlow<WakeEngine?>(null)
    val wakeScore = MutableStateFlow(0f)
    val lastError = MutableStateFlow<String?>(null)

    /** Modo de teste: mostra o que foi ouvido, mas não aciona a câmera nem o microfone. */
    val testMode = MutableStateFlow(false)

    /** Últimos eventos de voz, mais recente primeiro. */
    val voiceEvents = MutableStateFlow<List<String>>(emptyList())

    fun pushVoiceEvent(text: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
        voiceEvents.update { (listOf("$ts  $text") + it).take(30) }
    }
}
