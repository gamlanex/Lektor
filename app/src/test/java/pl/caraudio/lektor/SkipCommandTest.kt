package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Test

class SkipCommandTest {
    @Test
    fun minutesByVoice() {
        assertEquals(VoiceCommands.Skip(5 * 60_000L), VoiceCommands.parse("przewiń 5 minut"))
        assertEquals(VoiceCommands.Skip(-15 * 60_000L), VoiceCommands.parse("cofnij 15 minut"))
        assertEquals(VoiceCommands.Skip(-15 * 60_000L), VoiceCommands.parse("cofnij piętnaście minut"))
        assertEquals(VoiceCommands.Skip(15 * 60_000L), VoiceCommands.parse("przewiń kwadrans do przodu"))
        assertEquals(VoiceCommands.Skip(-60_000L), VoiceCommands.parse("cofnij minutę"))
    }

    @Test
    fun shortJumpsStay() {
        assertEquals(VoiceCommands.Forward, VoiceCommands.parse("do przodu"))
        assertEquals(VoiceCommands.Back, VoiceCommands.parse("cofnij"))
    }
}
