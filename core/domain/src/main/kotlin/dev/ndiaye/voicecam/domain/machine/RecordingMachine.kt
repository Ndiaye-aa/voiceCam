package dev.ndiaye.voicecam.domain.machine

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.VoiceCommand

enum class TimerKind {
    /** A câmera precisa começar a gravar dentro deste tempo após "iniciar". */
    OPEN_CAMERA,
    /** Teto para o estado Salvando, caso a tela nunca confirme que a gravação parou. */
    SAVE_TIMEOUT,
    /** Gravação esquecida (SDD, seção 9). */
    MAX_RECORDING,
}

data class MachineConfig(
    val debounceMs: Long = 1_000,
    val openTimeoutMs: Long = 8_000,
    val saveTimeoutMs: Long = 10_000,
    val maxRecordingMs: Long = 30 * 60_000,
)

data class MachineState(
    val rec: RecState = RecState.IDLE,
    val observed: ObservedCameraState = ObservedCameraState.CLOSED,
    /** Já clicamos em gravar nesta tentativa de abertura. */
    val recordPressed: Boolean = false,
    val lastCommandAtMillis: Long? = null,
)

sealed interface Event {
    data class Command(val command: VoiceCommand, val atMillis: Long) : Event
    data class CameraObserved(val state: ObservedCameraState) : Event
    data class PressResult(val button: CameraButton, val ok: Boolean) : Event
    data class TimerFired(val timer: TimerKind) : Event
}

sealed interface Effect {
    data object OpenCamera : Effect
    data class Press(val button: CameraButton) : Effect
    data class Signal(val kind: FeedbackKind) : Effect
    data class StartTimer(val timer: TimerKind, val delayMs: Long) : Effect
    data class CancelTimer(val timer: TimerKind) : Effect
    data class Report(val problem: Problem) : Effect
}

data class Transition(val state: MachineState, val effects: List<Effect> = emptyList())

/**
 * Máquina de estados do SDD (seção 8) como função pura: `reduce(estado, evento) -> (estado, efeitos)`.
 *
 * Regras centrais:
 * - comandos são validados contra o estado do domínio, que só avança com o estado REAL observado na tela;
 * - a câmera grava com o próprio microfone: o VoiceCam ouve em paralelo (ADR-009), então não há nada a
 *   desativar nem a restaurar;
 * - todo caminho de saída (parada, câmera fechada, falha, tempo limite) passa por [finish], que volta para
 *   Espera e cancela os temporizadores. Nenhuma sequência de eventos deixa a máquina presa.
 */
class RecordingMachine(private val config: MachineConfig = MachineConfig()) {

    fun reduce(state: MachineState, event: Event): Transition = when (event) {
        is Event.Command -> onCommand(state, event)
        is Event.CameraObserved -> onObserved(state.copy(observed = event.state), event.state)
        is Event.PressResult -> onPressResult(state, event)
        is Event.TimerFired -> onTimer(state, event.timer)
    }

    // ---------------------------------------------------------------- comandos

    private fun onCommand(state: MachineState, event: Event.Command): Transition {
        val last = state.lastCommandAtMillis
        if (last != null && event.atMillis - last < config.debounceMs) {
            return Transition(state) // debounce: ignorado em silêncio
        }
        val s = state.copy(lastCommandAtMillis = event.atMillis)
        val accepted = Effect.Signal(FeedbackKind.ACCEPTED)

        return when (s.rec) {
            RecState.IDLE -> when {
                event.command != VoiceCommand.START -> reject(s)
                // A câmera já está gravando por fora do app: não há o que iniciar.
                s.observed == ObservedCameraState.RECORDING || s.observed == ObservedCameraState.PAUSED -> reject(s)
                else -> startRecording(s, accepted)
            }

            RecState.OPENING_CAMERA -> when (event.command) {
                VoiceCommand.STOP ->
                    if (s.recordPressed) {
                        Transition(s, listOf(accepted, Effect.Press(CameraButton.STOP)))
                    } else {
                        finish(s, listOf(accepted))
                    }
                else -> reject(s)
            }

            RecState.RECORDING -> when (event.command) {
                VoiceCommand.PAUSE -> Transition(s, listOf(accepted, Effect.Press(CameraButton.PAUSE)))
                VoiceCommand.STOP -> Transition(s, listOf(accepted, Effect.Press(CameraButton.STOP)))
                else -> reject(s)
            }

            RecState.PAUSED -> when (event.command) {
                VoiceCommand.RESUME -> Transition(s, listOf(accepted, Effect.Press(CameraButton.RESUME)))
                VoiceCommand.STOP -> Transition(s, listOf(accepted, Effect.Press(CameraButton.STOP)))
                else -> reject(s)
            }

            RecState.SAVING -> reject(s)
        }
    }

