package dev.ndiaye.voicecam.domain.machine

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.FeedbackKind
import dev.ndiaye.voicecam.domain.ObservedCameraState
import dev.ndiaye.voicecam.domain.ObservedCameraState.CLOSED
import dev.ndiaye.voicecam.domain.ObservedCameraState.PAUSED
import dev.ndiaye.voicecam.domain.ObservedCameraState.RECORDING
import dev.ndiaye.voicecam.domain.ObservedCameraState.UNKNOWN
import dev.ndiaye.voicecam.domain.ObservedCameraState.VIDEO_IDLE
import dev.ndiaye.voicecam.domain.Problem
import dev.ndiaye.voicecam.domain.RecState
import dev.ndiaye.voicecam.domain.VoiceCommand
import dev.ndiaye.voicecam.domain.VoiceCommand.PAUSE
import dev.ndiaye.voicecam.domain.VoiceCommand.RESUME
import dev.ndiaye.voicecam.domain.VoiceCommand.START
import dev.ndiaye.voicecam.domain.VoiceCommand.STOP
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordingMachineTest {

    private val config = MachineConfig()
    private val machine = RecordingMachine(config)

    /** Relógio dos comandos: cada comando chega 2 s depois do anterior (fora do debounce). */
    private var t = 0L
    private fun cmd(c: VoiceCommand) = Event.Command(c, t.also { t += 2_000 })

    private fun run(start: MachineState, vararg events: Event): Pair<MachineState, List<Effect>> {
        var s = start
        val all = mutableListOf<Effect>()
        for (e in events) {
            val tr = machine.reduce(s, e)
            s = tr.state
            all += tr.effects
        }
        return s to all
    }

    private fun step(s: MachineState, e: Event) = machine.reduce(s, e)

    private val cancelAll = TimerKind.entries.map { Effect.CancelTimer(it) }

    // Estados prontos, montados pelo caminho feliz (garante que são alcançáveis).
    private fun recording(): MachineState = run(
        MachineState(),
        cmd(START), Event.CameraObserved(VIDEO_IDLE),
        Event.PressResult(CameraButton.RECORD, true), Event.CameraObserved(RECORDING),
    ).first

    private fun paused(): MachineState = run(recording(), cmd(PAUSE), Event.CameraObserved(PAUSED)).first

    private fun saving(): MachineState = run(recording(), cmd(STOP), Event.PressResult(CameraButton.STOP, true)).first

    // ------------------------------------------------------------ caminho feliz

    @Test
    fun `fluxo completo iniciar, pausar, continuar, parar`() {
        var s = MachineState()

        step(s, cmd(START)).let {
            s = it.state
            assertEquals(RecState.OPENING_CAMERA, s.rec)
            assertEquals(
                listOf(
                    Effect.Signal(FeedbackKind.ACCEPTED),
                    Effect.StartTimer(TimerKind.OPEN_CAMERA, config.openTimeoutMs),
                    Effect.OpenCamera,
                ),
                it.effects,
            )
        }
        step(s, Event.CameraObserved(VIDEO_IDLE)).let {
            s = it.state
            assertEquals(listOf(Effect.Press(CameraButton.RECORD)), it.effects)
        }
        s = step(s, Event.PressResult(CameraButton.RECORD, true)).state
        assertEquals(RecState.OPENING_CAMERA, s.rec, "só muda quando a tela confirmar")
        step(s, Event.CameraObserved(RECORDING)).let {
            s = it.state
            assertEquals(RecState.RECORDING, s.rec)
            assertTrue(Effect.StartTimer(TimerKind.MAX_RECORDING, config.maxRecordingMs) in it.effects)
            assertTrue(Effect.CancelTimer(TimerKind.OPEN_CAMERA) in it.effects)
        }
        step(s, cmd(PAUSE)).let {
            s = it.state
            assertEquals(listOf(Effect.Signal(FeedbackKind.ACCEPTED), Effect.Press(CameraButton.PAUSE)), it.effects)
        }
        s = step(s, Event.CameraObserved(PAUSED)).state
        assertEquals(RecState.PAUSED, s.rec)
        s = step(s, cmd(RESUME)).state
        s = step(s, Event.CameraObserved(RECORDING)).state
        assertEquals(RecState.RECORDING, s.rec)

        step(s, cmd(STOP)).let {
            s = it.state
            assertEquals(listOf(Effect.Signal(FeedbackKind.ACCEPTED), Effect.Press(CameraButton.STOP)), it.effects)
        }
        step(s, Event.PressResult(CameraButton.STOP, true)).let {
            s = it.state
            assertEquals(RecState.SAVING, s.rec)
            assertTrue(Effect.StartTimer(TimerKind.SAVE_TIMEOUT, config.saveTimeoutMs) in it.effects)
        }
        step(s, Event.CameraObserved(VIDEO_IDLE)).let {
            s = it.state
            assertEquals(cancelAll, it.effects)
        }
        assertEquals(MachineState(rec = RecState.IDLE, observed = VIDEO_IDLE, lastCommandAtMillis = s.lastCommandAtMillis), s)
    }

    @Test
    fun `iniciar com a camera ja aberta no modo video grava direto`() {
        val (s, effects) = run(MachineState(observed = VIDEO_IDLE), cmd(START))
        assertTrue(Effect.Press(CameraButton.RECORD) in effects)
        assertFalse(Effect.OpenCamera in effects)
        assertTrue(s.recordPressed)
    }

    @Test
    fun `iniciar com a camera fechada abre a camera e, ao ficar pronta, clica em gravar uma vez so`() {
        val (s, effects) = run(
            MachineState(), cmd(START),
            Event.CameraObserved(UNKNOWN), Event.CameraObserved(VIDEO_IDLE),
            Event.CameraObserved(UNKNOWN), Event.CameraObserved(VIDEO_IDLE),
        )
        assertEquals(1, effects.count { it == Effect.OpenCamera })
        assertEquals(1, effects.count { it == Effect.Press(CameraButton.RECORD) }, "a tela oscilando não repete o clique")
        assertEquals(RecState.OPENING_CAMERA, s.rec)
    }

    // ------------------------------------------- tabela comando x estado (seção 2)

    @Test
    fun `comandos invalidos para o estado sao recusados sem efeito colateral`() {
        val rejected = listOf(Effect.Signal(FeedbackKind.REJECTED))
        val cases: List<Pair<() -> MachineState, List<VoiceCommand>>> = listOf(
            { MachineState() } to listOf(PAUSE, RESUME, STOP),
            { run(MachineState(), cmd(START)).first } to listOf(START, PAUSE, RESUME),
            ::recording to listOf(START, RESUME),
            ::paused to listOf(START, PAUSE),
            ::saving to listOf(START, PAUSE, RESUME, STOP),
        )
        for ((make, commands) in cases) {
            for (c in commands) {
                val before = make()
                val tr = step(before, cmd(c))
                assertEquals(rejected, tr.effects, "${before.rec} + $c")
                assertEquals(before.rec, tr.state.rec, "${before.rec} + $c não muda o estado")
            }
        }
    }

    @Test
    fun `iniciar e recusado quando a camera ja grava por fora do app`() {
        for (obs in listOf(RECORDING, PAUSED)) {
            val tr = step(MachineState(observed = obs), cmd(START))
            assertEquals(listOf(Effect.Signal(FeedbackKind.REJECTED)), tr.effects)
            assertEquals(RecState.IDLE, tr.state.rec)
        }
    }

    @Test
    fun `parar e aceito em gravando e em pausado`() {
        for (s in listOf(recording(), paused())) {
            val tr = step(s, cmd(STOP))
            assertEquals(listOf(Effect.Signal(FeedbackKind.ACCEPTED), Effect.Press(CameraButton.STOP)), tr.effects)
        }
    }

    // ------------------------------------------------------------------ debounce

    @Test
    fun `comando repetido dentro de 1 s e ignorado em silencio`() {
        val s1 = step(MachineState(), Event.Command(START, 10_000)).state
        val tr = step(s1, Event.Command(START, 10_999))
        assertEquals(emptyList(), tr.effects)
        assertEquals(s1, tr.state)
        // fora da janela volta a valer (e é recusado, porque já está abrindo)
        assertEquals(
            listOf(Effect.Signal(FeedbackKind.REJECTED)),
            step(s1, Event.Command(START, 11_000)).effects,
        )
    }

    @Test
    fun `debounce vale entre comandos diferentes`() {
        val first = step(recording(), Event.Command(PAUSE, 100_000)).state
        assertEquals(emptyList(), step(first, Event.Command(STOP, 100_500)).effects)
    }

    // --------------------------------------------------- falhas e recuperação (seção 9)

    @Test
    fun `usuario fecha a camera na mao durante a gravacao - volta para espera`() {
        for (s0 in listOf(recording(), paused())) {
            val tr = step(s0, Event.CameraObserved(CLOSED))
            assertEquals(RecState.IDLE, tr.state.rec)
            assertEquals(cancelAll, tr.effects)
        }
    }

    @Test
    fun `usuario para na tela da camera - volta para espera`() {
        assertEquals(RecState.IDLE, step(recording(), Event.CameraObserved(VIDEO_IDLE)).state.rec)
    }

    @Test
    fun `usuario pausa e continua na tela - estado acompanha`() {
        assertEquals(RecState.PAUSED, step(recording(), Event.CameraObserved(PAUSED)).state.rec)
        assertEquals(RecState.RECORDING, step(paused(), Event.CameraObserved(RECORDING)).state.rec)
    }

    @Test
    fun `tela desconhecida durante a gravacao nao muda nada`() {
        val s = recording()
        assertEquals(Transition(s.copy(observed = UNKNOWN)), step(s, Event.CameraObserved(UNKNOWN)))
    }

    @Test
    fun `gravacao esquecida - para a gravacao no tempo limite`() {
        val (s, effects) = run(recording(), Event.TimerFired(TimerKind.MAX_RECORDING))
        assertTrue(Effect.Press(CameraButton.STOP) in effects)
        assertTrue(Effect.Report(Problem.RECORDING_TIME_LIMIT) in effects)
        val (end, _) = run(s, Event.PressResult(CameraButton.STOP, true), Event.CameraObserved(VIDEO_IDLE))
        assertEquals(RecState.IDLE, end.rec)
    }

    @Test
    fun `camera nao fica pronta no tempo - cancela e avisa`() {
        val (s, effects) = run(MachineState(), cmd(START), Event.TimerFired(TimerKind.OPEN_CAMERA))
        assertEquals(RecState.IDLE, s.rec)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
        assertTrue(Effect.Report(Problem.CAMERA_OPEN_TIMEOUT) in effects)
        assertFalse(Effect.Press(CameraButton.STOP) in effects, "nada foi gravado: não há o que parar")
    }

    @Test
    fun `tempo limite de abertura depois de clicar em gravar tambem tenta parar`() {
        val (s, effects) = run(
            MachineState(), cmd(START), Event.CameraObserved(VIDEO_IDLE),
            Event.TimerFired(TimerKind.OPEN_CAMERA),
        )
        assertTrue(Effect.Press(CameraButton.STOP) in effects)
        assertEquals(RecState.IDLE, s.rec)
    }

    @Test
    fun `botao de gravar nao encontrado - aborta e avisa`() {
        val (s, effects) = run(
            MachineState(), cmd(START), Event.CameraObserved(VIDEO_IDLE),
            Event.PressResult(CameraButton.RECORD, false),
        )
        assertTrue(Effect.Report(Problem.CAMERA_BUTTON_NOT_FOUND) in effects)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
        assertEquals(RecState.IDLE, s.rec)
    }

    @Test
    fun `botao de pausa nao encontrado - avisa e continua gravando`() {
        val (s, effects) = run(recording(), cmd(PAUSE), Event.PressResult(CameraButton.PAUSE, false))
        assertEquals(RecState.RECORDING, s.rec)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
    }

    @Test
    fun `parar enquanto a camera abre, antes de clicar em gravar, so cancela`() {
        val (s, effects) = run(MachineState(), cmd(START), cmd(STOP))
        assertEquals(RecState.IDLE, s.rec)
        assertFalse(Effect.Press(CameraButton.STOP) in effects)
        // a câmera fica pronta depois: não começa a gravar sozinha
        assertEquals(emptyList(), step(s, Event.CameraObserved(VIDEO_IDLE)).effects)
    }

    @Test
    fun `parar depois de clicar em gravar, antes da confirmacao, aperta parar`() {
        val (s, effects) = run(
            MachineState(), cmd(START), Event.CameraObserved(VIDEO_IDLE),
            cmd(STOP), Event.PressResult(CameraButton.STOP, true),
        )
        assertTrue(Effect.Press(CameraButton.STOP) in effects)
        // a tela ainda mostra a câmera parada: não virá outra confirmação, então já volta para Espera
        assertEquals(RecState.IDLE, s.rec)
    }

    @Test
    fun `parar sem confirmacao da tela volta para espera no tempo limite de salvamento`() {
        val s = saving()
        assertEquals(RecState.SAVING, s.rec)
        val tr = step(s, Event.TimerFired(TimerKind.SAVE_TIMEOUT))
        assertEquals(RecState.IDLE, tr.state.rec)
        assertFalse(Effect.Signal(FeedbackKind.ERROR) in tr.effects)
    }

    @Test
    fun `temporizadores atrasados nao tem efeito fora do seu estado`() {
        val idle = MachineState()
        for (timer in TimerKind.entries) {
            assertEquals(Transition(idle), step(idle, Event.TimerFired(timer)), "$timer em Espera")
        }
        val rec = recording()
        assertEquals(Transition(rec), step(rec, Event.TimerFired(TimerKind.OPEN_CAMERA)))
        assertEquals(Transition(rec), step(rec, Event.TimerFired(TimerKind.SAVE_TIMEOUT)))
    }

    @Test
    fun `confirmacoes duplicadas depois de salvar nao tem efeito`() {
        val (s, _) = run(saving(), Event.CameraObserved(VIDEO_IDLE))
        assertEquals(RecState.IDLE, s.rec)
        val (end, effects) = run(
            s,
            Event.CameraObserved(CLOSED),
            Event.PressResult(CameraButton.STOP, true),
            Event.TimerFired(TimerKind.SAVE_TIMEOUT),
        )
        assertEquals(RecState.IDLE, end.rec)
        assertEquals(emptyList(), effects)
    }

    // ------------------------------------------------------------- propriedade

    /**
     * Exploração exaustiva limitada: a partir de Espera, qualquer sequência de até 5 eventos, seguida das
     * "saídas" possíveis (câmera fechada + tempos limite + clique em parar), sempre termina em Espera.
     * Nenhuma combinação de comando, tela, clique e temporizador deixa a máquina presa.
     */
    @Test
    fun `nenhuma sequencia de eventos deixa a maquina presa`() {
        val alphabet: List<Event> = buildList {
            VoiceCommand.entries.forEach { add(Event.Command(it, 0)) }
            ObservedCameraState.entries.forEach { add(Event.CameraObserved(it)) }
            CameraButton.entries.forEach { add(Event.PressResult(it, true)); add(Event.PressResult(it, false)) }
            TimerKind.entries.forEach { add(Event.TimerFired(it)) }
        }
        // Encerramento: o mundo "se acalma" e todos os tempos limite disparam.
        val drain = listOf(
            Event.CameraObserved(CLOSED),
            Event.TimerFired(TimerKind.OPEN_CAMERA),
            Event.TimerFired(TimerKind.MAX_RECORDING),
            Event.PressResult(CameraButton.STOP, true),
            Event.TimerFired(TimerKind.SAVE_TIMEOUT),
        )

        var checked = 0
        fun explore(state: MachineState, depth: Int, clock: Long) {
            var s = state
            for (e in drain) s = machine.reduce(s, e).state
            assertEquals(RecState.IDLE, s.rec, "não voltou para Espera partindo de $state")
            assertFalse(s.recordPressed, "clique pendente partindo de $state")
            checked++
            if (depth == 0) return
            for (e in alphabet) {
                val ev = if (e is Event.Command) e.copy(atMillis = clock) else e
                explore(machine.reduce(state, ev).state, depth - 1, clock + 2_000)
            }
        }
        explore(MachineState(), depth = 4, clock = 0)
        assertTrue(checked > 10_000, "explorou $checked estados")
    }
}
