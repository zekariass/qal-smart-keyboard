package com.qalsmartkeyboard.ime.sticker

import java.util.Locale

/** A bundled sticker found by the panel's search (U2.5): its pack and the sticker. */
class StickerHit(val pack: StickerPackId, val sticker: PackSticker)

/**
 * The Stickers tab's share of the panel's one search (U2.5): the bundled packs' stickers whose caption contains every word
 * of the query, case-insensitively, in pack order. Pure, on-device and over static data. The person's own stickers have no
 * name to search; they stay on the tab's "My stickers" chip.
 */
object StickerSearch {
    const val MAX_RESULTS = 40

    fun search(query: String): List<StickerHit> {
        val words = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<StickerHit>()
        for (pack in StickerPacks.ALL) {
            for (s in pack.stickers) {
                val label = s.label.lowercase(Locale.ROOT)
                if (words.all { it in label }) {
                    out += StickerHit(pack.id, s)
                    if (out.size >= MAX_RESULTS) return out
                }
            }
        }
        return out
    }
}
