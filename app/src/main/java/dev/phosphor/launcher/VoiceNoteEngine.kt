package dev.phosphor.launcher

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Streaming Russian speech recognition for voice notes: sherpa-onnx zipformer2 (int8) over a
 * Vosk-based vocabulary. Model weights are fetched from HuggingFace on first use and cached under
 * filesDir/voicenote. Capture and decoding run on one worker thread; the UI only polls the
 * volatile state below, so the main thread is never blocked by downloads or inference.
 */
internal class VoiceNoteEngine(context: Context) {
    enum class Phase { IDLE, DOWNLOADING, LISTENING, ERROR }

    @Volatile var phase = Phase.IDLE
        private set
    @Volatile var progress = 0f
        private set
    @Volatile var progressLabel = ""
        private set
    @Volatile var errorLabel = 0
        private set
    @Volatile var text = ""
        private set
    @Volatile var level = 0f
        private set

    private val modelDir = File(context.applicationContext.filesDir, "voicenote")
    @Volatile private var running = false
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        errorLabel = 0
        progress = 0f
        progressLabel = ""
        text = ""
        level = 0f
        phase = Phase.DOWNLOADING
        worker = Thread({ run() }, "voicenote-asr").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        phase = Phase.IDLE
        level = 0f
        worker?.join(1500)
        worker = null
    }

    private fun run() {
        var recognizer: OnlineRecognizer? = null
        var stream: OnlineStream? = null
        var record: AudioRecord? = null
        try {
            phase = Phase.DOWNLOADING
            if (!ensureModel()) { fail(R.string.voice_download_error); return }
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
                        decoder = File(modelDir, "decoder.onnx").absolutePath,
                        joiner = File(modelDir, "joiner.int8.onnx").absolutePath,
                    ),
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    numThreads = min(4, Runtime.getRuntime().availableProcessors()),
                    provider = "cpu",
                ),
                decodingMethod = "greedy_search",
                maxActivePaths = 4,
            )
            val rec = OnlineRecognizer(null, config)
            recognizer = rec
            val input = rec.createStream()
            stream = input
            val mic = openRecord()
            record = mic
            if (mic == null) { fail(R.string.voice_mic_error); return }
            val samples = ShortArray(CHUNK_SAMPLES)
            val floats = FloatArray(CHUNK_SAMPLES)
            mic.startRecording()
            phase = Phase.LISTENING
            while (running) {
                val read = mic.read(samples, 0, samples.size)
                if (read < 0) { fail(R.string.voice_mic_error); break }
                if (read == 0) continue
                var energy = 0.0
                for (i in 0 until read) {
                    val value = samples[i].toInt()
                    floats[i] = value / 32768f
                    energy += value.toDouble() * value
                }
                val rms = sqrt(energy / read).toFloat()
                level = level * 0.6f + min(1f, rms / 5000f) * 0.4f
                input.acceptWaveform(floats, SAMPLE_RATE)
                while (running && rec.isReady(input)) rec.decode(input)
                val result = rec.getResult(input).text
                if (result != text) text = result
            }
        } catch (e: Exception) {
            fail(if (e is SecurityException) R.string.voice_mic_error else R.string.voice_engine_error)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { stream?.release() }
            runCatching { recognizer?.release() }
            level = 0f
        }
    }

    private fun fail(label: Int) {
        if (running) { errorLabel = label; phase = Phase.ERROR }
    }

    private fun openRecord(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val buffer = maxOf(minBuffer, 16000)
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val mic = runCatching {
                AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer)
            }.getOrNull() ?: continue
            if (mic.state == AudioRecord.STATE_INITIALIZED) return mic
            mic.release()
        }
        return null
    }

    private fun ensureModel(): Boolean {
        if (!modelDir.mkdirs() && !modelDir.isDirectory) return false
        var done = 0L
        for (file in MODEL_FILES) {
            val target = File(modelDir, file.name)
            if (valid(target, file)) {
                done += file.bytes
                progress = done.toFloat() / TOTAL_BYTES
                continue
            }
            if (!running) return false
            progressLabel = file.name
            if (!download(file, target)) return false
            done += file.bytes
            progress = done.toFloat() / TOTAL_BYTES
        }
        progressLabel = ""
        progress = 1f
        return true
    }

    private fun download(file: ModelFile, target: File): Boolean {
        val part = File(modelDir, "${file.name}.part")
        part.delete()
        val connection = URL("$MODEL_BASE/${file.name}").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "PhosphorDemake")
            if (connection.responseCode !in 200..299) return false
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (running) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (!valid(part, file)) { part.delete(); return false }
            target.delete()
            part.renameTo(target)
        } catch (e: Exception) {
            part.delete()
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun valid(file: File, spec: ModelFile): Boolean {
        if (file.length() != spec.bytes.toLong()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == spec.sha256
    }

    private data class ModelFile(val name: String, val bytes: Int, val sha256: String)

    private companion object {
        const val SAMPLE_RATE = 16000
        const val CHUNK_SAMPLES = 1600 // 100 ms
        const val MODEL_BASE =
            "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-int8-2025-08-16/resolve/main"

        // fp32 fallback (~94 MB, same tokens): csukuangfj/sherpa-onnx-streaming-zipformer-small-ru-vosk-2025-08-16
        val MODEL_FILES = listOf(
            ModelFile("encoder.int8.onnx", 26214060, "e0db705e94ec35d803b1df4f40cda23d064e1142977c80ab288430b109777a9d"),
            ModelFile("decoder.onnx", 2093080, "89b3088a9e20e1ef7f2e85ce1a3478afe6a9c4ac57369cabcc4beb8e95328ea0"),
            ModelFile("joiner.int8.onnx", 259417, "b55784b071ab7512eab4c7c44e4f5478284ef33c83562cc6a249b972515a31e5"),
            ModelFile("tokens.txt", 6388, "93bbbc0bae6b78c0bbb743d4aa9fded3bb5ff3aac5f0200e3a769a5a05e0fdf6"),
        )
        val TOTAL_BYTES = MODEL_FILES.sumOf { it.bytes.toLong() }
    }
}