package dev.ndiaye.voicecam.camera.samsung

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.ObservedCameraState
import java.text.Normalizer

/** Nó da árvore de acessibilidade reduzido ao que importa. Independente de Android: testável na JVM. */
data class ScreenNode(
    val id: String?,
    val className: String?,
    val text: String?,
    val desc: String?,
    val clickable: Boolean,
    val visible: Boolean,
    val bounds: IntArray? = null, // left, top, right, bottom
) {
    override fun equals(other: Any?) = other is ScreenNode && id == other.id && text == other.text &&
        desc == other.desc && clickable == other.clickable && visible == other.visible &&
        bounds.contentEquals(other.bounds) && className == other.className
    override fun hashCode() = listOf(id, text, desc, clickable, visible).hashCode()
}

/** Fotografia da tela num instante. */
data class ScreenSnapshot(
    /** Pacote da janela ativa (em primeiro plano). */
    val activePackage: String?,
    /** A câmera tem alguma janela de aplicativo, mesmo sem foco (ex.: painel de notificações por cima). */
    val cameraWindowPresent: Boolean,
    /** Nós visíveis da janela da câmera (vazio se a câmera não está na tela). */
    val cameraNodes: List<ScreenNode>,
)

/** Regras de leitura: seletores + snapshot -> estado observado. Pura. */
object CameraScreen {

    fun find(nodes: List<ScreenNode>, button: CameraButton): ScreenNode? {
        val sel = SamsungSelectors.buttons.getValue(button)
        val visible = nodes.filter { it.visible }
        // 1º: id (estável entre idiomas)
        val ids = sel.ids.map(SamsungSelectors::fullId).toSet()
        visible.firstOrNull { it.id in ids }?.let { return it }
        // 2º: texto/descrição
        for (label in sel.labels) {
            visible.firstOrNull { n -> matches(n.desc, label) || matches(n.text, label) }?.let { return it }
        }
        return null
    }

    fun classify(s: ScreenSnapshot): ObservedCameraState {
        if (!s.cameraWindowPresent) return ObservedCameraState.CLOSED
        // Câmera ainda existe mas algo está por cima (painel, diálogo): não dá para afirmar nada.
        if (s.activePackage != SamsungSelectors.CAMERA_PACKAGE) return ObservedCameraState.UNKNOWN

        val nodes = s.cameraNodes
        val stop = find(nodes, CameraButton.STOP) != null
        val pause = find(nodes, CameraButton.PAUSE) != null
        val resume = find(nodes, CameraButton.RESUME) != null
        val timer = hasRecordingTimer(nodes)
        return when {
            (stop || timer) && resume -> ObservedCameraState.PAUSED
            (stop || timer) && pause -> ObservedCameraState.RECORDING
            !stop && find(nodes, CameraButton.RECORD) != null -> ObservedCameraState.VIDEO_IDLE
            else -> ObservedCameraState.UNKNOWN
        }
    }

    private fun hasRecordingTimer(nodes: List<ScreenNode>): Boolean {
        val ids = SamsungSelectors.recordingTimerIds.map(SamsungSelectors::fullId).toSet()
        return nodes.any { n ->
            n.visible && (n.id in ids) && n.text?.trim()?.let(SamsungSelectors.recordingTimerPattern::matches) == true
        }
    }

    private fun matches(value: String?, label: String): Boolean {
        if (value.isNullOrBlank()) return false
        val v = norm(value)
        val l = norm(label)
        // palavra inteira, para "parar" não casar com "parar timer de foto"... e "stop" não casar com "stopwatch"
        return v == l || v.startsWith("$l ") || v.endsWith(" $l") || v.contains(" $l ")
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ").trim()
}
