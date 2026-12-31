package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.lerp
import io.github.jqssun.airplay.library.Episode
import io.github.jqssun.airplay.library.LibraryView
import io.github.jqssun.airplay.library.Title
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.library.Library
import io.github.jqssun.airplay.library.LibraryState
import io.github.jqssun.airplay.library.Progress
import io.github.jqssun.airplay.library.Trouble
import io.github.jqssun.airplay.library.Subs
import io.github.jqssun.airplay.library.TrackChoice
import io.github.jqssun.airplay.library.WordsState
import io.github.jqssun.airplay.library.sameLanguage
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.ui.input.pointer.pointerInput
import io.github.jqssun.airplay.library.Video
import io.github.jqssun.airplay.library.continueWatching
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryPage(viewModel: MainViewModel) {
    val lib = viewModel.library
    val view by lib.view.collectAsState()
    val code by viewModel.pref(Prefs.CAPTIONS_CODE).collectAsState()
    LaunchedEffect(code) {
        while (true) {
            lib.refresh()
            // the computer may be opened, or files added, while the page is on screen
            when (lib.view.value.state) {
                LibraryState.NO_CODE, LibraryState.WRONG_CODE -> break
                LibraryState.READY -> delay(if (lib.view.value.offline) 3_000 else 20_000)
                else -> delay(3_000)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        when (view.state) {
            LibraryState.READY -> Browse(lib, view)
            LibraryState.NO_CODE, LibraryState.WRONG_CODE -> CodeEntry(view.state == LibraryState.WRONG_CODE) { viewModel.set(Prefs.CAPTIONS_CODE, it) }
            LibraryState.SEARCHING -> Notice(R.string.library_searching, null, busy = true)
            LibraryState.NOT_FOUND -> Notice(R.string.library_not_found, R.string.library_not_found_desc, busy = true)
            LibraryState.NO_FOLDER -> Notice(R.string.library_no_folder, R.string.library_no_folder_desc)
        }
    }
}

@Composable
private fun Notice(title: Int, desc: Int?, busy: Boolean = false) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        if (busy) CircularProgressIndicator(color = p.accent) else Icon(Icons.Default.Movie, null, Modifier.size(48.dp), tint = p.muted)
        Spacer(Modifier.height(18.dp))
        Text(stringResource(title), color = p.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        if (desc != null) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(desc), color = p.muted, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 470.dp))
        }
    }
}

// a remote has no digits: big keys instead of the system keyboard
@Composable
private fun CodeEntry(wrong: Boolean, onDone: (String) -> Unit) {
    val p = LocalPalette.current
    var typed by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(start = 26.dp, end = 22.dp, top = 22.dp)) {
        PageTitle(stringResource(R.string.library_title))
        Text(stringResource(R.string.library_setup), color = p.text, fontSize = 15.sp, lineHeight = 24.sp)
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(6) { i ->
                Box(Modifier.size(44.dp, 54.dp).clip(RoundedCornerShape(12.dp)).background(p.surface2), Alignment.Center) {
                    Text(typed.getOrNull(i)?.toString() ?: "", color = p.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(if (wrong && typed.isEmpty()) stringResource(R.string.library_wrong_code) else "", color = p.danger, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
        val key = RoundedCornerShape(14.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in '0'..'9') Box(
                Modifier.size(46.dp).tvClick(key) {
                    if (typed.length < 6) typed += d
                    if (typed.length == 6) { onDone(typed); typed = "" }
                }.background(p.surface2), Alignment.Center
            ) { Text("$d", color = p.text, fontSize = 20.sp) }
            Box(Modifier.size(46.dp).tvClick(key) { typed = typed.dropLast(1) }.background(p.surface2), Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.library_erase), Modifier.size(20.dp), tint = p.text)
            }
        }
    }
}

@Composable
private fun Browse(lib: Library, view: LibraryView) {
    val progress by lib.progress.collectAsState()
    val open by lib.open.collectAsState()
    val series = view.titles.firstOrNull { it.key == open && it.series }
    if (series != null) SeriesPage(lib, series, progress) else Shelves(lib, view, progress)
}

private class Card(val title: Title, val ep: Episode, val going: Boolean)

