package io.github.jqssun.airplay.library

import java.text.Normalizer

data class Episode(val video: Video, val season: Int?, val number: Int?, val name: String)

// one film, or every episode of the same series in the order to watch them
data class Title(val key: String, val name: String, val episodes: List<Episode>) {
    val series get() = episodes.size > 1
    val videos get() = episodes.map { it.video }
}

/*
 * Tells from file and folder names which videos belong together. "Dark S01E02", "Dark 1x02",
 * "Dark/Temporada 1/Episódio 2", "Dark/02 - Segredos" and "Rocky 2" all find their place; what
 * matches nothing else stays a title of its own.
 */
object Titles {
    private val I = RegexOption.IGNORE_CASE
    private val TAGS = Regex("""[\s\[(]+(2160p|1080p|720p|480p|4k|uhd|blu-?ray|b[dr]rip|web-?(dl|rip)|hdtv|dvdrip|[xh][ .]?26[45]|hevc|hdr\d*|remux|dual|dublado|legendado)\b.*$""", I)
    private val BRACKETS = Regex("""\[[^]]*]""")
    private val SEASON_EPISODE = Regex("""^(.*?)[\s._-]*\b[st](\d{1,2})[\s._-]*ep?[\s._-]*(\d{1,3})\b(.*)$""", I)
    private val CROSS = Regex("""^(.*?)[\s._-]*\b(\d{1,2})x(\d{2,3})\b(.*)$""", I)
    private val WORD = Regex("""^(.*?)[\s._-]*\b(?:epis[oó]dio|episode|ep|e|cap[ií]tulo|cap|chapter|aula|parte|part|pt|volume|vol|disco|disc|cd)[\s._-]*(\d{1,3})\b(.*)$""", I)
    private val LEADING = Regex("""^(\d{1,3})\s*[-.–]\s*(.+)$|^(0\d{1,2})\s+(.+)$|^(\d{1,3})$""")
    private val TRAILING = Regex("""^(.*\D)[\s._#-]+(\d{1,3})$""")
    private val SEASON_FOLDER = Regex("""^(?:temporada|season|s|t)[\s._-]*(\d{1,2})$|^(\d{1,2})[ªa.]*\s*temporada$""", I)
    private val EDGE = charArrayOf(' ', '-', '–', '.', '_', ':', ',')

    private class Found(val v: Video, val order: Int, val name: String, val season: Int?, val number: Int?, val rest: String, val place: String)

    fun clean(raw: String) = raw.replace(BRACKETS, " ").replace(TAGS, "").replace(Regex("\\s+"), " ").trim(*EDGE).ifEmpty { raw }

    fun same(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        .replace(Regex("""\((19|20)\d\d\)"""), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun read(v: Video, order: Int): Found {
        val t = clean(v.title)
        val path = v.folder.split('/').filter { it.isNotEmpty() }
        val season = path.lastOrNull()?.let { SEASON_FOLDER.find(it) }?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() }.toInt() }
        val home = if (season != null) path.dropLast(1) else path
        val folder = clean(home.lastOrNull().orEmpty())
        // a name that is only a number means nothing outside its folder
        fun found(name: String, s: Int?, n: Int, rest: String) = name.trim(*EDGE).let {
            if (it.isEmpty()) Found(v, order, folder, s ?: season, n, rest.trim(*EDGE), home.joinToString("/"))
            else Found(v, order, it, s ?: season, n, rest.trim(*EDGE), "")
        }
        (SEASON_EPISODE.find(t) ?: CROSS.find(t))?.let { m -> val (a, s, n, r) = m.destructured; return found(a, s.toInt(), n.toInt(), r) }
        WORD.find(t)?.let { m -> val (a, n, r) = m.destructured; return found(a, null, n.toInt(), r) }
        if (path.isNotEmpty()) LEADING.find(t)?.let { m ->
            val g = m.groupValues
            return found("", null, (g[1] + g[3] + g[5]).toInt(), g[2] + g[4])
        }
        TRAILING.find(t)?.let { m -> val (a, n) = m.destructured; return found(a, null, n.toInt(), t) }
        return Found(v, order, t, season, null, t, "")
    }

    fun of(videos: List<Video>): List<Title> {
        val groups = videos.mapIndexed { i, v -> read(v, i) }.groupBy { same(it.name).ifEmpty { it.v.id } + "|" + it.place }
        return groups.flatMap { (key, all) ->
            // the same name with no number to order by: two different videos, not a series
            val numbered = all.any { it.number != null }
            if (all.size == 1 || !numbered) all.map { f -> Title(f.v.id, clean(f.v.title), listOf(Episode(f.v, null, null, ""))) }
            else listOf(Title(key, all.first().name, all
                .sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 1 }, { it.order }))
                .map { Episode(it.v, it.season, it.number ?: 1, it.rest) }))
        }
    }
}
