package dev.ndiaye.voicecam.app

import dev.ndiaye.voicecam.domain.CameraController
import dev.ndiaye.voicecam.domain.CameraStateObserver
import dev.ndiaye.voicecam.domain.Clock
import dev.ndiaye.voicecam.domain.ProblemReporter
import dev.ndiaye.voicecam.domain.StatusFeedback
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.log.VcLog
import dev.ndiaye.voicecam.domain.machine.Effect
import dev.ndiaye.voicecam.domain.machine.Event
import dev.ndiaye.voicecam.domain.machine.MachineState
import dev.ndiaye.voicecam.domain.machine.RecordingMachine
import dev.ndiaye.voicecam.domain.machine.TimerKind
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

/**
 * Liga comandos de voz, estado observado da câmera e ações (SDD, seção 4).
 *
 * Todos os eventos passam por um único canal e são processados em ordem por uma única corrotina:
 * não há corrida entre comando, observação e resultado de clique. Efeitos lentos (acessibilidade)
 * rodam em [io] e devolvem o resultado como novo evento.
 */
class RecordingController(
    private val scope: CoroutineScope,
    private val camera: CameraController,
    private val observer: CameraStateObserver,
    private val feedback: StatusFeedback,
    private val problems: ProblemReporter,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
    private val machine: RecordingMachine = RecordingMachine(),
) {
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val timers = mutableMapOf<TimerKind, Job>()
    private val _state = MutableStateFlow(MachineState())
    val state: StateFlow<MachineState> = _state.asStateFlow()

    private var loop: Job? = null

    fun start() {
        if (loop != null) return
        loop = scope.launch {
            launch { observer.state.collect { events.send(Event.CameraObserved(it)) } }
            for (event in events) handle(event)
        }
    }

    fun onCommand(command: VoiceCommand) {
        events.trySend(Event.Command(command, clock.nowMillis()))
    }

    /**
     * Encerramento (serviço destruído): para de processar eventos e cancela os temporizadores.
     * Não aciona a câmera: uma gravação em curso continua, e o usuário a encerra na tela.
     */
    fun shutdown() {
        loop?.cancel()
        loop = null
        timers.values.forEach { it.cancel() }
        timers.clear()
    }

    private fun handle(event: Event) {
        val before = _state.value
        val tr = machine.reduce(before, event)
        _state.value = tr.state
        if (tr.effects.isNotEmpty() || before.rec != tr.state.rec) {
            VcLog.d(TAG, "$event: ${before.rec} -> ${tr.state.rec} ${tr.effects}")
        }
        tr.effects.forEach(::apply)
    }

    private fun apply(effect: Effect) {
        when (effect) {
            Effect.OpenCamera -> scope.launch {
                runCatching { withContext(io) { camera.openVideoMode() } }
                    .onFailure { VcLog.e(TAG, "openVideoMode falhou", it) }
                // Se não abrir, o tempo limite OPEN_CAMERA cancela a tentativa.
            }
            is Effect.Press -> scope.launch {
                val ok = runCatching { withContext(io) { camera.press(effect.button) } }
                    .onFailure { VcLog.e(TAG, "press ${effect.button} falhou", it) }
                    .getOrDefault(false)
                events.send(Event.PressResult(effect.button, ok))
            }
            is Effect.Signal -> feedback.signal(effect.kind)
            is Effect.StartTimer -> {
                timers.remove(effect.timer)?.cancel()
                timers[effect.timer] = scope.launch {
                    delay(effect.delayMs)
                    events.send(Event.TimerFired(effect.timer))
                }
            }
            is Effect.CancelTimer -> timers.remove(effect.timer)?.cancel()
            is Effect.Report -> problems.report(effect.problem)
        }
    }

    private companion object {
        const val TAG = "RecordingController"
    }
}
