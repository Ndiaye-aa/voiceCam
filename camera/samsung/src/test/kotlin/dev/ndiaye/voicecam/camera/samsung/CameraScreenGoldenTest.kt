package dev.ndiaye.voicecam.camera.samsung

import dev.ndiaye.voicecam.domain.CameraButton
import dev.ndiaye.voicecam.domain.ObservedCameraState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CameraScreenGoldenTest {
    private fun dump(name: String): List<ScreenNode> {
        val text = javaClass.classLoader!!.getResource("dumps/$name.txt")!!.readText()
        return TreeDumper.parse(text)
    }

    private fun onCamera(nodes: List<ScreenNode>) =
        ScreenSnapshot(SamsungSelectors.CAMERA_PACKAGE, cameraWindowPresent = true, cameraNodes = nodes)

    @Test
    fun `classifica cada dump`() {
        val expected = mapOf(
            "video_idle" to ObservedCameraState.VIDEO_IDLE,
            "recording" to ObservedCameraState.RECORDING,
            "paused" to ObservedCameraState.PAUSED,
            "photo_mode" to ObservedCameraState.UNKNOWN,
            "recording_english_no_ids" to ObservedCameraState.RECORDING,
        )
        for ((name, state) in expected) {
            assertEquals(state, CameraScreen.classify(onCamera(dump(name))), name)
        }
    }

    @Test
    fun `encontra cada botao no estado em que ele existe`() {
        assertNotNull(CameraScreen.find(dump("video_idle"), CameraButton.RECORD))
        assertNotNull(CameraScreen.find(dump("recording"), CameraButton.PAUSE))
        assertNotNull(CameraScreen.find(dump("recording"), CameraButton.STOP))
        assertNotNull(CameraScreen.find(dump("paused"), CameraButton.RESUME))
        assertNull(CameraScreen.find(dump("photo_mode"), CameraButton.RECORD), "não confundir foto com vídeo")
    }

    @Test
    fun `cada comando clica no no real da camera Samsung`() {
        fun id(n: ScreenNode?) = n?.id?.substringAfter(":id/")
        val record = CameraScreen.find(dump("video_idle"), CameraButton.RECORD)
        assertEquals("center_button_container", id(record))
        assertEquals("Iniciar gravação", record?.desc)
        assertEquals("pause_button", id(CameraScreen.find(dump("recording"), CameraButton.PAUSE)))
        // pausar e retomar são o mesmo botão; retomar é achado pela descrição
        val resume = CameraScreen.find(dump("paused"), CameraButton.RESUME)
        assertEquals("pause_button", id(resume))
        assertEquals("Retomar", resume?.desc)
        assertEquals("stop_button", id(CameraScreen.find(dump("paused"), CameraButton.STOP)))
    }

    @Test
    fun `gravando nao e confundido com pausado`() {
        assertNull(CameraScreen.find(dump("recording"), CameraButton.RESUME), "gravando: o botão diz Pausar")
    }

    @Test
    fun `id tem prioridade sobre texto`() {
        val stop = CameraScreen.find(dump("recording"), CameraButton.STOP)!!
        assertEquals("com.sec.android.app.camera:id/stop_button", stop.id)
    }

    @Test
    fun `fallback por texto quando os ids mudam`() {
        val stop = CameraScreen.find(dump("recording_english_no_ids"), CameraButton.STOP)
        assertEquals("Stop recording", stop?.desc)
    }

    @Test
    fun `camera fora da tela e camera encoberta`() {
        assertEquals(
            ObservedCameraState.CLOSED,
            CameraScreen.classify(ScreenSnapshot("com.android.launcher", false, emptyList())),
        )
        // painel de notificações por cima da câmera: não afirmar que fechou
        assertEquals(
            ObservedCameraState.UNKNOWN,
            CameraScreen.classify(ScreenSnapshot("com.android.systemui", true, dump("recording"))),
        )
    }

    @Test
    fun `no invisivel nao conta`() {
        val hidden = dump("recording").map { if (it.id?.endsWith("pause_button") == true) it.copy(visible = false) else it }
        assertEquals(ObservedCameraState.UNKNOWN, CameraScreen.classify(onCamera(hidden)))
    }

    @Test
    fun `dump faz ida e volta`() {
        val nodes = dump("recording")
        assertEquals(nodes, TreeDumper.parse(TreeDumper.format(nodes)))
    }
}
