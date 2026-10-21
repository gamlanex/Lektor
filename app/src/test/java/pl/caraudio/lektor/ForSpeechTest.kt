package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Test

class ForSpeechTest {
    @Test
    fun dropsCitationLinks() {
        assertEquals(
            "Jutro w Warszawie będzie 12 stopni.",
            Assistant.forSpeech("Jutro w Warszawie będzie 12 stopni. ([pogoda.onet.pl](https://pogoda.onet.pl/x?utm_source=openai))"),
        )
    }

    @Test
    fun keepsLinkText() {
        assertEquals("Według IMGW będzie padać.", Assistant.forSpeech("Według [IMGW](https://imgw.pl) będzie padać."))
    }

    @Test
    fun dropsBareUrls() {
        assertEquals("Szczegóły na stronie.", Assistant.forSpeech("Szczegóły na stronie https://example.com/a."))
    }
}
