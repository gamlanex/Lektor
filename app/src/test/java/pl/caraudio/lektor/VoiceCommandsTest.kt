package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.caraudio.lektor.VoiceCommands.Back
import pl.caraudio.lektor.VoiceCommands.Forward
import pl.caraudio.lektor.VoiceCommands.Pause
import pl.caraudio.lektor.VoiceCommands.Play
import pl.caraudio.lektor.VoiceCommands.Resume
import pl.caraudio.lektor.VoiceCommands.Save

class VoiceCommandsTest {

    @Test
    fun pause() {
        listOf("stop", "Stop.", "zatrzymaj", "zatrzymaj odtwarzanie", "wstrzymaj granie", "pauza")
            .forEach { assertEquals(it, Pause, VoiceCommands.parse(it)) }
    }

    @Test
    fun resume() {
        listOf("wznów", "graj dalej", "kontynuuj", "graj").forEach { assertEquals(it, Resume, VoiceCommands.parse(it)) }
    }

    @Test
    fun playNumber() {
        assertEquals(Play(2, false), VoiceCommands.parse("zagraj pozycję nr 2"))
        assertEquals(Play(2, false), VoiceCommands.parse("graj dwójkę"))
        assertEquals(Play(5, false), VoiceCommands.parse("puść piątkę"))
        assertEquals(Play(3, false), VoiceCommands.parse("zagraj numer trzy"))
        assertEquals(Play(1, false), VoiceCommands.parse("graj pierwszą"))
        assertEquals(Play(10, false), VoiceCommands.parse("włącz dziesiątkę"))
        assertEquals(Play(4, true), VoiceCommands.parse("zagraj czwórkę z mojej listy"))
    }

    @Test
    fun saveNumber() {
        assertEquals(Save(3), VoiceCommands.parse("zapisz trójkę"))
        assertEquals(Save(1), VoiceCommands.parse("zapisz pozycję 1"))
    }

    @Test
    fun seek() {
        assertEquals(Forward, VoiceCommands.parse("do przodu"))
        assertEquals(Back, VoiceCommands.parse("cofnij"))
    }

    @Test
    fun recap() {
        assertEquals(VoiceCommands.Recap(null), VoiceCommands.parse("przypomnij"))
        assertEquals(VoiceCommands.Recap(null), VoiceCommands.parse("co było do tej pory"))
        assertEquals(VoiceCommands.Recap("kim jest Morstan?"), VoiceCommands.parse("kim jest Morstan?"))
    }

    @Test
    fun searchesGoToTheAi() {
        listOf(
            "zagraj drugą część Lalki",
            "znajdź kryminał po polsku cała książka",
            "puść coś Conan Doyle'a",
            "kto czyta dwójkę",
            "zagraj Jasnooki łowca Ossendowskiego",
        ).forEach { assertNull(it, VoiceCommands.parse(it)) }
    }
}
