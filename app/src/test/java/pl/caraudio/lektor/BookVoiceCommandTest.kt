package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import pl.caraudio.lektor.VoiceCommands.BookVoice
import pl.caraudio.lektor.VoiceCommands.VoiceKind

class BookVoiceCommandTest {
    @Test
    fun femaleMaleAndSystem() {
        assertEquals(BookVoice(VoiceKind.FEMALE), VoiceCommands.parse("głos kobiecy"))
        assertEquals(BookVoice(VoiceKind.FEMALE), VoiceCommands.parse("Zmień głos na kobiecy"))
        assertEquals(BookVoice(VoiceKind.FEMALE), VoiceCommands.parse("niech czyta lektorka"))
        assertEquals(BookVoice(VoiceKind.MALE), VoiceCommands.parse("głos męski"))
        assertEquals(BookVoice(VoiceKind.MALE), VoiceCommands.parse("zmień lektora na męskiego"))
        assertEquals(BookVoice(VoiceKind.SYSTEM), VoiceCommands.parse("głos systemowy"))
        assertEquals(BookVoice(VoiceKind.SYSTEM), VoiceCommands.parse("głos z telefonu"))
        assertEquals(BookVoice(VoiceKind.GOOGLE), VoiceCommands.parse("lektor google"))
        assertEquals(BookVoice(VoiceKind.GOOGLE), VoiceCommands.parse("głos z chmury"))
    }

    @Test
    fun toggle() {
        assertEquals(BookVoice(null), VoiceCommands.parse("zmień głos"))
        assertEquals(BookVoice(null), VoiceCommands.parse("zmień lektora"))
        // Heard on the phone, went to the AI before.
        assertEquals(BookVoice(null), VoiceCommands.parse("drugi głos"))
        assertEquals(BookVoice(null), VoiceCommands.parse("Przełącz na drugi głos"))
        assertEquals(BookVoice(null), VoiceCommands.parse("tak Zmień lektora"))
        assertEquals(BookVoice(null), VoiceCommands.parse("inny lektor"))
    }

    @Test
    fun otherPhrasesAreNotVoiceChanges() {
        assertNotEquals(BookVoice(VoiceKind.FEMALE), VoiceCommands.parse("kobieca intuicja audiobook"))
        assertEquals(VoiceCommands.Pause, VoiceCommands.parse("stop"))
    }
}
