package dev.phosphor.launcher

import org.json.JSONArray
import java.nio.ByteBuffer

internal class TinyAsrSession(model: String, vad: String) : AutoCloseable {
    private val handle = create(model, vad).also { check(it != 0L) { "Could not open TinyASR session" } }

    fun push(pcm: ByteBuffer, count: Int): ByteArray? = acceptAudio(handle, pcm, count)
    fun finish(): ByteArray? = finalizeAudio(handle)
    override fun close() = destroy(handle)

    private external fun create(model: String, vad: String): Long
    private external fun acceptAudio(handle: Long, pcm: ByteBuffer, count: Int): ByteArray?
    private external fun finalizeAudio(handle: Long): ByteArray?
    private external fun destroy(handle: Long)

    private companion object {
        init { System.loadLibrary("phosphor_tinyasr") }
    }
}

internal class TinyAsrTranscript {
    private val committed = StringBuilder()
    private var partial = ""

    fun update(events: ByteArray): String? {
        val batch = JSONArray(events.decodeToString())
        var changed = false
        for (i in 0 until batch.length()) {
            val event = batch.getJSONObject(i)
            when (event.getString("type")) {
                "commit" -> {
                    committed.appendWords(event.getJSONArray("words"))
                    partial = ""
                    changed = true
                }
                "partial" -> {
                    partial = buildString {
                        val hasPrefix = committed.isNotEmpty()
                        appendWords(event.getJSONArray("open"), hasPrefix)
                        appendWords(event.getJSONArray("tail"), hasPrefix)
                    }
                    changed = true
                }
            }
        }
        return if (!changed) null else if (partial.isEmpty()) committed.toString() else "$committed$partial"
    }

    private fun StringBuilder.appendWords(words: JSONArray, hasPrefix: Boolean = false) {
        for (i in 0 until words.length()) {
            val word = words.getJSONObject(i)
            if (!word.optBoolean("join") && (hasPrefix || isNotEmpty())) append(' ')
            append(word.getString("text"))
        }
    }
}
