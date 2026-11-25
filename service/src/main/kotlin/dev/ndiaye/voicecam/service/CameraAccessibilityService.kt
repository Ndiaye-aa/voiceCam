package dev.ndiaye.voicecam.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import dev.ndiaye.voicecam.camera.samsung.AccessibilityBridge
import dev.ndiaye.voicecam.domain.log.VcLog

/**
 * Serviço de acessibilidade (SDD, seção 6): dá ao adapter da câmera a capacidade de abrir a câmera a partir
 * do segundo plano, clicar nos botões e ler a tela. Toda a lógica fica em :camera:samsung.
 */
class CameraAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityBridge.attach(this)
        voiceCamGraph.cameraObserver.kick()
        VcLog.i(TAG, "acessibilidade conectada")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        voiceCamGraph.cameraObserver.onAccessibilityEvent(event)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detach()
        super.onDestroy()
    }

    private fun detach() {
        AccessibilityBridge.detach(this)
        // Sem acessibilidade o observador publica CLOSED e o domínio restaura o microfone (RNF05).
        voiceCamGraph.cameraObserver.kick()
        VcLog.w(TAG, "acessibilidade desconectada")
    }

    private companion object {
        const val TAG = "A11yService"
    }
}
