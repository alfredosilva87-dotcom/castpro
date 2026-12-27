package io.github.jqssun.airplay.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.ui.theme.LocalPalette
import io.github.jqssun.airplay.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Everything that moves by itself on the home page. The system's "remove animations" setting stops them.
 */
private const val TAU = (2 * PI).toFloat()
private val BLUE = Color(0xFF2F7BFF)
private val VIOLET = Color(0xFF8A4DFF)

/*
 * Draws on a spare processor core into a small bitmap that the screen then shows as one picture.
 * The Fire TV's graphics chip cannot redraw layers of soft light at full size: done there, the
 * whole app fell to 20 frames a second and answered the remote late.
 */
@Composable
private fun Moving(fps: Int, scale: Float, opaque: Boolean, key: Any, modifier: Modifier, draw: DrawScope.(Float) -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val density = LocalDensity.current
    LaunchedEffect(size, key) {
        val w = (size.width * scale).toInt(); val h = (size.height * scale).toInt()
        if (w < 1 || h < 1) return@LaunchedEffect
        // one on screen, one on its way there, one to draw into
        val buffers = List(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(!opaque) } }
        val scope = CanvasDrawScope()
        val small = Density(density.density * scale, density.fontScale)
        val start = withFrameNanos { it }
        var n = 0
        while (true) {
            val now = withFrameNanos { it } // also waits while the app is not on screen
            val b = buffers[n++ % 3]
            withContext(Dispatchers.Default) {
                if (!opaque) b.eraseColor(0)
                scope.draw(small, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(b.asImageBitmap()), Size(w.toFloat(), h.toFloat())) { draw((now - start) / 1e9f) }
            }
            frame = b.asImageBitmap()
            if (!ValueAnimator.areAnimatorsEnabled()) break
            val spent = (System.nanoTime() - now) / 1_000_000
            delay((1000 / fps - spent - 8).coerceAtLeast(1))
        }
    }
    Canvas(modifier.onSizeChanged { size = it }.graphicsLayer()) {
        frame?.let { drawImage(it, dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()), filterQuality = FilterQuality.Low) }
    }
}

// a panel with thickness: light comes from the top left, as in the artwork
fun Modifier.glass(p: Palette, shape: Shape): Modifier = clip(shape)
    .background(Brush.linearGradient(listOf(lerp(p.surface, p.accent, if (p.dark) 0.13f else 0.04f), p.surface, lerp(p.surface, VIOLET, if (p.dark) 0.10f else 0.03f))))
    .border(1.dp, Brush.linearGradient(listOf(
        if (p.dark) p.accent.copy(alpha = 0.65f) else Color.White, p.text.copy(alpha = 0.07f), p.accent.copy(alpha = 0.22f))), shape)

