import io.github.jqssun.airplay.phone.Http
import io.github.jqssun.airplay.phone.Qr
import org.junit.Assert.*
import org.junit.Test

class PhoneTest {
    private fun read(s: String) = Http.read(s.toByteArray().inputStream())
    private fun refused(s: String) = assertThrows(IllegalArgumentException::class.java) { read(s) }

    @Test fun request() {
        val r = read("POST /api/key?x=1 HTTP/1.1\r\nHost: 192.168.0.9:47200\r\nX-CastPro: abc\r\nContent-Length: 10\r\n\r\n{\"k\":\"ok\"}extra")
        assertEquals("POST", r.method); assertEquals("/api/key", r.path); assertEquals("abc", r.headers["x-castpro"]); assertEquals("{\"k\":\"ok\"}", r.body)
    }
    @Test fun badRequests() {
        refused("DELETE / HTTP/1.1\r\n\r\n")
        refused("GET /\r\n\r\n")
        refused("GET / HTTP/1.1\r\nHost")
        refused("POST / HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n")
        refused("POST / HTTP/1.1\r\nContent-Length: -1\r\n\r\n")
        refused("POST / HTTP/1.1\r\nContent-Length: 9\r\n\r\nshort")
        refused("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n")
        refused("GET /" + "a".repeat(9000) + " HTTP/1.1\r\n\r\n")
        refused("GET / HTTP/1.1\r\n" + (1..100).joinToString("") { "h$it: a\r\n" } + "\r\n")
    }
    @Test fun onlyAddressesInNumbers() {
        assertTrue(Http.local("192.168.0.9:47200")); assertTrue(Http.local("localhost:47200"))
        assertFalse(Http.local("evil.example:47200")); assertFalse(Http.local(null)); assertFalse(Http.local("192.168.0.9.evil.example"))
    }
    // read back by a real decoder in the device check; here only that it stays as it was
    @Test fun qr() {
        val m = Qr.encode("http://192.168.100.100:47200/#123456")
        assertEquals(29, m.size); assertTrue(m[0][0]); assertTrue(m[21][8]); assertFalse(m[7][7])
        java.io.File(System.getProperty("java.io.tmpdir"), "castpro-qr.pgm").writeText("P2\n37 37\n1\n" +
            (-4 until 33).joinToString("\n") { y -> (-4 until 33).joinToString(" ") { x -> if (m.getOrNull(y)?.getOrNull(x) == true) "0" else "1" } })
        assertThrows(IllegalArgumentException::class.java) { Qr.encode("a".repeat(43)) }
    }
}
