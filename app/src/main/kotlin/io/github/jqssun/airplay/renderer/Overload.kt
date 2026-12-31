package io.github.jqssun.airplay.renderer

/** Says when the TV cannot keep up with several pictures. One bad second is only the Wi-Fi. */
class Overload {
    private var lost = 0L
    private var waited = 0L
    private var score = 0

    // totals since any start, once a second: frames never shown, and time frames had no room to wait in
    fun tick(lostFrames: Long, waitedMs: Long): Boolean {
        val bad = lostFrames - lost > MAX_LOST || waitedMs - waited > MAX_WAIT_MS
        lost = lostFrames; waited = waitedMs
        score = if (bad) score + 1 else (score - 1).coerceAtLeast(0)
        return score >= SECONDS
    }

    fun reset(lostFrames: Long, waitedMs: Long) { lost = lostFrames; waited = waitedMs; score = 0 }

    private companion object { const val MAX_LOST = 2; const val MAX_WAIT_MS = 200; const val SECONDS = 5 }
}
