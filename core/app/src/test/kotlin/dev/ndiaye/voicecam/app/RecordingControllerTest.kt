package dev.ndiaye.voicecam.app

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.CameraController
import dev.ndiaye.voicecam.domain.CameraMicGate
import dev.ndiaye.voicecam.domain.CameraStateObserver
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.ProblemReporter
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.StatusFeedback
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.machine.MachineConfig
import dev.ndiaye.voicecam.domain.machine.MicStatus
import dev.ndiaye.voicecam.domain.machine.RecordingMachine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Câmera falsa que reage aos cliques como a câmera Samsung: atualiza o estado observado.
 * Permite testar o controlador ponta a ponta sem câmera nem microfone (SDD, seção 8).
 */
private class FakeCamera(private val observed: MutableStateFlow<ObservedCameraState>) : CameraController {
    val presses = mutableListOf<CameraButton>()
    var opens = 0
    var failOn: CameraButton? = null

    override fun openVideoMode() {
        opens++
        observed.value = ObservedCameraState.VIDEO_IDLE
    }

    override fun press(button: CameraButton): Boolean {
        presses += button
        if (button == failOn) return false
        observed.value = when (button) {
            CameraButton.RECORD, CameraButton.RESUME -> ObservedCameraState.RECORDING
            CameraButton.PAUSE -> ObservedCameraState.PAUSED
            CameraButton.STOP -> ObservedCameraState.VIDEO_IDLE
        }
        return true
    }
}

private class FakeGate : CameraMicGate {
    var muted = false
    var pending = false
    var available = true
    val calls = mutableListOf<String>()

    override suspend fun mute(): Result<Unit> {
        calls += "mute"
        if (!available) return Result.failure(IllegalStateException("shizuku parado"))
        pending = true; muted = true
        return Result.success(Unit)
    }

    override suspend fun restore(): Result<Unit> {
        calls += "restore"
        if (!available) return Result.failure(IllegalStateException("shizuku parado"))
        muted = false; pending = false
        return Result.success(Unit)
    }

    override suspend fun restoreIfPending() {
        calls += "restoreIfPending"
        if (pending) restore()
    }
}

private class Recorder : StatusFeedback, ProblemReporter {
    val signals = mutableListOf<FeedbackKind>()
    val problems = mutableSetOf<Problem>()
    override fun signal(kind: FeedbackKind) { signals += kind }
    override fun report(problem: Problem) { problems += problem }
    override fun clear(problem: Problem) { problems -= problem }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingControllerTest {

    private val config = MachineConfig()
    private val observed = MutableStateFlow(ObservedCameraState.CLOSED)
    private val camera = FakeCamera(observed)
    private val gate = FakeGate()
    private val rec = Recorder()

    private fun TestScope.controller(): RecordingController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return RecordingController(
            scope = backgroundScope,
            camera = camera,
            observer = object : CameraStateObserver { override val state = observed },
            micGate = gate,
            feedback = rec,
            problems = rec,
            clock = { testScheduler.currentTime },
            io = dispatcher,
            machine = RecordingMachine(config),
        ).also { it.start(); runCurrent() }
    }

    private fun TestScope.say(c: RecordingController, cmd: VoiceCommand) {
        advanceTimeBy(config.debounceMs + 1)
        c.onCommand(cmd)
        runCurrent()
    }

    @Test
    fun `ponta a ponta - iniciar, pausar, continuar, parar`() = runTest {
        val c = controller()

        say(c, VoiceCommand.START)
        assertEquals(listOf("restoreIfPending", "mute"), gate.calls)
        assertEquals(1, camera.opens)
        assertEquals(listOf(CameraButton.RECORD), camera.presses)
        assertEquals(RecState.RECORDING, c.state.value.rec)
        assertTrue(gate.muted)

        say(c, VoiceCommand.PAUSE)
        assertEquals(RecState.PAUSED, c.state.value.rec)
        say(c, VoiceCommand.RESUME)
        assertEquals(RecState.RECORDING, c.state.value.rec)

        say(c, VoiceCommand.STOP)
        assertEquals(RecState.SAVING, c.state.value.rec)
        assertTrue(gate.muted, "ainda salvando: microfone segue desativado")

        advanceTimeBy(config.saveSettleMs + 1); runCurrent()
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertEquals(MicStatus.UNMUTED, c.state.value.mic)
        assertTrue(!gate.muted)
        assertEquals(List(4) { FeedbackKind.ACCEPTED }, rec.signals)
    }

    @Test
    fun `restaura marca pendente ao iniciar o servico`() = runTest {
        gate.pending = true; gate.muted = true
        controller()
        assertEquals(listOf("restoreIfPending", "restore"), gate.calls)
        assertTrue(!gate.muted)
    }

    @Test
    fun `shizuku parado - nao abre a camera`() = runTest {
        gate.available = false
        val c = controller()
        say(c, VoiceCommand.START)
        assertEquals(0, camera.opens)
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(Problem.MIC_GATE_UNAVAILABLE in rec.problems)
        assertEquals(listOf(FeedbackKind.ACCEPTED, FeedbackKind.ERROR), rec.signals)
    }

    @Test
    fun `camera fechada na mao restaura o microfone`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        observed.value = ObservedCameraState.CLOSED
        runCurrent()
        advanceTimeBy(config.saveSettleMs + 1); runCurrent()
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(!gate.muted)
    }

    @Test
    fun `gravacao esquecida e parada no tempo limite`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        advanceTimeBy(config.maxRecordingMs + 1); runCurrent()
        assertEquals(CameraButton.STOP, camera.presses.last())
        advanceTimeBy(config.saveSettleMs + 1); runCurrent()
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(!gate.muted)
        assertTrue(Problem.RECORDING_TIME_LIMIT in rec.problems)
    }

    @Test
    fun `botao de gravar nao encontrado aborta e restaura`() = runTest {
        camera.failOn = CameraButton.RECORD
        val c = controller()
        say(c, VoiceCommand.START)
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(!gate.muted)
        assertTrue(Problem.CAMERA_BUTTON_NOT_FOUND in rec.problems)
    }

    @Test
    fun `falha ao restaurar gera aviso persistente`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        gate.available = false
        say(c, VoiceCommand.STOP)
        advanceTimeBy(config.saveSettleMs + 1); runCurrent()
        assertTrue(Problem.CAMERA_MIC_STILL_MUTED in rec.problems)
        assertTrue(gate.pending, "marca pendente fica para nova tentativa")
    }

    @Test
    fun `shutdown durante a gravacao restaura o microfone`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        c.shutdown()
        runCurrent()
        assertTrue(!gate.muted)
        backgroundScope.cancel()
    }
}
