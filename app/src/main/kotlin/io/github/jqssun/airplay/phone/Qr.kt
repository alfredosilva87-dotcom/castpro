package io.github.jqssun.airplay.phone

// Just enough of ISO 18004 for a short web address: version 3 (29 x 29), level M, byte mode, mask 0
object Qr {
    const val SIZE = 29
    const val MAX = 42
    private const val DATA = 44
    private const val EC = 26
    private const val FORMAT = 0x5412 // level M, mask 0, already with its check bits

    // [y][x], true = dark
    fun encode(text: String): Array<BooleanArray> {
        val bytes = text.toByteArray()
        require(bytes.size <= MAX) { "too long" }
        val bits = ArrayList<Boolean>(DATA * 8)
        fun put(v: Int, n: Int) { for (i in n - 1 downTo 0) bits += (v shr i) and 1 == 1 }
        put(4, 4); put(bytes.size, 8); bytes.forEach { put(it.toInt() and 0xFF, 8) }
        repeat(minOf(4, DATA * 8 - bits.size)) { bits += false }
        while (bits.size % 8 != 0) bits += false
        var pad = 0xEC
        while (bits.size < DATA * 8) { put(pad, 8); pad = pad xor (0xEC xor 0x11) }
        val data = IntArray(DATA) { i -> (0 until 8).fold(0) { a, b -> a * 2 + if (bits[i * 8 + b]) 1 else 0 } }
        val all = data + _check(data)

        val m = Array(SIZE) { BooleanArray(SIZE) }
        val fixed = Array(SIZE) { BooleanArray(SIZE) }
        fun set(x: Int, y: Int, dark: Boolean) { m[y][x] = dark; fixed[y][x] = true }
        for (i in 0 until SIZE) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, SIZE - 4 to 3, 3 to SIZE - 4)) for (dy in -4..4) for (dx in -4..4) {
            val x = cx + dx; val y = cy + dy
            if (x in 0 until SIZE && y in 0 until SIZE) maxOf(Math.abs(dx), Math.abs(dy)).let { set(x, y, it != 2 && it != 4) }
        }
        for (dy in -2..2) for (dx in -2..2) set(22 + dx, 22 + dy, maxOf(Math.abs(dx), Math.abs(dy)) != 1)
        fun f(i: Int) = (FORMAT shr i) and 1 == 1
        for (i in 0..5) set(8, i, f(i))
        set(8, 7, f(6)); set(8, 8, f(7)); set(7, 8, f(8))
        for (i in 9..14) set(14 - i, 8, f(i))
        for (i in 0..7) set(SIZE - 1 - i, 8, f(i))
        for (i in 8..14) set(8, SIZE - 15 + i, f(i))
        set(8, SIZE - 8, true)

        var n = 0
        var right = SIZE - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (v in 0 until SIZE) for (j in 0..1) {
                val x = right - j
                val y = if ((right + 1) and 2 == 0) SIZE - 1 - v else v
                if (fixed[y][x]) continue
                val dark = n < all.size * 8 && (all[n / 8] shr (7 - n % 8)) and 1 == 1
                m[y][x] = dark xor ((x + y) % 2 == 0)
                n++
            }
            right -= 2
        }
        return m
    }

    private fun _mul(a: Int, b: Int): Int {
        var z = 0
        for (i in 7 downTo 0) { z = (z shl 1) xor ((z ushr 7) * 0x11D); z = z xor (((b ushr i) and 1) * a) }
        return z
    }

    private fun _check(data: IntArray): IntArray {
        val gen = IntArray(EC).also { it[EC - 1] = 1 }
        var root = 1
        repeat(EC) {
            for (j in 0 until EC) { gen[j] = _mul(gen[j], root); if (j + 1 < EC) gen[j] = gen[j] xor gen[j + 1] }
            root = _mul(root, 2)
        }
        val r = IntArray(EC)
        for (b in data) {
            val factor = b xor r[0]
            System.arraycopy(r, 1, r, 0, EC - 1); r[EC - 1] = 0
            for (i in 0 until EC) r[i] = r[i] xor _mul(gen[i], factor)
        }
        return r
    }
}
