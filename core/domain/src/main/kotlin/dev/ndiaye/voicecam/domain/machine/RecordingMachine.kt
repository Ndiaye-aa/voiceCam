package dev.ndiaye.voicecam.domain.machine

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.VoiceCommand

/** Situação do microfone da câmera, do ponto de vista do domínio. */
enum class MicStatus { UNMUTED, MUTING, MUTED, RESTORING }

enum class TimerKind {
    /** A câmera precisa começar a gravar dentro deste tempo após "iniciar". */
    OPEN_CAMERA,
    /** Espera curta após a câmera voltar ao repouso, para o arquivo terminar de ser salvo. */
    SAVE_SETTLE,
    /** Teto para o estado Salvando: restaura o microfone mesmo sem confirmação. */
    SAVE_TIMEOUT,
    /** Gravação esquecida (SDD, seção 9). */
    MAX_RECORDING,
}

data class MachineConfig(
    val debounceMs: Long = 1_000,
    val openTimeoutMs: Long = 8_000,
    val saveSettleMs: Long = 1_500,
    val saveTimeoutMs: Long = 10_000,
    val maxRecordingMs: Long = 30 * 60_000,
)

data class MachineState(
    val rec: RecState = RecState.IDLE,
    val mic: MicStatus = MicStatus.UNMUTED,
    val observed: ObservedCameraState = ObservedCameraState.CLOSED,
    /** Já clicamos em gravar nesta tentativa de abertura. */
    val recordPressed: Boolean = false,
    val lastCommandAtMillis: Long? = null,
)

sealed interface Event {
    data class Command(val command: VoiceCommand, val atMillis: Long) : Event
    data class CameraObserved(val state: ObservedCameraState) : Event
    data object MicMuted : Event
    data object MicMuteFailed : Event
    data object MicRestored : Event
    data object MicRestoreFailed : Event
    data class PressResult(val button: CameraButton, val ok: Boolean) : Event
    data class TimerFired(val timer: TimerKind) : Event
}

sealed interface Effect {
    data object MuteMic : Effect
    data object RestoreMic : Effect
    data object OpenCamera : Effect
    data class Press(val button: CameraButton) : Effect
    data class Signal(val kind: FeedbackKind) : Effect
    data class StartTimer(val timer: TimerKind, val delayMs: Long) : Effect
    data class CancelTimer(val timer: TimerKind) : Effect
    data class Report(val problem: Problem) : Effect
    data class ClearProblem(val problem: Problem) : Effect
}

data class Transition(val state: MachineState, val effects: List<Effect> = emptyList())

/**
 * Máquina de estados do SDD (seção 8) como função pura: `reduce(estado, evento) -> (estado, efeitos)`.
 *
 * Regras centrais:
 * - comandos são validados contra o estado do domínio, que só avança com o estado REAL observado na tela;
 * - o microfone é desativado antes de abrir a câmera e só é restaurado depois que o arquivo foi salvo;
 * - qualquer caminho de saída (falha, câmera fechada, tempo limite) passa por [beginRestore], para
 *   que o microfone nunca fique desativado por acidente (RNF05).
 */
class RecordingMachine(private val config: MachineConfig = MachineConfig()) {

