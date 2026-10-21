package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaylistsTest {
    private lateinit var crime: Playlist
    private lateinit var kids: Playlist
    private lateinit var trip: Playlist

    @Before
    fun setUp() {
        Playlists.all.value.forEach { Playlists.delete(it.id) }
        crime = Playlists.create("Kryminały")
        kids = Playlists.create("Dla dzieci")
        trip = Playlists.create("Na długą trasę")
    }

    @Test
    fun findsPlaylistInAnyForm() {
        assertEquals(crime.id, Playlists.findSpoken("pokaż kryminały")?.id)
        assertEquals(crime.id, Playlists.findSpoken("playlista kryminałów")?.id)
        assertEquals(kids.id, Playlists.findSpoken("pokaż dzieci")?.id)
        assertEquals(trip.id, Playlists.findSpoken("włącz na długą trasę")?.id)
        assertNull(Playlists.findSpoken("pokaż fantastykę"))
    }

    @Test
    fun sameNameIsNotDuplicated() {
        assertEquals(crime.id, Playlists.create("  kryminaly ").id)
        assertEquals(3, Playlists.all.value.size)
    }

    @Test
    fun membershipAndForget() {
        Playlists.setMembership("b1", setOf(crime.id, trip.id))
        assertEquals(setOf(crime.id, trip.id), Playlists.of("b1"))
        Playlists.setMembership("b1", setOf(kids.id))
        assertEquals(setOf(kids.id), Playlists.of("b1"))
        Playlists.forget("b1")
        assertTrue(Playlists.of("b1").isEmpty())
    }

    @Test
    fun playlistKeepsItsOwnOrder() {
        val list = listOf(Entry("a", "A", "", "u"), Entry("b", "B", "", "u"), Entry("c", "C", "", "u"))
        Playlists.add("c", crime.id)
        Playlists.add("a", crime.id)
        Playlists.add("a", crime.id)
        assertEquals(listOf("c", "a"), Playlists.select(list, crime.id).map { it.id })
        Playlists.reorder(crime.id, listOf("a", "c"))
        assertEquals(listOf("a", "c"), Playlists.select(list, crime.id).map { it.id })
        assertEquals(3, Playlists.select(list, Playlists.ALL).size)
    }

    @Test
    fun reorderWithinKeepsOtherSlots() {
        // A filtered view showed only b and d and swapped them; a, c, e stay put.
        assertEquals(listOf("a", "d", "c", "b", "e"), reorderWithin(listOf("a", "b", "c", "d", "e"), listOf("d", "b")))
        assertEquals(listOf("c", "a", "b"), reorderWithin(listOf("a", "b", "c"), listOf("c", "a", "b", "x")))
    }

    @Test
    fun moveChangesOrder() {
        Playlists.move(trip.id, -1)
        assertEquals(listOf(crime.id, trip.id, kids.id), Playlists.all.value.map { it.id })
    }

    @Test
    fun polishPlural() {
        assertEquals("1 książka", booksLabel(1))
        assertEquals("3 książki", booksLabel(3))
        assertEquals("5 książek", booksLabel(5))
        assertEquals("12 książek", booksLabel(12))
        assertEquals("22 książki", booksLabel(22))
    }
}
