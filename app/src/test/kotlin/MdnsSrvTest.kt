import io.github.jqssun.airplay.audio.MdnsSrv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MdnsSrvTest {
    private val name = "iTunes_Ctrl_AB12._dacp._tcp.local"
    private fun answer(owner: String = name): ByteArray {
        val q = MdnsSrv.query(owner)
        return q.copyOfRange(0, 2) + byteArrayOf(0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0) + q.copyOfRange(12, q.size) +
            byteArrayOf(0xC0.toByte(), 12, 0, 33, 0, 1, 0, 0, 0, 10, 0, 8, 0, 0, 0, 0, 0xC3.toByte(), 0x50, 0xC0.toByte(), 12)
    }

    @Test fun readsThePort() = assertEquals(50000, answer().let { MdnsSrv.port(it, it.size, name) })
    @Test fun ignoresAnotherSender() = assertNull(answer("iTunes_Ctrl_FF._dacp._tcp.local").let { MdnsSrv.port(it, it.size, name) })
    @Test fun ignoresAQuestion() = assertNull(MdnsSrv.query(name).let { MdnsSrv.port(it, it.size, name) })
    @Test fun survivesTruncationAndLoops() {
        val a = answer()
        for (n in 0 until a.size - 4) assertNull(MdnsSrv.port(a, n, name))
        val loop = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0.toByte(), 12)
        assertNull(MdnsSrv.port(loop, loop.size, name))
    }
}
