package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TinyAsrTranscriptTest {
    @Test fun revisionsReplaceOnlyTheUncommittedTail() {
        val transcript = TinyAsrTranscript()
        assertEquals("Где вход", transcript.update("""
            [{"type":"partial","open":[{"text":"Где"}],"tail":[{"text":"вход"}]}]
        """.encodeToByteArray()))
        assertEquals("Где выход? Слева", transcript.update("""
            [{"type":"commit","words":[{"text":"Где"},{"text":"выход?"}]},
             {"type":"partial","open":[],"tail":[{"text":"Слева"}]}]
        """.encodeToByteArray()))
        assertNull(transcript.update("""[{"type":"eou","p":0.9}]""".encodeToByteArray()))
        assertEquals("Где выход? Справа.", transcript.update("""
            [{"type":"commit","words":[{"text":"Справа"},{"text":".","join":true}]},
             {"type":"partial","open":[],"tail":[]}]
        """.encodeToByteArray()))
    }

    @Test fun emptyPartialClearsAnUnconfirmedGuess() {
        val transcript = TinyAsrTranscript()
        transcript.update("""[{"type":"commit","words":[{"text":"Вокзал."}]}]""".encodeToByteArray())
        assertEquals("Вокзал. Вход", transcript.update("""
            [{"type":"partial","open":[],"tail":[{"text":"Вход"}]}]
        """.encodeToByteArray()))
        assertEquals("Вокзал.", transcript.update("""
            [{"type":"partial","open":[],"tail":[]}]
        """.encodeToByteArray()))
    }
}
