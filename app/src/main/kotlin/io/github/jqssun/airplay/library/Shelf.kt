package io.github.jqssun.airplay.library

data class Subtitle(val name: String, val type: String)

data class Video(val id: String, val title: String, val folder: String, val ms: Long, val stamp: Long, val subs: List<Subtitle>)

// at: when it was last watched, epoch ms
data class Progress(val posMs: Long, val durMs: Long, val at: Long) {
    // the credits do not count as something left to watch
    val done get() = durMs > 0 && posMs >= durMs - maxOf(durMs / 20, 5_000L)
    val started get() = !done && posMs >= 5_000
    val fraction get() = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
}

/*
 * What to go on with, newest first: for each title the video last watched, or the one after
 * it when that one is over.
 */
fun continueWatching(titles: List<List<Video>>, progress: Map<String, Progress>, max: Int = 4): List<Video> =
    titles.mapNotNull { inTitle ->
        val last = inTitle.filter { it.id in progress }.maxByOrNull { progress.getValue(it.id).at } ?: return@mapNotNull null
        val p = progress.getValue(last.id)
        val pick = when {
            p.done -> inTitle.getOrNull(inTitle.indexOf(last) + 1)?.takeIf { progress[it.id]?.done != true }
            else -> last
        }
        pick?.let { it to p.at }
    }.sortedByDescending { it.second }.take(max).map { it.first }
