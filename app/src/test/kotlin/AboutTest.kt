import io.github.jqssun.airplay.library.*
import org.junit.Assert.assertEquals
import org.junit.Test

class AboutTest {
    private fun mine(vararg e: Pair<Int?, Int>) = e.map { (s, n) -> Episode(Video("$s-$n", "", "", 0, 0, emptyList()), s, n, "") }
    private fun about(vararg perSeason: Pair<Int, Int>): About {
        var k = 0
        return About("", "", "", emptyList(), 0.0, false, perSeason.flatMap { (s, n) -> (1..n).map { EpisodeInfo(s, it, "#${++k}", "") } }, false)
    }
    private fun names(a: About, m: List<Episode>) = a.match(m).map { it?.name }

    @Test fun seasonsAsInTheCatalogue() = assertEquals(listOf("#2", "#11"), names(about(1 to 10, 2 to 10), mine(1 to 2, 2 to 1)))
    @Test fun numberedStraightThrough() = assertEquals(listOf("#12", "#32", "#33", "#53"), names(about(2007 to 41, 2008 to 40), mine(1 to 12, 1 to 32, 2 to 33, 2 to 53)))
    @Test fun noSeasonAtAll() = assertEquals(listOf("#1", "#13"), names(about(1 to 12, 2 to 12), mine(null to 1, null to 13)))
    @Test fun aNewEpisodeIsNotGuessed() = assertEquals(listOf("#1", "#2", "#11", null), names(about(1 to 10, 2 to 1), mine(1 to 1, 1 to 2, 2 to 1, 2 to 2)))
}
