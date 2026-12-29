package io.github.jqssun.airplay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.phone.PhoneRemote
import io.github.jqssun.airplay.phone.Qr
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun PhonePage(viewModel: MainViewModel) {
    val p = LocalPalette.current
    val on by viewModel.pref(Prefs.PHONE_REMOTE).collectAsState()
    val phones by PhoneRemote.phones.collectAsState()
    val code by PhoneRemote.code.collectAsState()
    DisposableEffect(on) {
        if (on) PhoneRemote.startPairing()
        onDispose { PhoneRemote.stopPairing() }
    }
    val address by produceState<String?>(null, code != null) {
        while (true) { value = withContext(Dispatchers.IO) { PhoneRemote.address() }; delay(3_000) }
    }
    Row(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 18.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            PageTitle(stringResource(R.string.phone_title))
            listOf(R.string.phone_step_1, R.string.phone_step_2, R.string.phone_step_3).forEachIndexed { i, s ->
                Text("${i + 1}.  ${stringResource(s)}", color = p.text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.padding(start = 4.dp).height(38.dp).tvClick(RoundedCornerShape(19.dp)) { viewModel.set(Prefs.PHONE_REMOTE, !on) }
                    .background(p.surface2).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.phone_switch), color = p.text, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(if (on) R.string.on_word else R.string.off_word), color = p.muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(18.dp))
            if (phones.isNotEmpty()) {
                Text(stringResource(R.string.phone_paired), color = p.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    phones.forEach { ph ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(16.dp, 7.dp, 9.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(ph.name, Modifier.weight(1f), color = p.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.height(32.dp).tvClick(RoundedCornerShape(16.dp)) { PhoneRemote.forget(ph) }.background(p.surface2).padding(horizontal = 14.dp), Alignment.Center) {
                                Text(stringResource(R.string.phone_remove), color = p.text, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.width(248.dp).clip(RoundedCornerShape(22.dp)).background(p.surface).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val at = address; val c = code
            if (!on || at == null || c == null) Text(stringResource(if (on) R.string.phone_no_network else R.string.phone_off), color = p.muted, fontSize = 14.sp, lineHeight = 20.sp)
            else {
                val qr = remember(at, c) { Qr.encode("http://$at/#$c") }
                Canvas(Modifier.size(208.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(16.dp)) {
                    val s = size.width / Qr.SIZE
                    // a hair wider than the module, or thin lines show between them
                    qr.forEachIndexed { y, row -> row.forEachIndexed { x, dark -> if (dark) drawRect(Color.Black, Offset(x * s, y * s), Size(s + 0.6f, s + 0.6f)) } }
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.phone_or_type), color = p.muted, fontSize = 12.sp)
                Text(at, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(c.chunked(3).joinToString(" "), color = p.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
