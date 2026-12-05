package com.grotto.sanctuary.scene

import com.grotto.sanctuary.settings.MushroomPalette

class CapColors(dark: Int, mid: Int, bright: Int, gill: Int, glow: Int, stem: Int) {
    val dark = Col.opaque(dark)
    val mid = Col.opaque(mid)
    val bright = Col.opaque(bright)
    val gill = Col.opaque(gill)
    val glow = Col.opaque(glow)
    val stem = Col.opaque(stem)
    val shades = intArrayOf(this.dark, this.mid, this.bright)
}

/** caps[0] = primary, caps[1] = secondary, caps[2] = accent. Foliage runs dark → light. */
class ScenePalette(val caps: Array<CapColors>, foliage: IntArray, tunnel: Int) {
    val foliage = IntArray(foliage.size) { Col.opaque(foliage[it]) }
    val tunnel = Col.opaque(tunnel)
}

object Palettes {
    private val BLUE = CapColors(0x123A7A, 0x2F6FD0, 0x7FC4FF, 0xD8F4FF, 0x3A8CFF, 0x6E9BD6)
    private val VIOLET = CapColors(0x3A1A6E, 0x7A3CC0, 0xC58BFF, 0xF3DDFF, 0x9A4DFF, 0x9C84C8)
    private val AMBER = CapColors(0x5A2A12, 0xB0602A, 0xF2A65A, 0xFFE3B0, 0xFF9A3C, 0xC89B72)
    private val CYAN = CapColors(0x0E4A5E, 0x1FA0B8, 0x7CF0FF, 0xE0FFFF, 0x2FD8F0, 0x76B8C8)
    private val INDIGO = CapColors(0x1A1E6A, 0x3B48C8, 0x8A9CFF, 0xE2E6FF, 0x5060FF, 0x7E86C8)
    private val MAGENTA = CapColors(0x5A1250, 0xB0309A, 0xFF7AD8, 0xFFE0F6, 0xFF3EC0, 0xC08AB8)
    private val MOSS = CapColors(0x23401A, 0x4E8A2C, 0xA6E06A, 0xEFFFD0, 0x8CD84A, 0x9AB27A)
    private val GOLD = CapColors(0x5A4210, 0xC09028, 0xFFD86A, 0xFFF4C8, 0xFFC23C, 0xC8B080)

    // Moonpool: Grotto's own default palette.
    private val SEAFOAM = CapColors(0x0B4A52, 0x1A9C9A, 0x6EF2D8, 0xE4FFF6, 0x2FE0C4, 0x74BDB6)
    private val ORCHID = CapColors(0x4A1648, 0x9E3A94, 0xF08AD8, 0xFFE6F8, 0xE85CC8, 0xB892B4)
    private val APRICOT = CapColors(0x5C2E1A, 0xC0703C, 0xFFB57A, 0xFFEAD2, 0xFF9E5C, 0xCCA286)
    private val TEAL_LEAVES = intArrayOf(0x0A1E36, 0x123C5E, 0x1E6480, 0x3E92A6)

    private val BLUE_LEAVES = intArrayOf(0x0C1F44, 0x173B74, 0x2860A8, 0x4E8DD8)
    private val VIOLET_LEAVES = intArrayOf(0x17143F, 0x2B2872, 0x463DA2, 0x6F62D2)
    private val MOSS_LEAVES = intArrayOf(0x0E2420, 0x1A4234, 0x2C6646, 0x579660)

    private val moonpool = ScenePalette(arrayOf(SEAFOAM, ORCHID, APRICOT), TEAL_LEAVES, 0x0C1030)
    private val grotto = ScenePalette(arrayOf(BLUE, VIOLET, AMBER), BLUE_LEAVES, 0x0B1232)
    private val cyan = ScenePalette(arrayOf(CYAN, INDIGO, BLUE), BLUE_LEAVES, 0x081636)
    private val violet = ScenePalette(arrayOf(VIOLET, MAGENTA, INDIGO), VIOLET_LEAVES, 0x140E34)
    private val amber = ScenePalette(arrayOf(AMBER, GOLD, MOSS), MOSS_LEAVES, 0x10142A)

    fun of(p: MushroomPalette): ScenePalette = when (p) {
        MushroomPalette.MOONPOOL -> moonpool
        MushroomPalette.GROTTO -> grotto
        MushroomPalette.CYAN -> cyan
        MushroomPalette.VIOLET -> violet
        MushroomPalette.AMBER -> amber
    }
}
