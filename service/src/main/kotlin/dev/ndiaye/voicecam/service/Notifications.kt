package dev.ndiaye.voicecam.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.ProblemReporter
import dev.ndiaye.voicecam.domain.log.VcLog
import kotlinx.coroutines.launch

object Channels {
    const val LISTENING = "listening"
    const val PROBLEMS = "problems"

    fun ensure(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(LISTENING, context.getString(R.string.channel_listening), NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null); enableVibration(false) },
        )
        nm.createNotificationChannel(
            NotificationChannel(PROBLEMS, context.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null) }, // sem som: poderia ser gravado
        )
    }

    fun openAppIntent(context: Context): PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
}

/** Avisos persistentes (SDD, seção 9) como notificações. */
class NotificationProblemReporter(private val context: Context) : ProblemReporter {
    private val nm = context.getSystemService(NotificationManager::class.java)

    override fun report(problem: Problem) {
        VcLog.w("Problems", "report $problem")
        val (title, text) = texts(problem)
        val b = Notification.Builder(context, Channels.PROBLEMS)
            .setSmallIcon(R.drawable.ic_voicecam)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(Channels.openAppIntent(context))
        if (problem == Problem.CAMERA_MIC_STILL_MUTED) {
            b.setOngoing(true).addAction(
                Notification.Action.Builder(null, "Restaurar agora", ActionReceiver.pending(context, ActionReceiver.RESTORE_MIC)).build(),
            )
        } else {
            b.setAutoCancel(true).setTimeoutAfter(60_000)
        }
        nm.notify(ID_BASE + problem.ordinal, b.build())
    }

    override fun clear(problem: Problem) {
        nm.cancel(ID_BASE + problem.ordinal)
    }

    private fun texts(p: Problem): Pair<String, String> = when (p) {
        Problem.CAMERA_MIC_STILL_MUTED -> "Microfone da câmera desativado" to
            "O VoiceCam não conseguiu restaurar o microfone da câmera. Vídeos gravados agora sairão mudos. " +
            "Reative o Shizuku e toque em \"Restaurar agora\"."
        Problem.MIC_GATE_UNAVAILABLE -> "Shizuku parado" to
            "A gravação não foi iniciada: sem o Shizuku não dá para liberar o microfone para os comandos. " +
            "Inicie o Shizuku pela depuração sem fio."
        Problem.CAMERA_BUTTON_NOT_FOUND -> "Botão da câmera não encontrado" to
            "A câmera pode ter sido atualizada. Salve a árvore da câmera no diagnóstico e atualize os seletores."
        Problem.CAMERA_OPEN_TIMEOUT -> "A câmera não começou a gravar" to
            "A gravação foi cancelada e o microfone da câmera, restaurado."
        Problem.RECORDING_TIME_LIMIT -> "Gravação parada pelo tempo limite" to
            "A gravação atingiu o tempo máximo configurado e foi encerrada."
    }

    private companion object {
        const val ID_BASE = 2000
    }
}

/** Ações das notificações. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = context.voiceCamGraph
        when (intent.action) {
            RESTORE_MIC -> {
                val pending = goAsync()
                graph.appScope.launch {
                    try {
                        graph.micGate.restore()
                            .onSuccess { graph.feedback.signal(dev.ndiaye.voicecam.domain.FeedbackKind.ACCEPTED) }
                            .onFailure { graph.feedback.signal(dev.ndiaye.voicecam.domain.FeedbackKind.ERROR) }
                    } finally {
                        pending.finish()
                    }
                }
            }
            STOP_SERVICE -> context.stopService(Intent(context, VoiceForegroundService::class.java))
        }
    }

    companion object {
        const val RESTORE_MIC = "dev.ndiaye.voicecam.RESTORE_MIC"
        const val STOP_SERVICE = "dev.ndiaye.voicecam.STOP_SERVICE"

        fun pending(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context, action.hashCode(),
            Intent(context, ActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/**
 * Após reiniciar: o Android 14+ não deixa iniciar um Foreground Service de microfone a partir do boot,
 * e o Shizuku também para. O máximo possível é avisar o usuário para abrir o app.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        Channels.ensure(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.notify(
            BOOT_ID,
            Notification.Builder(context, Channels.PROBLEMS)
                .setSmallIcon(R.drawable.ic_voicecam)
                .setContentTitle("VoiceCam parado após reiniciar")
                .setContentText("Inicie o Shizuku e abra o VoiceCam para voltar a ouvir os comandos.")
                .setContentIntent(Channels.openAppIntent(context))
                .setAutoCancel(true)
                .build(),
        )
    }

    private companion object {
        const val BOOT_ID = 3000
    }
}
