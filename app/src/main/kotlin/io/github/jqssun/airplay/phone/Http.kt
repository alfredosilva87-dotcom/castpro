package io.github.jqssun.airplay.phone

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)
class Answer(val status: Int, val type: String, val body: ByteArray, val headers: Map<String, String> = emptyMap())

// A small web server for the home network: one short request per connection
class Http(private val handle: (Request) -> Answer) {
    private var socket: ServerSocket? = null
    private var pool: ThreadPoolExecutor? = null
    val port get() = socket?.localPort ?: 0

    @Throws(IOException::class)
    fun start(ports: IntRange) {
        val s = ports.firstNotNullOfOrNull { p -> try { ServerSocket(p, 16, InetAddress.getByAddress(ByteArray(4))) } catch (_: IOException) { null } }
            ?: throw IOException("no port free")
        val threads = ThreadPoolExecutor(1, 12, 20, TimeUnit.SECONDS, SynchronousQueue())
        socket = s; pool = threads
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: IOException) { break }
                try { threads.execute { _serve(c) } } catch (_: RejectedExecutionException) { c.close() }
            }
        }, "phone-http").start()
    }

    fun stop() { socket?.close(); socket = null; pool?.shutdown(); pool = null }

    private fun _serve(c: Socket) = c.use {
        try {
            c.soTimeout = 5_000; c.tcpNoDelay = true
            val a = c.inetAddress
            if (!a.isSiteLocalAddress && !a.isLoopbackAddress && !a.isLinkLocalAddress) return
            val r = try { read(BufferedInputStream(c.getInputStream())) } catch (_: IllegalArgumentException) { null }
            val w = when {
                r == null -> Answer(400, "text/plain", ByteArray(0))
                !local(r.headers["host"]) -> Answer(403, "text/plain", ByteArray(0))
                else -> try { handle(r) } catch (e: Exception) { android.util.Log.w("Phone", r.path, e); Answer(500, "text/plain", ByteArray(0)) }
            }
            val head = StringBuilder("HTTP/1.1 ${w.status} X\r\nContent-Type: ${w.type}\r\nContent-Length: ${w.body.size}\r\nConnection: close\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n")
            if ("Cache-Control" !in w.headers) head.append("Cache-Control: no-store\r\n")
            w.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            c.getOutputStream().run { write(head.append("\r\n").toString().toByteArray()); if (r?.method != "HEAD") write(w.body); flush() }
        } catch (_: IOException) {}
    }

    companion object {
        private const val MAX_LINE = 4_096
        private const val MAX_BODY = 16 * 1024

        // Only an address in numbers: a site elsewhere that makes its own name point here is turned away
        fun local(host: String?) = host != null && Regex("(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?").matches(host)

        fun read(s: InputStream): Request {
            val first = _line(s).split(' ')
            require(first.size == 3 && first[0] in setOf("GET", "HEAD", "POST"))
            val headers = HashMap<String, String>()
            while (true) {
                val l = _line(s)
                if (l.isEmpty()) break
                require(headers.size < 60)
                val i = l.indexOf(':'); require(i > 0)
                headers[l.substring(0, i).lowercase()] = l.substring(i + 1).trim()
            }
            val n = headers["content-length"]?.toIntOrNull() ?: 0
            require(n in 0..MAX_BODY && "transfer-encoding" !in headers)
            val b = ByteArray(n)
            var got = 0
            while (got < n) { val k = s.read(b, got, n - got); require(k > 0); got += k }
            return Request(first[0], first[1].substringBefore('?'), headers, b.decodeToString())
        }

        private fun _line(s: InputStream): String {
            val b = java.io.ByteArrayOutputStream()
            while (true) {
                val c = s.read()
                require(c >= 0 && b.size() < MAX_LINE)
                if (c == '\n'.code) return b.toByteArray().decodeToString().trimEnd('\r')
                b.write(c)
            }
        }
    }
}
