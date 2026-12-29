package io.github.jqssun.airplay.phone

import android.annotation.SuppressLint
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.edit
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.audio.Lan
import io.github.jqssun.airplay.get
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class Phone(val hash: String, val name: String, val at: Long)

// what the app on screen lets a phone do; called from any thread but the main one
interface PhoneTarget {
    fun text(t: String): Boolean
    fun state(): JSONObject
    fun videos(): JSONObject
    fun cover(id: String): ByteArray?
    fun art(id: String): ByteArray?      // the wide picture of the series this video is in
    fun about(id: String): JSONObject?   // and what it tells
    fun play(id: String, fromStart: Boolean): Boolean
    fun seek(ms: Long)
    fun act(what: String): Boolean
}

/*
 * A page on the home network that turns a phone into the remote. Nothing listens until the
 * person opens the Phone page on the TV, and only a phone that has read the code shown there
 * gets in. Each gets a key of its own; the TV keeps only its hash, and can take it back.
 */
@SuppressLint("StaticFieldLeak") // the application context
object PhoneRemote {
    private const val TAG = "Phone"
    private val PORTS = 47200..47209
    private const val TRIES = 5
    private const val MAX_PHONES = 12

    private lateinit var ctx: Context
    private val settings get() = ctx.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    private val saved get() = ctx.getSharedPreferences("phones", Context.MODE_PRIVATE)
    private val random = SecureRandom()
    private val http = Http(::_handle)
    @Volatile var target: PhoneTarget? = null

    private val _phones = MutableStateFlow<List<Phone>>(emptyList())
    val phones: StateFlow<List<Phone>> = _phones.asStateFlow()
    private val _code = MutableStateFlow<String?>(null) // only while the TV is showing it
    val code: StateFlow<String?> = _code.asStateFlow()
    private var misses = 0

    fun init(c: Context) {
        ctx = c.applicationContext
        _phones.value = runCatching {
            JSONArray(saved.getString("list", "[]")).let { a -> List(a.length()) { a.getJSONObject(it).run { Phone(getString("h"), getString("n"), getLong("t")) } } }
        }.getOrDefault(emptyList())
        sync()
    }

    // host:port, or null when there is no home network
    fun address(): String? = if (http.port == 0) null else Lan(ctx).address()?.let { "$it:${http.port}" }

    @Synchronized fun sync() {
        val want = settings[Prefs.PHONE_REMOTE] && (_phones.value.isNotEmpty() || _code.value != null)
        if (want && http.port == 0) try { http.start(PORTS) } catch (e: IOException) { Log.w(TAG, "start: ${e.message}") }
        if (!want && http.port != 0) http.stop()
    }

    @Synchronized fun startPairing() { misses = 0; _code.value = _newCode(); sync() }
    @Synchronized fun stopPairing() { _code.value = null; sync() }
    private fun _newCode() = "%06d".format(random.nextInt(1_000_000))

    @Synchronized fun forget(p: Phone) { _store(_phones.value - p); sync() }

    private fun _store(l: List<Phone>) {
        _phones.value = l
        saved.edit { putString("list", JSONArray(l.map { JSONObject().put("h", it.hash).put("n", it.name).put("t", it.at) }).toString()) }
    }