    private fun startRecording(s: MachineState, accepted: Effect): Transition {
        val opening = s.copy(rec = RecState.OPENING_CAMERA, recordPressed = false)
        val timer = Effect.StartTimer(TimerKind.OPEN_CAMERA, config.openTimeoutMs)
        return if (s.observed == ObservedCameraState.VIDEO_IDLE) {
            // Câmera já está na frente, no modo vídeo: grava direto.
            Transition(opening.copy(recordPressed = true), listOf(accepted, timer, Effect.Press(CameraButton.RECORD)))
        } else {
            Transition(opening, listOf(accepted, timer, Effect.OpenCamera))
        }
    }

    private fun reject(s: MachineState) = Transition(s, listOf(Effect.Signal(FeedbackKind.REJECTED)))

    // ------------------------------------------------------------- observação

    private fun onObserved(s: MachineState, observed: ObservedCameraState): Transition = when (s.rec) {
        RecState.IDLE -> Transition(s)

        RecState.OPENING_CAMERA -> when (observed) {
            ObservedCameraState.VIDEO_IDLE ->
                if (!s.recordPressed) {
                    Transition(s.copy(recordPressed = true), listOf(Effect.Press(CameraButton.RECORD)))
                } else {
                    Transition(s)
                }
            ObservedCameraState.RECORDING -> Transition(
                s.copy(rec = RecState.RECORDING, recordPressed = false),
                listOf(
                    Effect.CancelTimer(TimerKind.OPEN_CAMERA),
                    Effect.StartTimer(TimerKind.MAX_RECORDING, config.maxRecordingMs),
                ),
            )
            // Câmera ainda abrindo, ou tela transitória: o tempo limite cobre o caso de nunca ficar pronta.
            else -> Transition(s)
        }

        RecState.RECORDING, RecState.PAUSED -> when (observed) {
            ObservedCameraState.RECORDING -> Transition(s.copy(rec = RecState.RECORDING))
            ObservedCameraState.PAUSED -> Transition(s.copy(rec = RecState.PAUSED))
            // Parada (pelo usuário na tela) ou câmera fechada na mão.
            ObservedCameraState.VIDEO_IDLE, ObservedCameraState.CLOSED -> finish(s)
            ObservedCameraState.UNKNOWN -> Transition(s)
        }

        RecState.SAVING -> when (observed) {
            ObservedCameraState.VIDEO_IDLE, ObservedCameraState.CLOSED -> finish(s)
            else -> Transition(s)
        }
    }

    // ---------------------------------------------------------------- cliques

    private fun onPressResult(s: MachineState, event: Event.PressResult): Transition {
        if (!event.ok) {
            val errors = listOf(Effect.Signal(FeedbackKind.ERROR), Effect.Report(Problem.CAMERA_BUTTON_NOT_FOUND))
            return if (event.button == CameraButton.RECORD && s.rec == RecState.OPENING_CAMERA) {
                finish(s, errors)
            } else {
                Transition(s, errors)
            }
        }
        val stoppable = s.rec == RecState.RECORDING || s.rec == RecState.PAUSED || s.rec == RecState.OPENING_CAMERA
        if (event.button != CameraButton.STOP || !stoppable) {
            return Transition(s) // gravar/pausar/continuar: o estado só muda quando a tela confirmar
        }
        // A tela já mostra a câmera parada: não virá outra observação para confirmar.
        if (s.observed == ObservedCameraState.VIDEO_IDLE || s.observed == ObservedCameraState.CLOSED) {
            return finish(s)
        }
        return Transition(
            s.copy(rec = RecState.SAVING, recordPressed = false),
            listOf(
                Effect.CancelTimer(TimerKind.OPEN_CAMERA),
                Effect.CancelTimer(TimerKind.MAX_RECORDING),
                Effect.StartTimer(TimerKind.SAVE_TIMEOUT, config.saveTimeoutMs),
            ),
        )
    }

    // ---------------------------------------------------------- tempos limite

    private fun onTimer(s: MachineState, timer: TimerKind): Transition = when (timer) {
        TimerKind.OPEN_CAMERA ->
            if (s.rec == RecState.OPENING_CAMERA) {
                val stopIfStarted = if (s.recordPressed) listOf(Effect.Press(CameraButton.STOP)) else emptyList()
                finish(s, stopIfStarted + Effect.Signal(FeedbackKind.ERROR) + Effect.Report(Problem.CAMERA_OPEN_TIMEOUT))
            } else {
                Transition(s)
            }

        TimerKind.MAX_RECORDING ->
            if (s.rec == RecState.RECORDING || s.rec == RecState.PAUSED) {
                Transition(s, listOf(Effect.Press(CameraButton.STOP), Effect.Report(Problem.RECORDING_TIME_LIMIT)))
            } else {
                Transition(s)
            }

        TimerKind.SAVE_TIMEOUT ->
            if (s.rec == RecState.SAVING) finish(s) else Transition(s)
    }

    // ------------------------------------------------------------------ saída

    /** Caminho único de saída: volta para Espera e cancela os temporizadores. */
    private fun finish(s: MachineState, before: List<Effect> = emptyList()): Transition = Transition(
        s.copy(rec = RecState.IDLE, recordPressed = false),
        before + TimerKind.entries.map { Effect.CancelTimer(it) },
    )
}
