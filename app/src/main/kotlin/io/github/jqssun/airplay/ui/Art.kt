package io.github.jqssun.airplay.ui

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Artwork is stored large enough for a 4K screen and fitted once to the exact pixels it covers
// here, so it is sharp on any screen and only takes the memory that screen needs.
@Composable
fun Art(@DrawableRes id: Int, modifier: Modifier, melt: Float = 0f) {
    val res = LocalContext.current.resources
    var size by remember { mutableStateOf(IntSize.Zero) }
    val image by produceState<ImageBitmap?>(null, id, size) {
        if (size.width > 0 && size.height > 0) {
            value = withContext(Dispatchers.Default) { fit(res, id, size.width, size.height).let { if (melt > 0) melted(it, size.width, size.height, melt, 0f) else it }.asImageBitmap() }
        }
    }
    Box(modifier.onSizeChanged { size = it }) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// smallest version that still covers w x h
internal fun fit(res: Resources, id: Int, w: Int, h: Int): Bitmap {
    var b = BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false })
    val scale = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
    if (scale >= 1f) return b
    val tw = (b.width * scale).roundToInt(); val th = (b.height * scale).roundToInt()
    // halving first: one big bilinear step skips pixels and shimmers
    while (b.width / 2 >= tw && b.height / 2 >= th) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
    return if (b.width == tw && b.height == th) b else Bitmap.createScaledBitmap(b, tw, th, true)
}
