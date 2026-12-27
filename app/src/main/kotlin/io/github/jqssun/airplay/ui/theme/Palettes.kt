package io.github.jqssun.airplay.ui.theme

import androidx.compose.ui.graphics.Color

// GERADO por ferramentas/gerar_temas.py a partir do kit Modelos de Apps. Nao edite a mao.
data class Palette(
    val id: String, val namePt: String, val nameEn: String, val dark: Boolean,
    private val bgL: Long, private val bgTopL: Long, private val surfaceL: Long, private val surface2L: Long,
    private val accentL: Long, private val onAccentL: Long, private val textL: Long, private val mutedL: Long,
    private val dangerL: Long,
) {
    val bg get() = Color(bgL); val bgTop get() = Color(bgTopL)
    val surface get() = Color(surfaceL); val surface2 get() = Color(surface2L)
    val accent get() = Color(accentL); val onAccent get() = Color(onAccentL)
    val text get() = Color(textL); val muted get() = Color(mutedL); val danger get() = Color(dangerL)

    // same accent with the lights off, for watching
    fun cinema() = if (dark) this else copy(dark = true, bgL = 0xFF07080D, bgTopL = 0xFF171A26, surfaceL = 0xFF12151E,
        surface2L = 0xFF1E2230, textL = 0xFFF4F6FA, mutedL = 0xFFA6AEBD, dangerL = 0xFFFF8A8A)
}

val PALETTES = listOf(
    Palette("castpro", "CastPro", "CastPro", true, 0xFF050B12, 0xFF0A2A2E, 0xFF0B1A22, 0xFF13272F, 0xFF1FE3B4, 0xFF04241C, 0xFFF3F8FA, 0xFFA3B3BE, 0xFFFF8A8A),
    Palette("grafite-menta", "Grafite e menta", "Graphite & mint", true, 0xFF1B222C, 0xFF232C38, 0xFF232B36, 0xFF2C3542, 0xFF3DDC97, 0xFF0E2419, 0xFFE4E9EE, 0xFF9AA5B1, 0xFFEF8484),
    Palette("pedra-violeta", "Pedra e violeta", "Stone & violet", false, 0xFFE9E7E1, 0xFFF1EFEA, 0xFFF7F6F2, 0xFFEFEDE7, 0xFF7B4DFF, 0xFFFFFFFF, 0xFF2B3631, 0xFF66706B, 0xFFC44848),
    Palette("menta-coral", "Menta e coral", "Mint & coral", false, 0xFFC9E4DE, 0xFFD8EDE8, 0xFFEEF7F4, 0xFFDCEEEA, 0xFFFD6E6E, 0xFF12304A, 0xFF12304A, 0xFF4E6B74, 0xFFC23B3B),
    Palette("gelo-cereja", "Gelo e cereja", "Ice & cherry", false, 0xFFE4E7EC, 0xFFEEF0F3, 0xFFF6F7F9, 0xFFE9ECF0, 0xFFF0284A, 0xFFFFFFFF, 0xFF2D3646, 0xFF646D7C, 0xFFB3261E),
    Palette("receita-violeta", "Receita e violeta", "Recipe & violet", false, 0xFFF3F4F1, 0xFFF8F9F7, 0xFFFFFFFF, 0xFFECEEEA, 0xFF7C4DFF, 0xFFFFFFFF, 0xFF123F37, 0xFF5B6E69, 0xFFC44848),
    Palette("canteiro-capacete", "Canteiro e capacete", "Site & helmet", false, 0xFFE3E4E0, 0xFFECEDEA, 0xFFF4F4F2, 0xFFE9EAE6, 0xFFF2B705, 0xFF2B2E33, 0xFF2B2E33, 0xFF63666B, 0xFFC44848),
    Palette("ringue-cinturao", "Ringue e cinturão", "Ring & belt", false, 0xFFE7E7E5, 0xFFEFEFED, 0xFFF6F6F4, 0xFFECECEA, 0xFFF5C518, 0xFF1C3F7A, 0xFF1A2F57, 0xFF5E6675, 0xFFC44848),
    Palette("marfim-indigo", "Marfim e índigo", "Ivory & indigo", false, 0xFFF1EEE6, 0xFFF6F4EE, 0xFFFBFAF6, 0xFFEDE9E0, 0xFF3D5AFE, 0xFFFFFFFF, 0xFF3E2B22, 0xFF7A6A60, 0xFFC44848),
    Palette("ameixa-neon", "Ameixa e neon", "Plum & neon", true, 0xFF231A2E, 0xFF2E2340, 0xFF2B2138, 0xFF352944, 0xFF39FF14, 0xFF0E1A05, 0xFFF2EEF7, 0xFFA79DB5, 0xFFF08A8A),
    Palette("terminal-ciano", "Terminal e ciano", "Terminal & cyan", true, 0xFF0A1630, 0xFF112042, 0xFF101F3D, 0xFF17284A, 0xFF2FD8F0, 0xFF0A1630, 0xFFE8EEF7, 0xFF8B97AE, 0xFFEF8484),
    Palette("pista-turquesa", "Pista e turquesa", "Track & turquoise", true, 0xFF1F2328, 0xFF282D33, 0xFF272B31, 0xFF30353C, 0xFF14D9C4, 0xFF06201D, 0xFFEEF0F2, 0xFF9BA1A8, 0xFFEF8484),
    Palette("breu-cometa", "Breu e cometa", "Pitch & comet", true, 0xFF14161C, 0xFF1C1F28, 0xFF1C1F26, 0xFF252932, 0xFFFF6B4A, 0xFF2A0E06, 0xFFEEF0F4, 0xFF9AA0AC, 0xFFF08A8A),
    Palette("casco-boia", "Casco e boia", "Hull & buoy", true, 0xFF0F1B33, 0xFF162645, 0xFF15233F, 0xFF1C2C4C, 0xFFFFC83D, 0xFF0F1B33, 0xFFEEF2F7, 0xFF95A1B5, 0xFFEF8484),
)
