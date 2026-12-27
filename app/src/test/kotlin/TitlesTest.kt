import io.github.jqssun.airplay.library.Titles
import io.github.jqssun.airplay.library.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class TitlesTest {
    // "folder/file"; result: "name: files in order"
    private fun shelve(vararg paths: String) = Titles.of(paths.map {
        Video(it, it.substringAfterLast('/'), it.substringBeforeLast('/', ""), 0, 0, emptyList())
    }).map { t -> t.name + ": " + t.episodes.joinToString(", ") { it.video.title } }

    @Test fun seasonsInOrder() = assertEquals(
        listOf("Dark: Dark S01E02, Dark S01E10, Dark S02E01"), shelve("Dark S02E01", "Dark S01E10", "Dark S01E02"))
    @Test fun sameSeriesWrittenDifferently() = assertEquals(
        listOf("La Casa: La Casa 1x01, a/la.casa T01E02 1080p WEB-DL".replace("a/", "")), shelve("La Casa 1x01", "a/la.casa T01E02 1080p WEB-DL"))
    @Test fun seasonFolders() = assertEquals(
        listOf("Lupin: Episódio 1, Episódio 2, Episódio 1"),
        shelve("Lupin/Temporada 2/Episódio 1", "Lupin/Temporada 1/Episódio 1", "Lupin/Temporada 1/Episódio 2").map { it })
    @Test fun numbersUseTheFolderName() = assertEquals(
        listOf("Curso: 01 - Início, 02 - Meio, 10 - Fim"), shelve("Curso/10 - Fim", "Curso/01 - Início", "Curso/02 - Meio"))
    @Test fun sameNumbersInTwoFoldersStayApart() = assertEquals(
        listOf("A: 01, 02", "B: 01, 02"), shelve("A/01", "A/02", "B/01", "B/02"))
    @Test fun sequels() = assertEquals(listOf("Rocky: Rocky, Rocky 2, Rocky 3"), shelve("Rocky 3", "Rocky", "Rocky 2"))
    @Test fun differentTitlesStayApart() = assertEquals(
        listOf("Apollo 13: Apollo 13", "Blade Runner 2049: Blade Runner 2049", "1917: 1917", "12 Homens: 12 Homens", "Viagem: Viagem"),
        shelve("Filmes/Apollo 13", "Filmes/Blade Runner 2049", "Filmes/1917", "Filmes/12 Homens", "Filmes/Viagem"))
    @Test fun releaseNoiseGoes() = assertEquals(listOf("Duna (2021): Duna (2021) 1080p BluRay x264"), shelve("Duna (2021) 1080p BluRay x264"))
    @Test fun copiesWithoutNumbersAreNotASeries() = assertEquals(2, shelve("a/Praia", "b/Praia").size)
}