@Composable
internal fun epLabel(t: Title, e: Episode): String = when {
    !t.series -> ""
    e.season != null -> stringResource(R.string.library_season_ep, e.season, e.number ?: 1)
    else -> stringResource(R.string.library_ep, e.number ?: 1)
}

@Composable
private fun Shelves(lib: Library, view: LibraryView, progress: Map<String, Progress>) {
    val p = LocalPalette.current
    val titles = view.titles
    val rows = remember(view, progress) {
        val byId = titles.flatMap { t -> t.episodes.map { it.video.id to (t to it) } }.toMap()
        listOf(
            R.string.library_continue to continueWatching(titles.map { it.videos }, progress, 12).map { v -> byId.getValue(v.id).let { Card(it.first, it.second, true) } },
            R.string.library_series to titles.filter { it.series }.map { Card(it, it.episodes[0], false) },
            R.string.library_films to titles.filter { !it.series }.map { Card(it, it.episodes[0], false) },
        ).filter { it.second.isNotEmpty() }
    }
    // coming back from the player or a series: to the title that was on
    val target = remember {
        val id = lib.lastPlayed
        lib.lastPlayed = null
        rows.indices.firstNotNullOfOrNull { r ->
            rows[r].second.indexOfFirst { c -> id != null && c.title.videos.any { it.id == id } }.takeIf { it >= 0 }?.let { r to it }
        }
    }
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (target != null) back.requestFocusUntilLanded(attempts = 30) }
    var shown by remember { mutableStateOf<Card?>(null) }
    val top = shown ?: rows.getOrNull(target?.first ?: 0)?.second?.getOrNull(target?.second ?: 0) ?: return

    Column(Modifier.fillMaxSize()) {
        Feature(lib, top, progress[top.ep.video.id], view)
        LazyColumn(state = rememberLazyListState(target?.first ?: 0), contentPadding = PaddingValues(bottom = 26.dp)) {
            itemsIndexed(rows, key = { _, r -> r.first }) { r, (name, cards) ->
                Text(stringResource(name), color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 26.dp, top = 6.dp))
                LazyRow(
                    state = rememberLazyListState(if (r == target?.first) target.second else 0),
                    contentPadding = PaddingValues(start = 26.dp, end = 30.dp, top = 10.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(cards, key = { _, c -> c.title.key }) { i, c ->
                        Cover(lib, c, progress[c.ep.video.id], Modifier.then(if (r to i == target) Modifier.focusRequester(back) else Modifier), { shown = c }) {
                            if (c.title.series && !c.going) lib.open.value = c.title.key else lib.play(c.ep.video)
                        }
                    }
                }
            }
        }
    }
}

// what the focus is on, large, with its picture melting into the page
@Composable
private fun Feature(lib: Library, c: Card, at: Progress?, view: LibraryView) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(196.dp)) {
        Crossfade(c.ep.video, Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(16f / 8.4f), tween(350), label = "feature") { v ->
            val image = rememberCover(lib, v)
            val soft by produceState<Bitmap?>(null, image) { value = image?.let { withContext(Dispatchers.Default) { melted(it, 640, 336, 0.55f, 0.45f) } } }
            soft?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 26.dp).fillMaxWidth(0.52f)) {
            Text(c.title.name, color = p.text, fontSize = 29.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(7.dp))
            val v = c.ep.video
            val facts = listOfNotNull(
                if (c.title.series) if (c.going) listOf(epLabel(c.title, c.ep), c.ep.name).filter { it.isNotEmpty() }.joinToString(" · ")
                    else stringResource(R.string.library_episodes, c.title.episodes.size) else null,
                if (at?.started == true) stringResource(R.string.library_left, formatVideoTime(at.durMs - at.posMs))
                    else if (v.ms > 0 && (c.going || !c.title.series)) formatVideoTime(v.ms) else null)
            Text(facts.joinToString("  ·  "), color = p.text.copy(alpha = 0.85f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (at?.started == true) { Spacer(Modifier.height(10.dp)); Bar(at.fraction, Modifier.width(210.dp).height(5.dp)) }
            Spacer(Modifier.height(10.dp))
            val summary = lib.about.collectAsState().value[c.title.name]?.summary.orEmpty()
            val lang = LocalConfiguration.current.locales[0].language
            if (c.title.series) LaunchedEffect(c.title.key) { delay(400); lib.lookUp(c.title.name, lang) }
            if (summary.isNotEmpty() && !view.offline) Text(summary, color = p.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            else Text(if (view.offline) stringResource(R.string.library_offline) else view.name, color = if (view.offline) p.accent else p.muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2)
        }
    }
}

@Composable
internal fun Bar(f: Float, modifier: Modifier) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.28f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(Brush.horizontalGradient(listOf(p.accent, lerp(p.accent, Color.White, 0.45f)))))
    }
}

