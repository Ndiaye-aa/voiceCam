package dev.ndiaye.voicecam.camera.samsung

import dev.ndiaye.voicecam.domain.CameraButton

/**
 * ÚNICO lugar com ids e regras de leitura da câmera Samsung (SDD, seção 6).
 * É a parte que quebra quando a Samsung atualiza a câmera.
 *
 * Ids e textos REAIS, tirados dos dumps do E2 (`src/test/resources/dumps/`, 2026-12-11). Ids têm prioridade
 * sobre textos, porque os textos mudam com o idioma do sistema — mas dois botões da Samsung não têm id próprio:
 *
 * - **Gravar**: o botão central (`center_button_container`) é o MESMO no modo foto e no modo vídeo; só a
 *   descrição muda ("Tirar foto" × "Iniciar gravação"). Por isso gravar é reconhecido só pelo texto: um id
 *   aqui faria "iniciar gravação" tirar uma foto com a câmera no modo foto.
 * - **Pausar / Retomar**: um único `pause_button`, com a descrição "Pausar" ou "Retomar". O id serve para
 *   pausar; retomar é reconhecido pelo texto. A leitura pausado × gravando depende do idioma (pt/en cobertos).
 *
 * Quando a Samsung atualizar a câmera: novos dumps pela tela de diagnóstico, diff com os atuais, ajuste aqui.
 */
object SamsungSelectors {
    const val CAMERA_PACKAGE = "com.sec.android.app.camera"

    /** Versão da One UI / câmera em que estes seletores foram validados. */
    const val VALIDATED_ON = "S25 FE (SM-S731B), Android 17 / One UI 9, câmera 17.0.00.76 — 2026-12-11"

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
        // Sem id de propósito: ver o KDoc (o id do botão central é o mesmo do "Tirar foto").
        CameraButton.RECORD to Selector(
            ids = emptyList(),
            labels = listOf("iniciar gravacao", "gravar video", "start recording", "record video"),
        ),
        CameraButton.PAUSE to Selector(
            ids = listOf("pause_button"),
            labels = listOf("pausar gravacao", "pausar", "pause recording", "pause"),
        ),
        // Mesmo nó do pausar (`pause_button`), reconhecido pela descrição "Retomar".
        CameraButton.RESUME to Selector(
            ids = emptyList(),
            labels = listOf("retomar gravacao", "continuar gravacao", "retomar", "resume recording", "resume"),
        ),
        CameraButton.STOP to Selector(
            ids = listOf("stop_button"),
            labels = listOf("parar gravacao", "parar", "stop recording", "stop"),
        ),
    )

    /** Cronômetro de gravação: reforça a leitura de "gravando/pausado". Texto "00:00:01". */
    val recordingTimerIds = listOf("recording_time")
    val recordingTimerPattern = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")

    fun fullId(id: String): String = if (':' in id) id else "$CAMERA_PACKAGE:id/$id"
}
