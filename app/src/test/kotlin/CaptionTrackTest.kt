import io.github.jqssun.airplay.captions.CaptionTrack
import io.github.jqssun.airplay.captions.CaptionWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionTrackTest {
    private fun words(text: String, fromMs: Long, eachMs: Long = 300) =
        text.split(' ').mapIndexed { i, w -> CaptionWord((fromMs + i * eachMs) * 1000, (fromMs + (i + 1) * eachMs) * 1000, w) }
    private fun CaptionTrack.guess(fromMs: Long, text: String, final: Boolean = false) =
        words(text, fromMs).let { update(fromMs * 1000, it.last().endUs, final, it) }
    private fun CaptionTrack.at(ms: Long) = textAt(ms * 1000)

    @Test fun appearsShortlyBeforeItIsHeard() {
        val t = CaptionTrack(); t.guess(1000, "one two three")
        assertEquals("", t.at(500))
        assertEquals("one", t.at(650))
        assertEquals("one two three", t.at(1300))
        assertEquals(0, t.late)
    }
    @Test fun betterGuessReplacesWhatIsNotShownYet() {
        val t = CaptionTrack(); t.guess(1000, "I scream sue"); assertEquals("I", t.at(700))
        t.guess(1000, "Ice cream soon"); t.guess(1000, "Ice cream soon", final = true)
        assertEquals("I cream soon", t.at(2000)) // shown words stay put
    }
    @Test fun finalKeepsTheGuessThatFollows() {
        val t = CaptionTrack(); t.guess(0, "a b c d")
        t.update(0, 600_000, true, words("A B", 0))
        assertEquals("A B c d", t.at(1200))
    }
    @Test fun twoRowsAtMost() {
        val t = CaptionTrack(); t.guess(0, List(40) { "word$it" }.joinToString(" "))
        val s = t.at(12_000)
        assertEquals(2, s.lines().size); assertTrue(s.lines().all { it.length <= 42 }); assertTrue(s.endsWith("word39"))
    }
    @Test fun clearsAfterSilenceAndStartsAfresh() {
        val t = CaptionTrack(); t.guess(0, "hello there")
        assertEquals("hello there", t.at(600)); assertEquals("", t.at(3500))
        t.guess(5000, "again"); assertEquals("again", t.at(5000))
    }
    @Test fun survivesAClockSetBack() {
        val t = CaptionTrack(); t.guess(100_000, "late"); t.at(100_000)
        t.at(1000); t.guess(1000, "new"); assertEquals("new", t.at(1000))
    }
}
