package io.github.jqssun.airplay.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import io.github.jqssun.airplay.BuildConfig
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.update.UpdateState
import io.github.jqssun.airplay.update.Updater
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.launch

internal const val INSTALL_PAGE = "alfredosilva87-dotcom.github.io/castpro"

internal val UpdateState.offers get() = this is UpdateState.Available || this is UpdateState.Downloading || this is UpdateState.Confirm

// one button for the whole way: look, download, confirm
@Composable
internal fun UpdateButton(viewModel: MainViewModel, small: Boolean = false) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val s by Updater.state.collectAsState()
    val label = when (val u = s) {
        UpdateState.Unknown -> stringResource(R.string.update_check)
        UpdateState.Checking -> stringResource(R.string.update_checking)
        UpdateState.Latest -> stringResource(R.string.update_latest)
        UpdateState.NoAnswer -> stringResource(R.string.update_no_answer)
        is UpdateState.Available -> if (u.failed) stringResource(R.string.update_failed) else stringResource(R.string.update_now, u.version)
        is UpdateState.Downloading -> stringResource(R.string.update_downloading, u.percent)
        is UpdateState.Confirm -> stringResource(R.string.update_confirm)
    }
    val strong = s.offers
    Box(
        Modifier.height(if (small) 28.dp else 42.dp).tvClick(RoundedCornerShape(21.dp)) {
            // outlives this page: leaving it must not cut the download
            viewModel.viewModelScope.launch { if (Updater.state.value.offers) Updater.install(ctx) else Updater.check(quiet = false) }
        }.background(if (strong) p.accent else p.surface2).padding(horizontal = if (small) 14.dp else 20.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (strong) p.onAccent else p.text, fontSize = if (small) 12.5.sp else 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

@Composable
internal fun AboutPage(viewModel: MainViewModel) {
    val p = LocalPalette.current
    val first = remember { FocusRequester() }
    val tell by viewModel.pref(Prefs.UPDATE_CHECK).collectAsState()
    Row(Modifier.fillMaxSize().padding(24.dp, 22.dp, 30.dp, 18.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            PageTitle("CastPro")
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), color = p.muted, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            // coming from the menu lands on the update, not on whatever is nearest
            Column(Modifier.padding(start = 4.dp).focusProperties { onEnter = { first.requestFocus() } }.focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.focusRequester(first)) { UpdateButton(viewModel) }
                Row(
                    Modifier.height(36.dp).tvClick(RoundedCornerShape(18.dp)) { viewModel.set(Prefs.UPDATE_CHECK, !tell) }
                        .background(p.surface).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.update_tell), color = p.text, fontSize = 13.sp, maxLines = 1)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(if (tell) R.string.on_word else R.string.off_word), color = p.muted, fontSize = 13.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.about_body), color = p.text, fontSize = 14.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.about_license), color = p.muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Column(
            Modifier.width(236.dp).clip(RoundedCornerShape(22.dp)).background(p.surface).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.share_title), color = p.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            // dark on white with a margin, whatever the theme: phones need it
            Image(ImageBitmap.imageResource(R.drawable.qr_install), INSTALL_PAGE,
                Modifier.size(172.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(4.dp), filterQuality = FilterQuality.None)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.share_sub), color = p.muted, fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(INSTALL_PAGE, color = p.text, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}
