package io.github.jqssun.airplay.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.Prefs
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.realDisplaySize
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.ui.theme.PALETTES
import io.github.jqssun.airplay.ui.theme.accentText
import io.github.jqssun.airplay.ui.theme.Palette as AppPalette
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.delay

private enum class Dest(val label: Int, val icon: ImageVector) {
    HOME(R.string.tab_overview, Icons.Default.Home),
    LIBRARY(R.string.nav_library, Icons.Outlined.VideoLibrary),
    CONNECT(R.string.nav_connect_short, Icons.AutoMirrored.Outlined.HelpOutline),
    THEMES(R.string.nav_themes_short, Icons.Outlined.Palette),
    SETTINGS(R.string.tab_settings, Icons.Outlined.Settings),
    ABOUT(R.string.nav_about, Icons.Outlined.Info),
}

// one focus treatment everywhere: accent ring plus a slight lift, readable from the sofa
// lift: for opaque cards, which also cast a coloured shadow
internal fun Modifier.tvClick(shape: Shape, lift: Boolean = false, onFocus: () -> Unit = {}, onClick: () -> Unit): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (!focused) 1f else if (lift) 1.07f else 1.03f, tween(160), label = "focus")
    val p = LocalPalette.current
    zIndex(if (focused && lift) 1f else 0f).scale(s)
        .onFocusChanged { if (it.isFocused && !focused) onFocus(); focused = it.isFocused }
        .then(if (lift) Modifier.shadow(if (focused) 18.dp else 5.dp, shape, ambientColor = if (focused) p.accent else Color.Black, spotColor = if (focused) p.accent else Color.Black) else Modifier)
        .clip(shape)
        .border(if (focused) 2.5.dp else 1.dp, if (focused) p.text else p.text.copy(alpha = 0.10f), shape)
        .clickable(onClick = onClick)
}

@Composable
fun CastShell(viewModel: MainViewModel, session: (@Composable () -> Unit)?) {
    val p = LocalPalette.current
    var dest by rememberSaveable { mutableStateOf(if (viewModel.library.lastPlayed != null) Dest.LIBRARY else Dest.HOME) }
    val navFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (dest != Dest.LIBRARY) navFocus.requestFocusUntilLanded() }
    BackHandler(enabled = dest != Dest.HOME) {
        dest = Dest.HOME
        runCatching { navFocus.requestFocus() }
    }
    // the videos page is for the dark, whatever the theme
    CompositionLocalProvider(LocalPalette provides if (dest == Dest.LIBRARY) p.cinema() else p) {
        Box(Modifier.fillMaxSize()) {
            Aurora(Modifier.fillMaxSize())
            Row(Modifier.fillMaxSize()) {
                // a series has the whole screen; Back brings the menu again
                val series by viewModel.library.open.collectAsState()
                if (dest != Dest.LIBRARY || series == null) Sidebar(viewModel, dest, navFocus) { dest = it }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (dest) {
                        Dest.HOME -> if (session != null) session() else HomePage(viewModel) { dest = Dest.LIBRARY }
                        Dest.LIBRARY -> LibraryPage(viewModel)
                        Dest.CONNECT -> ConnectPage(viewModel)
                        Dest.THEMES -> ThemesPage(viewModel)
                        Dest.SETTINGS -> SettingsScreen(viewModel)
                        Dest.ABOUT -> AboutPage()
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(viewModel: MainViewModel, current: Dest, homeFocus: FocusRequester, onPick: (Dest) -> Unit) {
    val p = LocalPalette.current
    val state by viewModel.serverState.collectAsState()
    val on = state == ServerState.RUNNING
    Column(
        Modifier.width(186.dp).fillMaxHeight()
            .background(Brush.horizontalGradient(listOf(p.surface.copy(alpha = 0.62f), p.surface.copy(alpha = 0.34f))))
            .padding(horizontal = 12.dp, vertical = 22.dp)
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Art(R.drawable.logo, Modifier.size(66.dp))
            Spacer(Modifier.height(4.dp))
            Text(buildAnnotatedString {
                append("Cast"); withStyle(SpanStyle(color = p.accentText(3f))) { append("Pro") }
            }, color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.tagline), color = p.muted, fontSize = 11.sp, maxLines = 1)
        }
        Spacer(Modifier.height(20.dp))
        val shape = RoundedCornerShape(22.dp)
        Dest.entries.forEach { d ->
            val sel = d == current
            Row(
                Modifier.fillMaxWidth().height(44.dp)
                    .then(if (d == Dest.HOME) Modifier.focusRequester(homeFocus) else Modifier)
                    .tvClick(shape) { onPick(d) }
                    .background(if (sel) Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.42f), p.accent.copy(alpha = 0.10f))) else SolidColor(Color.Transparent))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(d.icon, null, Modifier.size(20.dp), tint = if (sel && p.dark) p.accent else p.text.copy(alpha = 0.8f))
                Spacer(Modifier.width(12.dp))
                Text(stringResource(d.label), color = p.text, fontSize = 14.sp, maxLines = 1,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) p.accent else p.danger))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(if (on) R.string.online else R.string.offline), color = p.text, fontSize = 14.sp)
        }
    }
}