// soft lights drifting behind the page, and a few ribbons
@Composable
fun Aurora(modifier: Modifier) {
    val p = LocalPalette.current
    val blob = remember { glowBitmap() }
    val ribbon = remember { Path() }
    val base = Brush.linearGradient(listOf(p.bg, p.bg, p.bgTop))
    Moving(12, 0.25f, opaque = true, p, modifier) { t ->
        val a = t / 60f * TAU
        drawRect(base)
        val k = if (p.dark) 1f else 0.55f
        glow(blob, p.accent, 0.30f * k, 0.30f + 0.10f * cos(a), 0.02f + 0.10f * sin(a), 0.95f)
        glow(blob, BLUE, 0.30f * k, 0.88f + 0.08f * sin(a), 0.45f + 0.14f * cos(a), 0.90f)
        glow(blob, VIOLET, 0.30f * k, 0.42f + 0.16f * cos(a + 2f), 1.02f + 0.06f * sin(a * 2), 0.95f)
        val cols = listOf(p.accent, BLUE, VIOLET)
        cols.forEachIndexed { i, c ->
            ribbon.rewind()
            for (s in 0..26) {
                val x = s / 26f
                val y = 0.36f - 0.22f * x + 0.022f * i + (0.035f + 0.012f * i) * sin(x * 6.2f + a * (2 + i) + i * 0.9f)
                if (s == 0) ribbon.moveTo(0f, y * size.height) else ribbon.lineTo(x * size.width, y * size.height)
            }
            val b = Brush.horizontalGradient(0.15f to Color.Transparent, 0.6f to c.copy(alpha = 0.55f * k), 1f to c.copy(alpha = 0.15f * k))
            drawPath(ribbon, b, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

private fun glowBitmap(): ImageBitmap {
    val n = 96
    val px = IntArray(n * n) { i ->
        val x = (i % n + 0.5f) / n * 2 - 1; val y = (i / n + 0.5f) / n * 2 - 1
        val f = (1 - (x * x + y * y)).coerceAtLeast(0f)
        ((f * f * 255).toInt() shl 24) or 0xFFFFFF
    }
    val b = android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888)
    return b.asImageBitmap()
}

private fun DrawScope.glow(b: ImageBitmap, c: Color, alpha: Float, cx: Float, cy: Float, r: Float) {
    val w = size.width * r; val h = size.height * r * 1.25f
    drawImage(b, dstOffset = IntOffset((size.width * cx - w / 2).toInt(), (size.height * cy - h / 2).toInt()),
        dstSize = IntSize(w.toInt(), h.toInt()), alpha = alpha, colorFilter = ColorFilter.tint(c))
}

// a TV floating among orbits: comets pass behind and in front of it, and its picture is alive
@Composable
internal fun LiveTv(active: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val blob = remember { glowBitmap() }
    val hill = remember { Path() }; val screen = remember { Path() }
    Moving(30, 0.8f, opaque = false, p to active, modifier) { t ->
        val r = size.minDimension / 2
        val spin = if (active) t / 14f % 1f else 0.12f; val slow = if (active) t / 9f % 1f else 0.12f
        val a = spin * TAU; val b = slow * TAU
        val on = if (active) 1f else 0.35f
        glow(blob, p.accent, (0.34f + 0.10f * sin(b)) * on, 0.46f, 0.46f, 1.05f)
        glow(blob, VIOLET, 0.26f * on, 0.62f, 0.66f, 0.85f)

        val orbits = listOf(
            Orbit(r * 1.10f, 0.30f, -20f, a, p.accent), Orbit(r * 1.06f, 0.36f, 24f, -a + 2f, BLUE), Orbit(r * 0.97f, 0.92f, 0f, a + 4f, VIOLET))
        orbits.forEach { orbit(it, front = false, on) }

        translate(0f, sin(b) * 2.5.dp.toPx() * on) {
            val w = r * 1.42f; val h = w * 0.60f
            val x = center.x - w / 2; val y = center.y - h / 2 - r * 0.05f
            // shadow on the floor, stand, then the body with a lit upper edge
            drawImage(blob, dstOffset = IntOffset((center.x - w * 0.55f).toInt(), (y + h * 1.12f).toInt()),
                dstSize = IntSize((w * 1.1f).toInt(), (h * 0.34f).toInt()), alpha = 0.55f, colorFilter = ColorFilter.tint(Color.Black))
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF39424E), Color(0xFF11151C)), y + h, y + h * 1.22f),
                Offset(center.x - w * 0.06f, y + h * 0.96f), Size(w * 0.12f, h * 0.24f))
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF55606E), Color(0xFF161B23)), y + h * 1.16f, y + h * 1.26f),
                Offset(center.x - w * 0.22f, y + h * 1.17f), Size(w * 0.44f, h * 0.075f), CornerRadius(h * 0.04f))
            val rad = CornerRadius(w * 0.055f)
            drawRoundRect(Brush.linearGradient(listOf(Color(0xFF7C8796), Color(0xFF252C36), Color(0xFF0C0F14)), Offset(x, y), Offset(x + w, y + h)),
                Offset(x, y), Size(w, h), rad)
            val m = w * 0.032f
            val sx = x + m; val sy = y + m; val sw = w - 2 * m; val sh = h - 2 * m
            screen.rewind(); screen.addRoundRect(RoundRect(sx, sy, sx + sw, sy + sh, CornerRadius(w * 0.035f)))
            clipPath(screen) {
                val shift = 0.5f + 0.5f * sin(b)
                drawRect(Brush.linearGradient(listOf(lerp(Color(0xFF12306E), VIOLET, shift * 0.7f), lerp(BLUE, Color(0xFFFF8A6B), 0.25f + 0.5f * shift), lerp(p.accent, Color(0xFFFFC27A), shift * 0.5f)),
                    Offset(sx, sy), Offset(sx + sw * 0.6f, sy + sh)), Offset(sx, sy), Size(sw, sh))
                drawCircle(Color.White.copy(alpha = 0.85f * on), sh * 0.085f, Offset(sx + sw * (0.72f + 0.05f * cos(b)), sy + sh * (0.32f - 0.06f * sin(b))))
                for (i in 0..1) {
                    val base = 0.62f + 0.16f * i
                    hill.rewind(); hill.moveTo(sx, sy + sh)
                    for (s in 0..14) {
                        val u = s / 14f
                        hill.lineTo(sx + sw * u, sy + sh * (base - 0.13f * sin(u * (7f - i * 2) + i * 2 + a * (i + 1)) - 0.05f * cos(u * 15f + i)))
                    }
                    hill.lineTo(sx + sw, sy + sh); hill.close()
                    drawPath(hill, if (i == 0) Color(0xFF17305E).copy(alpha = 0.85f) else Color(0xFF07131F))
                }
                // signal arriving, from the lower left corner
                for (i in 0..2) {
                    val f = (spin * 5 + i / 3f) % 1f
                    val rr = sh * (0.12f + 0.62f * f)
                    drawArc(Color.White.copy(alpha = 0.9f * (1 - f) * on), -90f, 90f, false, Offset(sx + sw * 0.07f - rr, sy + sh * 0.92f - rr), Size(rr * 2, rr * 2),
                        style = Stroke(sh * 0.045f, cap = StrokeCap.Round))
                }
                // glass: a reflection that sweeps across now and then
                val g = sx + sw * (slow * 3.2f - 0.8f)
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.30f), Color.Transparent),
                    Offset(g, sy), Offset(g + sw * 0.34f, sy + sh * 0.5f)), Offset(sx, sy), Size(sw, sh))
                if (!active) drawRect(Color.Black.copy(alpha = 0.55f), Offset(sx, sy), Size(sw, sh))
            }
        }
        orbits.forEach { orbit(it, front = true, on) }
    }
}

