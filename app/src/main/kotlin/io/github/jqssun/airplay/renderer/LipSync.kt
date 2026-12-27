package io.github.jqssun.airplay.renderer

import kotlin.math.abs

/*
 * Decides how long to hold sound and picture so both leave the TV together. Delays are
 * microseconds after the sender's presentation time.
 *
 * Usually sound is late (output buffers), so the picture waits. If the picture is the late
 * one it can't be sped up, so sound is held instead.
 */
class LipSync {
    @Volatile var enabled = true
    @Volatile var trimMs = 0

    // measured
    var soundUs: Long? = null; private set
    var pictureUs = 0L; private set   // actual, including any wait added here
    var soundHoldMs = 0; private set

    private var naturalUs = -1L       // picture delay with no wait added
    private var targetUs = 0L         // delay the picture is being steered to, 0 = none
    private var holdChangedAt = 0L

    // on top of all that, both wait this long: captions need time to be recognised
    var baseMs = 0; private set
    private var extraUs = 0L          // sound delay without the base
    private var baseSettledAt = 0L
    private var jump = false
    private var farTimes = 0

    val totalHoldMs get() = baseMs + soundHoldMs

    fun setBase(ms: Int, nowMs: Long) {
        if (ms == baseMs) return
        baseMs = ms
        // until the longer buffer has filled, the measured sound delay is still the old one
        baseSettledAt = nowMs + ms + BASE_SETTLE_MS
        jump = true
    }

    fun reset() {
        extraUs = 0; baseSettledAt = 0; jump = false; farTimes = 0
        soundUs = null; pictureUs = 0; naturalUs = -1; targetUs = 0; soundHoldMs = 0; holdChangedAt = 0
    }

    // one decoded frame: what it took from presentation time to screen, of which waitedUs was
    // ours, including the time it queued behind other waiting frames
    fun onPicture(delayUs: Long, waitedUs: Long) {
        pictureUs = if (pictureUs == 0L || abs(delayUs - pictureUs) > FAR_US) delayUs else pictureUs + (delayUs - pictureUs) / 16
        val natural = delayUs - waitedUs
        naturalUs = if (naturalUs < 0) natural else naturalUs + (natural - naturalUs) / 16
    }

    // returns new sound hold in ms when it has to change
    fun onSound(delayUs: Long?, nowMs: Long): Int? {
        soundUs = delayUs
        if (nowMs < baseSettledAt) return null
        if (delayUs != null) extraUs = delayUs - baseMs * 1000L
        _catchUp()
        val want = if (!enabled) 0 else {
            if (delayUs == null || naturalUs < 0 || nowMs - holdChangedAt < HOLD_SETTLE_MS) return null
            val missing = (naturalUs - trimMs * 1000L - delayUs) / 1000
            // only correct what is noticeable: each change is a short gap in the sound
            if (abs(missing) < HOLD_STEP_MS) return null
            (soundHoldMs + missing.toInt()).coerceIn(0, MAX_HOLD_MS)
        }
        if (want == soundHoldMs) return null
        soundHoldMs = want
        holdChangedAt = nowMs
        return want
    }

    // far apart for more than a moment: one short pause or skip beats seconds of creeping
    // while the voice is visibly off
    private fun _catchUp() {
        val far = enabled && soundUs != null && naturalUs >= 0 &&
            abs(maxOf(_goalUs(), naturalUs) - maxOf(targetUs, naturalUs)) > FAR_US
        farTimes = if (far) farTimes + 1 else 0
        if (farTimes >= FAR_TIMES) { jump = true; farTimes = 0 }
    }

    private fun _goalUs(): Long {
        val baseUs = baseMs * 1000L
        return when {
            enabled && (soundUs != null || baseUs > 0) -> baseUs + extraUs + trimMs * 1000L
            baseUs > 0 -> baseUs + naturalUs.coerceAtLeast(0)
            else -> 0
        }.coerceIn(0, MAX_WAIT_US + baseUs)
    }

    // delay after presentation time the next frame should reach the screen at; moves a little
    // per frame so a correction looks like nothing instead of a freeze or a jump
    fun nextTargetUs(): Long {
        val baseUs = baseMs * 1000L
        val goal = _goalUs()
        // creeping towards a base of seconds would take many more: one pause instead
        if (jump || (targetUs == 0L && baseUs > 0)) targetUs = goal
        jump = false
        if (targetUs == 0L && goal > 0) targetUs = naturalUs.coerceIn(0, goal)
        targetUs += (goal - targetUs).coerceIn(-SLEW_US, SLEW_US)
        return targetUs
    }

    // > 0: sound behind picture. what is left after correction, trim aside
    fun gapMs(): Long? = soundUs?.let { (it - pictureUs) / 1000 }

    companion object {
        const val MAX_WAIT_US = 2_500_000L
        private const val FAR_US = 120_000L
        private const val FAR_TIMES = 3
        private const val SLEW_US = 3_000L
        private const val HOLD_STEP_MS = 25
        private const val HOLD_SETTLE_MS = 3_000L
        private const val MAX_HOLD_MS = 400
        private const val BASE_SETTLE_MS = 1_500L
    }
}
