package dev.ndiaye.voicecam.app

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.CameraController
import dev.ndiaye.voicecam.domain.CameraStateObserver
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.ProblemReporter
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.StatusFeedback
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.machine.MachineConfig
import dev.ndiaye.voicecam.domain.machine.RecordingMachine
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    /** false = a câmera nunca fica pronta (fica numa tela que o app não reconhece). */
    var becomesReady = true

    override fun openVideoMode() {
        opens++
        observed.value = if (becomesReady) ObservedCameraState.VIDEO_IDLE else ObservedCameraState.UNKNOWN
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
    private val rec = Recorder()

    private fun TestScope.controller(): RecordingController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return RecordingController(
            scope = backgroundScope,
            camera = camera,
            observer = object : CameraStateObserver { override val state = observed },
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
        assertEquals(1, camera.opens)
        assertEquals(listOf(CameraButton.RECORD), camera.presses)
        assertEquals(RecState.RECORDING, c.state.value.rec)

        say(c, VoiceCommand.PAUSE)
        assertEquals(RecState.PAUSED, c.state.value.rec)
        say(c, VoiceCommand.RESUME)
        assertEquals(RecState.RECORDING, c.state.value.rec)

        say(c, VoiceCommand.STOP)
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertEquals(
            listOf(CameraButton.RECORD, CameraButton.PAUSE, CameraButton.RESUME, CameraButton.STOP),
            camera.presses,
        )
        assertEquals(List(4) { FeedbackKind.ACCEPTED }, rec.signals)
        assertTrue(rec.problems.isEmpty())
    }

    @Test
    fun `camera fechada na mao volta para espera`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        observed.value = ObservedCameraState.CLOSED
        runCurrent()
        assertEquals(RecState.IDLE, c.state.value.rec)
    }

    @Test
    fun `gravacao esquecida e parada no tempo limite`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        advanceTimeBy(config.maxRecordingMs + 1); runCurrent()
        assertEquals(CameraButton.STOP, camera.presses.last())
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(Problem.RECORDING_TIME_LIMIT in rec.problems)
    }

    @Test
    fun `botao de gravar nao encontrado aborta e avisa`() = runTest {
        camera.failOn = CameraButton.RECORD
        val c = controller()
        say(c, VoiceCommand.START)
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(Problem.CAMERA_BUTTON_NOT_FOUND in rec.problems)
        assertEquals(listOf(FeedbackKind.ACCEPTED, FeedbackKind.ERROR), rec.signals)
    }

    @Test
    fun `camera que nao abre e cancelada no tempo limite`() = runTest {
        camera.becomesReady = false
        val c = controller()
        say(c, VoiceCommand.START)
        assertEquals(RecState.OPENING_CAMERA, c.state.value.rec)
        advanceTimeBy(config.openTimeoutMs + 1); runCurrent()
        assertEquals(RecState.IDLE, c.state.value.rec)
        assertTrue(Problem.CAMERA_OPEN_TIMEOUT in rec.problems)
        assertTrue(camera.presses.isEmpty(), "nada foi gravado: não há o que parar")
    }

    @Test
    fun `shutdown durante a gravacao nao aciona a camera nem processa mais eventos`() = runTest {
        val c = controller()
        say(c, VoiceCommand.START)
        val pressesBefore = camera.presses.toList()
        c.shutdown()
        say(c, VoiceCommand.STOP)
        advanceTimeBy(config.maxRecordingMs + 1); runCurrent()
        assertEquals(pressesBefore, camera.presses, "nenhum clique depois do encerramento")
        assertEquals(RecState.RECORDING, c.state.value.rec)
    }
}
