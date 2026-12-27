package io.github.jqssun.airplay.audio

import java.io.ByteArrayOutputStream

// just enough DNS to ask one sender for its control port
object MdnsSrv {
    private const val SRV = 33

    fun query(name: String): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x12, 0x34, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split('.').forEach { label -> label.toByteArray().let { write(it.size); write(it) } }
        write(byteArrayOf(0, 0, SRV.toByte(), 0, 1)) // end of name, type SRV, class IN
    }.toByteArray()

    // port of the SRV record for name, or null: malformed or somebody else's answer
    fun port(b: ByteArray, len: Int, name: String): Int? = try {
        parse(b.copyOf(len), name)
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun parse(b: ByteArray, name: String): Int? {
        fun u8(i: Int) = b[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        // name at start and the offset after it
        fun readName(start: Int): Pair<String, Int> {
            val labels = ArrayList<String>()
            var i = start
            var end = -1
            var jumps = 0
            while (true) {
                val l = u8(i)
                if (l and 0xC0 == 0xC0) {
                    if (end < 0) end = i + 2
                    if (++jumps > 16) throw IndexOutOfBoundsException()
                    i = u16(i) and 0x3FFF
                } else if (l == 0) {
                    return labels.joinToString(".") to (if (end < 0) i + 1 else end)
                } else {
                    if (i + 1 + l > b.size) throw IndexOutOfBoundsException()
                    labels += String(b, i + 1, l)
                    i += 1 + l
                }
            }
        }
        if (u8(2) and 0x80 == 0) return null // a question
        var i = 12
        repeat(u16(4)) { i = readName(i).second + 4 }
        repeat(u16(6) + u16(8) + u16(10)) {
            val (owner, at) = readName(i)
            val data = at + 10
            if (u16(at) == SRV && owner.equals(name, ignoreCase = true)) return u16(data + 4)
            i = data + u16(at + 8)
        }
        return null
    }
}