    private fun _hash(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    private fun _same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    @Synchronized private fun _pair(code: String, name: String): Answer {
        val now = _code.value ?: return _say(410, "closed")
        if (!_same(code, now)) {
            // guessing gets nowhere: a few misses and the code is another one
            if (++misses >= TRIES) { misses = 0; _code.value = _newCode() }
            return _say(403, "code")
        }
        val key = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val clean = name.filter { !it.isISOControl() }.trim().take(24).ifEmpty { "?" }
        _store((_phones.value + Phone(_hash(key), clean, System.currentTimeMillis())).takeLast(MAX_PHONES))
        misses = 0; _code.value = _newCode() // each code lets one phone in
        return _json(JSONObject().put("key", key))
    }

    private fun _json(j: JSONObject, status: Int = 200) = Answer(status, "application/json", j.toString().toByteArray())
    private fun _say(status: Int, why: String) = _json(JSONObject().put("error", why), status)
    private fun _ok() = _json(JSONObject().put("ok", true))

    private val page by lazy { ctx.resources.openRawResource(R.raw.remote).use { it.readBytes() } }

    private fun _handle(r: Request): Answer {
        if (r.method != "POST" && r.path == "/") return Answer(200, "text/html; charset=utf-8", page, mapOf(
            "Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src blob: data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
        if (!r.path.startsWith("/api/")) return Answer(404, "text/plain", ByteArray(0))
        // another site open in the same browser cannot add this header without our leave, which we never give
        val key = r.headers["x-castpro"] ?: return _say(401, "key")
        val j = if (r.method == "POST") try { JSONObject(r.body.ifEmpty { "{}" }) } catch (_: org.json.JSONException) { return _say(400, "json") } else null
        val what = r.path.removePrefix("/api/")
        if (what == "pair") return if (j == null) _say(405, "post") else _pair(j.optString("code"), j.optString("name"))
        val h = _hash(key)
        if (_phones.value.none { _same(it.hash, h) }) return _say(401, "key")

        if (j == null) return when {
            what == "state" -> _json((target?.state() ?: JSONObject()).put("visible", target != null).put("canOpen", _canOpen()).put("volume", _volume()))
            what == "videos" -> target?.videos()?.let(::_json) ?: _say(409, "hidden")
            what.startsWith("cover/") -> target?.cover(what.removePrefix("cover/"))?.let { Answer(200, "image/jpeg", it, mapOf("Cache-Control" to "private, max-age=86400")) } ?: _say(404, "none")
            what.startsWith("art/") -> target?.art(what.removePrefix("art/"))?.let { Answer(200, "image/jpeg", it, mapOf("Cache-Control" to "private, max-age=86400")) } ?: _say(404, "none")
            what.startsWith("about/") -> target?.about(what.removePrefix("about/"))?.let(::_json) ?: _say(404, "none")
            else -> _say(404, "what")
        }
        return when (what) {
            "volume" -> { _audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, if (j.optInt("d") > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); _ok() }
            "open" -> if (_open()) _ok() else _say(409, "hidden")
            "play" -> { _open(); val t = target; if (t == null) _say(409, "hidden") else if (t.play(j.optString("id"), j.optBoolean("start"))) _ok() else _say(409, "busy") }
            "key" -> { val k = KEYS[j.optString("k")] ?: return _say(400, "key"); if (_press(k)) _ok() else _say(409, "hidden") }
            "text" -> { val t = target; if (t == null) _say(409, "hidden") else if (_type(t, j.optString("t").take(200))) _ok() else _say(409, "nofield") }
            "seek" -> { target?.seek(j.optLong("ms")); _ok() }
            "act" -> if (target?.act(j.optString("a")) == true) _ok() else _say(409, "hidden")
            else -> _say(404, "what")
        }
    }

    private fun _audio() = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private fun _volume(): Int = _audio().run { if (isVolumeFixed) -1 else getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxOf(1, getStreamMaxVolume(AudioManager.STREAM_MUSIC)) }

    private val KEYS = mapOf(
        "up" to KeyEvent.KEYCODE_DPAD_UP, "down" to KeyEvent.KEYCODE_DPAD_DOWN, "left" to KeyEvent.KEYCODE_DPAD_LEFT, "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "ok" to KeyEvent.KEYCODE_DPAD_CENTER, "back" to KeyEvent.KEYCODE_BACK, "menu" to KeyEvent.KEYCODE_MENU,
        "toggle" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "next" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, "prev" to KeyEvent.KEYCODE_MEDIA_REWIND,
        "erase" to KeyEvent.KEYCODE_DEL, "enter" to KeyEvent.KEYCODE_ENTER)

    // Goes through the system like a real remote's, so dialogs get it too. It only reaches our own
    // windows: Android refuses it for any other app.
    private fun _press(code: Int): Boolean {
        if (target == null) return false
        return try { Instrumentation().sendKeyDownUpSync(code); true } catch (e: RuntimeException) { Log.w(TAG, "key: ${e.message}"); false }
    }

    private fun _type(t: PhoneTarget, s: String): Boolean {
        if (s.isEmpty() || t.text(s)) return true
        if (!s.all { it in '0'..'9' }) return false
        return s.all { _press(KeyEvent.KEYCODE_0 + (it - '0')) }
    }

    private fun _canOpen() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(ctx)

    private fun _open(): Boolean {
        if (target != null) return true
        if (!_canOpen()) return false
        try { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: RuntimeException) { return false }
        repeat(50) { if (target != null) return true; Thread.sleep(100) }
        return false
    }
}
