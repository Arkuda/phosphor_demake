package dev.phosphor.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import kotlin.math.min
import kotlin.math.sqrt

internal class VoiceNoteEngine(context: Context) {
    enum class Phase { IDLE, PREPARING, LISTENING, FINISHING, ERROR }

    @Volatile var phase = Phase.IDLE
        private set
    @Volatile var errorLabel = 0
        private set
    @Volatile var text = ""
        private set
    @Volatile var level = 0f
        private set

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var canceled = false
    @Volatile private var completion: ((String) -> Unit)? = null

    fun start() {
        phase = Phase.PREPARING
        worker.execute(::recognize)
    }

    fun stop() {
        canceled = true
        completion = null
        phase = Phase.IDLE
    }

    fun finish(onFinished: (String) -> Unit) {
        when (phase) {
            Phase.LISTENING -> {
                phase = Phase.FINISHING
                completion = onFinished
            }
            Phase.ERROR -> onFinished(text)
            else -> Unit
        }
    }

    private fun recognize() {
        if (canceled) return
        try {
            val model = extractModel("en-ru-uk.tzf", 38_257_705)
            val vad = extractModel("silero_vad.onnx", 2_204_103)
            if (canceled) return
            TinyAsrSession(model.absolutePath, vad.absolutePath).use { session ->
                val legacy = File(app.filesDir, "voicenote")
                for (name in LEGACY_MODELS) {
                    File(legacy, name).delete()
                    File(legacy, "$name.part").delete()
                }
                legacy.delete()
                val transcript = TinyAsrTranscript()
                capture(session, transcript)
                if (!canceled && completion != null) {
                    session.finish()?.let(transcript::update)?.let { text = it }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Voice recognition failed", e)
            fail(if (e is SecurityException) R.string.voice_mic_error else R.string.voice_engine_error)
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "Cannot load TinyASR", e)
            fail(R.string.voice_engine_error)
        } finally {
            level = 0f
            if (!canceled) main.post {
                val callback = completion
                completion = null
                callback?.invoke(text)
            }
        }
    }

    private fun capture(session: TinyAsrSession, transcript: TinyAsrTranscript) {
        if (canceled) return
        val mic = openRecord() ?: return fail(R.string.voice_mic_error)
        try {
            val samples = ShortArray(CHUNK_SAMPLES)
            val pcm = ByteBuffer.allocateDirect(samples.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val floats = pcm.asFloatBuffer()
            mic.startRecording()
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) return fail(R.string.voice_mic_error)
            phase = Phase.LISTENING
            while (!canceled && completion == null) {
                val count = mic.read(samples, 0, samples.size)
                if (canceled) break
                if (count < 0) return fail(R.string.voice_mic_error)
                if (count == 0) continue
                var energy = 0.0
                for (i in 0 until count) {
                    val value = samples[i].toInt()
                    floats.put(i, value / 32768f)
                    energy += value.toDouble() * value
                }
                level = level * 0.6f + min(1f, (sqrt(energy / count) / 5000).toFloat()) * 0.4f
                session.push(pcm, count)?.let(transcript::update)?.let { text = it }
            }
        } finally {
            mic.release()
        }
    }

    private fun fail(label: Int) {
        if (!canceled) {
            errorLabel = label
            phase = Phase.ERROR
        }
    }

    @SuppressLint("MissingPermission") // MainActivity requests RECORD_AUDIO before opening this dialog.
    private fun openRecord(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val mic = AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, SAMPLE_RATE))
            if (mic.state == AudioRecord.STATE_INITIALIZED) return mic
            mic.release()
        }
        return null
    }

    private fun extractModel(name: String, size: Long): File {
        val dir = File(app.noBackupFilesDir, "tinyasr-1")
        val target = File(dir, name)
        if (target.length() == size) return target
        dir.mkdirs()
        val part = File(dir, "$name.part")
        try {
            GZIPInputStream(app.assets.open("tinyasr/$name.gzip"), 64 * 1024).use { input ->
                part.outputStream().use { output -> check(input.copyTo(output, 64 * 1024) == size) }
            }
            check(part.renameTo(target))
            return target
        } finally {
            part.delete()
        }
    }

    private companion object {
        const val TAG = "VoiceNoteEngine"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600
        val worker = Executors.newSingleThreadExecutor { Thread(it, "voicenote-asr") }
        val LEGACY_MODELS = listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt")
    }
}
