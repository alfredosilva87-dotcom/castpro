package io.github.jqssun.airplay.library

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import io.github.jqssun.airplay.audio.Endpoint
import io.github.jqssun.airplay.audio.Lan
import io.github.jqssun.airplay.captions.CaptionAuth
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import org.json.JSONObject

class WrongCode : IOException("wrong code")
class NoComputer : IOException("computer not found")

// hear: languages the computer can write down; turn: pairs it can translate
data class Listing(val name: String, val videos: List<Video>, val hear: List<String> = emptyList(), val turn: List<Pair<String, String>> = emptyList())

// Talks to the helper on the person's computer. Blocking: never call from the main thread.
class LibraryClient(ctx: Context, private val code: () -> String, private val host: () -> String) {
    private class Session(val at: Endpoint, val code: String, val pass: String)

    private val lan = Lan(ctx)
    private var session: Session? = null

    fun list(): String = open("list").use { it.inputStream.readBytes().decodeToString() }

    fun parse(list: String): Listing {
        val j = JSONObject(list)
        val items = j.getJSONArray("items")
        return Listing(j.getString("name"), List(items.length()) { i ->
            val v = items.getJSONObject(i)
            val subs = v.getJSONArray("subs")
            Video(v.getString("id"), _nfc(v.getString("title")), _nfc(v.getString("folder")), v.getLong("ms"), v.getLong("stamp"),
                List(subs.length()) { k -> subs.getJSONObject(k).let { Subtitle(it.getString("name"), it.getString("type")) } })
        }, j.optJSONArray("hear")?.let { h -> List(h.length(), h::getString) }.orEmpty(),
            j.optJSONArray("turn")?.let { t -> List(t.length()) { t.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } }.orEmpty())
    }

    // macOS may hand out names with the accents as separate characters
    private fun _nfc(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)

    fun cover(id: String): ByteArray = open("cover/$id").use { it.inputStream.readBytes() }

    fun about(name: String, lang: String): String = open("about?lang=$lang&name=${Uri.encode(name)}").use { it.inputStream.readBytes().decodeToString() }
    fun words(id: String, track: Int, lang: String, to: String?, from: Int): String =
        open("words/$id?track=$track&lang=$lang&from=$from" + if (to != null) "&to=$to" else "").use { it.inputStream.readBytes().decodeToString() }
    fun art(name: String): ByteArray = open("art?name=${Uri.encode(name)}").use { it.inputStream.readBytes() }

    // the computer may have been restarted, or have a new address: greet it again once
    fun open(path: String, range: String? = null): Reply {
        val old = synchronized(this) { session?.takeIf { it.code == code() } }
        if (old != null) try {
            val r = _get(old, path, range)
            if (r.code != 401) return r.checked()
            r.close()
        } catch (e: IOException) {
            if (e is Refused) throw e
        }
        return _get(_greet(old), path, range).checked()
    }

    class Refused(val status: Int) : IOException("answer $status")

    class Reply(private val http: HttpURLConnection) : AutoCloseable {
        val code: Int = http.responseCode
        val length: Long = http.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
        val inputStream: InputStream get() = http.inputStream
        fun checked(): Reply {
            if (code in 200..299) return this
            close()
            throw if (code == 403) WrongCode() else Refused(code)
        }
        override fun close() = http.disconnect()
    }

    private fun _connect(at: Endpoint, path: String): HttpURLConnection {
        val url = URL("http", at.host, at.port, "/$path")
        // a VPN on the TV would carry this away from the home network
        val c = (if (host().isEmpty()) lan.network()?.openConnection(url) else null) ?: url.openConnection()
        return (c as HttpURLConnection).apply { connectTimeout = CONNECT_MS; readTimeout = READ_MS; useCaches = false }
    }

    private fun _get(s: Session, path: String, range: String?): Reply {
        val c = _connect(s.at, path)
        c.setRequestProperty("X-CastPro", s.pass)
        c.setRequestProperty("Accept-Encoding", "identity")
        if (range != null) c.setRequestProperty("Range", range)
        return try { Reply(c) } catch (e: IOException) { c.disconnect(); throw e }
    }

    @Synchronized
    private fun _greet(old: Session?): Session {
        session?.let { if (it !== old && it.code == code()) return it } // another thread just did
        session = null
        val code = code()
        val fixed = host()
        val captions = if (fixed.isEmpty()) lan.find(SERVICE) else
            fixed.substringAfterLast(':', "").toIntOrNull()?.let { Endpoint(fixed.substringBeforeLast(':'), it) }
        val at = captions?.let { Endpoint(it.host, it.port + 1) } ?: throw NoComputer()
        val mine = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val hello = JSONObject(Reply(_connect(at, "hello?tv=$mine")).checked().use { it.inputStream.readBytes().decodeToString() })
        val theirs = hello.getString("mac")
        val key = CaptionAuth.key(code)
        if (!CaptionAuth.same(hello.getString("proof"), CaptionAuth.proof(key, "mac", mine, theirs))) throw WrongCode()
        return Session(at, code, "$theirs:${CaptionAuth.proof(key, "library", mine, theirs)}").also { session = it }
    }

    private companion object {
        const val SERVICE = "CastPro._castpro-cc._tcp.local"
        const val CONNECT_MS = 4_000
        const val READ_MS = 20_000 // the first cover of a long video takes a while
    }
}

// lets the player read castpro://video/<id> and castpro://sub/<id>/<n>
@OptIn(UnstableApi::class)
class LibrarySource(private val client: LibraryClient) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var reply: LibraryClient.Reply? = null
    private var input: InputStream? = null
    private var left = 0L

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        transferInitializing(dataSpec)
        val from = dataSpec.position
        val to = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else "${from + dataSpec.length - 1}"
        val path = "${dataSpec.uri.host}${dataSpec.uri.path}"
        val r = try {
            client.open(path, if (from == 0L && to.isEmpty()) null else "bytes=$from-$to")
        } catch (e: LibraryClient.Refused) {
            throw if (e.status == 416) DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) else e
        }
        reply = r
        input = r.inputStream
        left = r.length
        transferStarted(dataSpec)
        return if (left >= 0) left else C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = input!!.read(buffer, offset, if (left > 0) minOf(left, length.toLong()).toInt() else length)
        if (n < 0) { if (left > 0) throw IOException("cut short") else return C.RESULT_END_OF_INPUT }
        if (left > 0) left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        input = null
        val open = reply != null
        reply?.close()
        reply = null
        if (open) transferEnded()
    }

    class Factory(private val client: LibraryClient) : DataSource.Factory {
        override fun createDataSource() = LibrarySource(client)
    }
}
