package io.github.jqssun.airplay.library

import java.util.Locale
import org.json.JSONObject

data class Line(val fromMs: Long, val toMs: Long, val text: String)

enum class WordsState { WORKING, DONE, LANGUAGE, FAILED }

// subtitles the computer writes for the video being watched; they grow while it works
data class Words(val state: WordsState = WordsState.WORKING, val lines: List<Line> = emptyList()) {
    fun plus(json: String): Words = JSONObject(json).let { j ->
        val c = j.getJSONArray("cues")
        val new = List(c.length()) { i -> c.getJSONArray(i).let { Line(it.getLong(0), it.getLong(1), it.getString(2)) } }
        plus(j.getString("state"), j.getInt("from"), new)
    }

    fun plus(said: String, from: Int, new: List<Line>): Words {
        val state = when (said) { "working" -> WordsState.WORKING; "done" -> WordsState.DONE; "language" -> WordsState.LANGUAGE; else -> WordsState.FAILED }
        return Words(state, lines.take(from) + new)
    }

    // short lines stay long enough to be read, unless the next one is due
    fun at(ms: Long): String {
        var lo = 0; var hi = lines.size
        while (lo < hi) { val m = (lo + hi) / 2; if (lines[m].fromMs - LEAD_MS <= ms) lo = m + 1 else hi = m }
        val l = lines.getOrNull(lo - 1) ?: return ""
        return if (ms < maxOf(l.toMs + LINGER_MS, l.fromMs + SHORTEST_MS)) l.text else ""
    }

    private companion object { const val LEAD_MS = 100L; const val LINGER_MS = 350L; const val SHORTEST_MS = 1_200L }
}

// what is on: nothing chosen yet, none, one that came with the video, what is said, or a translation
object Subs {
    const val AUTO = ""
    const val OFF = "off"
    const val SAID = "said"
    fun file(lang: String) = "file:$lang"
    fun to(lang: String) = "to:$lang"
    fun fileLang(s: String) = if (s.startsWith("file:")) s.substring(5) else null
    fun toLang(s: String) = if (s.startsWith("to:")) s.substring(3) else null
}

// "por", "pt-BR" and "pt" are the same language here
fun sameLanguage(a: String?, b: String?): Boolean = a != null && b != null && _iso(a).let { it.isNotEmpty() && it != "und" && it == _iso(b) }

private fun _iso(tag: String): String = Locale.forLanguageTag(tag).let { l -> runCatching { l.isO3Language }.getOrDefault(l.language) }

data class TrackChoice(val lang: String?, val label: String?, val on: Boolean, val group: Int, val index: Int, val plays: Boolean = true)
