package dev.ndiaye.voicecam.camera.samsung

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.CameraController
import dev.ndiaye.voicecam.domain.log.VcLog

/**
 * Abre a câmera nativa e clica nos botões via acessibilidade (SDD, seção 6).
 * Ordem de busca: id de recurso -> texto/descrição -> toque por coordenada.
 */
class SamsungCameraController : CameraController {

    override fun openVideoMode() {
        val service = requireService()
        val intent = Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA)
            .setPackage(SamsungSelectors.CAMERA_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        // O serviço de acessibilidade pode abrir activities a partir do segundo plano.
        service.startActivity(intent)
        VcLog.i(TAG, "câmera aberta no modo vídeo")
    }

    override fun press(button: CameraButton): Boolean {
        val service = requireService()
        val root = NodeReader.cameraRoot(service) ?: run {
            VcLog.w(TAG, "press($button): janela da câmera não encontrada")
            return false
        }
        val match = CameraScreen.find(NodeReader.flatten(root), button)
        if (match != null) {
            val live = NodeReader.findLive(root, match)
            val clickable = live?.let(::clickableAncestor)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                VcLog.i(TAG, "press($button): ACTION_CLICK em ${match.id ?: match.desc ?: match.text}")
                return true
            }
            // Achou o nó mas o clique não foi aceito: toca no centro dele.
            val b = match.bounds
            val r = if (live != null) Rect().also(live::getBoundsInScreen) else b?.let { Rect(it[0], it[1], it[2], it[3]) }
            if (r != null && !r.isEmpty && tap(service, r.exactCenterX(), r.exactCenterY())) {
                VcLog.i(TAG, "press($button): toque nos limites do nó $r")
                return true
            }
        }
        return tapFallback(service, button)
    }

    private fun tapFallback(service: AccessibilityService, button: CameraButton): Boolean {
        val point = SamsungSelectors.buttons.getValue(button).fallbackPoint
        if (point == null) {
            VcLog.w(TAG, "press($button): botão não encontrado e sem coordenada configurada")
            return false
        }
        val dm = service.resources.displayMetrics
        val ok = tap(service, point.first * dm.widthPixels, point.second * dm.heightPixels)
        VcLog.w(TAG, "press($button): toque por coordenada $point -> $ok")
        return ok
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 5) {
            if (n.isClickable && n.isEnabled) return n
            n = n.parent
            depth++
        }
        return null
    }

    private fun tap(service: AccessibilityService, x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        return service.dispatchGesture(gesture, null, null)
    }

    private fun requireService(): AccessibilityService =
        AccessibilityBridge.service ?: error("serviço de acessibilidade não está ativo")

    private companion object {
        const val TAG = "SamsungCamera"
    }
}
