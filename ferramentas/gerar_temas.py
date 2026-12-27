#!/usr/bin/env python3
"""Gera ui/theme/Palettes.kt a partir do paletas.json do kit Modelos de Apps."""
import json, pathlib, re
kit = pathlib.Path.home()/"Documents/Modelos de Apps/01-design-system"
css = (kit/"tokens.css").read_text()
names = {p["id"]: p for p in json.loads((kit/"paletas.json").read_text())["paletas"]}
EN = {"grafite-menta":"Graphite & mint","pedra-violeta":"Stone & violet","menta-coral":"Mint & coral","gelo-cereja":"Ice & cherry",
"receita-violeta":"Recipe & violet","canteiro-capacete":"Site & helmet","ringue-cinturao":"Ring & belt","marfim-indigo":"Ivory & indigo",
"ameixa-neon":"Plum & neon","terminal-ciano":"Terminal & cyan","pista-turquesa":"Track & turquoise","breu-cometa":"Pitch & comet",
"casco-boia":"Hull & buoy","erp-violeta":"ERP violet"}
rows = ['    Palette("castpro", "CastPro", "CastPro", true, 0xFF050B12, 0xFF0A2A2E, 0xFF0B1A22, 0xFF13272F, 0xFF1FE3B4, 0xFF04241C, 0xFFF3F8FA, 0xFFA3B3BE, 0xFFFF8A8A),']
for m in re.finditer(r'^/\* ([^\n*]+?) — [^\n]*\*/\n(?::root,\n)?:root\[data-palette="([\w-]+)"\] \{(.*?)\n\}', css, re.S|re.M):
    pt, pid, body = m.groups()
    if pid == "erp-violeta": continue   # 13 temas do DayFlow
    v = dict(re.findall(r'--([\w-]+): #([0-9A-F]{6})', body))
    c = ", ".join("0xFF"+v[k] for k in ("bg","bg-top","surface","surface-2","accent","on-accent","text","muted","danger"))
    rows.append(f'    Palette("{pid}", "{pt}", "{EN[pid]}", {str("color-scheme: dark" in body).lower()}, {c}),')
assert len(rows) == 14, len(rows)
out = pathlib.Path(__file__).parent.parent/"app/src/main/kotlin/io/github/jqssun/airplay/ui/theme/Palettes.kt"
out.write_text('''package io.github.jqssun.airplay.ui.theme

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
''' + "\n".join(rows) + '\n)\n')
print(len(rows), "temas")