@Composable
internal fun rememberCover(lib: Library, v: Video): Bitmap? =
    produceState<Bitmap?>(lib.cachedCover(v), v.id, v.stamp) { value = lib.cachedCover(v) ?: lib.cover(v) }.value

@Composable
internal fun Picture(lib: Library, v: Video, at: Progress?, modifier: Modifier) {
    val p = LocalPalette.current
    Box(modifier.background(Brush.linearGradient(listOf(lerp(p.surface2, p.accent, 0.30f), p.surface2, p.surface)))) {
        val b = rememberCover(lib, v)
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.Movie, null, Modifier.size(34.dp).align(Alignment.Center), tint = p.muted)
        // light falling on the upper edge, shade below: the picture reads as a raised tile
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(0f to Color.White.copy(alpha = 0.30f), 0.32f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.60f))))
        if (at?.done == true) Icon(Icons.Default.CheckCircle, stringResource(R.string.library_watched), Modifier.align(Alignment.TopEnd).padding(7.dp).size(18.dp), tint = Color.White)
        if (at?.started == true) Bar(at.fraction, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp).height(4.dp))
    }
}

private val COVER_W = 178.dp

@Composable
private fun Cover(lib: Library, c: Card, at: Progress?, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    val pile = c.title.series && !c.going
    Column(Modifier.width(COVER_W)) {
        Box(Modifier.fillMaxWidth()) {
            // a series is a pile of tiles
            if (pile) for (k in 2 downTo 1) Box(Modifier.matchParentSize().padding(horizontal = (9 * k).dp).offset(y = (-5 * k).dp).clip(shape)
                .background(lerp(p.surface2, p.accent, 0.42f - 0.14f * k)))
            Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).tvClick(shape, lift = true, onFocus = onFocus, onClick = onClick)) {
                Picture(lib, c.ep.video, at.takeIf { !pile }, Modifier.fillMaxSize())
                val tag = when {
                    pile -> stringResource(R.string.library_episodes, c.title.episodes.size)
                    c.title.series -> epLabel(c.title, c.ep)
                    c.ep.video.ms > 0 && at?.started != true -> formatVideoTime(c.ep.video.ms)
                    else -> ""
                }
                if (tag.isNotEmpty()) Text(tag, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.TopStart).padding(7.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.66f)).padding(horizontal = 6.dp, vertical = 1.dp))
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(c.title.name, color = p.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

// OK pauses, left and right move 10 s, fast forward and rewind change the video, down or menu opens subtitles and sound
@OptIn(UnstableApi::class)
@Composable
internal fun LibraryPlayer(lib: Library) {
    val now = lib.playback.collectAsState().value ?: return
    val player = lib.player ?: return
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var wanted by remember(player) { mutableStateOf(player.playWhenReady) }
    var loading by remember(player) { mutableStateOf(true) }
    var size by remember(player) { mutableStateOf(player.videoSize) }
    var cues by remember(player) { mutableStateOf("") }
    var pos by remember(player) { mutableLongStateOf(0L) }
    var dur by remember(player) { mutableLongStateOf(0L) }
    var seekTo by remember(player) { mutableStateOf<Long?>(null) }
    var tick by remember(player) { mutableIntStateOf(0) }     // any key shows the controls again
    var controls by remember(player) { mutableStateOf(true) }
    var panel by remember(player) { mutableStateOf(false) }
    val subs by lib.subs.collectAsState()
    val words by lib.words.collectAsState()
    var sound by remember(player) { mutableStateOf<String?>(null) } // which voices are on; null until known

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                playing = p.isPlaying; wanted = p.playWhenReady
                loading = p.playbackState == Player.STATE_BUFFERING
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                sound = lib.sounds().withIndex().firstOrNull { it.value.on }?.let { "${it.index} ${it.value.lang}" } ?: if (tracks.isEmpty) null else "none"
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) { size = videoSize }
            override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues.mapNotNull { it.text?.toString()?.trim() }.joinToString("\n") }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player) {
        var n = 0
        while (true) {
            pos = player.currentPosition; dur = maxOf(player.duration, 0)
            if (++n % 40 == 0 && player.isPlaying) lib.save() // a power cut must not lose the place
            delay(if (lib.words.value != null) 100 else 250)
        }
    }
    LaunchedEffect(now.video.id, subs, sound) { if (sound != null) lib.follow(now.video) }
    var wordsNote by remember(player) { mutableStateOf<Int?>(null) }
    LaunchedEffect(words?.state, words?.lines?.isEmpty()) {
        wordsNote = when (words?.state) {
            WordsState.WORKING -> R.string.subs_writing.takeIf { words?.lines.isNullOrEmpty() }
            WordsState.LANGUAGE -> R.string.subs_no_language
            WordsState.FAILED -> R.string.subs_failed
            else -> null
        }
        if (words?.state != WordsState.WORKING) { delay(6_000); wordsNote = null }
    }
    // several presses make one jump: each one would fetch from the computer again
    LaunchedEffect(seekTo) {
        val to = seekTo ?: return@LaunchedEffect
        delay(350)
        player.seekTo(to); pos = to; seekTo = null
    }
    LaunchedEffect(now.video.id) { tick++; seekTo = null }
    LaunchedEffect(tick, wanted, seekTo == null) {
        controls = true
        if (wanted && seekTo == null) { delay(4_000); controls = false }
    }
    val screen = LocalView.current
    DisposableEffect(playing) { screen.keepScreenOn = playing; onDispose { screen.keepScreenOn = false } }
    BackHandler { lib.stop() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(panel) { if (!panel) focus.requestFocusUntilLanded(attempts = 30) }

    fun jump(ms: Long) {
        if (dur > 0) seekTo = ((seekTo ?: player.currentPosition) + ms).coerceIn(0, maxOf(dur - 1_000, 0))
        tick++
    }
    fun key(e: KeyEvent): Boolean {
        if (panel) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (first) { lib.toggle(); tick++ }
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) { if (!player.playWhenReady || player.playerError != null) lib.toggle(); tick++ }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) { player.pause(); tick++ }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> if (first) { lib.next(); tick++ }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (first) { lib.previous(); tick++ }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down && e.repeatCount % 4 == 0) jump(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && e.repeatCount % 4 == 0) jump(10_000)
            KeyEvent.KEYCODE_DPAD_UP -> if (first) tick++
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CAPTIONS -> if (first) panel = true
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first) lib.stop()
            else -> return false
        }
        return true
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).focusable().onPreviewKeyEvent { key(it.nativeKeyEvent) },
        Alignment.Center
    ) {
        val aspect = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16f / 9f
        key(player) { VideoSurfaceView({ player.setVideoSurface(it) }, { player.clearVideoSurface(it) }, aspect) }

        val shade = Color.Black.copy(alpha = 0.72f)
        val say = if (words != null) words!!.at(pos) else cues
        if (say.isNotEmpty()) Text(
            say, Modifier.align(Alignment.BottomCenter).padding(bottom = if (controls) 118.dp else 36.dp)
                .clip(RoundedCornerShape(8.dp)).background(shade).padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 640.dp),
            color = Color.White, fontSize = 24.sp, lineHeight = 31.sp, textAlign = TextAlign.Center
        )

        val trouble = now.trouble
        when {
            trouble != null && trouble != Trouble.NO_SOUND -> Text(
                stringResource(if (trouble == Trouble.CONNECTION) R.string.player_no_connection else R.string.player_unreadable),
                Modifier.clip(RoundedCornerShape(16.dp)).background(shade).padding(26.dp, 20.dp),
                color = Color.White, fontSize = 18.sp, lineHeight = 26.sp, textAlign = TextAlign.Center
            )
            loading -> CircularProgressIndicator(Modifier.size(56.dp), color = Color.White)
            !wanted -> Icon(Icons.Default.Pause, null, Modifier.size(84.dp).clip(RoundedCornerShape(42.dp)).background(shade).padding(18.dp), tint = Color.White)
        }

        val note = wordsNote ?: R.string.player_no_sound.takeIf { trouble == Trouble.NO_SOUND && controls }
        if (note != null) Text(stringResource(note), Modifier.align(Alignment.TopEnd).padding(30.dp).clip(RoundedCornerShape(12.dp))
            .background(shade).padding(horizontal = 16.dp, vertical = 9.dp), color = Color.White, fontSize = 15.sp)

        val at = seekTo ?: pos
        val left = dur - at
        val upNext = now.next?.takeIf { dur > 60_000 && left in 0..UP_NEXT_MS }
        if (upNext != null && !controls) Column(
            Modifier.align(Alignment.BottomEnd).padding(30.dp).widthIn(max = 340.dp).clip(RoundedCornerShape(16.dp)).background(shade).padding(18.dp, 12.dp)
        ) {
            Text(stringResource(R.string.player_up_next, (left / 1000).toInt() + 1), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
            Text(upNext.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        AnimatedVisibility(controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                    .padding(start = 36.dp, end = 36.dp, top = 34.dp, bottom = 22.dp)
            ) {
                now.series?.let { Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1) }
                Text(now.video.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatVideoTime(at), color = Color.White, fontSize = 14.sp)
                    Box(Modifier.weight(1f).padding(horizontal = 14.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(if (dur > 0) (at.toFloat() / dur).coerceIn(0f, 1f) else 0f).background(LocalPalette.current.accent))
                    }
                    Text(formatVideoTime(dur), color = Color.White, fontSize = 14.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.14f))))
                            .pointerInput(Unit) { detectTapGestures { panel = true } }.padding(horizontal = 13.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ClosedCaption, null, Modifier.size(18.dp), tint = Color.White)
                        Text("  " + stringResource(R.string.player_choose) + "  ▼", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(R.string.player_keys), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    now.next?.let {
                        Text(stringResource(R.string.player_next, it.title), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 330.dp))
                    }
                }
            }
        }
        if (panel) PlayerPanel(lib, subs) { panel = false; tick++ }
    }
}

