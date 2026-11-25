package dev.ndiaye.voicecam.camera.samsung

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Ponte entre o AccessibilityService (vive em :service, criado pelo sistema) e os adapters da câmera.
 * Guarda só uma referência fraca: o sistema é dono do ciclo de vida do serviço.
 */
object AccessibilityBridge {
    private var ref: WeakReference<AccessibilityService>? = null
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    fun attach(service: AccessibilityService) {
        ref = WeakReference(service)
        _connected.value = true
    }

    fun detach(service: AccessibilityService) {
        if (ref?.get() === service) {
            ref = null
            _connected.value = false
        }
    }

    val service: AccessibilityService? get() = ref?.get()
}

/** Leitura da árvore de acessibilidade -> [ScreenSnapshot]. */
internal object NodeReader {
    private const val MAX_NODES = 600

    fun snapshot(service: AccessibilityService): ScreenSnapshot {
        val active = service.rootInActiveWindow
        val activePkg = active?.packageName?.toString()
        val cameraRoot = cameraRoot(service, active, activePkg)
        val nodes = cameraRoot?.let { flatten(it) }.orEmpty()
        return ScreenSnapshot(activePkg, cameraRoot != null, nodes)
    }

    /** Raiz da janela da câmera: a ativa, se for a câmera; senão procura entre as janelas de aplicativo. */
    fun cameraRoot(
        service: AccessibilityService,
        active: AccessibilityNodeInfo? = service.rootInActiveWindow,
        activePkg: String? = active?.packageName?.toString(),
    ): AccessibilityNodeInfo? {
        if (activePkg == SamsungSelectors.CAMERA_PACKAGE) return active
        return service.windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName == SamsungSelectors.CAMERA_PACKAGE } }
    }

    fun flatten(root: AccessibilityNodeInfo): List<ScreenNode> {
        val out = ArrayList<ScreenNode>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val r = Rect()
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val n = stack.removeLast()
            n.getBoundsInScreen(r)
            out += ScreenNode(
                id = n.viewIdResourceName,
                className = n.className?.toString(),
                text = n.text?.toString(),
                desc = n.contentDescription?.toString(),
                clickable = n.isClickable,
                visible = n.isVisibleToUser,
                bounds = intArrayOf(r.left, r.top, r.right, r.bottom),
            )
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let(stack::addLast)
        }
        return out
    }

    /** Localiza o AccessibilityNodeInfo vivo correspondente a um [ScreenNode] (para clicar). */
    fun findLive(root: AccessibilityNodeInfo, target: ScreenNode): AccessibilityNodeInfo? {
        target.id?.let { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }?.let { return it }
        }
        val label = target.desc ?: target.text ?: return null
        return root.findAccessibilityNodeInfosByText(label).firstOrNull { it.isVisibleToUser }
    }
}
