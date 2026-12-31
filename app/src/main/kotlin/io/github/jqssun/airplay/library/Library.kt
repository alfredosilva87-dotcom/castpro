package io.github.jqssun.airplay.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.github.jqssun.airplay.withAppLanguage
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class LibraryState { NO_CODE, SEARCHING, WRONG_CODE, NOT_FOUND, NO_FOLDER, READY }

data class LibraryView(val state: LibraryState = LibraryState.SEARCHING, val name: String = "", val videos: List<Video> = emptyList(),
    val offline: Boolean = false, val hear: List<String> = emptyList(), val turn: List<Pair<String, String>> = emptyList()) {  // offline: the list from last time, the computer is not there now
    val titles: List<Title> by lazy { Titles.of(videos) }
}

enum class Trouble { UNREADABLE, CONNECTION, NO_SOUND }

// series: name of the one it belongs to; next: starts by itself when this one is over
data class Playback(val video: Video, val next: Video?, val series: String? = null, val trouble: Trouble? = null)

// Videos from a folder on the person's computer. Main thread only, except where noted.
@OptIn(UnstableApi::class)
class Library(private val ctx: Context, private val code: () -> String, host: () -> String) {
    private val client = LibraryClient(ctx, code, host)
    private val saved = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)

    private val _view = MutableStateFlow(LibraryView())
    val view: StateFlow<LibraryView> = _view.asStateFlow()
    private val _progress = MutableStateFlow(_load())
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()
    private val _playback = MutableStateFlow<Playback?>(null)
    val playback: StateFlow<Playback?> = _playback.asStateFlow()

    var player: ExoPlayer? = null; private set
    var lastPlayed: String? = null       // where the page puts the focus when the player closes
    val open = MutableStateFlow<String?>(null) // series whose episodes are on the page
    private var queue: List<Video> = emptyList()
    private var series: Title? = null
    private val listFile = File(ctx.filesDir, "videos.json")
    private val coverDir = File(ctx.cacheDir, "capas")

    suspend fun refresh() {
        if (code().isEmpty()) { _view.value = LibraryView(LibraryState.NO_CODE); return }
        val had = _view.value
        if (had.state != LibraryState.READY && had.state != LibraryState.NO_FOLDER)
            _view.value = _remembered() ?: LibraryView(LibraryState.SEARCHING)
        _view.value = try {
            val l = withContext(Dispatchers.IO) {
                val text = client.list()
                client.parse(text).also { if (it.videos.isNotEmpty()) runCatching { listFile.writeText(text) } }
            }
            LibraryView(if (l.videos.isEmpty()) LibraryState.NO_FOLDER else LibraryState.READY, l.name, l.videos, false, l.hear, l.turn)
        } catch (_: WrongCode) {
            LibraryView(LibraryState.WRONG_CODE)
        } catch (e: Exception) {
            if (e !is IOException && e !is org.json.JSONException) throw e
            Log.w(TAG, "list: ${e.message}")
            _remembered() ?: LibraryView(LibraryState.NOT_FOUND)
        }
    }

    // shown at once while the computer is looked for
    private suspend fun _remembered(): LibraryView? = withContext(Dispatchers.IO) {
        runCatching { client.parse(listFile.readText()) }.getOrNull()?.takeIf { it.videos.isNotEmpty() }
            ?.let { LibraryView(LibraryState.READY, it.name, it.videos, offline = true, it.hear, it.turn) }
    }

    // MARK: covers

    private val covers = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val loading = Semaphore(3)

    fun cachedCover(v: Video): Bitmap? = covers.get(v.id + v.stamp)

    // null when there is none
    suspend fun cover(v: Video): Bitmap? = cachedCover(v) ?: loading.withPermit {
        withContext(Dispatchers.IO) {
            try {
                val d = _coverFile(v)
                BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
                    ?.also { covers.put(v.id + v.stamp, it) }
            } catch (_: IOException) { null }
        }
    }

    @Throws(IOException::class)
    private fun _coverFile(v: Video): ByteArray {
        val file = File(coverDir, "${v.id}-${v.stamp}.jpg")
        return if (file.exists()) file.readBytes() else client.cover(v.id).also { d ->
            runCatching { coverDir.mkdirs(); _trimCovers(); file.writeBytes(d) }
        }
    }

    // for the phone; never from the main thread
    fun coverBytes(v: Video): ByteArray? = try { _coverFile(v) } catch (_: IOException) { null }

    private fun _trimCovers() {
        val all = coverDir.listFiles().orEmpty()
        if (all.size >= KEEP) all.sortedBy { it.lastModified() }.take(KEEP / 5).forEach { it.delete() }
    }

    // MARK: what the series are about

    private val _about = MutableStateFlow<Map<String, About>>(emptyMap())
    val about: StateFlow<Map<String, About>> = _about.asStateFlow()     // by name of the series
    private val asked = HashSet<String>()
    private val aboutDir = File(ctx.filesDir, "sinopses")
    private fun _file(name: String) = Titles.same(name).replace(' ', '-').take(80)

    // from last time at once, then from the computer, and again while it is still translating
    suspend fun lookUp(name: String, lang: String) {
        val file = File(aboutDir, _file(name) + ".json")
        if (name !in _about.value) withContext(Dispatchers.IO) { runCatching { About.parse(file.readText()) }.getOrNull() }?.let { _about.value += name to it }
        if (!asked.add(name)) return
        var done = false
        try {
            repeat(60) {
                val new = withContext(Dispatchers.IO) {
                    val text = client.about(name, lang)
                    About.parse(text)?.also { runCatching { aboutDir.mkdirs(); file.writeText(text) } }
                }
                if (new != null) _about.value += name to new
                if (new?.more != true) { done = true; return }
                delay(4_000)
            }
        } catch (e: Exception) {
            if (e !is IOException && e !is org.json.JSONException) throw e
            Log.w(TAG, "about: ${e.message}")
        } finally { if (!done) asked.remove(name) }
    }

    @Throws(IOException::class)
    private fun _artFile(name: String): ByteArray {
        val file = File(coverDir, "arte-${_file(name)}.jpg")
        return if (file.exists()) file.readBytes() else client.art(name).also { d -> runCatching { coverDir.mkdirs(); file.writeBytes(d) } }
    }

    // for the phone; never from the main thread
    fun artBytes(name: String): ByteArray? = try { _artFile(name) } catch (_: IOException) { null }

    suspend fun art(name: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val d = _artFile(name)
            BitmapFactory.decodeByteArray(d, 0, d.size)
        } catch (_: IOException) { null }
    }

    // MARK: playing

    // an episode goes on to the next by itself. a film ends there: the others in its folder are
    // different titles, reached only by asking for them
    fun play(v: Video, fromStart: Boolean = false) {
        stop()
        val titles = _view.value.titles
        series = titles.firstOrNull { t -> t.series && t.episodes.any { it.video.id == v.id } }
        queue = (series?.videos ?: titles.filter { !it.series }.map { it.episodes[0].video }.filter { it.folder == v.folder }).ifEmpty { listOf(v) }
        val start = queue.indexOfFirst { it.id == v.id }.coerceAtLeast(0)
        val p = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(LibrarySource.Factory(client)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setPauseAtEndOfMediaItems(series == null)
            .build()
        player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(chosen.getString("audio", null) ?: _mine()).setSelectUndeterminedTextLanguage(true).build()
        _words.value = null
        _fileSubs(p)
        p.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                _show(p.currentMediaItemIndex)
                // a track picked by hand belongs to the video before; its language goes on
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
                // the first one was given its place already
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) _resume(p)
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (old.mediaItemIndex == new.mediaItemIndex) return
                val left = queue.getOrNull(old.mediaItemIndex) ?: return
                // reached by playing to the end, or left half way
                val ended = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                _save(left.id, old.positionMs, if (ended) old.positionMs else durations[left.id] ?: left.ms)
            }
            override fun onEvents(player: Player, events: Player.Events) {
                val id = queue.getOrNull(p.currentMediaItemIndex)?.id ?: return
                if (p.duration > 0) durations[id] = p.duration
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) stop() }
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) stop()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) save() }
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "play: ${error.errorCodeName}", error)
                val net = error.errorCode in 2000..2999 && error.errorCode != PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                _trouble(if (net) Trouble.CONNECTION else Trouble.UNREADABLE)
            }
            override fun onTracksChanged(tracks: Tracks) {
                _fileSubs(p)
                if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) _trouble(Trouble.NO_SOUND)
            }
        })
        p.setMediaItems(queue.map(::_item), start, if (fromStart) 0 else _place(v.id))
        _show(start)
        p.playWhenReady = true
        p.prepare()
    }

    private val durations = HashMap<String, Long>()

    private fun _place(id: String) = _progress.value[id]?.takeIf { it.started }?.posMs ?: 0L

    private fun _resume(p: ExoPlayer) {
        val at = _place(queue.getOrNull(p.currentMediaItemIndex)?.id ?: return)
        if (at > 0) p.seekTo(at)
    }

    private fun _show(i: Int) {
        val v = queue.getOrNull(i) ?: return
        lastPlayed = v.id
        if (_playback.value?.video?.id != v.id) _playback.value = Playback(v, if (series != null) queue.getOrNull(i + 1) else null, series?.name)
    }

    private fun _trouble(t: Trouble) { _playback.value = _playback.value?.copy(trouble = t) }

    private fun _item(v: Video) = MediaItem.Builder()
        .setMediaId(v.id).setUri("castpro://video/${v.id}")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(v.title).build())
        .setSubtitleConfigurations(v.subs.mapIndexed { i, s ->
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse("castpro://sub/${v.id}/$i"))
                .setMimeType(if (s.type == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                .setLabel(s.name).setLanguage(_suffix(v, s)).setSelectionFlags(if (i == 0) C.SELECTION_FLAG_DEFAULT else 0).build()
        }).build()

    fun next() { player?.let { if (it.hasNextMediaItem()) { it.seekToNextMediaItem(); _wake(it) } } }

    // back to the beginning first, as every player does
    fun previous() {
        val p = player ?: return
        if (p.currentPosition > 5_000 || !p.hasPreviousMediaItem()) p.seekTo(0) else p.seekToPreviousMediaItem()
        _wake(p)
    }

    fun seekBy(ms: Long) {
        val p = player ?: return
        val end = if (p.duration > 0) p.duration - 1_000 else Long.MAX_VALUE
        p.seekTo((p.currentPosition + ms).coerceIn(0, maxOf(end, 0)))
    }

    fun pause() { player?.pause() }

    fun toggle() {
        val p = player ?: return
        if (p.playerError != null) { _wake(p); return }
        p.playWhenReady = !p.playWhenReady
    }

    // after an error the player stays idle until told to go on
    private fun _wake(p: ExoPlayer) {
        if (p.playbackState == Player.STATE_IDLE) { _playback.value = _playback.value?.copy(trouble = null); p.prepare() }
        p.play()
    }

    // MARK: subtitles and sound tracks

    private val chosen = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)
    private val _subs = MutableStateFlow(chosen.getString("subs", null) ?: Subs.AUTO)
    val subs: StateFlow<String> = _subs.asStateFlow()               // see Subs
    private val _words = MutableStateFlow<Words?>(null)
    val words: StateFlow<Words?> = _words.asStateFlow()

    // the app may be in another language than the TV
    private fun _mine() = ctx.withAppLanguage().resources.configuration.locales[0].language

    // film.en.srt
    private fun _suffix(v: Video, s: Subtitle) = s.name.substringAfterLast('.', "").takeIf { it.length in 2..5 && s.name.length > it.length + 1 && Regex("[A-Za-z]{2,3}(-[A-Za-z]{2})?").matches(it) }

    private fun _tracks(type: Int): List<TrackChoice> = player?.currentTracks?.groups.orEmpty().filter { it.type == type }.flatMapIndexed { g, t ->
        List(t.length) { i -> t.getTrackFormat(i).let { f -> TrackChoice(f.language, f.label, t.isTrackSelected(i), g, i, t.isTrackSupported(i)) } }
    }
    fun texts() = _tracks(C.TRACK_TYPE_TEXT)
    fun sounds() = _tracks(C.TRACK_TYPE_AUDIO)
    private fun _heard(): Pair<Int, String?> = sounds().withIndex().firstOrNull { it.value.on }.let { (it?.index ?: 0) to it?.value?.lang }

    // the one that came with the video. nothing chosen: only when the voices are not in the viewer's language
    private fun _fileSubs(p: ExoPlayer) {
        val s = _subs.value
        val lang = Subs.fileLang(s) ?: _mine().takeIf { s == Subs.AUTO && !sameLanguage(_heard().second, it) }
        val new = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, lang == null).setPreferredTextLanguage(lang?.ifEmpty { null }).build()
        if (new != p.trackSelectionParameters) p.trackSelectionParameters = new
    }

    private fun _pick(type: Int, t: TrackChoice) {
        val p = player ?: return
        val g = p.currentTracks.groups.filter { it.type == type }.getOrNull(t.group) ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, t.index)).build()
    }

    fun setSubs(s: String) {
        if (s != Subs.OFF) lastSubs = s
        _subs.value = s
        chosen.edit().putString("subs", s).apply()
        _words.value = null
        player?.let { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
            _fileSubs(p)
        }
    }

    fun setSubs(t: TrackChoice) { setSubs(Subs.file(t.lang.orEmpty())); _pick(C.TRACK_TYPE_TEXT, t) }

    fun setSound(t: TrackChoice) {
        t.lang?.let { chosen.edit().putString("audio", it).apply() }
        player?.let { p -> p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(t.lang ?: _mine()).build() }
        _pick(C.TRACK_TYPE_AUDIO, t)
    }

    // the language to listen for, as the computer calls it; null when it cannot
    private fun _hears(): String? {
        val lang = _heard().second?.takeIf { it != C.LANGUAGE_UNDETERMINED } ?: _mine()
        val all = _view.value.hear.filter { sameLanguage(it, lang) }
        return all.firstOrNull { it == "pt-BR" || it == "en-US" } ?: all.firstOrNull()
    }
    fun canHear() = _hears() != null

    // languages this video has neither voices nor subtitles in, but the computer can translate to
    fun translations(): List<String> {
        val voice = _heard().second ?: _mine()
        val has = texts().mapNotNull { it.lang }
        return _view.value.turn.filter { (from, to) ->
            !sameLanguage(to, voice) && has.none { sameLanguage(it, to) } && (has.any { sameLanguage(it, from) } || (sameLanguage(voice, from) && canHear()))
        }.map { it.second }.distinct()
    }

    // asks for the subtitles the computer writes, until it has them all
    suspend fun follow(v: Video) {
        val s = _subs.value
        val to = Subs.toLang(s)
        if (s != Subs.SAID && to == null) return
        var w = Words()
        _words.value = w
        val (track, voice) = _heard()
        val lang = _hears() ?: voice?.takeIf { to != null }?.let { Locale.forLanguageTag(it).language }
        if (lang == null) { _words.value = Words(WordsState.LANGUAGE); return }
        var tries = 0
        while (w.state == WordsState.WORKING) {
            try {
                w = withContext(Dispatchers.IO) { w.plus(client.words(v.id, track, lang, to, w.lines.size)) }
                tries = 0
                _words.value = w
                if (w.state == WordsState.WORKING) delay(300)
            } catch (e: Exception) {
                if (e !is IOException && e !is org.json.JSONException) throw e
                Log.w(TAG, "words: ${e.message}")
                if (++tries == 4) { _words.value = w.copy(state = WordsState.FAILED); return }
                delay(2_000)
            }
        }
    }

    private var lastSubs = Subs.AUTO

    // on and off with one key, for the phone
    fun toggleSubtitles() {
        val on = _subs.value.startsWith("said") || _subs.value.startsWith("to:") || texts().any { it.on }
        if (on) setSubs(Subs.OFF)
        else if (lastSubs != Subs.AUTO) setSubs(lastSubs)
        else texts().let { all -> all.firstOrNull { sameLanguage(it.lang, _mine()) } ?: all.firstOrNull() }?.let(::setSubs) ?: if (canHear()) setSubs(Subs.SAID) else Unit
    }

    fun stop() {
        save()
        player?.release()
        player = null
        _playback.value = null
    }

    // MARK: where each video was left

    fun save() {
        val p = player ?: return
        val v = queue.getOrNull(p.currentMediaItemIndex) ?: return
        val dur = durations[v.id] ?: return // never opened: keep what is known
        _save(v.id, if (p.playbackState == Player.STATE_ENDED) dur else p.currentPosition, dur)
    }

    private fun _save(id: String, pos: Long, dur: Long) {
        if (dur <= 0) return
        val new = _progress.value + (id to Progress(pos, dur, System.currentTimeMillis()))
        // old ones go, or the file would grow for ever
        val drop = if (new.size > KEEP) new.entries.sortedBy { it.value.at }.take(new.size - KEEP).map { it.key } else emptyList()
        _progress.value = new - drop.toSet()
        saved.edit().putString(id, JSONObject().put("p", pos).put("d", dur).put("t", new.getValue(id).at).toString())
            .apply { drop.forEach(::remove) }.apply()
    }

    private fun _load(): Map<String, Progress> = saved.all.mapNotNull { (k, v) ->
        runCatching { JSONObject(v as String).let { k to Progress(it.getLong("p"), it.getLong("d"), it.getLong("t")) } }.getOrNull()
    }.toMap()

    private companion object { const val TAG = "Library"; const val KEEP = 500 }
}