@Composable
private fun HomePage(viewModel: MainViewModel, onLibrary: () -> Unit) {
    val lowLatency by viewModel.pref(Prefs.LOW_LATENCY).collectAsState()
    val captions by viewModel.pref(Prefs.CAPTIONS).collectAsState()
    val lang by viewModel.pref(Prefs.CAPTIONS_LANG).collectAsState()
    val code by viewModel.pref(Prefs.CAPTIONS_CODE).collectAsState()
    val res by viewModel.pref(Prefs.RESOLUTION).collectAsState()
    Column(
        Modifier.fillMaxSize().padding(start = 18.dp, end = 26.dp, top = 18.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Hero(Modifier.weight(1.2f))
        ReadyPanel(viewModel, Modifier.weight(1.3f))
        // each does something of its own; how to connect is already in the panel above
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ArtCard(R.drawable.art_tv, R.string.card_library, stringResource(R.string.card_library_sub), Color(0xFF07382B), Modifier.weight(1f), onClick = onLibrary)
            ArtCard(R.drawable.art_laptop, R.string.card_captions,
                stringResource(when { !captions || code.isEmpty() -> R.string.card_captions_off; lang == "en-US" -> R.string.card_captions_en; else -> R.string.card_captions_pt }),
                Color(0xFF2A1458), Modifier.weight(1f), checked = captions && code.isNotEmpty()) {
                // without the code it could not work: ask for it
                if (code.isEmpty()) { viewModel.set(Prefs.CAPTIONS, true); onLibrary() } else viewModel.set(Prefs.CAPTIONS, !captions)
            }
            ArtCard(R.drawable.art_game, R.string.card_game, stringResource(if (lowLatency) R.string.card_game_on else R.string.card_game_off),
                Color(0xFF4A2008), Modifier.weight(1f), checked = lowLatency) {
                // neither pref restarts the receiver, so this is safe mid-session too
                val on = !lowLatency
                viewModel.set(Prefs.LOW_LATENCY, on)
                if (on) viewModel.set(Prefs.AUDIO_STEP_BEFORE_GAME, viewModel.pref(Prefs.AUDIO_ADAPTIVE_STEP).value)
                viewModel.set(Prefs.AUDIO_ADAPTIVE_STEP, if (on) 0 else viewModel.pref(Prefs.AUDIO_STEP_BEFORE_GAME).value)
            }
            val quality = when (res) {
                Prefs.AUTO -> stringResource(R.string.quality_max)
                Prefs.PORTRAIT -> stringResource(R.string.chip_device_portrait)
                Prefs.LANDSCAPE -> stringResource(R.string.chip_device_landscape)
                else -> res.substringAfter('x') + "p"
            }
            ArtCard(R.drawable.art_phone, R.string.card_quality, stringResource(R.string.card_quality_sub, quality), Color(0xFF0A2A55), Modifier.weight(1f)) {
                viewModel.set(Prefs.RESOLUTION, when (res) { Prefs.Q1080 -> Prefs.Q720; Prefs.Q720 -> Prefs.AUTO; else -> Prefs.Q1080 })
            }
        }
        StatusBar()
    }
}

