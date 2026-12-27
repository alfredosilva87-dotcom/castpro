import io.github.jqssun.airplay.library.Progress
import io.github.jqssun.airplay.library.Video
import io.github.jqssun.airplay.library.continueWatching
import org.junit.Assert.assertEquals
import org.junit.Test

class ShelfTest {
    private fun v(id: String, folder: String = "a") = Video(id, id, folder, 0, 0, emptyList())
    private val videos = listOf(v("1"), v("2"), v("3"), v("x", "b"), v("y", "b"))
    private fun half(at: Long) = Progress(50_000, 100_000, at)
    private fun over(at: Long) = Progress(99_000, 100_000, at)
    private fun ids(vararg p: Pair<String, Progress>) = continueWatching(videos.groupBy { it.folder }.values.toList(), mapOf(*p)).map { it.id }

    @Test fun nothingWatched() = assertEquals(emptyList<String>(), ids())
    @Test fun halfWatchedComesBack() = assertEquals(listOf("2"), ids("1" to over(1), "2" to half(2)))
    @Test fun afterTheEndComesTheNext() = assertEquals(listOf("2"), ids("1" to over(1)))
    @Test fun justOpenedStays() = assertEquals(listOf("2"), ids("1" to over(1), "2" to Progress(1_000, 100_000, 2)))
    @Test fun wholeFolderWatched() = assertEquals(emptyList<String>(), ids("1" to over(1), "2" to over(2), "3" to over(3)))
    @Test fun newestFolderFirst() = assertEquals(listOf("x", "2"), ids("2" to half(1), "x" to half(5)))
    @Test fun creditsCountAsSeen() = assertEquals(true, Progress(5_750_000, 6_000_000, 0).done)
    @Test fun shortClipHalfWayIsNotOver() = assertEquals(false, Progress(6_000, 12_000, 0).done)
}
