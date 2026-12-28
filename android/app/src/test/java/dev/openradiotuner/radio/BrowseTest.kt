package dev.openradiotuner.radio

import dev.openradiotuner.radio.BrowseRules.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowseTest {
    private fun s(name: String) = Station(name, name, "https://x")

    @Test fun `i rami vanno e tornano`() {
        for (n in listOf(Node("IT"), Node("IT", "pop"), Node("", "generi", "ROCK"), Node("DE", "tutte", "#"))) assertEquals(n, Node.of(n.toString()))
        assertNull(Node.of("fav"))
        assertNull(Node.of("radio"))
    }

    @Test fun `la stazione porta con se' il suo elenco`() {
        assertEquals("n/IT/generi/ROCK" to "abc-1", BrowseRules.split(BrowseRules.play("n/IT/generi/ROCK", "abc-1")))
        assertEquals("" to "abc", BrowseRules.split("abc"))
    }

    @Test fun `le lettere non contano radio`() {
        assertEquals("D", BrowseRules.letter("Radio Deejay"))
        assertEquals("E", BrowseRules.letter("Època FM"))
        assertEquals("#", BrowseRules.letter("Radio 105"))
        assertEquals("R", BrowseRules.letter("Radio"))
        assertEquals("#", BrowseRules.letter("Радио"))
        assertEquals(listOf("#", "D", "R"), BrowseRules.letters(listOf("RTL", "Radio Deejay", "Radio 105").map(::s)).keys.toList())
    }
}