@Composable
private fun languageName(tag: String): String {
    val here = LocalConfiguration.current.locales[0]
    return java.util.Locale.forLanguageTag(tag).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
}

// what to read and what to hear
@Composable
private fun PlayerPanel(lib: Library, subs: String, onClose: () -> Unit) {
    val texts = remember { lib.texts().filter { it.plays } }
    val sounds = remember { lib.sounds().filter { it.plays } }
    // two tracks may share a language: then what sets them apart is shown too
    @Composable fun name(t: TrackChoice, all: List<TrackChoice>): String {
        val l = t.lang?.takeIf { it != "und" }?.let { languageName(it) } ?: return t.label ?: stringResource(R.string.subs_unknown)
        return if (all.count { sameLanguage(it.lang, t.lang) } > 1 && t.label != null) "$l (${t.label})" else l
    }
    val made = subs == Subs.SAID || Subs.toLang(subs) != null
    val read = buildList {
        add(Choice(stringResource(R.string.subs_none), !made && texts.none { it.on }) { lib.setSubs(Subs.OFF); onClose() })
        if (lib.canHear()) add(Choice(stringResource(R.string.subs_said), subs == Subs.SAID, stringResource(R.string.subs_said_note)) { lib.setSubs(Subs.SAID); onClose() })
        texts.forEach { t -> add(Choice(name(t, texts), !made && t.on, stringResource(R.string.subs_file_note)) { lib.setSubs(t); onClose() }) }
        lib.translations().forEach { l -> add(Choice(languageName(l), subs == Subs.to(l), stringResource(R.string.subs_to_note)) { lib.setSubs(Subs.to(l)); onClose() }) }
    }
    val hear = if (sounds.size < 2) emptyList() else listOf(ChoiceGroup(stringResource(R.string.player_sound), sounds.map { t -> Choice(name(t, sounds), t.on) { lib.setSound(t); onClose() } }))
    ChoicePanel(listOf(ChoiceGroup(stringResource(R.string.section_captions), read)) + hear, Alignment.CenterEnd, onClose)
}

private const val UP_NEXT_MS = 15_000L
