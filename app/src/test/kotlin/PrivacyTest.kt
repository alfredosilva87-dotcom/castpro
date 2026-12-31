import io.github.jqssun.airplay.renderer.Area
import io.github.jqssun.airplay.renderer.Privacy
import io.github.jqssun.airplay.service.GuestScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyTest {
    @Test fun nothingCoveredUnlessAsked() = assertEquals(null, Privacy.area(Privacy.OFF, false, "iPhone15,2", 0.46f))
    @Test fun hidingAllWins() = assertEquals(Area(0f, 0f, 1f, 1f), Privacy.area(Privacy.OFF, true, "Mac15,6", 1.6f))
    @Test fun phoneUprightIsCoveredAcrossTheTop() {
        val a = Privacy.area(Privacy.ALERTS, false, "iPhone15,2", 0.46f)!!
        assertEquals(0f, a.left, 0f); assertEquals(1f, a.right, 0f)
        assertTrue(a.bottom > 170f / 852) // a four-line banner below the status bar
    }
    @Test fun macIsCoveredAtTheTopRight() {
        val a = Privacy.area(Privacy.ALERTS, false, "MacBookPro18,3", 1.6f)!!
        assertEquals(1f, a.right, 0f); assertTrue(a.left < 1 - 360f / 1440 && a.left > 0.5f)
    }
    @Test fun everyReceiverHasItsOwnAddress() {
        val main = byteArrayOf(0x10, 1, 2, 3, 4, 5)
        assertEquals(3, (listOf(main) + (1..2).map { GuestScreen.mac(main, it) }).map { it.toList() }.toSet().size)
    }
}