private class Orbit(val rx: Float, val flat: Float, tiltDeg: Float, val at: Float, val color: Color) {
    val c = cos(tiltDeg * PI / 180).toFloat(); val s = sin(tiltDeg * PI / 180).toFloat()
    fun point(t: Float, o: Offset): Offset {
        val x = rx * cos(t); val y = rx * flat * sin(t)
        return Offset(o.x + x * c - y * s, o.y + x * s + y * c)
    }
}

// half of an orbit: sin > 0 is the near side. each has two comets with fading tails
private fun DrawScope.orbit(o: Orbit, front: Boolean, on: Float) {
    val n = 40
    for (i in 0 until n) {
        val t = i * TAU / n
        if ((sin(t + TAU / n / 2) > 0) != front) continue
        drawLine(o.color.copy(alpha = (if (front) 0.42f else 0.18f) * on), o.point(t, center), o.point(t + TAU / n, center), 1.dp.toPx())
    }
    val dir = if (o.at < 0) 1 else -1
    repeat(2) { k ->
        for (i in 0..11) {
            val t = o.at + k * PI.toFloat() + dir * i * 0.055f
            val near = sin(t)
            if ((near > 0) != front) continue
            val depth = 0.75f + 0.45f * near      // nearer is bigger
            drawCircle(if (i == 0) Color.White else o.color.copy(alpha = (1 - i / 12f) * 0.75f * on), (3.4f - i * 0.22f).dp.toPx() * depth, o.point(t, center), alpha = on.coerceAtLeast(0.5f))
        }
    }
}

// a picture that melts into the page on the left (and below), baked in once
internal fun melted(src: Bitmap, w: Int, h: Int, left: Float, bottom: Float): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    val k = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
    val m = android.graphics.Matrix().apply { setScale(k, k); postTranslate((w - src.width * k) / 2, (h - src.height * k) / 2) }
    c.drawBitmap(src, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    val mask = android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
    fun fade(x0: Float, y0: Float, x1: Float, y1: Float) {
        mask.shader = android.graphics.LinearGradient(x0, y0, x1, y1, 0, android.graphics.Color.BLACK, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
    }
    if (left > 0) fade(0f, 0f, w * left, 0f)
    if (bottom > 0) fade(0f, h.toFloat(), 0f, h * (1 - bottom))
    return out
}
