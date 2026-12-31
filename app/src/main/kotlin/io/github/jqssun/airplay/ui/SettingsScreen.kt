package io.github.jqssun.airplay.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jqssun.airplay.Pref
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.renderer.Privacy
import io.github.jqssun.airplay.appSettingsIntent
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.viewmodel.MainViewModel

// what each subject holds is listed under its name, so nobody has to open them all
private enum class Subject(val label: Int, val holds: Int, val icon: ImageVector) {
    SERVER(R.string.section_server, R.string.section_server_holds, Icons.Default.Tv),
    CONNECTION(R.string.section_connection, R.string.section_connection_holds, Icons.Default.Wifi),
    PICTURE(R.string.section_display, R.string.section_display_holds, Icons.Default.Tune),
    SOUND(R.string.section_sync, R.string.section_sync_holds, Icons.Default.VolumeUp),
    CAPTIONS(R.string.section_captions, R.string.section_captions_holds, Icons.Default.ClosedCaption),
    ADVANCED(R.string.section_developer, R.string.section_developer_holds, Icons.Outlined.Settings),
}

// one line of help at the foot of the page, and one sheet over it, whichever row they are for
private class Host {
    var help by mutableStateOf("")
    var sheet by mutableStateOf<(@Composable () -> Unit)?>(null)
    var from: FocusRequester? = null; private set
    fun open(row: FocusRequester, s: @Composable () -> Unit) { from = row; sheet = s }
    fun close() { sheet = null }
}

private val LocalHost = staticCompositionLocalOf<Host> { error("no host") }

@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    var open by rememberSaveable { mutableStateOf<Subject?>(null) }
    var last by rememberSaveable { mutableStateOf<Subject?>(null) }
    val host = remember { Host() }
    CompositionLocalProvider(LocalHost provides host) {
        Box(Modifier.fillMaxSize()) {
            when (val s = open) {
                null -> Subjects(last) { last = it; open = it }
                else -> {
                    BackHandler { open = null }
                    key(s) { SubjectPage(viewModel, s, host) }
                }
            }
            host.sheet?.invoke()
            // back to its row, once the sheet is gone: until then it holds the focus
            LaunchedEffect(host.sheet == null) { if (host.sheet == null) host.from?.requestFocusUntilLanded(attempts = 30) }
        }
    }
}

