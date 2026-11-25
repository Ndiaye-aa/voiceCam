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

    // Estados prontos, montados pelo caminho feliz (garante que são alcançáveis).
    private fun recording(): MachineState = run(
        MachineState(),
        cmd(START), Event.MicMuted, Event.CameraObserved(VIDEO_IDLE),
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
            assertEquals(MicStatus.MUTING, s.mic)
            assertEquals(
                listOf(
                    Effect.Signal(FeedbackKind.ACCEPTED),
                    Effect.MuteMic,
                    Effect.StartTimer(TimerKind.OPEN_CAMERA, config.openTimeoutMs),
                ),
                it.effects,
            )
        }
        // microfone desativado ANTES de abrir a câmera
        step(s, Event.MicMuted).let {
            s = it.state
            assertEquals(listOf(Effect.OpenCamera), it.effects)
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
        // microfone só é restaurado depois que o arquivo foi salvo
        step(s, Event.CameraObserved(VIDEO_IDLE)).let {
            s = it.state
            assertFalse(Effect.RestoreMic in it.effects)
            assertTrue(Effect.StartTimer(TimerKind.SAVE_SETTLE, config.saveSettleMs) in it.effects)
        }
        step(s, Event.TimerFired(TimerKind.SAVE_SETTLE)).let {
            s = it.state
            assertTrue(Effect.RestoreMic in it.effects)
            assertEquals(MicStatus.RESTORING, s.mic)
        }
        s = step(s, Event.MicRestored).state
        assertEquals(MachineState(rec = RecState.IDLE, mic = MicStatus.UNMUTED, observed = VIDEO_IDLE, lastCommandAtMillis = s.lastCommandAtMillis), s)
    }

    @Test
    fun `iniciar com a camera ja aberta no modo video grava direto`() {
        val s0 = MachineState(observed = VIDEO_IDLE)
        val (s, effects) = run(s0, cmd(START), Event.MicMuted)
        assertTrue(Effect.Press(CameraButton.RECORD) in effects)
        assertFalse(Effect.OpenCamera in effects)
        assertTrue(s.recordPressed)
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
                assertEquals(before.mic, tr.state.mic)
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
        val s1 = run(recording()).first
        val first = step(s1, Event.Command(PAUSE, 100_000)).state
        assertEquals(emptyList(), step(first, Event.Command(STOP, 100_500)).effects)
    }

    // --------------------------------------------------- falhas e recuperação (seção 9)

    @Test
    fun `shizuku parado antes de iniciar - nao inicia e avisa`() {
        val (s, effects) = run(MachineState(), cmd(START), Event.MicMuteFailed)
        assertEquals(RecState.IDLE, s.rec)
        assertEquals(MicStatus.UNMUTED, s.mic)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
        assertTrue(Effect.Report(Problem.MIC_GATE_UNAVAILABLE) in effects)
        assertFalse(Effect.OpenCamera in effects)
    }

    @Test
    fun `usuario fecha a camera na mao durante a gravacao - restaura e volta para espera`() {
        for (s0 in listOf(recording(), paused())) {
            var (s, effects) = run(s0, Event.CameraObserved(CLOSED))
            assertEquals(RecState.SAVING, s.rec)
            assertTrue(Effect.CancelTimer(TimerKind.MAX_RECORDING) in effects)
            val tr = step(s, Event.TimerFired(TimerKind.SAVE_SETTLE))
            assertTrue(Effect.RestoreMic in tr.effects)
            s = step(tr.state, Event.MicRestored).state
            assertEquals(RecState.IDLE, s.rec)
            assertEquals(MicStatus.UNMUTED, s.mic)
        }
    }

    @Test
    fun `usuario para na tela da camera - reconcilia e restaura`() {
        val (s, _) = run(recording(), Event.CameraObserved(VIDEO_IDLE), Event.TimerFired(TimerKind.SAVE_SETTLE))
        assertEquals(MicStatus.RESTORING, s.mic)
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
        val (end, _) = run(
            s,
            Event.PressResult(CameraButton.STOP, true),
            Event.CameraObserved(VIDEO_IDLE),
            Event.TimerFired(TimerKind.SAVE_SETTLE),
            Event.MicRestored,
        )
        assertEquals(RecState.IDLE, end.rec)
    }

    @Test
    fun `camera nao fica pronta no tempo - restaura e avisa`() {
        val (s, effects) = run(MachineState(), cmd(START), Event.MicMuted, Event.TimerFired(TimerKind.OPEN_CAMERA))
        assertEquals(RecState.SAVING, s.rec)
        assertEquals(MicStatus.RESTORING, s.mic)
        assertTrue(Effect.RestoreMic in effects)
        assertTrue(Effect.Report(Problem.CAMERA_OPEN_TIMEOUT) in effects)
        assertEquals(RecState.IDLE, step(s, Event.MicRestored).state.rec)
    }

    @Test
    fun `tempo limite de abertura depois de clicar em gravar tambem tenta parar`() {
        val (_, effects) = run(
            MachineState(), cmd(START), Event.MicMuted, Event.CameraObserved(VIDEO_IDLE),
            Event.TimerFired(TimerKind.OPEN_CAMERA),
        )
        assertTrue(Effect.Press(CameraButton.STOP) in effects)
        assertTrue(Effect.RestoreMic in effects)
    }

    @Test
    fun `botao de gravar nao encontrado - aborta e restaura`() {
        val (s, effects) = run(
            MachineState(), cmd(START), Event.MicMuted, Event.CameraObserved(VIDEO_IDLE),
            Event.PressResult(CameraButton.RECORD, false),
        )
        assertTrue(Effect.Report(Problem.CAMERA_BUTTON_NOT_FOUND) in effects)
        assertTrue(Effect.RestoreMic in effects)
        assertEquals(RecState.SAVING, s.rec)
    }

    @Test
    fun `botao de pausa nao encontrado - avisa e continua gravando`() {
        val (s, effects) = run(recording(), cmd(PAUSE), Event.PressResult(CameraButton.PAUSE, false))
        assertEquals(RecState.RECORDING, s.rec)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
        assertFalse(Effect.RestoreMic in effects)
    }

    @Test
    fun `parar enquanto ainda desativa o microfone - compensa quando a desativacao termina`() {
        val (s, effects) = run(MachineState(), cmd(START), cmd(STOP))
        assertEquals(RecState.SAVING, s.rec)
        assertEquals(MicStatus.MUTING, s.mic)
        assertFalse(Effect.RestoreMic in effects)

        val tr = step(s, Event.MicMuted)
        assertEquals(listOf(Effect.RestoreMic), tr.effects, "não abre a câmera; só compensa")
        assertEquals(RecState.IDLE, step(tr.state, Event.MicRestored).state.rec)
    }

    @Test
    fun `parar enquanto desativa e a desativacao falha - volta para espera sem restaurar`() {
        val (s, effects) = run(MachineState(), cmd(START), cmd(STOP), Event.MicMuteFailed)
        assertEquals(RecState.IDLE, s.rec)
        assertFalse(Effect.RestoreMic in effects)
    }

    @Test
    fun `parar depois de clicar em gravar, antes da confirmacao, aperta parar`() {
        val (s, effects) = run(
            MachineState(), cmd(START), Event.MicMuted, Event.CameraObserved(VIDEO_IDLE),
            cmd(STOP), Event.PressResult(CameraButton.STOP, true),
        )
        assertTrue(Effect.Press(CameraButton.STOP) in effects)
        assertEquals(RecState.SAVING, s.rec)
    }

    @Test
    fun `parar sem confirmacao da tela restaura no tempo limite de salvamento`() {
        val (s, effects) = run(saving(), Event.TimerFired(TimerKind.SAVE_TIMEOUT))
        assertTrue(Effect.RestoreMic in effects)
        assertTrue(Effect.Signal(FeedbackKind.ERROR) in effects)
        assertEquals(MicStatus.RESTORING, s.mic)
    }

    @Test
    fun `falha ao restaurar avisa de forma persistente e libera o dominio`() {
        val restoring = run(saving(), Event.TimerFired(TimerKind.SAVE_TIMEOUT)).first
        val tr = step(restoring, Event.MicRestoreFailed)
        assertEquals(RecState.IDLE, tr.state.rec)
        assertTrue(Effect.Report(Problem.CAMERA_MIC_STILL_MUTED) in tr.effects)
        // Restauração bem-sucedida depois limpa o aviso
        assertTrue(Effect.ClearProblem(Problem.CAMERA_MIC_STILL_MUTED) in step(tr.state, Event.MicRestored).effects)
    }

    @Test
    fun `temporizadores atrasados nao tem efeito fora do seu estado`() {
        val idle = MachineState()
        for (timer in TimerKind.entries) {
            assertEquals(Transition(idle), step(idle, Event.TimerFired(timer)), "$timer em Espera")
        }
        val rec = recording()
        assertEquals(Transition(rec), step(rec, Event.TimerFired(TimerKind.OPEN_CAMERA)))
        assertEquals(Transition(rec), step(rec, Event.TimerFired(TimerKind.SAVE_SETTLE)))
    }

    @Test
    fun `restauracao so acontece uma vez mesmo com eventos duplicados`() {
        val (s, effects) = run(
            saving(),
            Event.CameraObserved(VIDEO_IDLE),
            Event.TimerFired(TimerKind.SAVE_SETTLE),
            Event.CameraObserved(CLOSED),
            Event.TimerFired(TimerKind.SAVE_SETTLE),
            Event.TimerFired(TimerKind.SAVE_TIMEOUT),
        )
        assertEquals(1, effects.count { it == Effect.RestoreMic })
        assertEquals(MicStatus.RESTORING, s.mic)
    }

    // ------------------------------------------------------------- propriedade RNF05

    /**
     * Exploração exaustiva limitada: a partir de Espera, qualquer sequência de até 6 eventos, seguida das
     * "saídas" possíveis (câmera fechada + tempos limite + resultados do microfone), termina com o
     * microfone restaurado ou com um RestoreMic pendente/aviso persistente. O microfone nunca fica
     * desativado sem que o domínio esteja tentando restaurá-lo.
     */
    @Test
    fun `RNF05 - nenhuma sequencia deixa o microfone desativado sem restauracao`() {
        val alphabet: List<Event> = buildList {
            VoiceCommand.entries.forEach { add(Event.Command(it, 0)) }
            ObservedCameraState.entries.forEach { add(Event.CameraObserved(it)) }
            add(Event.MicMuted); add(Event.MicMuteFailed)
            CameraButton.entries.forEach { add(Event.PressResult(it, true)); add(Event.PressResult(it, false)) }
            TimerKind.entries.forEach { add(Event.TimerFired(it)) }
        }
        // Encerramento: o mundo "se acalma" e todos os tempos limite disparam.
        val drain = listOf(
            Event.CameraObserved(CLOSED),
            Event.TimerFired(TimerKind.OPEN_CAMERA),
            Event.TimerFired(TimerKind.MAX_RECORDING),
            Event.PressResult(CameraButton.STOP, true),
            Event.TimerFired(TimerKind.SAVE_SETTLE),
            Event.TimerFired(TimerKind.SAVE_TIMEOUT),
        )

        var checked = 0
        fun explore(state: MachineState, depth: Int, clock: Long) {
            // fecha: aplica drain, simulando mute/restore respondendo de verdade
            var s = state
            for (e in drain) s = machine.reduce(s, e).state
            if (s.mic == MicStatus.MUTING) s = machine.reduce(s, Event.MicMuted).state
            if (s.mic == MicStatus.RESTORING) s = machine.reduce(s, Event.MicRestored).state
            assertEquals(MicStatus.UNMUTED, s.mic, "terminou desativado partindo de $state")
            assertEquals(RecState.IDLE, s.rec, "não voltou para Espera partindo de $state")
            checked++
            if (depth == 0) return
            for (e in alphabet) {
                val ev = if (e is Event.Command) e.copy(atMillis = clock) else e
                // Só entrega resultados de microfone coerentes com o que o domínio pediu.
                if ((ev == Event.MicMuted || ev == Event.MicMuteFailed) && state.mic != MicStatus.MUTING) continue
                explore(machine.reduce(state, ev).state, depth - 1, clock + 2_000)
            }
        }
        explore(MachineState(), depth = 4, clock = 0)
        assertTrue(checked > 10_000, "explorou $checked estados")
    }
}
