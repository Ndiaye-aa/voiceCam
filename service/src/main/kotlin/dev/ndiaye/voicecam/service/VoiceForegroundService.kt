package dev.ndiaye.voicecam.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import dev.ndiaye.voicecam.app.RecordingController
import dev.ndiaye.voicecam.app.voice.PipelineOutput
import dev.ndiaye.voicecam.audio.AudioPipeline
import dev.ndiaye.voicecam.audio.MicrophoneCapture
import dev.ndiaye.voicecam.audio.VoiceStack
import dev.ndiaye.voicecam.audio.oww.OpenWakeWordDetector
import dev.ndiaye.voicecam.camera.samsung.AccessibilityBridge
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.log.VcLog
import dev.ndiaye.voicecam.domain.machine.RecordingMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Foreground Service do tipo `microphone` (SDD, seção 5): captura o áudio, roda os dois estágios de voz
 * e entrega os comandos ao [RecordingController].
 *
 * Precisa ser iniciado com o app em primeiro plano (regra do Android 14+ para FGS de microfone).
 */
class VoiceForegroundService : Service() {

    private val graph by lazy { voiceCamGraph }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "voicecam-audio").apply { priority = Thread.MAX_PRIORITY - 1 }
    }.asCoroutineDispatcher()

    private var controller: RecordingController? = null
    private var audioJob: Job? = null
    @Volatile private var stack: VoiceStack? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Channels.ensure(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (controller != null) return START_STICKY

        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Ex.: reinício pelo sistema com o app em segundo plano (Android 14+ não permite).
            VcLog.e(TAG, "startForeground negado", e)
            graph.runtime.lastError.value = "Não foi possível iniciar a escuta em segundo plano. Abra o app e inicie de novo."
            stopSelf()
            return START_NOT_STICKY
        }
        start()
        return START_STICKY
    }

    private fun start() {
        val runtime = graph.runtime
        runtime.serviceRunning.value = true
        runtime.lastError.value = null

        val c = RecordingController(
            scope = scope,
            camera = graph.cameraController,
            observer = graph.cameraObserver,
            feedback = graph.feedback,
            problems = graph.problems,
            clock = { SystemClock.elapsedRealtime() },
            io = Dispatchers.IO,
            machine = RecordingMachine(graph.settings.machineConfig()),
        )
        controller = c
        c.start()

        scope.launch {
            combine(c.state, AccessibilityBridge.connected) { s, _ -> s }
                .collect { s ->
                    runtime.machine.value = s
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
                }
        }

        audioJob = scope.launch(audioDispatcher) {
            val st = runCatching { graph.voiceFactory.create(graph.settings.voiceSettings()) }
                .onFailure {
                    VcLog.e(TAG, "falha ao carregar os modelos de voz", it)
                    runtime.lastError.value = "Modelos de voz: ${it.message}"
                    graph.feedback.signal(FeedbackKind.ERROR)
                }
                .getOrNull() ?: return@launch
            stack = st
            runtime.wakeEngine.value = st.wakeEngine
            val pipeline = AudioPipeline(MicrophoneCapture(this@VoiceForegroundService), st.pipeline)
            scope.launch {
                var wasSilenced = false
                pipeline.level.collect { level ->
                    runtime.audio.value = level
                    val silenced = level.silenced == true
                    if (silenced != wasSilenced) onSilencedChanged(silenced)
                    wasSilenced = silenced
                }
            }
            val oww = st.wakeDetector as? OpenWakeWordDetector

            runCatching {
                pipeline.run { out ->
                    oww?.let { runtime.wakeScore.value = it.lastScore }
                    onVoice(out, c)
                }
            }.onFailure {
                if (it !is kotlinx.coroutines.CancellationException) {
                    VcLog.e(TAG, "laço de áudio terminou com erro", it)
                    runtime.lastError.value = "Captura de áudio: ${it.message}"
                    graph.feedback.signal(FeedbackKind.ERROR)
                }
            }
        }
        VcLog.i(TAG, "escuta iniciada")
    }

    /**
     * Salvaguarda (ADR-009): o VoiceCam depende de o Android NÃO silenciá-lo enquanto a câmera grava.
     * Se isso mudar (outra versão do Android ou da One UI), os comandos deixam de ser ouvidos; avisa na hora.
     */
    private fun onSilencedChanged(silenced: Boolean) {
        if (silenced) {
            VcLog.w(TAG, "o sistema está silenciando a escuta (isClientSilenced=true)")
            graph.problems.report(Problem.VOICE_SILENCED)
            graph.feedback.signal(FeedbackKind.ERROR)
        } else {
            VcLog.i(TAG, "escuta voltou a receber áudio")
            graph.problems.clear(Problem.VOICE_SILENCED)
        }
    }

    private fun onVoice(out: PipelineOutput, c: RecordingController) {
        val runtime = graph.runtime
        when (out) {
            PipelineOutput.WakeDetected -> {
                // No log (não só na tela): é por ele que se mede acerto e latência remotamente (E4).
                VcLog.i(TAG, "palavra de ativação")
                graph.feedback.signal(FeedbackKind.WAKE)
                runtime.pushVoiceEvent("palavra de ativação")
            }
            is PipelineOutput.Command -> {
                VcLog.i(TAG, "comando ${out.command}${if (runtime.testMode.value) " (modo de teste)" else ""}")
                if (runtime.testMode.value) {
                    graph.feedback.signal(FeedbackKind.ACCEPTED)
                    runtime.pushVoiceEvent("comando ${out.command} (modo de teste: nada executado)")
                } else {
                    runtime.pushVoiceEvent("comando ${out.command}")
                    c.onCommand(out.command)
                }
            }
            PipelineOutput.WindowExpired -> runtime.pushVoiceEvent("janela de 3 s expirou sem comando")
            PipelineOutput.Listening -> Unit
        }
    }

    override fun onDestroy() {
        VcLog.i(TAG, "escuta encerrada")
        graph.runtime.serviceRunning.value = false
        val c = controller
        val job = audioJob
        controller = null
        graph.appScope.launch {
            c?.shutdown() // uma gravação em curso continua; o usuário a encerra na tela
            job?.cancelAndJoin()
            stack?.close()
            audioDispatcher.close()
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val s = graph.runtime.machine.value
        val warnings = buildList {
            if (!AccessibilityBridge.connected.value) add("acessibilidade desativada")
        }
        val title = when (s.rec) {
            RecState.IDLE -> "Ouvindo comandos"
            RecState.OPENING_CAMERA -> "Abrindo a câmera…"
            RecState.RECORDING -> "Gravando"
            RecState.PAUSED -> "Gravação pausada"
            RecState.SAVING -> "Salvando o vídeo…"
        }
        val text = if (warnings.isEmpty()) "Diga \"${graph.settings.wakePhrase}\" e o comando." else "⚠ " + warnings.joinToString(" · ")
        return Notification.Builder(this, Channels.LISTENING)
            .setSmallIcon(R.drawable.ic_voicecam)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(Channels.openAppIntent(this))
            .addAction(Notification.Action.Builder(null, "Parar escuta", ActionReceiver.pending(this, ActionReceiver.STOP_SERVICE)).build())
            .build()
    }

    companion object {
        private const val TAG = "VoiceService"
        private const val NOTIFICATION_ID = 1000
        const val ACTION_STOP = "dev.ndiaye.voicecam.action.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, VoiceForegroundService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoiceForegroundService::class.java))
        }
    }
}