    fun reduce(state: MachineState, event: Event): Transition = when (event) {
        is Event.Command -> onCommand(state, event)
        is Event.CameraObserved -> onObserved(state.copy(observed = event.state), event.state)
        Event.MicMuted -> onMicMuted(state)
        Event.MicMuteFailed -> onMicMuteFailed(state)
        Event.MicRestored -> Transition(
            state.copy(rec = RecState.IDLE, mic = MicStatus.UNMUTED, recordPressed = false),
            listOf(
                Effect.CancelTimer(TimerKind.SAVE_SETTLE),
                Effect.CancelTimer(TimerKind.SAVE_TIMEOUT),
                Effect.ClearProblem(Problem.CAMERA_MIC_STILL_MUTED),
            ),
        )
        // O adapter mantém a marca pendente e tenta de novo quando o Shizuku voltar.
        Event.MicRestoreFailed -> Transition(
            state.copy(rec = RecState.IDLE, mic = MicStatus.UNMUTED, recordPressed = false),
            listOf(
                Effect.Signal(FeedbackKind.ERROR),
                Effect.Report(Problem.CAMERA_MIC_STILL_MUTED),
            ),
        )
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
                else -> Transition(
                    s.copy(rec = RecState.OPENING_CAMERA, mic = MicStatus.MUTING, recordPressed = false),
                    listOf(
                        accepted,
                        Effect.MuteMic,
                        Effect.StartTimer(TimerKind.OPEN_CAMERA, config.openTimeoutMs),
                    ),
                )
            }

