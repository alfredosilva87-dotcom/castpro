package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.library.Library
import io.github.jqssun.airplay.library.Progress
import io.github.jqssun.airplay.library.Title
import io.github.jqssun.airplay.library.continueWatching
import io.github.jqssun.airplay.ui.theme.LocalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EDGE = 44.dp
private val OUT = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/*
 * One series on one screen, nothing to scroll down to: its picture melting into the page, what
 * it is about, and the episodes in a row below. With an episode in focus, the words above are
 * about that episode. Only alpha, position and scale ever move: the Fire TV can do no more.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SeriesPage(lib: Library, t: Title, progress: Map<String, Progress>) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    BackHandler { lib.lastPlayed = t.episodes[0].video.id; lib.open.value = null }
    val lang = LocalConfiguration.current.locales[0].language
    LaunchedEffect(t.key) { lib.lookUp(t.name, lang) }
    val about = lib.about.collectAsState().value[t.name]
    val infos = remember(about, t) { about?.match(t.episodes) ?: t.episodes.map { null } }

    // back from the player: to the episode that was on
    val target = remember { lib.lastPlayed?.let { id -> t.episodes.indexOfFirst { it.video.id == id } }?.takeIf { it >= 0 }.also { lib.lastPlayed = null } }
    // the one to go on with, or the first
    val next = remember(t, progress) { continueWatching(listOf(t.videos), progress).firstOrNull()?.let { v -> t.episodes.indexOfFirst { it.video.id == v.id } } }
    val resume = next ?: 0
    var entry by remember { mutableIntStateOf(target ?: resume) }   // where Down lands
    var on by remember { mutableStateOf(target) }                    // the episode in focus
    var whole by remember { mutableStateOf(false) }                  // all of the synopsis
    val row = rememberLazyListState(entry)
    val rowFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val seasonFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { (if (target != null) rowFocus else playFocus).requestFocusUntilLanded(attempts = 30) }

    // everything arrives once, a little after one another
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(900, easing = LinearEasing)) }
    fun Modifier.arrive(delay: Float, dx: Float = 0f, dy: Float = 22f) = graphicsLayer {
        val k = OUT.transform(((enter.value - delay) / 0.55f).coerceIn(0f, 1f))
        alpha = k; translationX = (1 - k) * dx * density; translationY = (1 - k) * dy * density
    }
    fun toRow() { scope.launch { row.scrollToItem(entry); rowFocus.requestFocusUntilLanded(attempts = 10) } }
    fun Modifier.keys(down: (() -> Unit)? = null, up: (() -> Unit)? = null) = onPreviewKeyEvent {
        val e = it.nativeKeyEvent
        val go = when (e.keyCode) { KeyEvent.KEYCODE_DPAD_DOWN -> down; KeyEvent.KEYCODE_DPAD_UP -> up; else -> null }
        if (go != null && e.action == KeyEvent.ACTION_DOWN) go()
        go != null
    }
    val seasons = remember(t) { t.episodes.map { it.season ?: 1 }.distinct() }

    Box(Modifier.fillMaxSize()) {
        // the picture: the series' own when there is one, else a frame of the episode to go on with
        val art by produceState<Bitmap?>(null, about?.art, resume) {
            val b = (if (about?.art == true) lib.art(t.name) else null) ?: lib.cover(t.episodes[resume].video)
            if (b != null) value = withContext(Dispatchers.Default) { melted(b, 1280, 720, 0.62f, 0.50f) }
        }
        val seen = remember { Animatable(0f) }
        LaunchedEffect(art != null) { if (art != null) seen.animateTo(1f, tween(1400, easing = OUT)) }
        val shade by animateFloatAsState(if (whole && on == null) 0.30f else 1f, tween(350), label = "shade") // long text needs a calm ground
        art?.let {
            Image(it.asImageBitmap(), null, Modifier.align(Alignment.TopEnd).width(690.dp).aspectRatio(16f / 9f).graphicsLayer {
                alpha = seen.value * shade; val z = 1.07f - 0.07f * seen.value; scaleX = z; scaleY = z
            }, contentScale = ContentScale.Crop)
        }

        Column(Modifier.fillMaxSize()) {
            // passing quickly over the row must not make the words flicker
            var told by remember { mutableStateOf(on) }
            LaunchedEffect(on) { if (on != null) delay(120); told = on }
            Box(Modifier.fillMaxWidth().height(248.dp).padding(start = EDGE, top = 28.dp)) {
                AnimatedContent(told, Modifier.arrive(0.05f), transitionSpec = {
                    (fadeIn(tween(260, 60)) + slideInVertically(tween(320, easing = OUT)) { it / 14 }) togetherWith fadeOut(tween(110))
                }, label = "words") { i -> if (i == null) SeriesWords(t, about, whole) else EpisodeWords(t, i, infos[i], progress[t.episodes[i].video.id]) }
            }
            Row(Modifier.padding(start = EDGE).height(44.dp).arrive(0.16f).keys(down = { if (seasons.size > 1) scope.launch { seasonFocus.requestFocusUntilLanded(attempts = 5) } else toRow() }),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val pill = RoundedCornerShape(20.dp)
                Row(Modifier.focusRequester(playFocus).height(38.dp).tvClick(pill, onFocus = { on = null }) { lib.play(t.episodes[resume].video) }
                    .background(p.accent).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint = p.onAccent)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (next != null) R.string.library_resume_ep else R.string.library_watch_ep, epLabel(t, t.episodes[resume])), color = p.onAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                if ((about?.summary?.length ?: 0) > 170) Box(Modifier.height(38.dp).tvClick(pill, onFocus = { on = null }) { whole = !whole }
                    .background(p.surface2).padding(horizontal = 18.dp), Alignment.Center) {
                    Text(stringResource(if (whole) R.string.series_less else R.string.series_more), color = p.text, fontSize = 14.sp)
                }
            }
            Row(Modifier.padding(start = EDGE, top = 12.dp).height(34.dp).arrive(0.24f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val here = t.episodes[on ?: entry].season ?: 1
                if (seasons.size == 1) Text(stringResource(R.string.series_episodes), color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                else seasons.forEach { s ->
                    val sel = s == here
                    Box(Modifier.then(if (sel) Modifier.focusRequester(seasonFocus) else Modifier)
                        .keys(down = ::toRow, up = { scope.launch { playFocus.requestFocusUntilLanded(attempts = 5) } })
                        .height(30.dp).tvClick(RoundedCornerShape(15.dp), onFocus = {
                            on = null
                            if (!sel) { entry = t.episodes.indexOfFirst { (it.season ?: 1) == s }; scope.launch { row.animateScrollToItem(entry) } }
                        }) { toRow() }.background(if (sel) p.accent.copy(alpha = 0.30f) else p.surface.copy(alpha = 0.7f)).padding(horizontal = 14.dp), Alignment.Center) {
                        Text(stringResource(R.string.library_season, s), color = p.text, fontSize = 13.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
            // the focus stays put and the episodes pass under it
            val lead = with(LocalDensity.current) { EDGE.toPx() }
            val pinned = remember(lead) { object : BringIntoViewSpec { override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - lead } }
            CompositionLocalProvider(LocalBringIntoViewSpec provides pinned) {
                LazyRow(state = row, contentPadding = PaddingValues(start = EDGE, end = EDGE, top = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.keys(up = { scope.launch { (if (seasons.size > 1) seasonFocus else playFocus).requestFocusUntilLanded(attempts = 5) } })) {
                    itemsIndexed(t.episodes, key = { _, e -> e.video.id }) { i, e ->
                        val at = progress[e.video.id]
                        Column(Modifier.width(218.dp).arrive((0.26f + 0.05f * (i - row.firstVisibleItemIndex).coerceIn(0, 4)), dx = 70f, dy = 0f)) {
                            Box(Modifier.then(if (i == entry) Modifier.focusRequester(rowFocus) else Modifier).fillMaxWidth().aspectRatio(16f / 9f)
                                .tvClick(RoundedCornerShape(12.dp), lift = true, onFocus = { entry = i; on = i }) { lib.play(e.video) }) {
                                Picture(lib, e.video, at, Modifier.fillMaxSize())
                                if (e.video.ms > 0 && at?.started != true) Text(formatVideoTime(e.video.ms), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp))
                            }
                            Spacer(Modifier.height(9.dp))
                            Text(epLabel(t, e), color = if (on == i) p.accent else p.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
                            Text(infos[i]?.name.orEmpty().ifEmpty { e.name }.ifEmpty { stringResource(R.string.library_episode, e.number ?: 1) }, color = p.text.copy(alpha = if (on == null || on == i) 1f else 0.72f),
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesWords(t: Title, about: io.github.jqssun.airplay.library.About?, whole: Boolean) {
    val p = LocalPalette.current
    Column(Modifier.width(if (whole) 560.dp else 460.dp).fillMaxHeight(), Arrangement.Bottom) {
        Text(t.name, color = p.text, fontSize = if (whole) 24.sp else 36.sp, lineHeight = if (whole) 28.sp else 40.sp, fontWeight = FontWeight.Bold, maxLines = if (whole) 1 else 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (about != null && about.rating > 0) {
                Icon(Icons.Default.Star, null, Modifier.size(15.dp), tint = Color(0xFFFFC94D))
                Text(" %.1f".format(about.rating), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("   ", fontSize = 13.sp)
            }
            Text((listOfNotNull(about?.year?.ifEmpty { null }, stringResource(R.string.library_episodes, t.episodes.size)) + listOfNotNull(about?.genres?.take(3)?.joinToString(", ")?.ifEmpty { null })).joinToString("  ·  "),
                color = p.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!about?.summary.isNullOrEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(about!!.summary, color = p.text.copy(alpha = 0.88f), fontSize = 14.sp, lineHeight = 20.sp, maxLines = if (whole) 8 else 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun EpisodeWords(t: Title, i: Int, info: io.github.jqssun.airplay.library.EpisodeInfo?, at: Progress?) {
    val p = LocalPalette.current
    val e = t.episodes[i]
    Column(Modifier.width(460.dp).fillMaxHeight(), Arrangement.Bottom) {
        Text(t.name, color = p.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(info?.name.orEmpty().ifEmpty { e.name }.ifEmpty { stringResource(R.string.library_episode, e.number ?: 1) }, color = p.text, fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(epLabel(t, e), color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            val time = when {
                at?.started == true -> stringResource(R.string.library_left, formatVideoTime(at.durMs - at.posMs))
                at?.done == true -> stringResource(R.string.library_watched)
                e.video.ms > 0 -> formatVideoTime(e.video.ms)
                else -> ""
            }
            if (time.isNotEmpty()) Text("  ·  $time", color = p.muted, fontSize = 13.sp)
        }
        if (!info?.summary.isNullOrEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(info!!.summary, color = p.text.copy(alpha = 0.88f), fontSize = 14.sp, lineHeight = 20.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(16.dp))
    }
}
