import io.github.jqssun.airplay.renderer.LipSync
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// simulates a TV: sound leaves soundMs late, picture needs pictureMs, 60 fps
class LipSyncTest {
    private class Tv(val sync: LipSync, var soundMs: Int, var pictureMs: Int) {
        var now = 10_000L
        var biggestStep = 0L
        private var last = -1L
        fun run(seconds: Int) = repeat(seconds * 60) { i ->
            now += 16
            val natural = pictureMs * 1000L
            val shown = maxOf(natural, sync.nextTargetUs())
            if (last >= 0) biggestStep = maxOf(biggestStep, abs(shown - last))
            last = shown
            sync.onPicture(shown, shown - natural)
            if (i % 12 == 0) sync.onSound((soundMs + sync.soundHoldMs) * 1000L, now)
        }
        // what a person perceives: sound minus picture
        fun gap() = soundMs + sync.soundHoldMs - sync.pictureUs / 1000
    }

    private fun check(sound: Int, picture: Int, trim: Int = 0): Tv {
        val s = LipSync().apply { trimMs = trim }
        val tv = Tv(s, sound, picture).apply { run(12) }
        assertTrue("sound=$sound picture=$picture trim=$trim gap=${tv.gap()}", abs(tv.gap() + trim) <= 26)
        return tv
    }

    @Test fun lateSound() { check(220, 60) }
    @Test fun veryLateSound() { check(450, 60) }
    @Test fun latePicture() { check(30, 180) }
    @Test fun alreadyInSync() { assertEquals(0, check(70, 60).sync.soundHoldMs) }
    @Test fun speakerLagTrim() { check(150, 60, trim = 200) }
    @Test fun projectorLagTrim() { check(150, 60, trim = -200) }
    @Test fun picturesMoveSmoothly() { assertTrue(check(220, 60).biggestStep <= 3_000) }

    @Test fun followsChanges() {
        val tv = check(220, 60)
        tv.soundMs = 90; tv.run(8); assertTrue("gap=${tv.gap()}", abs(tv.gap()) <= 26)
        tv.soundMs = 20; tv.pictureMs = 160; tv.run(12); assertTrue("gap=${tv.gap()}", abs(tv.gap()) <= 26)
        tv.soundMs = 220; tv.pictureMs = 60; tv.run(12)
        assertEquals(0, tv.sync.soundHoldMs)
        assertTrue("gap=${tv.gap()}", abs(tv.gap()) <= 26)
    }

    // what a Wi-Fi stall did on the real TV: sound seconds behind, then normal again
    @Test fun catchesUpQuicklyAfterAStall() {
        val tv = check(74, 60)
        tv.soundMs = 1_950; tv.run(1)
        assertTrue("gap=${tv.gap()}", abs(tv.gap()) <= 60)
        tv.run(3)
        tv.soundMs = 74; tv.run(1)
        assertTrue("gap=${tv.gap()}", abs(tv.gap()) <= 60)
        assertEquals("the picture was never the late one", 0, tv.sync.soundHoldMs)
    }

    // captions on: both must end up later by the base, still together
    private fun withBase(enabled: Boolean) {
        val s = LipSync().apply { this.enabled = enabled }
        var now = 0L
        var soundMs = 150L // follows the hold only after the longer buffer has filled
        var holdSince = 0L
        fun run(seconds: Int): Long {
            var shown = 0L
            repeat(seconds * 60) { i ->
                now += 16
                if (now - holdSince > s.totalHoldMs) soundMs = 150L + s.totalHoldMs
                shown = maxOf(60_000L, s.nextTargetUs())
                s.onPicture(shown, shown - 60_000L)
                if (i % 12 == 0) s.onSound(soundMs * 1000, now)
            }
            return shown / 1000
        }
        run(5)
        s.setBase(2_000, now); holdSince = now
        val soon = run(1)
        assertTrue("picture must wait at once: $soon", soon >= 2_000)
        val on = run(10)
        assertTrue("picture=$on sound=$soundMs", abs(on - soundMs) <= if (enabled) 26 else 100)
        s.setBase(0, now); holdSince = now
        run(1)
        val off = run(8)
        assertTrue("picture=$off sound=$soundMs", soundMs < 200 && abs(off - soundMs) <= if (enabled) 26 else 100)
    }
    @Test fun baseDelaysBoth() = withBase(true)
    @Test fun baseWithoutLipSync() = withBase(false)

    @Test fun offAddsNothing() {
        val s = LipSync().apply { enabled = false }
        val tv = Tv(s, 220, 60).apply { run(5) }
        assertEquals(60, s.pictureUs / 1000); assertEquals(0, s.soundHoldMs); assertEquals(160, tv.gap())
    }

    @Test fun silentVideoIsNotDelayed() {
        val s = LipSync()
        repeat(300) { assertEquals(0L, s.nextTargetUs()); s.onPicture(60_000, 0); s.onSound(null, it * 16L) }
    }
}
