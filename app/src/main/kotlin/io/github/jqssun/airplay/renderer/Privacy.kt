package io.github.jqssun.airplay.renderer

// a part of the picture, as fractions of it: x to the right, y down
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float)

object Privacy {
    const val OFF = "off"
    const val ALERTS = "alerts"
    private val WHOLE = Area(0f, 0f, 1f, 1f)

    // where the sender draws its notifications. The TV gets a finished picture and cannot tell
    // when one is there, so the place stays covered all the time
    fun area(mode: String, hideAll: Boolean, model: String, aspect: Float): Area? = when {
        hideAll -> WHOLE
        mode != ALERTS -> null
        model.startsWith("Mac") || model.startsWith("iMac") -> Area(0.66f, 0f, 1f, 0.36f)
        model.startsWith("iPad") -> Area(0f, 0f, 1f, 0.32f)
        aspect < 1f -> Area(0f, 0f, 1f, 0.24f)
        else -> Area(0.18f, 0f, 0.82f, 0.34f) // a phone on its side
    }
}
