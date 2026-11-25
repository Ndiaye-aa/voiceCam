package dev.ndiaye.voicecam.camera.samsung

import android.view.accessibility.AccessibilityEvent
import dev.ndiaye.voicecam.domain.CameraStateObserver
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.log.VcLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lê o estado REAL da câmera na árvore de acessibilidade (SDD, seção 6 e ADR-005).
 *
 * - Eventos de acessibilidade disparam uma releitura, limitada a uma a cada [throttleMs].
 * - Enquanto a câmera está na tela há uma releitura periódica, para não depender só de eventos.
 * - CLOSED só é publicado depois de [closedDebounceMs] estável: uma transição rápida (ex.: diálogo
 *   do sistema) não pode fazer o domínio restaurar o microfone no meio da gravação.
 */
class SamsungCameraStateObserver(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val throttleMs: Long = 150,
    private val pollMs: Long = 1_000,
    private val closedDebounceMs: Long = 1_000,
) : CameraStateObserver {

    private val _state = MutableStateFlow(ObservedCameraState.CLOSED)
    override val state: StateFlow<ObservedCameraState> = _state.asStateFlow()

    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var closedSince: Long? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            while (true) {
                // espera um evento, ou o intervalo de releitura se a câmera estiver na tela
                val wait = if (_state.value != ObservedCameraState.CLOSED || closedSince != null) pollMs else Long.MAX_VALUE
                withTimeoutOrNull(wait) { kicks.receive() }
                rescan()
                delay(throttleMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Força uma releitura (ex.: acessibilidade conectou ou desconectou). */
    fun kick() {
        kicks.trySend(Unit)
    }

    /** Chamado pelo AccessibilityService para cada evento. */
    fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()
        val relevant = event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            pkg == SamsungSelectors.CAMERA_PACKAGE
        if (relevant) kicks.trySend(Unit)
    }

    private suspend fun rescan() {
        val service = AccessibilityBridge.service ?: return publish(ObservedCameraState.CLOSED, force = true)
        val snapshot = runCatching { withContext(io) { NodeReader.snapshot(service) } }
            .onFailure { VcLog.w(TAG, "falha ao ler a árvore", it) }
            .getOrNull() ?: return
        publish(CameraScreen.classify(snapshot), force = false)
    }

    private fun publish(observed: ObservedCameraState, force: Boolean) {
        if (observed == ObservedCameraState.CLOSED && !force && _state.value != ObservedCameraState.CLOSED) {
            val now = System.currentTimeMillis()
            val since = closedSince ?: now.also { closedSince = it }
            if (now - since < closedDebounceMs) {
                kicks.trySend(Unit) // releitura até confirmar
                return
            }
        }
        if (observed != ObservedCameraState.CLOSED) closedSince = null
        if (_state.value != observed) {
            VcLog.i(TAG, "câmera: ${_state.value} -> $observed")
            _state.value = observed
        }
        if (observed == ObservedCameraState.CLOSED) closedSince = null
    }

    private companion object {
        const val TAG = "CameraStateObserver"
    }
}
