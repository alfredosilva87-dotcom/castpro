package io.github.jqssun.airplay.phone

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.viewModelScope
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.library.LibraryState
import io.github.jqssun.airplay.library.Titles
import io.github.jqssun.airplay.library.continueWatching
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// the phone's way into the screen that is on now
class ScreenTarget(private val activity: MainActivity, private val vm: MainViewModel) : PhoneTarget {
    private val lib get() = vm.library
    private val main = Handler(Looper.getMainLooper())
    private var asked = 0L

    private fun <T> onMain(f: () -> T): T = FutureTask(f).also { main.post(it) }.get(3, TimeUnit.SECONDS)

    private fun _mirroring() = vm.mirroringActive.value || vm.videoPlaybackActive.value || vm.videoSessionPending.value ||
        (vm.audioOnly.value && vm.connectionCount.value > 0)

    override fun state(): JSONObject = onMain {
        val j = JSONObject().put("mirror", _mirroring())
        val now = lib.playback.value; val p = lib.player
        if (now != null && p != null) j.put("playing", JSONObject().put("id", now.video.id).put("title", Titles.clean(now.video.title)).put("series", now.series ?: "")
            .put("pos", p.currentPosition).put("dur", maxOf(p.duration, 0)).put("on", p.playWhenReady).put("next", now.next != null)
            .put("trouble", now.trouble?.name ?: ""))
        j
    }

    override fun videos(): JSONObject = onMain {
        // the Videos page may never have been opened since the app started
        if (System.currentTimeMillis() - asked > 15_000) { asked = System.currentTimeMillis(); vm.viewModelScope.launch { lib.refresh() } }
        val v = lib.view.value; val done = lib.progress.value
        val titles = v.titles
        JSONObject().put("state", v.state.name).put("offline", v.offline)
            .put("going", JSONArray(continueWatching(titles.map { it.videos }, done, 12).map { it.id }))
            .put("titles", if (v.state != LibraryState.READY) JSONArray() else JSONArray(titles.map { t ->
                JSONObject().put("name", t.name).put("series", t.series).put("eps", JSONArray(t.episodes.map { e ->
                    JSONObject().put("id", e.video.id).put("s", e.season ?: 0).put("n", e.number ?: 0).put("name", e.name).put("ms", e.video.ms).put("v", e.video.stamp).apply {
                        done[e.video.id]?.let { if (it.done) put("done", true) else if (it.started) put("at", it.fraction.toDouble()) }
                    }
                }))
            }))
    }

    override fun cover(id: String): ByteArray? = onMain { lib.view.value.videos.firstOrNull { it.id == id } }?.let(lib::coverBytes)

    private fun _title(id: String) = lib.view.value.titles.firstOrNull { t -> t.videos.any { it.id == id } }

    override fun art(id: String): ByteArray? = onMain { _title(id)?.name }?.let(lib::artBytes)

    override fun about(id: String): JSONObject? = onMain {
        val t = _title(id)?.takeIf { it.series } ?: return@onMain null
        val lang = activity.resources.configuration.locales[0].language
        vm.viewModelScope.launch { lib.lookUp(t.name, lang) }
        val a = lib.about.value[t.name] ?: return@onMain JSONObject().put("more", true)
        JSONObject().put("summary", a.summary).put("year", a.year).put("genres", JSONArray(a.genres.take(3))).put("rating", a.rating).put("art", a.art).put("more", a.more)
            .put("eps", JSONArray(a.match(t.episodes).map { e -> JSONObject().put("name", e?.name ?: "").put("summary", e?.summary ?: "") }))
    }

    override fun play(id: String, fromStart: Boolean): Boolean = onMain {
        val v = lib.view.value.videos.firstOrNull { it.id == id }
        if (v == null || _mirroring()) false else { lib.play(v, fromStart); true }
    }

    override fun seek(ms: Long) = onMain { lib.player?.let { p -> if (p.duration > 0) p.seekTo(ms.coerceIn(0, p.duration - 1_000)) }; Unit }

    override fun act(what: String): Boolean = onMain {
        if (lib.player == null) return@onMain false
        when (what) {
            "toggle" -> lib.toggle(); "next" -> lib.next(); "prev" -> lib.previous(); "stop" -> lib.stop()
            "back10" -> lib.seekBy(-10_000); "fwd10" -> lib.seekBy(10_000); "subs" -> lib.toggleSubtitles()
            else -> return@onMain false
        }
        true
    }

    // into the field being filled in on the TV, accents and all; false when there is none
    override fun text(t: String): Boolean = onMain {
        val root: View = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            android.view.inspector.WindowInspector.getGlobalWindowViews().firstOrNull { it.hasWindowFocus() } else null) ?: activity.window.decorView
        val field = root.findFocus() ?: return@onMain false
        if (!field.onCheckIsTextEditor()) return@onMain false
        field.onCreateInputConnection(EditorInfo())?.commitText(t, 1) ?: false
    }
}
