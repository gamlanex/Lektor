package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class BookmarksTest {
    @Before
    fun setUp() {
        Bookmarks.books().forEach { Bookmarks.removeAll(it) }
    }

    @Test
    fun addKeepsRecordingOrderAndSkipsDoublePress() {
        Bookmarks.add("yt:a", 600_000, now = 1)
        Bookmarks.add("yt:a", 60_000, now = 2)
        Bookmarks.add("yt:a", 65_000, now = 3) // same place as 60 s: no duplicate
        assertEquals(listOf(60_000L, 600_000L), Bookmarks.of("yt:a").map { it.positionMs })
        assertEquals(60_000L, Bookmarks.latest("yt:a")?.positionMs)
    }

    @Test
    fun removeRestoreAndRemoveAll() {
        val first = Bookmarks.add("yt:a", 60_000, now = 1)
        Bookmarks.add("yt:a", 120_000, now = 2)
        Bookmarks.add("yt:b", 30_000, now = 3)
        Bookmarks.remove(first)
        assertEquals(1, Bookmarks.of("yt:a").size)
        Bookmarks.restore(first)
        assertEquals(2, Bookmarks.of("yt:a").size)
        assertEquals(listOf("yt:b", "yt:a"), Bookmarks.books())
        assertEquals(2, Bookmarks.removeAll("yt:a"))
        assertNull(Bookmarks.latest("yt:a"))
        assertEquals(listOf("yt:b"), Bookmarks.books())
    }

    @Test
    fun carMediaIdRoundTrip() {
        val mark = Bookmark("yt:Q2z:QiP", 4_122_000, 5)
        assertEquals("yt:Q2z:QiP" to 4_122_000L, Bookmarks.parseMediaId(Bookmarks.mediaId(mark)))
        assertNull(Bookmarks.parseMediaId("yt:abc"))
        assertNull(Bookmarks.parseMediaId("bm:x:yt:abc"))
    }

    @Test
    fun labels() {
        assertEquals("1:23:45", clockLabel(5_025_000))
        assertEquals("4:05", clockLabel(245_000))
        assertEquals("1 godzina 23 minuty", spokenPlace(5_025_000))
        assertEquals("12 minut", spokenPlace(12 * 60_000L))
        assertEquals("2 godziny", spokenPlace(2 * 3_600_000L))
    }

    @Test
    fun voiceCommands() {
        assertEquals(VoiceCommands.BookmarkAdd, VoiceCommands.parse("zakładka"))
        assertEquals(VoiceCommands.BookmarkAdd, VoiceCommands.parse("dodaj zakładkę"))
        assertEquals(VoiceCommands.BookmarkAdd, VoiceCommands.parse("zaznacz to miejsce"))
        assertEquals(VoiceCommands.BookmarkGo, VoiceCommands.parse("wróć do zakładki"))
        assertEquals(VoiceCommands.BookmarkGo, VoiceCommands.parse("skocz do zakładki"))
        assertEquals(VoiceCommands.BookmarkRemove(all = false), VoiceCommands.parse("usuń zakładkę"))
        assertEquals(VoiceCommands.BookmarkRemove(all = true), VoiceCommands.parse("usuń wszystkie zakładki"))
        // Unchanged neighbours.
        assertEquals(VoiceCommands.Remove(2), VoiceCommands.parse("usuń dwójkę"))
        assertEquals(VoiceCommands.Back, VoiceCommands.parse("cofnij"))
    }
}
