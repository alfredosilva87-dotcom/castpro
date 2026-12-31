package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.ui.theme.LocalPalette

data class Choice(val label: String, val on: Boolean = false, val note: String? = null, val pick: () -> Unit)
data class ChoiceGroup(val title: String, val choices: List<Choice>, val note: String? = null, val address: String? = null)

internal val raised @Composable get() = LocalPalette.current.let { p ->
    Brush.linearGradient(listOf(lerp(p.surface2, p.accent, 0.16f), p.surface2, p.surface))
}

// stays above the page; the remote cannot leave it other than by choosing or Back
@Composable
internal fun Sheet(onClose: () -> Unit, modifier: Modifier = Modifier, side: Alignment = Alignment.Center, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), side) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier.padding(26.dp).width(400.dp).shadow(28.dp, shape).clip(shape).background(p.bg).background(raised)
                .border(1.dp, p.text.copy(alpha = 0.14f), shape)
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
                .verticalScroll(rememberScrollState()).padding(18.dp, 16.dp),
            content = content
        )
    }
}

@Composable
internal fun ChoicePanel(groups: List<ChoiceGroup>, side: Alignment = Alignment.Center, onClose: () -> Unit) {
    val p = LocalPalette.current
    val start = remember { FocusRequester() }
    var landed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { start.requestFocusUntilLanded(attempts = 30) { landed } }
    val first = remember { groups.firstOrNull { it.choices.isNotEmpty() }.let { g -> g to (g?.choices?.indexOfFirst { it.on }?.coerceAtLeast(0) ?: 0) } }
    Sheet(onClose, side = side) {
        groups.forEachIndexed { n, g ->
            if (n > 0) Spacer(Modifier.height(12.dp))
            Text(g.title, color = p.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            g.note?.let { Text(it, color = p.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp)) }
            g.address?.let {
                Text(it, Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = if (p.dark) 0.35f else 0.08f)).padding(12.dp, 10.dp),
                    color = p.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            g.choices.forEachIndexed { i, c ->
                val shape = RoundedCornerShape(14.dp)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        .then(if (g.title == first.first?.title && i == first.second) Modifier.focusRequester(start).onFocusChanged { if (it.hasFocus) landed = true } else Modifier)
                        .tvClick(shape) { c.pick() }
                        .background(if (c.on) Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.40f), p.accent.copy(alpha = 0.10f))) else Brush.horizontalGradient(listOf(p.text.copy(alpha = 0.07f), p.text.copy(alpha = 0.03f))))
                        .padding(14.dp, 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.label, color = p.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (c.on) FontWeight.SemiBold else FontWeight.Normal)
                        c.note?.let { Text(it, color = p.muted, fontSize = 12.sp, lineHeight = 16.sp) }
                    }
                    if (c.on) Box(Modifier.size(20.dp).clip(CircleShape).background(p.accent), Alignment.Center) { Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = p.onAccent) }
                }
            }
        }
    }
}
