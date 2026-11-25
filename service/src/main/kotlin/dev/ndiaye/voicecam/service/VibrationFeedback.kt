package dev.ndiaye.voicecam.service

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.StatusFeedback

/**
 * Retorno por vibração (RF06). Nunca som: seria gravado.
 * O flash não é usado: enquanto a câmera grava ela é dona do flash (`setTorchMode` falha),
 * e o retorno precisa ser o mesmo em todos os estados.
 *
 * Padrões distintos, reconhecíveis sem olhar para o celular:
 * - WAKE: um toque curto        ·
 * - ACCEPTED: dois toques curtos ··
 * - REJECTED: um toque longo     —
 * - ERROR: três toques longos    — — —
 */
class VibrationFeedback(context: Context) : StatusFeedback {
    private val vibrator = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    private val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY)

    override fun signal(kind: FeedbackKind) {
        val timings = when (kind) {
            FeedbackKind.WAKE -> longArrayOf(0, 40)
            FeedbackKind.ACCEPTED -> longArrayOf(0, 50, 80, 50)
            FeedbackKind.REJECTED -> longArrayOf(0, 350)
            FeedbackKind.ERROR -> longArrayOf(0, 300, 150, 300, 150, 300)
        }
        vibrator.vibrate(VibrationEffect.createWaveform(timings, -1), attrs)
    }
}
