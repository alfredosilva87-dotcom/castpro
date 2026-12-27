package io.github.jqssun.airplay.library

import org.json.JSONObject

data class EpisodeInfo(val season: Int, val number: Int, val name: String, val summary: String)

// what a series is about, from the catalogue the computer looks it up in
data class About(val name: String, val summary: String, val year: String, val genres: List<String>, val rating: Double, val art: Boolean, val episodes: List<EpisodeInfo>, val more: Boolean) {
    /*
     * The catalogue's entry for each of the person's episodes, or null. Long series are often
     * numbered straight through on disk (S02E46 is the 46th of all), and by year in the catalogue.
     */
    fun match(mine: List<Episode>): List<EpisodeInfo?> {
        val by = episodes.associateBy { it.season to it.number }
        val exact = mine.map { by[(it.season ?: 1) to (it.number ?: 0)] }
        if (exact.all { it != null }) return exact
        val numbers = mine.map { it.number ?: 0 }
        val straight = numbers.zipWithNext().all { (a, b) -> a < b } && numbers.all { it in 1..episodes.size }
        return if (straight) numbers.map { episodes[it - 1] } else exact
    }

    companion object {
        private val NAMELESS = Regex("""^(episode|episódio|tba)\s*\d*$""", RegexOption.IGNORE_CASE)

        // null when the catalogue does not know the series
        fun parse(text: String): About? {
            val j = JSONObject(text)
            if (!j.getBoolean("found")) return null
            val e = j.getJSONArray("episodes"); val g = j.getJSONArray("genres")
            return About(j.getString("name"), j.getString("summary"), j.getString("year"), List(g.length()) { g.getString(it) }, j.getDouble("rating"), j.getBoolean("art"),
                List(e.length()) { i -> e.getJSONObject(i).let { EpisodeInfo(it.getInt("s"), it.getInt("n"), it.getString("t").takeUnless(NAMELESS::matches).orEmpty(), it.getString("d")) } },
                j.getBoolean("more"))
        }
    }
}
