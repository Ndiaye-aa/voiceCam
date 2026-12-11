package dev.ndiaye.voicecam.domain

/** Os 4 comandos de voz do SDD (seção 2). */
enum class VoiceCommand { START, PAUSE, RESUME, STOP }

/** Estado do domínio (seção 8). */
enum class RecState { IDLE, OPENING_CAMERA, RECORDING, PAUSED, SAVING }

/**
 * Estado real da câmera Samsung, lido na tela pelo [CameraStateObserver].
 *
 * - [CLOSED]: a câmera não está em primeiro plano.
 * - [VIDEO_IDLE]: câmera aberta no modo vídeo, sem gravar (botão de gravar visível).
 * - [RECORDING]: gravando (botão de pausa visível).
 * - [PAUSED]: gravação pausada (botão de continuar visível).
 * - [UNKNOWN]: câmera aberta, mas a tela não bate com nenhum padrão (ex.: modo foto, menu).
 */
enum class ObservedCameraState { CLOSED, VIDEO_IDLE, RECORDING, PAUSED, UNKNOWN }

/** Botões da câmera nativa que o app aciona. */
enum class CameraButton { RECORD, PAUSE, RESUME, STOP }

/**
 * Tipos de retorno ao usuário. Nunca é som: o som seria gravado.
 * Durante a gravação o flash não está disponível (a câmera é dona dele), então o adapter usa vibração.
 */
enum class FeedbackKind {
    /** Palavra de ativação ouvida; janela de comando aberta. */
    WAKE,
    /** Comando aceito. */
    ACCEPTED,
    /** Comando inválido para o estado atual. */
    REJECTED,
    /** Falha ao executar (câmera, microfone). */
    ERROR,
}

/** Problemas que precisam de aviso persistente (notificação), não só de uma vibração. */
enum class Problem {
    /**
     * O sistema está entregando silêncio ao VoiceCam (`isClientSilenced`): os comandos não serão ouvidos.
     * No S25 FE / Android 17 isso não acontece com a câmera gravando (ADR-009), mas outra versão pode mudar.
     */
    VOICE_SILENCED,
    /** Botão não encontrado nem por id, texto ou coordenada. */
    CAMERA_BUTTON_NOT_FOUND,
    /** A câmera não começou a gravar dentro do tempo limite; a tentativa foi cancelada. */
    CAMERA_OPEN_TIMEOUT,
    /** A gravação atingiu o tempo máximo configurado e foi parada. */
    RECORDING_TIME_LIMIT,
}
