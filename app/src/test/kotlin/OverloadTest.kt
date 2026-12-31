import io.github.jqssun.airplay.renderer.Overload
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverloadTest {
    @Test fun aHiccupIsForgiven() {
        val o = Overload(); var lost = 0L
        repeat(60) { if (it % 3 == 0) lost += 20; assertFalse(o.tick(lost, 0)) }
    }
    @Test fun lastingLossIsNot() { val o = Overload(); assertTrue((1..5).map { o.tick(it * 10L, 0) }.last()) }
    @Test fun lastingWaitIsNot() { val o = Overload(); assertTrue((1..5).map { o.tick(0, it * 600L) }.last()) }
    @Test fun smoothPlaybackNeverIs() { val o = Overload(); assertFalse((1..100).any { o.tick(it / 10L, it * 5L) }) }
}