@Composable
private fun Hero(modifier: Modifier) {
    val p = LocalPalette.current
    Box(modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(606f / 356f)
            .clip(RoundedCornerShape(22.dp))) {
            Art(R.drawable.art_hero, Modifier.fillMaxSize(), melt = 0.22f)
        }
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.62f)) {
            Text(buildAnnotatedString {
                append(stringResource(R.string.hero_a)); append("\n"); append(stringResource(R.string.hero_b)); append(" ")
                withStyle(SpanStyle(color = if (p.dark) p.accent else p.text)) { append(stringResource(R.string.hero_c)) }
            }, color = p.text, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.hero_sub), color = p.muted, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth(0.9f))
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badge(Icons.Default.Block, R.string.badge_free)
                Badge(Icons.Default.MoneyOff, R.string.badge_nopay)
                Badge(Icons.Default.Shield, R.string.badge_private)
            }
        }
    }
}

@Composable
private fun Badge(icon: ImageVector, label: Int) {
    val p = LocalPalette.current
    Row(
        Modifier.glass(p, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = if (p.dark) p.accent else p.text)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(label), color = p.text, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ReadyPanel(viewModel: MainViewModel, modifier: Modifier) {
    val p = LocalPalette.current
    val state by viewModel.serverState.collectAsState()
    val name by viewModel.pref(Prefs.SERVER_NAME).collectAsState()
    val on = state == ServerState.RUNNING
    Row(
        modifier.fillMaxWidth().glass(p, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiveTv(on, Modifier.fillMaxHeight().aspectRatio(1.12f))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1.1f)) {
            Text(
                stringResource(when (state) {
                    ServerState.RUNNING -> R.string.ready_title
                    ServerState.ERROR -> R.string.error_starting_server
                    ServerState.STOPPED -> R.string.starting_title
                }),
                color = p.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(stringResource(if (on) R.string.ready_desc else R.string.starting_desc), color = p.muted, fontSize = 13.sp)
            if (on) Text(name, color = p.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            val shape = RoundedCornerShape(20.dp)
            Row(
                Modifier.height(38.dp).tvClick(shape) { if (on) viewModel.stopServer() else viewModel.startServer() }
                    .background(if (on) p.surface2 else p.accent).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val c = if (on) p.text else p.onAccent
                Icon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = c)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (on) R.string.btn_stop else R.string.btn_start), color = c, fontSize = 14.sp)
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(p.text.copy(alpha = 0.12f)))
        Column(Modifier.weight(1.25f).padding(start = 18.dp)) {
            Text(stringResource(R.string.steps_title), color = p.muted, fontSize = 13.sp)
            Step(1, stringResource(R.string.step_1))
            Step(2, stringResource(R.string.step_2))
            Step(3, stringResource(R.string.step_3, name))
        }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    val p = LocalPalette.current
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
            Text("$n", color = p.onAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, color = p.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ArtCard(art: Int, title: Int, sub: String, tint: Color, modifier: Modifier, checked: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(18.dp)
    var focused by remember { mutableStateOf(false) }
    val zoom by animateFloatAsState(if (focused) 1.10f else 1f, tween(420), label = "zoom")
    Box(modifier.fillMaxHeight().onFocusChanged { focused = it.hasFocus }.tvClick(shape, lift = true, onClick = onClick)
        .background(Brush.linearGradient(listOf(lerp(tint, Color.White, 0.16f), tint, lerp(tint, Color.Black, 0.35f))))) {
        Art(art, Modifier.fillMaxWidth().aspectRatio(347f / 141f).align(Alignment.TopCenter).graphicsLayer { scaleX = zoom; scaleY = zoom })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.14f), 0.12f to Color.Transparent, 0.34f to Color.Transparent, 0.66f to tint.copy(alpha = 0.95f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp, 0.dp, 10.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = Color.White.copy(alpha = 0.86f), fontSize = 11.5.sp, lineHeight = 14.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (checked) Icon(Icons.Default.CheckCircle, null, Modifier.size(20.dp), tint = Color(0xFF3CF0B8))
        }
    }
}

private data class Net(val label: String, val ip: String)

// measured, never decorative: band comes from the live link frequency
@Suppress("DEPRECATION")
private fun readNet(ctx: Context): Net {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    // with a VPN on, the active network is the tunnel; senders reach us on the physical one
    val (net, caps) = cm?.allNetworks.orEmpty()
        .mapNotNull { n -> cm?.getNetworkCapabilities(n)?.let { n to it } }
        .filter { (_, c) ->
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        .maxByOrNull { (n, _) -> n == cm?.activeNetwork }
        ?: return Net(ctx.getString(R.string.net_none), "")
    val ip = cm?.getLinkProperties(net)?.linkAddresses
        ?.firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress.orEmpty()
    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return Net(ctx.getString(R.string.net_wired), ip)
    @Suppress("DEPRECATION")
    val mhz = runCatching {
        (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.frequency
    }.getOrDefault(0)
    val band = when { mhz >= 5925 -> " 6 GHz"; mhz >= 4900 -> " 5 GHz"; mhz >= 2400 -> " " + ctx.getString(R.string.band_24); else -> "" }
    return Net(ctx.getString(R.string.net_wifi) + band, ip)
}

@Composable
private fun StatusBar() {
    val ctx = LocalContext.current
    val panel = remember { ctx.realDisplaySize() }
    val net by produceState(readNet(ctx)) { while (true) { delay(5000); value = readNet(ctx) } }
    Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
        Stat(Icons.Default.Tv, "${panel.first} × ${panel.second}")
        Stat(Icons.Default.Wifi, net.label)
        if (net.ip.isNotEmpty()) Stat(Icons.Default.Lan, net.ip)
    }
}

@Composable
private fun Stat(icon: ImageVector, text: String) {
    val p = LocalPalette.current
    Icon(icon, null, Modifier.size(17.dp), tint = if (p.dark) p.accent else p.text)
    Spacer(Modifier.width(7.dp))
    Text(text, color = p.text, fontSize = 13.sp)
    Spacer(Modifier.width(24.dp))
}

@Composable
internal fun PageTitle(text: String) {
    Text(text, color = LocalPalette.current.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun ConnectPage(viewModel: MainViewModel) {
    val p = LocalPalette.current
    val name by viewModel.pref(Prefs.SERVER_NAME).collectAsState()
    Column(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 18.dp)) {
        PageTitle(stringResource(R.string.nav_connect))
        val rows = listOf(
            listOf(R.string.guide_iphone to R.string.guide_iphone_steps, R.string.guide_mac to R.string.guide_mac_steps),
            listOf(R.string.guide_android to R.string.guide_android_steps, R.string.guide_video to R.string.guide_video_steps),
        )
        rows.forEach { row ->
            Row(Modifier.weight(1f).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (t, s) ->
                    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(p.surface).padding(16.dp, 12.dp)) {
                        Text(stringResource(t), color = p.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(s, name), color = p.text.copy(alpha = 0.86f), fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
        }
        Text(stringResource(R.string.guide_note), color = p.muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun ThemesPage(viewModel: MainViewModel) {
    val p = LocalPalette.current
    val theme by viewModel.pref(Prefs.THEME).collectAsState()
    val lang by viewModel.pref(Prefs.LANGUAGE).collectAsState()
    val pt = LocalConfiguration.current.locales[0].language == "pt"
    Column(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 18.dp)) {
        PageTitle(stringResource(R.string.themes_title))
        PALETTES.chunked(5).forEach { row ->
            Row(Modifier.weight(1f).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { ThemeTile(it, if (pt) it.namePt else it.nameEn, it.id == theme, Modifier.weight(1f)) { viewModel.set(Prefs.THEME, it.id) } }
                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.language_title), color = p.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Prefs.AUTO to stringResource(R.string.language_auto), "pt-BR" to "Português", "en" to "English").forEach { (id, label) ->
                val sel = id == lang
                Box(
                    Modifier.height(40.dp).tvClick(RoundedCornerShape(20.dp)) { viewModel.set(Prefs.LANGUAGE, id) }
                        .background(if (sel) p.accent else p.surface2).padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) { Text(label, color = if (sel) p.onAccent else p.text, fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun ThemeTile(t: AppPalette, name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().tvClick(RoundedCornerShape(16.dp), onClick = onClick).background(t.bg).padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(20.dp).clip(RoundedCornerShape(6.dp)).background(t.surface2))
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(20.dp).clip(CircleShape).background(t.accent), contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = t.onAccent)
            }
        }
        Text(name, color = t.text, fontSize = 12.5.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AboutPage() {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }
    Column(Modifier.fillMaxSize().padding(24.dp, 22.dp, 60.dp, 18.dp).verticalScroll(rememberScrollState())) {
        PageTitle("CastPro")
        Text(stringResource(R.string.about_version, version), color = p.muted, fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.about_body), color = p.text, fontSize = 16.sp, lineHeight = 24.sp)
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.about_license), color = p.muted, fontSize = 13.sp, lineHeight = 20.sp)
    }
}
