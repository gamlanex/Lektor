package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BookVoiceCommandTest {
    @Test
    fun femaleAndMale() {
        assertEquals(VoiceCommands.BookVoice(true), VoiceCommands.parse("głos kobiecy"))
        assertEquals(VoiceCommands.BookVoice(true), VoiceCommands.parse("Zmień głos na kobiecy"))
        assertEquals(VoiceCommands.BookVoice(true), VoiceCommands.parse("niech czyta lektorka"))
        assertEquals(VoiceCommands.BookVoice(false), VoiceCommands.parse("głos męski"))
        assertEquals(VoiceCommands.BookVoice(false), VoiceCommands.parse("zmień lektora na męskiego"))
    }

    @Test
    fun toggle() {
        assertEquals(VoiceCommands.BookVoice(null), VoiceCommands.parse("zmień głos"))
        assertEquals(VoiceCommands.BookVoice(null), VoiceCommands.parse("zmień lektora"))
    }

    @Test
    fun otherPhrasesAreNotVoiceChanges() {
        assertNotEquals(VoiceCommands.BookVoice(true), VoiceCommands.parse("kobieca intuicja audiobook"))
        assertEquals(VoiceCommands.Pause, VoiceCommands.parse("stop"))
    }
}
