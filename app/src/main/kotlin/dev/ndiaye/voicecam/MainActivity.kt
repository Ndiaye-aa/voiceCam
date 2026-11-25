package dev.ndiaye.voicecam

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import dev.ndiaye.voicecam.camera.samsung.AccessibilityBridge
import dev.ndiaye.voicecam.camera.samsung.SamsungSelectors
import dev.ndiaye.voicecam.camera.samsung.TreeDumper
import dev.ndiaye.voicecam.service.VoiceForegroundService
import dev.ndiaye.voicecam.service.voiceCamGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Configuração e diagnóstico (RF07 / M5): checklist com atalhos para cada configuração do sistema,
 * controle da escuta, modo de teste e ferramentas de recuperação.
 */
class MainActivity : Activity() {

    private val graph by lazy { voiceCamGraph }
    private var ui = MainScope()
    private var tick = 0

    private lateinit var checklist: LinearLayout
    private lateinit var listenButton: Button
    private lateinit var liveText: TextView
    private lateinit var eventsText: TextView
    private lateinit var micModeText: TextView
    private lateinit var errorText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        ui = MainScope()
        ui.launch {
            while (isActive) {
                refresh()
                delay(500)
            }
        }
    }

    override fun onPause() {
        ui.cancel()
        super.onPause()
    }

    // ------------------------------------------------------------------ UI

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        root += title("VoiceCam")
        root += note("Diga \"${graph.settings.wakePhrase}\" e, em até 3 s: iniciar / pausar / continuar / parar gravação.")

        errorText = note("").apply { setTextColor(0xFFD32F2F.toInt()); visibility = View.GONE }
        root += errorText

        root += section("Pré-requisitos")
        checklist = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root += checklist

        root += section("Escuta")
        listenButton = button("Iniciar escuta") { toggleListening() }
        root += listenButton
        root += Switch(this).apply {
            text = "Modo de teste (só mostra o que ouviu; não aciona a câmera)"
            isChecked = graph.runtime.testMode.value
            setOnCheckedChangeListener { _, on -> graph.runtime.testMode.value = on }
        }
        liveText = mono("")
        root += liveText
        eventsText = mono("")
        root += eventsText

        root += section("Microfone da câmera")
        micModeText = mono("")
        root += micModeText
        root += button("Restaurar microfone da câmera agora") { restoreNow() }

        root += section("Ferramentas")
        root += button("Salvar árvore da câmera em 5 s (E2)") { dumpTreeSoon() }
        root += button("Exportar log") { exportLog() }

        root += section("Configurações")
        root += settingsForm()

        root += note("Seletores da câmera: ${SamsungSelectors.VALIDATED_ON}")
        return ScrollView(this).apply { addView(root) }
    }

    private fun settingsForm(): View {
        val s = graph.settings
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val phrase = field(box, "Palavra de ativação (fallback Vosk)", s.wakePhrase, InputType.TYPE_CLASS_TEXT)
        val maxMin = field(box, "Tempo máximo de gravação (min)", s.maxRecordingMinutes.toString(), InputType.TYPE_CLASS_NUMBER)
        val thr = field(box, "Limiar openWakeWord (0–1)", s.owwThreshold.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val conf = field(box, "Confiança mínima Vosk (0–1)", s.voskMinConfidence.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        box += button("Salvar (vale ao reiniciar a escuta)") {
            s.wakePhrase = phrase.text.toString()
            maxMin.text.toString().toIntOrNull()?.let { s.maxRecordingMinutes = it }
            thr.text.toString().toFloatOrNull()?.let { s.owwThreshold = it }
            conf.text.toString().toFloatOrNull()?.let { s.voskMinConfidence = it }
            toast("Configurações salvas")
        }
        return box
    }

    // ------------------------------------------------------------- estado

    private data class Check(val ok: Boolean?, val label: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

    private fun checks(): List<Check> {
        val z = graph.shizuku.status.value
        val factory = graph.voiceFactory
        val pm = getSystemService(PowerManager::class.java)
        val cameraInstalled = runCatching { packageManager.getPackageInfo(SamsungSelectors.CAMERA_PACKAGE, 0) }.isSuccess
        return listOf(
            Check(granted(Manifest.permission.RECORD_AUDIO), "Permissão de microfone", "Conceder") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            },
            Check(granted(Manifest.permission.POST_NOTIFICATIONS), "Permissão de notificações", "Conceder") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            },
            Check(AccessibilityBridge.connected.value, "Serviço de acessibilidade ativo", "Abrir") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            Check(z.binderAlive, "Shizuku rodando (depuração sem fio)", "Abrir Shizuku") {
                packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let(::startActivity)
                    ?: toast("Shizuku não instalado")
            },
            Check(z.permissionGranted, "Permissão do Shizuku", "Pedir") { graph.shizuku.requestPermission() },
            Check(z.serviceBound, "Shell privilegiado conectado", "Reconectar") { graph.shizuku.requestPermission() },
            Check(pm.isIgnoringBatteryOptimizations(packageName), "Bateria \"Sem restrições\"", "Ajustar") {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
                )
            },
            Check(cameraInstalled, "Câmera Samsung instalada"),
            Check(factory.hasVoskModel(), "Modelo Vosk pt-BR (tools/fetch-models.sh)"),
            Check(
                if (factory.hasWakeWordModel()) true else null,
                if (factory.hasWakeWordModel()) "Palavra de ativação: openWakeWord"
                else "Palavra de ativação: fallback Vosk (treine o modelo em tools/wakeword)",
            ),
            Check(null, "Desligue o comando de voz da própria câmera (Câmera > Configurações > Métodos de disparo)", "Abrir câmera") {
                packageManager.getLaunchIntentForPackage(SamsungSelectors.CAMERA_PACKAGE)?.let(::startActivity)
            },
        )
    }

    private suspend fun refresh() {
        val rt = graph.runtime
        checklist.removeAllViews()
        for (c in checks()) checklist += checkRow(c)

        val running = rt.serviceRunning.value
        listenButton.text = if (running) "Parar escuta" else "Iniciar escuta"

        val a = rt.audio.value
        val m = rt.machine.value
        liveText.text = buildString {
            appendLine("Escuta: ${if (running) "ativa" else "parada"}  ·  motor: ${rt.wakeEngine.value ?: "-"}")
            appendLine("Estado: ${m.rec}  ·  câmera observada: ${m.observed}  ·  mic: ${m.mic}")
            appendLine("Pico de áudio: ${a.peak}  ·  silenciado pelo sistema: ${a.silenced ?: "?"}  ·  janela: ${if (a.inCommandWindow) "aberta" else "-"}")
            append("Score openWakeWord: ${"%.2f".format(rt.wakeScore.value)}")
        }
        eventsText.text = rt.voiceEvents.value.joinToString("\n").ifEmpty { "(nenhum evento de voz ainda)" }

        // appops via Shizuku é uma chamada entre processos: lê a cada ~3 s, não a cada tique.
        if (tick++ % 6 == 0) {
            val mode = withContext(Dispatchers.IO) { graph.micGate.currentMode() }
            val pending = graph.micGate.hasPendingRestore()
            micModeText.text = "appops RECORD_AUDIO da câmera: ${mode ?: "? (Shizuku indisponível)"}\n" +
                "Restauração pendente: ${if (pending) "SIM" else "não"}"
        }

        errorText.text = rt.lastError.value.orEmpty()
        errorText.visibility = if (rt.lastError.value != null) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------- ações

    private fun toggleListening() {
        if (graph.runtime.serviceRunning.value) {
            VoiceForegroundService.stop(this)
            return
        }
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        // Iniciado com a activity visível: exigência do Android 14+ para FGS de microfone.
        VoiceForegroundService.start(this)
    }

    private fun restoreNow() {
        ui.launch {
            val r = withContext(Dispatchers.IO) { graph.micGate.restore() }
            toast(if (r.isSuccess) "Microfone da câmera restaurado" else "Falhou: ${r.exceptionOrNull()?.message}")
        }
    }

    private fun dumpTreeSoon() {
        toast("Abra a câmera no estado desejado; o dump será salvo em 5 s")
        graph.appScope.launch {
            delay(5_000)
            val text = TreeDumper.dump()
            val name = "camera-dump-${stamp()}.txt"
            val ok = saveToDownloads(name, text)
            withContext(Dispatchers.Main) { toast(if (ok) "Salvo em Downloads/VoiceCam/$name" else "Falha ao salvar o dump") }
        }
    }

    private fun exportLog() {
        graph.appScope.launch {
            val name = "voicecam-log-${stamp()}.txt"
            val ok = saveToDownloads(name, graph.log.readAll())
            withContext(Dispatchers.Main) { toast(if (ok) "Salvo em Downloads/VoiceCam/$name" else "Falha ao exportar") }
        }
    }

    private fun saveToDownloads(name: String, text: String): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VoiceCam")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
    }.isSuccess

    // ------------------------------------------------------------- helpers

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private operator fun ViewGroup.plusAssign(v: View) = addView(v)

    private fun title(s: String) = TextView(this).apply { text = s; textSize = 26f; setTypeface(typeface, Typeface.BOLD) }
    private fun section(s: String) = TextView(this).apply {
        text = s; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(20), 0, dp(6))
    }
    private fun note(s: String) = TextView(this).apply { text = s; textSize = 14f; setPadding(0, dp(4), 0, dp(4)) }
    private fun mono(s: String) = TextView(this).apply {
        text = s; typeface = Typeface.MONOSPACE; textSize = 12f; setPadding(0, dp(6), 0, dp(6)); setTextIsSelectable(true)
    }
    private fun button(label: String, onClick: () -> Unit) = Button(this).apply { text = label; setOnClickListener { onClick() } }

    private fun field(parent: LinearLayout, label: String, value: String, type: Int): EditText {
        parent += note(label)
        return EditText(this).apply { setText(value); inputType = type; isSingleLine = true }.also { parent += it }
    }

    private fun checkRow(c: Check): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(2), 0, dp(2))
        val mark = when (c.ok) { true -> "✓"; false -> "✗"; null -> "•" }
        addView(
            TextView(context).apply {
                text = "$mark  ${c.label}"
                textSize = 14f
                setTextColor(
                    when (c.ok) { true -> 0xFF2E7D32.toInt(); false -> 0xFFD32F2F.toInt(); null -> currentTextColor },
                )
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (c.action != null && c.ok != true) {
            addView(Button(context).apply { text = c.actionLabel; setOnClickListener { c.action.invoke() } })
        }
    }

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
