package io.github.jqssun.airplay.captions

data class CaptionWord(val startUs: Long, val endUs: Long, val text: String) {
    val midUs get() = (startUs + endUs) / 2
}

/*
 * Turns the recogniser's changing guesses into steady text. A word may change until it is
 * shown and never after, so what is on screen does not flicker. Times are the sender's
 * presentation times. Not thread safe.
 */
class CaptionTrack {
    private val pending = ArrayList<CaptionWord>()
    private val rows = ArrayDeque<StringBuilder>()
    private var shownEndUs = Long.MIN_VALUE

    // how well the delay works out: words shown, those shown after they were heard, and the worst
    var shown = 0; private set
    var late = 0; private set
    var worstUs = Long.MIN_VALUE; private set

    fun clear() { pending.clear(); rows.clear(); shownEndUs = Long.MIN_VALUE }

    // a guess covers everything from fromUs on; a final one only what lies in fromUs..toUs
    fun update(fromUs: Long, toUs: Long, final: Boolean, words: List<CaptionWord>) {
        pending.removeAll { it.midUs >= fromUs && (!final || it.midUs <= toUs) }
        pending += words.filter { it.midUs > shownEndUs }
        pending.sortBy { it.startUs }
    }

    // text for the moment the viewer is at
    fun textAt(posUs: Long): String {
        // the sender's clock was set back: what is on screen belongs to another time
        if (shownEndUs != Long.MIN_VALUE && posUs < shownEndUs - CLOCK_JUMP_US) clear()
        while (pending.isNotEmpty() && pending[0].startUs <= posUs + LEAD_US) _show(pending.removeAt(0), posUs)
        if (rows.isNotEmpty() && posUs > shownEndUs + LINGER_US) rows.clear()
        return rows.joinToString("\n")
    }

    private fun _show(w: CaptionWord, posUs: Long) {
        shown++
        if (posUs > w.startUs) late++
        worstUs = maxOf(worstUs, posUs - w.startUs)
        val text = w.text.trim()
        if (text.isNotEmpty()) {
            if (rows.isNotEmpty() && w.startUs - shownEndUs > PAUSE_US) rows.clear()
            val row = rows.lastOrNull()
            val sentenceOver = row != null && row.length >= SHORT_ROW && row.last() in ".?!…"
            if (row == null || sentenceOver || row.length + 1 + text.length > ROW_CHARS) rows.addLast(StringBuilder(text))
            else row.append(' ').append(text)
            while (rows.size > ROWS) rows.removeFirst()
        }
        shownEndUs = maxOf(shownEndUs, w.endUs)
    }

    companion object {
        const val LEAD_US = 400_000L // shown this long before it is heard
        private const val LINGER_US = 2_500_000L
        private const val PAUSE_US = 1_500_000L
        private const val CLOCK_JUMP_US = 10_000_000L
        private const val ROW_CHARS = 42
        private const val SHORT_ROW = 16
        private const val ROWS = 2
    }
}
