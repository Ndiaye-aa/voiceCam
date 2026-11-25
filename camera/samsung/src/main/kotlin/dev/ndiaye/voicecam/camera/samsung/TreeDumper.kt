package dev.ndiaye.voicecam.camera.samsung

import android.os.Build

/**
 * Gera um dump textual da janela da câmera: insumo do experimento E2 e dos golden tests
 * (`src/test/resources/dumps`). Formato: uma linha por nó, campos separados por " | ".
 */
object TreeDumper {
    const val HEADER = "# id | class | text | desc | clickable | visible | bounds"

    fun dump(): String {
        val service = AccessibilityBridge.service ?: return "# serviço de acessibilidade inativo"
        val snapshot = NodeReader.snapshot(service)
        return buildString {
            appendLine("# VoiceCam dump — ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, build ${Build.DISPLAY}")
            appendLine("# activePackage=${snapshot.activePackage} cameraWindowPresent=${snapshot.cameraWindowPresent}")
            appendLine("# classificado como: ${CameraScreen.classify(snapshot)}")
            append(format(snapshot.cameraNodes))
        }
    }

    fun format(nodes: List<ScreenNode>): String = buildString {
        appendLine(HEADER)
        for (n in nodes) {
            appendLine(
                listOf(
                    n.id.orEmpty(), n.className.orEmpty(), n.text.orEmpty().replace('\n', ' '),
                    n.desc.orEmpty().replace('\n', ' '), n.clickable, n.visible,
                    n.bounds?.joinToString(",").orEmpty(),
                ).joinToString(" | "),
            )
        }
    }

    /** Lê um dump salvo (para testes). Linhas com '#' são comentários. */
    fun parse(text: String): List<ScreenNode> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val f = line.split(" | ")
            ScreenNode(
                id = f[0].ifEmpty { null },
                className = f.getOrNull(1)?.ifEmpty { null },
                text = f.getOrNull(2)?.ifEmpty { null },
                desc = f.getOrNull(3)?.ifEmpty { null },
                clickable = f.getOrNull(4) == "true",
                visible = f.getOrNull(5) != "false",
                bounds = f.getOrNull(6)?.takeIf { it.isNotEmpty() }?.split(",")?.map(String::toInt)?.toIntArray(),
            )
        }.toList()
}
