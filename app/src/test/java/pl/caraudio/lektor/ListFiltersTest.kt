package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListFiltersTest {
    private val list = listOf(
        Entry("yt:a", "Znak czterech – audiobook", "Audiobooker · 5:13:21 · 2024", "u"),
        Entry("yt:b", "Jasnooki łowca | Czyta Robert Fraś", "Lektor Robert Fraś · 7:12:00 · 2023", "u"),
        Entry("yt:c", "Pies Baskerville'ów", "Kanał X · 1:45:10 · 2020", "u"),
        Entry("yt:d", "Podcast o historii", "Historia Bez Cenzury · 58:20 · 2025", "u"),
    )
    private val tags = mapOf(
        "yt:a" to ItemTags("kryminał", "Arthur Conan Doyle", "", "audiobook"),
        "yt:b" to ItemTags("przygodowa", "Ferdynand Ossendowski", "Robert Fraś", "audiobook"),
        "yt:c" to ItemTags("kryminał", "Arthur Conan Doyle", "", "audiobook"),
        "yt:d" to ItemTags("historyczna", "", "", "podcast"),
    )

    private fun ids(text: String) = ListFilters.parse(text, list, tags)?.ids

    @Test
    fun genre() {
        assertEquals(setOf("yt:a", "yt:c"), ids("filtruj kryminały"))
        assertEquals(setOf("yt:a", "yt:c"), ids("pokaż same kryminały"))
    }

    @Test
    fun readerAndAuthor() {
        assertEquals(setOf("yt:b"), ids("pokaż tylko Frasia"))
        assertEquals(setOf("yt:a", "yt:c"), ids("tylko Doyle"))
    }

    @Test
    fun length() {
        assertEquals(setOf("yt:a", "yt:b"), ids("pokaż dłuższe niż 5 godzin"))
        assertEquals(setOf("yt:d"), ids("tylko krótsze niż 60 minut"))
    }

    @Test
    fun notAFilterGoesElsewhere() {
        assertNull(ListFilters.parse("graj dwójkę", list, tags))
        assertNull(ListFilters.parse("filtruj coś lekkiego na krótką trasę", list, tags))
    }
}