            RecState.OPENING_CAMERA -> when (event.command) {
                VoiceCommand.STOP ->
                    if (s.recordPressed) {
                        Transition(s, listOf(accepted, Effect.Press(CameraButton.STOP)))
                    } else {
                        beginRestore(s, listOf(accepted, Effect.CancelTimer(TimerKind.OPEN_CAMERA)))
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

    private fun reject(s: MachineState) = Transition(s, listOf(Effect.Signal(FeedbackKind.REJECTED)))

    // ------------------------------------------------------------- observação

    private fun onObserved(s: MachineState, observed: ObservedCameraState): Transition = when (s.rec) {
        RecState.IDLE -> Transition(s)

        RecState.OPENING_CAMERA -> when (observed) {
            ObservedCameraState.VIDEO_IDLE ->
                if (s.mic == MicStatus.MUTED && !s.recordPressed) {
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
            // Parada (por nós ou pelo usuário) ou câmera fechada na mão: esperar o arquivo e restaurar.
            ObservedCameraState.VIDEO_IDLE, ObservedCameraState.CLOSED -> Transition(
                s.copy(rec = RecState.SAVING),
                listOf(
                    Effect.CancelTimer(TimerKind.MAX_RECORDING),
                    Effect.StartTimer(TimerKind.SAVE_SETTLE, config.saveSettleMs),
                    Effect.StartTimer(TimerKind.SAVE_TIMEOUT, config.saveTimeoutMs),
                ),
            )
            ObservedCameraState.UNKNOWN -> Transition(s)
        }

        RecState.SAVING -> when (observed) {
            ObservedCameraState.VIDEO_IDLE, ObservedCameraState.CLOSED ->
                if (s.mic == MicStatus.MUTED) {
                    Transition(s, listOf(Effect.StartTimer(TimerKind.SAVE_SETTLE, config.saveSettleMs)))
                } else {
                    Transition(s)
                }
            else -> Transition(s)
        }
    }

    // ------------------------------------------------------------- microfone

    private fun onMicMuted(s: MachineState): Transition = when (s.rec) {
        RecState.OPENING_CAMERA -> {
            val muted = s.copy(mic = MicStatus.MUTED)
            if (s.observed == ObservedCameraState.VIDEO_IDLE) {
                // Câmera já está na frente, no modo vídeo: grava direto.
                Transition(muted.copy(recordPressed = true), listOf(Effect.Press(CameraButton.RECORD)))
            } else {
                Transition(muted, listOf(Effect.OpenCamera))
            }
        }
        // Abortado enquanto desativava: compensa imediatamente.
        else -> beginRestore(s.copy(mic = MicStatus.MUTED))
    }

    private fun onMicMuteFailed(s: MachineState): Transition {
        val idle = s.copy(rec = RecState.IDLE, mic = MicStatus.UNMUTED, recordPressed = false)
        return if (s.rec == RecState.OPENING_CAMERA) {
            Transition(
                idle,
                listOf(
                    Effect.CancelTimer(TimerKind.OPEN_CAMERA),
                    Effect.Signal(FeedbackKind.ERROR),
                    Effect.Report(Problem.MIC_GATE_UNAVAILABLE),
                ),
            )
        } else {
            Transition(idle)
        }
    }

    // ---------------------------------------------------------------- cliques

    private fun onPressResult(s: MachineState, event: Event.PressResult): Transition {
        if (!event.ok) {
            val errors = listOf(Effect.Signal(FeedbackKind.ERROR), Effect.Report(Problem.CAMERA_BUTTON_NOT_FOUND))
            return if (event.button == CameraButton.RECORD && s.rec == RecState.OPENING_CAMERA) {
                beginRestore(s.copy(recordPressed = false), errors + Effect.CancelTimer(TimerKind.OPEN_CAMERA))
            } else {
                Transition(s, errors)
            }
        }
        val stoppable = s.rec == RecState.RECORDING || s.rec == RecState.PAUSED || s.rec == RecState.OPENING_CAMERA
        return if (event.button == CameraButton.STOP && stoppable) {
            Transition(
                s.copy(rec = RecState.SAVING, recordPressed = false),
                listOf(
                    Effect.CancelTimer(TimerKind.OPEN_CAMERA),
                    Effect.CancelTimer(TimerKind.MAX_RECORDING),
                    Effect.StartTimer(TimerKind.SAVE_TIMEOUT, config.saveTimeoutMs),
                ),
            )
        } else {
            Transition(s) // gravar/pausar/continuar: o estado só muda quando a tela confirmar
        }
    }

    // ---------------------------------------------------------- tempos limite

    private fun onTimer(s: MachineState, timer: TimerKind): Transition = when (timer) {
        TimerKind.OPEN_CAMERA ->
            if (s.rec == RecState.OPENING_CAMERA) {
                val stopIfStarted = if (s.recordPressed) listOf(Effect.Press(CameraButton.STOP)) else emptyList()
                beginRestore(
                    s.copy(recordPressed = false),
                    stopIfStarted + Effect.Signal(FeedbackKind.ERROR) + Effect.Report(Problem.CAMERA_OPEN_TIMEOUT),
                )
            } else {
                Transition(s)
            }

        TimerKind.MAX_RECORDING ->
            if (s.rec == RecState.RECORDING || s.rec == RecState.PAUSED) {
                Transition(s, listOf(Effect.Press(CameraButton.STOP), Effect.Report(Problem.RECORDING_TIME_LIMIT)))
            } else {
                Transition(s)
            }

        TimerKind.SAVE_SETTLE ->
            if (s.rec == RecState.SAVING && s.mic == MicStatus.MUTED) {
                beginRestore(s, listOf(Effect.CancelTimer(TimerKind.SAVE_TIMEOUT)))
            } else {
                Transition(s)
            }

        TimerKind.SAVE_TIMEOUT ->
            if (s.rec == RecState.SAVING && s.mic == MicStatus.MUTED) {
                beginRestore(s, listOf(Effect.CancelTimer(TimerKind.SAVE_SETTLE), Effect.Signal(FeedbackKind.ERROR)))
            } else {
                Transition(s)
            }
    }

    // ------------------------------------------------------------- compensação

    /** Caminho único de saída: restaura o microfone (se preciso) e volta para Espera. */
    private fun beginRestore(s: MachineState, before: List<Effect> = emptyList()): Transition = when (s.mic) {
        MicStatus.MUTED -> Transition(
            s.copy(rec = RecState.SAVING, mic = MicStatus.RESTORING),
            before + Effect.RestoreMic,
        )
        // Desativação em andamento: quando terminar, [onMicMuted] compensa.
        MicStatus.MUTING -> Transition(s.copy(rec = RecState.SAVING), before)
        MicStatus.RESTORING -> Transition(s.copy(rec = RecState.SAVING), before)
        MicStatus.UNMUTED -> Transition(s.copy(rec = RecState.IDLE, recordPressed = false), before)
    }
}
