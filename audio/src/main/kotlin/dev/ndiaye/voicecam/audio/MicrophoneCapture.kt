package dev.ndiaye.voicecam.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.ndiaye.voicecam.domain.log.VcLog

/**
 * Um único AudioRecord (SDD, seção 5): 16 kHz, mono, PCM 16 bits, fonte VOICE_RECOGNITION.
 * VOICE_RECOGNITION desliga AGC/supressão agressiva e é a fonte recomendada para ASR.
 */
class MicrophoneCapture(private val context: Context, private val sampleRate: Int = 16_000) {
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission") // verificado logo abaixo
    fun open(frameSamples: Int) {
        check(
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        ) { "permissão RECORD_AUDIO não concedida" }
        val minBytes = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        // Buffer interno com folga de ~8 quadros, para não perder áudio se a inferência atrasar.
        val bytes = maxOf(minBytes, frameSamples * 2 * 8)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bytes,
        )
        check(r.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord não inicializou" }
        r.startRecording()
        record = r
        VcLog.i(TAG, "captura aberta: ${sampleRate}Hz, buffer=$bytes bytes")
    }

    /** Bloqueia até preencher [n] amostras. Retorna o número lido ou um código de erro negativo. */
    fun read(buffer: ShortArray, n: Int): Int {
        val r = record ?: return -1
        var off = 0
        while (off < n) {
            val got = r.read(buffer, off, n - off, AudioRecord.READ_BLOCKING)
            if (got < 0) return got
            off += got
        }
        return off
    }

    /**
     * Sonda do experimento E1: true se o sistema está entregando silêncio a este app
     * (política de captura concorrente, ex.: a câmera gravando com microfone).
     */
    fun isClientSilenced(): Boolean? = record?.activeRecordingConfiguration?.isClientSilenced

    fun close() {
        record?.let {
            runCatching { it.stop() }
            it.release()
        }
        record = null
    }

    private companion object {
        const val TAG = "MicrophoneCapture"
    }
}
