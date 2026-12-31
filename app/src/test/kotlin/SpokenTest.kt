import io.github.jqssun.airplay.library.Line
import io.github.jqssun.airplay.library.Words
import io.github.jqssun.airplay.library.WordsState
import io.github.jqssun.airplay.library.Subs
import io.github.jqssun.airplay.library.sameLanguage
import org.junit.Assert.*
import org.junit.Test

class SpokenTest {

    @Test fun growsPieceByPiece() {
        val a = Words().plus("working", 0, listOf(Line(1000, 2000, "um"), Line(2000, 2300, "dois")))
        assertEquals(WordsState.WORKING, a.state)
        val b = a.plus("done", 2, listOf(Line(9000, 9100, "três")))
        assertEquals(WordsState.DONE, b.state); assertEquals(3, b.lines.size)
        assertEquals(b, b.plus("done", 3, listOf()))
    }
    @Test fun showsTheLineOfTheMoment() {
        val w = Words().plus("done", 0, listOf(Line(1000, 2000, "um"), Line(2000, 2300, "dois"), Line(9000, 9100, "três")))
        assertEquals("", w.at(800)); assertEquals("um", w.at(950)); assertEquals("um", w.at(1800))
        assertEquals("dois", w.at(1950)); assertEquals("dois", w.at(3100)); assertEquals("", w.at(3300))
        assertEquals("três", w.at(10_000)); assertEquals("", w.at(10_300))
        assertEquals("", Words().at(5))
    }
    @Test fun languages() {
        assertTrue(sameLanguage("por", "pt-BR")); assertTrue(sameLanguage("pt", "pt-PT")); assertFalse(sameLanguage("ja", "pt"))
        assertFalse(sameLanguage("und", "und")); assertFalse(sameLanguage(null, "pt")); assertFalse(sameLanguage("", ""))
        assertEquals("pt", Subs.fileLang(Subs.file("pt"))); assertEquals("en", Subs.toLang(Subs.to("en"))); assertNull(Subs.toLang(Subs.SAID))
    }
}
