package dev.ndiaye.voicecam.camera.samsung

import dev.ndiaye.voicecam.domain.CameraButton

/**
 * ÚNICO lugar com ids e regras de leitura da câmera Samsung (SDD, seção 6).
 * É a parte que quebra quando a Samsung atualiza a câmera.
 *
 * ⚠️ Os ids abaixo são CANDIDATOS e precisam ser confirmados no experimento E2 (Remote Test Lab / S25):
 *    gere um dump pela tela de diagnóstico ("Salvar árvore da câmera"), confira os ids reais e atualize
 *    esta lista e os arquivos em `src/test/resources/dumps/`. Ids têm prioridade sobre textos, porque os
 *    textos mudam com o idioma do sistema.
 */
object SamsungSelectors {
    const val CAMERA_PACKAGE = "com.sec.android.app.camera"

    /** Versão da One UI / câmera em que estes seletores foram validados (preencher após o E2). */
    const val VALIDATED_ON = "não validado (aguardando E2)"

    data class Selector(
        /** Ids de recurso completos ou só o nome (o prefixo do pacote é acrescentado). */
        val ids: List<String>,
        /** Trechos de texto/descrição (comparação sem acento e sem caixa). Fallback do id. */
        val labels: List<String>,
        /**
         * Último recurso (SDD, seção 6): toque em coordenada relativa à tela (0..1), em retrato.
         * null = desligado até ser medido no E2 — um toque no lugar errado pode tirar foto ou abrir menu.
         */
        val fallbackPoint: Pair<Float, Float>? = null,
    )

    val buttons: Map<CameraButton, Selector> = mapOf(
        CameraButton.RECORD to Selector(
            ids = listOf("recording_button", "shutter_button_video", "video_shutter_button", "center_button"),
            labels = listOf("gravar video", "iniciar gravacao", "record video", "start recording", "gravar"),
        ),
        CameraButton.PAUSE to Selector(
            ids = listOf("pause_button", "recording_pause_button"),
            labels = listOf("pausar gravacao", "pausar", "pause recording", "pause"),
        ),
        CameraButton.RESUME to Selector(
            ids = listOf("resume_button", "recording_resume_button"),
            labels = listOf("retomar gravacao", "continuar gravacao", "retomar", "resume recording", "resume"),
        ),
        CameraButton.STOP to Selector(
            ids = listOf("stop_button", "recording_stop_button"),
            labels = listOf("parar gravacao", "parar", "stop recording", "stop"),
        ),
    )

    /** Cronômetro de gravação: reforça a leitura de "gravando/pausado". */
    val recordingTimerIds = listOf("recording_time", "recording_timer", "rec_time")
    val recordingTimerPattern = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")

    fun fullId(id: String): String = if (':' in id) id else "$CAMERA_PACKAGE:id/$id"
}
