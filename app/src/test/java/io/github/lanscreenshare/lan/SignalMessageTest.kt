package io.github.lanscreenshare.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SignalMessageTest {
    @Test
    fun acceptsSharedFixtures() {
        for (kind in listOf("join", "offer", "answer", "ice-candidate")) {
            val message = SignalMessage.decode(File("../protocol/fixtures/$kind.json").readText())
            assertNotNull(kind, message)
            assertEquals(message, SignalMessage.decode(checkNotNull(message).encode()))
        }
    }

    @Test
    fun rejectsMalformedMessages() {
        for (input in listOf(
            "{",
            """{"version":"1","kind":"join"}""",
            """{"version":2,"kind":"join"}""",
            """{"version":1,"kind":"join","code":123456}""",
            """{"version":1,"kind":"join"} false""",
            """{"version":1,"kind":"ice-candidate","candidate":"x","sdpMid":"0","sdpMLineIndex":-1}""",
        )) {
            assertNull(input, SignalMessage.decode(input))
        }
    }
}
