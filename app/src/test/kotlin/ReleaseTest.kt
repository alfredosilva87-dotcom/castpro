import io.github.jqssun.airplay.update.Release
import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    @Test fun versionFromRedirect() {
        assertEquals("1.7.0", Release.version("https://github.com/a/b/releases/tag/v1.7.0"))
        assertNull(Release.version("https://github.com/a/b/releases"))
        assertNull(Release.version("https://github.com/login"))
        assertNull(Release.version("https://x/releases/tag/v1.7.0/../../evil"))
        assertNull(Release.version(null))
    }
    @Test fun order() {
        assertTrue(Release.newer("1.10.0", "1.9.9"))
        assertTrue(Release.newer("2.0", "1.9.9"))
        assertTrue(Release.newer("1.7.0.1", "1.7.0"))
        assertFalse(Release.newer("1.7.0", "1.7.0"))
        assertFalse(Release.newer("1.7", "1.7.0"))
        assertFalse(Release.newer("1.6.9", "1.7.0"))
    }
    @Test fun checksum() {
        val h = "a".repeat(64); val z = "b".repeat(64)
        assertEquals(h, Release.sum("$z  CastPro-Mac.zip\n$h  CastPro.apk\n", "CastPro.apk"))
        assertNull(Release.sum("abc  CastPro.apk", "CastPro.apk"))
        assertNull(Release.sum("$h  Outro.apk", "CastPro.apk"))
    }
}
