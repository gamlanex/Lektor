package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PartsTest {
    @Test
    fun detectsPartNumbers() {
        assertEquals(3, Parts.detect("Lalka cz. 3 – Bolesław Prus | Audiobook")?.number)
        assertEquals(Parts.Part(2, 8, "Potop audiobook PL"), Parts.detect("Potop – część 2/8 | audiobook PL"))
        assertEquals(1, Parts.detect("Trylogia Tom 1 Ogniem i mieczem")?.number)
        assertEquals(4, Parts.detect("The Hound of the Baskervilles part 4")?.number)
        assertEquals(Parts.Part(5, 12, "Krzyżacy"), Parts.detect("Krzyżacy (część 5 z 12)"))
    }

    @Test
    fun singleBooksHaveNoParts() {
        assertNull(Parts.detect("Znak czterech. Arthur Conan Doyle. Audiobook. Cały po polsku"))
        assertNull(Parts.detect("Jasnooki łowca | Czyta Robert Fraś | AUDIOBOOK CAŁY PL"))
    }
}
