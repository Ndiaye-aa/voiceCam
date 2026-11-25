package dev.ndiaye.voicecam.domain

import kotlinx.coroutines.flow.Flow

/**
 * Ports do domínio (SDD, seção 10). O domínio só conhece estas interfaces,
 * nunca Android, Vosk, Shizuku ou Samsung.
 */

/** Estágio 1: palavra de ativação. Recebe quadros PCM16 de 80 ms (1280 amostras a 16 kHz). */
interface WakeWordDetector {
    fun process(frame: ShortArray, n: Int): Boolean
    fun reset() {}
}

/** Estágio 2: comandos, só dentro da janela aberta pela palavra de ativação. */
interface CommandRecognizer {
    fun accept(frame: ShortArray, n: Int): VoiceCommand?
    fun reset()
}

interface CameraController {
    fun openVideoMode()
    /** @return true se o clique foi despachado. */
    fun press(button: CameraButton): Boolean
}

interface CameraStateObserver {
    val state: Flow<ObservedCameraState>
}

interface CameraMicGate {
    /** Desativa o microfone da câmera. Grava a marca "restauração pendente" ANTES de alterar. */
    suspend fun mute(): Result<Unit>
    /** Restaura o modo original salvo e apaga a marca pendente. */
    suspend fun restore(): Result<Unit>
    /** Restaura se houver marca pendente (ex.: após travamento). */
    suspend fun restoreIfPending()
}

/** Vibração ou flash. */
interface StatusFeedback {
    fun signal(kind: FeedbackKind)
}

/** Avisos persistentes (notificação). */
interface ProblemReporter {
    fun report(problem: Problem)
    fun clear(problem: Problem)
}

/** Relógio injetável, para testar debounce e tempos limite sem esperar. */
fun interface Clock {
    fun nowMillis(): Long
}