@Composable
private fun Subjects(last: Subject?, onOpen: (Subject) -> Unit) {
    val p = LocalPalette.current
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (last != null) back.requestFocusUntilLanded(attempts = 30) }
    Column(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 18.dp)) {
        PageTitle(stringResource(R.string.tab_settings))
        Subject.entries.chunked(2).forEach { row ->
            Row(Modifier.weight(1f).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { s ->
                    Row(
                        Modifier.weight(1f).fillMaxHeight().then(if (s == last) Modifier.focusRequester(back) else Modifier)
                            .tvClick(RoundedCornerShape(22.dp), lift = true) { onOpen(s) }.background(raised).padding(20.dp, 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(p.accent.copy(alpha = 0.55f), p.accent.copy(alpha = 0.16f)))), Alignment.Center) {
                            Icon(s.icon, null, Modifier.size(25.dp), tint = p.text)
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(stringResource(s.label), color = p.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(s.holds), color = p.muted, fontSize = 12.5.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectPage(viewModel: MainViewModel, s: Subject, host: Host) {
    val p = LocalPalette.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded(attempts = 30) }
    Column(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 12.dp)) {
        PageTitle(stringResource(s.label))
        Column(Modifier.weight(1f).focusRequester(first)
            // down on the last row must stay there, not land in the menu at the side
            .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up) cancelFocusChange() } }.focusGroup()
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(2.dp))
            when (s) {
                Subject.SERVER -> Server(viewModel)
                Subject.CONNECTION -> Connection(viewModel)
                Subject.PICTURE -> Picture(viewModel)
                Subject.SOUND -> Sound(viewModel)
                Subject.CAPTIONS -> Captions(viewModel)
                Subject.ADVANCED -> Advanced(viewModel)
            }
            Spacer(Modifier.height(4.dp))
        }
        Box(Modifier.fillMaxWidth().height(50.dp), Alignment.CenterStart) {
            Text(host.help, color = p.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Server(vm: MainViewModel) {
    TextRow(vm, R.string.setting_server_name, null, Prefs.SERVER_NAME)
    SwitchRow(vm, R.string.setting_boot_auto_start, R.string.setting_boot_auto_start_desc, Prefs.BOOT_AUTO_START)
    SwitchRow(vm, R.string.setting_run_in_background, R.string.setting_run_in_background_desc, Prefs.RUN_IN_BACKGROUND)
}

@Composable
private fun Connection(vm: MainViewModel) {
    LaunchRow(vm)
    SwitchRow(vm, R.string.setting_return_previous, R.string.setting_return_previous_desc, Prefs.RETURN_PREVIOUS)
    SwitchRow(vm, R.string.setting_wake, R.string.setting_wake_desc, Prefs.WAKE_ON_CONNECT)
    SwitchRow(vm, R.string.setting_remote, R.string.setting_remote_desc, Prefs.REMOTE_TO_SENDER)
    PickRow(vm, R.string.privacy, R.string.setting_privacy_desc, Prefs.PRIVACY,
        listOf(Privacy.OFF to stringResource(R.string.privacy_off), Privacy.ALERTS to stringResource(R.string.privacy_alerts)))
    SwitchRow(vm, R.string.setting_side_by_side, R.string.setting_side_by_side_desc, Prefs.SIDE_BY_SIDE)
    SwitchRow(vm, R.string.setting_allow_new_conn, R.string.setting_allow_new_conn_desc, Prefs.ALLOW_NEW_CONN)
    SwitchRow(vm, R.string.setting_require_pin, R.string.setting_require_pin_desc, Prefs.REQUIRE_PIN)
    val usb by vm.pref(Prefs.USB_ONLY).collectAsState()
    PickRow(vm, R.string.setting_discovery, if (usb) R.string.setting_discovery_usb_desc else R.string.setting_discovery_all_desc, Prefs.USB_ONLY,
        listOf(false to stringResource(R.string.chip_all_networks), true to stringResource(R.string.chip_usb_only)))
}

@Composable
private fun Picture(vm: MainViewModel) {
    val host = LocalHost.current
    val resolution by vm.pref(Prefs.RESOLUTION).collectAsState()
    val sizes = listOf(Prefs.AUTO to stringResource(R.string.chip_auto), Prefs.Q720 to "720p", Prefs.Q1080 to "1080p", "3840x2160" to "4K",
        Prefs.PORTRAIT to stringResource(R.string.chip_device_portrait), Prefs.LANDSCAPE to stringResource(R.string.chip_device_landscape))
    PickRow(vm, R.string.setting_resolution, R.string.setting_resolution_desc, Prefs.RESOLUTION, sizes) { row ->
        host.open(row) {
            val now = resolution.split('x').takeIf { it.size == 2 } ?: listOf("", "")
            TypeSheet(stringResource(R.string.setting_resolution), listOf(
                Field(stringResource(R.string.setting_resolution_width), now[0], 1..99_999), Field(stringResource(R.string.setting_resolution_height), now[1], 1..99_999)
            )) { (w, h) -> vm.set(Prefs.RESOLUTION, "${w.toInt()}x${h.toInt()}") }
        }
    }
    val fps by vm.pref(Prefs.MAX_FPS).collectAsState()
    PickRow(vm, R.string.setting_max_fps, R.string.setting_max_fps_desc, Prefs.MAX_FPS, listOf(24, 30, 60, 120).map { it to "$it" }) { row ->
        host.open(row) { TypeSheet(stringResource(R.string.setting_max_fps), listOf(Field(stringResource(R.string.setting_max_fps_placeholder), "$fps", 1..240))) { vm.set(Prefs.MAX_FPS, it[0].toInt()) } }
    }
    SwitchRow(vm, R.string.setting_auto_fullscreen, R.string.setting_auto_fullscreen_desc, Prefs.AUTO_FULLSCREEN)
    SwitchRow(vm, R.string.setting_overscanned, R.string.setting_overscanned_desc, Prefs.OVERSCANNED)
    SwitchRow(vm, R.string.setting_swap_chroma, R.string.setting_swap_chroma_desc, Prefs.SWAP_CHROMA)
    PickRow(vm, R.string.setting_h265, R.string.setting_h265_desc, Prefs.H265, tri())
}

@Composable
private fun Sound(vm: MainViewModel) {
    SwitchRow(vm, R.string.setting_av_sync, R.string.setting_av_sync_desc, Prefs.AV_SYNC)
    val sync by vm.pref(Prefs.AV_SYNC).collectAsState()
    if (sync) StepRow(vm, R.string.setting_av_trim, R.string.setting_av_trim_desc, Prefs.AV_TRIM_MS, 20, Prefs.AV_TRIM_MS.range) { stringResource(R.string.audio_delay_value, it) }
    SwitchRow(vm, R.string.setting_sync_client_volume, R.string.setting_sync_client_volume_desc, Prefs.SYNC_CLIENT_VOLUME)
}

@Composable
private fun Captions(vm: MainViewModel) {
    SwitchRow(vm, R.string.setting_captions, R.string.setting_captions_desc, Prefs.CAPTIONS)
    PickRow(vm, R.string.setting_captions_lang, R.string.setting_captions_lang_desc, Prefs.CAPTIONS_LANG, listOf("pt-BR" to "Português", "en-US" to "English"))
    TextRow(vm, R.string.setting_captions_code, R.string.setting_captions_code_desc, Prefs.CAPTIONS_CODE, 0..999_999) { it.padStart(6, '0') }
}

@Composable
private fun Advanced(vm: MainViewModel) {
    TextRow(vm, R.string.setting_server_port, null, Prefs.SERVER_PORT, Prefs.SERVER_PORT.range) { it.toInt() }
    SwitchRow(vm, R.string.setting_auto_start, R.string.setting_auto_start_desc, Prefs.AUTO_START)
    SwitchRow(vm, R.string.setting_keep_screen_on, R.string.setting_keep_screen_on_desc, Prefs.KEEP_SCREEN_ON)
    SwitchRow(vm, R.string.setting_idle_preview, R.string.setting_idle_preview_desc, Prefs.IDLE_PREVIEW)
    SwitchRow(vm, R.string.setting_advertise_video, R.string.setting_advertise_video_desc, Prefs.ADVERTISE_VIDEO)
    SwitchRow(vm, R.string.setting_advertise_mirroring, R.string.setting_advertise_mirroring_desc, Prefs.ADVERTISE_MIRRORING)
    SwitchRow(vm, R.string.setting_advertise_audio, R.string.setting_advertise_audio_desc, Prefs.ADVERTISE_AUDIO)
    SwitchRow(vm, R.string.setting_low_latency, R.string.setting_low_latency_desc, Prefs.LOW_LATENCY)
    SwitchRow(vm, R.string.setting_audio_auto_buffer, R.string.setting_audio_auto_buffer_desc, Prefs.AUDIO_AUTO_BUFFER)
    val auto by vm.pref(Prefs.AUDIO_AUTO_BUFFER).collectAsState()
    val names = stringArrayResource(R.array.audio_adaptive_step_names)
    if (auto) PickRow(vm, R.string.setting_audio_steady, R.string.setting_audio_auto_buffer_desc, Prefs.AUDIO_ADAPTIVE_STEP, names.mapIndexed { i, n -> i to n })
    else TextRow(vm, R.string.setting_audio_cushion_ms, R.string.setting_audio_cushion_ms_desc, Prefs.AUDIO_CUSHION_MS, Prefs.AUDIO_CUSHION_MS.range) { it.toInt() }
    TextRow(vm, R.string.setting_oboe_buffer_frames, R.string.setting_oboe_buffer_frames_desc, Prefs.OBOE_BUFFER_FRAMES, Prefs.OBOE_BUFFER_FRAMES.range) { it.toInt() }
    val latency by vm.pref(Prefs.AUDIO_LATENCY_MS).collectAsState()
    SwitchRow(stringResource(R.string.setting_audio_delay), stringResource(R.string.setting_audio_delay_desc), latency >= 0) { vm.set(Prefs.AUDIO_LATENCY_MS, if (it) 250 else -1) }
    if (latency >= 0) StepRow(vm, R.string.setting_audio_delay, R.string.setting_audio_delay_desc, Prefs.AUDIO_LATENCY_MS, 50, 0..1000) { stringResource(R.string.audio_delay_value, it) }
    SwitchRow(vm, R.string.setting_sw_alac, R.string.setting_sw_alac_desc, Prefs.FORCE_SW_ALAC)
    SwitchRow(vm, R.string.setting_sw_aac, R.string.setting_sw_aac_desc, Prefs.FORCE_SW_AAC)
    SwitchRow(vm, R.string.setting_alac, R.string.setting_alac_desc, Prefs.ALAC_ENABLED)
    SwitchRow(vm, R.string.setting_aac, R.string.setting_aac_desc, Prefs.AAC_ENABLED)
    SwitchRow(vm, R.string.setting_scheduled_output_buffer_release, R.string.setting_scheduled_output_buffer_release_desc, Prefs.SCHEDULED_OUTPUT_BUFFER_RELEASE)
    SwitchRow(vm, R.string.setting_key_allow_frame_drop, R.string.setting_key_allow_frame_drop_desc, Prefs.KEY_ALLOW_FRAME_DROP)
    SwitchRow(vm, R.string.setting_enforce_sdr, R.string.setting_enforce_sdr_desc, Prefs.ENFORCE_SDR)
    SwitchRow(vm, R.string.setting_realtime_decoder_priority, R.string.setting_realtime_decoder_priority_desc, Prefs.KEY_PRIORITY)
    PickRow(vm, R.string.setting_operating_rate, R.string.setting_operating_rate_desc, Prefs.OPERATING_RATE, tri())
    SwitchRow(vm, R.string.setting_debug_overlay, R.string.setting_debug_overlay_desc, Prefs.DEBUG_ENABLED)
    SwitchRow(vm, R.string.setting_benchmark_log, R.string.setting_benchmark_log_desc, Prefs.BENCHMARK_LOG)
}

@Composable
private fun tri() = listOf(Prefs.AUTO to stringResource(R.string.chip_auto), Prefs.ON to stringResource(R.string.chip_on), Prefs.OFF to stringResource(R.string.chip_off))

// opening by itself needs a permission that is given on a page of the system
@Composable
private fun LaunchRow(vm: MainViewModel) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val wanted by vm.pref(Prefs.LAUNCH_ON_CONNECT).collectAsState()
    var allowed by remember { mutableStateOf(canAutoLaunch(ctx)) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) allowed = canAutoLaunch(ctx) }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    SwitchRow(stringResource(R.string.setting_launch_on_connect),
        stringResource(if (wanted && !allowed) R.string.setting_launch_on_connect_no_permission else R.string.setting_launch_on_connect_desc), wanted && allowed) {
        vm.set(Prefs.LAUNCH_ON_CONNECT, it)
        if (it && !canAutoLaunch(ctx)) _openOverlaySettings(ctx)
    }
}

private fun canAutoLaunch(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(ctx)

// overlay settings screen may not exist on some builds
private fun _openOverlaySettings(ctx: Context) {
    val overlay = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
    try {
        ctx.startActivity(overlay.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        ctx.startActivity(ctx.appSettingsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// MARK: rows. moving over them never changes or opens anything

@Composable
private fun Row(title: String, help: String, row: FocusRequester, modifier: Modifier = Modifier, onClick: () -> Unit, end: @Composable RowScope.() -> Unit) {
    val p = LocalPalette.current
    val host = LocalHost.current
    var focused by remember { mutableStateOf(false) }
    // the help may change while the row stays under the focus
    LaunchedEffect(focused, help) { if (focused) host.help = help }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 48.dp).focusRequester(row).onFocusChanged { focused = it.hasFocus }
            .tvClick(RoundedCornerShape(16.dp), onClick = onClick).background(raised, alpha = 0.72f).padding(18.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), color = p.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(14.dp))
        end()
    }
}

@Composable
private fun SwitchRow(title: String, help: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(title, help, remember { FocusRequester() }, onClick = { onChange(!on) }) { Switch(on, null, Modifier.height(28.dp)) }

@Composable
private fun SwitchRow(vm: MainViewModel, title: Int, help: Int, pref: Pref<Boolean>) {
    val on by vm.pref(pref).collectAsState()
    SwitchRow(stringResource(title), stringResource(help), on) { vm.set(pref, it) }
}

@Composable
private fun Value(text: String) = Text(text, color = LocalPalette.current.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))

@Composable
private fun <T : Any> PickRow(vm: MainViewModel, title: Int, help: Int, pref: Pref<T>, options: List<Pair<T, String>>, custom: ((FocusRequester) -> Unit)? = null) {
    val now by vm.pref(pref).collectAsState()
    val host = LocalHost.current
    val row = remember { FocusRequester() }
    val name = stringResource(title)
    val other = stringResource(R.string.chip_custom)
    Row(name, stringResource(help), row, onClick = {
        host.open(row) {
            val all = options.map { (v, l) -> Choice(l, v == now) { vm.set(pref, v); host.close() } }
            ChoicePanel(listOf(ChoiceGroup(name, if (custom == null) all else all + Choice("$other…", options.none { it.first == now }) { custom(row) }))) { host.close() }
        }
    }) { Value((options.firstOrNull { it.first == now }?.second ?: now.toString()) + "  ›") }
}

// shows what is set; the keyboard comes only after a click
@Composable
private fun <T : Any> TextRow(vm: MainViewModel, title: Int, help: Int?, pref: Pref<T>, range: IntRange? = null, parse: (String) -> T) {
    val now by vm.pref(pref).collectAsState()
    val host = LocalHost.current
    val row = remember { FocusRequester() }
    val name = stringResource(title)
    Row(name, help?.let { stringResource(it) }.orEmpty(), row, onClick = {
        host.open(row) { TypeSheet(name, listOf(Field(null, now.toString(), range))) { vm.set(pref, parse(it[0])) } }
    }) { Value(now.toString().ifEmpty { "—" } + "  ›") }
}

@Composable
private fun TextRow(vm: MainViewModel, title: Int, help: Int?, pref: Pref<String>) = TextRow(vm, title, help, pref, null) { it.trim() }

// left and right change it a step at a time
@Composable
private fun StepRow(vm: MainViewModel, title: Int, help: Int, pref: Pref<Int>, step: Int, range: IntRange, show: @Composable (Int) -> String) {
    val now by vm.pref(pref).collectAsState()
    fun by(d: Int) = vm.set(pref, (now + d).coerceIn(range))
    Row(stringResource(title), stringResource(help), remember { FocusRequester() }, Modifier.dpadAdjust({ by(-step) }, { by(step) }), onClick = {}) {
        val p = LocalPalette.current
        Text("◀", color = p.text, fontSize = 15.sp, modifier = Modifier.pointerInput(now) { detectTapGestures { by(-step) } }.padding(horizontal = 12.dp))
        Text(show(now), color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text("▶", color = p.text, fontSize = 15.sp, modifier = Modifier.pointerInput(now) { detectTapGestures { by(step) } }.padding(horizontal = 12.dp))
    }
}

// range null: any text
private class Field(val label: String?, val value: String, val range: IntRange?)

@Composable
private fun TypeSheet(title: String, fields: List<Field>, onDone: (List<String>) -> Unit) {
    val p = LocalPalette.current
    val host = LocalHost.current
    val texts = remember { fields.map { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(it.value, androidx.compose.ui.text.TextRange(it.value.length))) } }
    val first = remember { FocusRequester() }
    var landed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded(attempts = 30) { landed } }
    fun ok(i: Int) = fields[i].range.let { r -> texts[i].value.text.let { t -> if (r == null) t.isNotBlank() else t.toIntOrNull()?.let { it in r } == true } }
    fun save() { if (fields.indices.all(::ok)) { onDone(texts.map { it.value.text }); host.close() } }
    Sheet({ host.close() }, side = Alignment.TopCenter) { // the keyboard covers the lower half
        Text(title, color = p.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        fields.forEachIndexed { i, f ->
            val label: (@Composable () -> Unit)? = f.label?.let { l -> @Composable { Text(l) } }
            val hint: (@Composable () -> Unit)? = f.range?.takeIf { !ok(i) }?.let { r -> @Composable { Text(stringResource(R.string.type_range, r.first, r.last)) } }
            OutlinedTextField(
                value = texts[i].value,
                onValueChange = { v: androidx.compose.ui.text.input.TextFieldValue -> if (f.range == null || (v.text.length <= 6 && v.text.all { it.isDigit() })) texts[i].value = v },
                label = label, singleLine = true, isError = !ok(i),
                supportingText = hint,
                keyboardOptions = KeyboardOptions(keyboardType = if (f.range == null) KeyboardType.Text else KeyboardType.Number, imeAction = if (i == fields.lastIndex) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first).onFocusChanged { if (it.isFocused) landed = true } else Modifier).leaveOnUpDown()
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(R.string.type_save to ::save, R.string.type_cancel to host::close).forEachIndexed { i, (l, f) ->
                Box(Modifier.weight(1f).height(42.dp).tvClick(RoundedCornerShape(21.dp)) { f() }.background(if (i == 0) p.accent else p.surface2), Alignment.Center) {
                    Text(stringResource(l), color = if (i == 0) p.onAccent else p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
