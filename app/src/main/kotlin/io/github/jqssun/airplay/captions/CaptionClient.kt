package io.github.jqssun.airplay.captions

import android.content.Context
import android.util.Log
import io.github.jqssun.airplay.audio.Endpoint
import io.github.jqssun.airplay.audio.Lan
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class CaptionState { OFF, SEARCHING, ON, WRONG_CODE, NO_LANGUAGE }

data class CaptionView(val state: CaptionState = CaptionState.OFF, val text: String = "")

data class CaptionConfig(val lang: String, val code: String, val host: String)

/*
 * Sends the sound to the helper on the person's own computer and shows the words it returns.
 * No sound leaves before the helper has proved it knows the pairing code.
 */
class CaptionClient(
    ctx: Context,
    private val tap: (Boolean) -> Unit,
    private val readTap: (ByteBuffer) -> Int,
    private val positionUs: () -> Long?,   // presentation time being heard now
    private val onDelay: (Int) -> Unit,    // hold sound and picture this long, ms
) {
    private val lan = Lan(ctx)
    private val _view = MutableStateFlow(CaptionView())
    val view: StateFlow<CaptionView> = _view.asStateFlow()

    // of the last session: words shown, and how many of them after they were heard
    @Volatile var shown = 0; private set
    @Volatile var late = 0; private set

    @Volatile private var worker: Thread? = null
    @Volatile private var socket: Socket? = null
    private var config: CaptionConfig? = null

    // null = stop
    @Synchronized
    fun run(cfg: CaptionConfig?) {
        if (cfg == config) return
        config = cfg
        val old = worker
        worker = null
        try { socket?.close() } catch (_: IOException) {}
        old?.interrupt()
        if (cfg == null) {
            onDelay(0)
            _view.value = CaptionView()
            return
        }
        worker = thread(name = "Captions") {
            old?.join()
            _loop(cfg)
        }
    }

    private fun _mine() = worker === Thread.currentThread()

    private fun _state(s: CaptionState) { if (_mine()) _view.value = CaptionView(s) }

    private fun _loop(cfg: CaptionConfig) {
        while (worker == null) Thread.yield() // run() is about to publish us
        try {
            _state(CaptionState.SEARCHING)
            while (_mine()) {
                try {
                    val at = _parse(cfg.host) ?: lan.find(SERVICE)
                    if (at != null) _session(at, cfg)
                } catch (e: Refused) {
                    Log.w(TAG, "refused: ${e.state}")
                    _state(e.state)
                } catch (e: IOException) {
                    Log.w(TAG, "captions: ${e.message}")
                    if (_mine() && _view.value.state == CaptionState.ON) _state(CaptionState.SEARCHING)
                }
                Thread.sleep(RETRY_MS)
            }
        } catch (_: InterruptedException) {}
    }

    private class Refused(val state: CaptionState) : IOException()

    private fun _session(at: Endpoint, cfg: CaptionConfig) {
        val s = Socket()
        socket = s
        try {
            if (cfg.host.isEmpty()) try { lan.network()?.bindSocket(s) } catch (e: IOException) { Log.w(TAG, "not bound to the LAN", e) }
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(at.host, at.port), CONNECT_MS)
            s.soTimeout = HANDSHAKE_MS
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            _handshake(input, out, cfg)
            s.soTimeout = 0
            Log.i(TAG, "captions on")
            _talk(s, input, out)
        } finally {
            try { s.close() } catch (_: IOException) {}
            tap(false)
            if (_mine()) onDelay(0)
        }
    }

    private fun _handshake(input: InputStream, out: OutputStream, cfg: CaptionConfig) {
        val mine = ByteArray(16).also(SecureRandom()::nextBytes).hex()
        out.line(JSONObject().put("v", 1).put("tv", mine))
        val hello = JSONObject(input.line())
        val theirs = hello.getString("mac")
        val key = CaptionAuth.key(cfg.code)
        if (!CaptionAuth.same(hello.getString("proof"), CaptionAuth.proof(key, "mac", mine, theirs))) {
            throw Refused(CaptionState.WRONG_CODE)
        }
        out.line(JSONObject().put("proof", CaptionAuth.proof(key, "tv", mine, theirs)).put("lang", cfg.lang))
        when (JSONObject(input.line()).optString("status")) {
            "ok" -> {}
            "lang" -> throw Refused(CaptionState.NO_LANGUAGE)
            else -> throw Refused(CaptionState.WRONG_CODE)
        }
    }

    private fun _talk(s: Socket, input: InputStream, out: OutputStream) {
        val track = CaptionTrack()
        tap(true)
        onDelay(DELAY_MS)
        _state(CaptionState.ON)
        val reader = thread(name = "CaptionsIn") {
            try {
                while (true) {
                    val j = JSONObject(input.line())
                    val w = j.getJSONArray("words")
                    val words = List(w.length()) { i -> w.getJSONArray(i).let { CaptionWord(it.getLong(0), it.getLong(1), it.getString(2)) } }
                    synchronized(track) { track.update(j.getLong("from"), j.getLong("to"), j.getBoolean("final"), words) }
                }
            } catch (_: Exception) {
                try { s.close() } catch (_: IOException) {}
            }
        }
        val direct = ByteBuffer.allocateDirect(TAP_BYTES).order(ByteOrder.nativeOrder())
        val packet = ByteArray(TAP_BYTES)
        var logAt = System.nanoTime() + LOG_EVERY_NS
        try {
            while (_mine()) {
                val n = readTap(direct)
                if (n > 0) {
                    direct.rewind(); direct.get(packet, 0, n)
                    out.write(packet, 0, n); out.flush()
                } else if (s.isClosed) {
                    throw EOFException("helper closed")
                }
                positionUs()?.let { pos ->
                    val text = synchronized(track) { track.textAt(pos).also { shown = track.shown; late = track.late } }
                    if (_mine() && text != _view.value.text) _view.value = CaptionView(CaptionState.ON, text)
                }
                if (System.nanoTime() > logAt) { logAt += LOG_EVERY_NS; _logTiming(track) }
                Thread.sleep(TICK_MS)
            }
        } finally {
            _logTiming(track)
            try { s.close() } catch (_: IOException) {}
            reader.join()
        }
    }

    private fun _logTiming(track: CaptionTrack) = synchronized(track) {
        if (track.shown > 0) Log.i(TAG, "words=${track.shown} late=${track.late} worst=${track.worstUs / 1000}ms after being heard")
    }

    private fun _parse(host: String): Endpoint? {
        val port = host.substringAfterLast(':', "").toIntOrNull() ?: return null
        return Endpoint(host.substringBeforeLast(':'), port)
    }

    private fun OutputStream.line(j: JSONObject) { write((j.toString() + "\n").toByteArray()); flush() }

    private fun InputStream.line(): String {
        val b = java.io.ByteArrayOutputStream()
        while (true) {
            val c = read()
            if (c < 0) throw EOFException("helper closed")
            if (c == '\n'.code) return b.toString("UTF-8")
            if (b.size() > MAX_LINE) throw IOException("line too long")
            b.write(c)
        }
    }

    companion object {
        private const val TAG = "Captions"
        private const val SERVICE = "CastPro._castpro-cc._tcp.local"
        const val DELAY_MS = 2_000 // the recogniser needs about 1.2 s
        private const val RETRY_MS = 3_000L
        private const val TICK_MS = 50L
        private const val LOG_EVERY_NS = 15_000_000_000L
        private const val CONNECT_MS = 3_000
        private const val HANDSHAKE_MS = 15_000
        private const val TAP_BYTES = 64 * 1024
        private const val MAX_LINE = 256 * 1024
    }
}

// both ends prove they know the code without sending it
object CaptionAuth {
    private var cached: Pair<String, ByteArray>? = null

    @Synchronized
    fun key(code: String): ByteArray {
        cached?.let { if (it.first == code) return it.second }
        // slow on purpose: a six digit code could otherwise be guessed from one proof
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(code.toCharArray(), "castpro-captions".toByteArray(), 100_000, 256)).encoded
        cached = code to k
        return k
    }

    fun proof(key: ByteArray, who: String, tv: String, mac: String): String =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal("$who|$tv|$mac".toByteArray()).hex()

    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
