package dev.ndiaye.voicecam.service

import android.content.Context
import dev.ndiaye.voicecam.audio.VoiceSettings
import dev.ndiaye.voicecam.domain.machine.MachineConfig

/** Configurações do usuário. Lidas ao iniciar o serviço. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var maxRecordingMinutes: Int
        get() = prefs.getInt("max_recording_min", 30)
        set(v) = prefs.edit().putInt("max_recording_min", v.coerceIn(1, 240)).apply()

    var wakePhrase: String
        get() = prefs.getString("wake_phrase", "ei câmera")!!
        set(v) = prefs.edit().putString("wake_phrase", v.trim().lowercase()).apply()

    var owwThreshold: Float
        get() = prefs.getFloat("oww_threshold", 0.5f)
        set(v) = prefs.edit().putFloat("oww_threshold", v.coerceIn(0.05f, 0.99f)).apply()

    var voskMinConfidence: Float
        get() = prefs.getFloat("vosk_min_conf", 0.70f)
        set(v) = prefs.edit().putFloat("vosk_min_conf", v.coerceIn(0f, 1f)).apply()

    fun machineConfig() = MachineConfig(maxRecordingMs = maxRecordingMinutes * 60_000L)

    fun voiceSettings() = VoiceSettings(
        wakePhrase = wakePhrase,
        owwThreshold = owwThreshold,
        voskMinConfidence = voskMinConfidence,
    )
}
