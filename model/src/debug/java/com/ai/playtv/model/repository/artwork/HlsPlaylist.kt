package com.ai.playtv.model.repository.artwork

import java.net.URI

/** A bandwidth-tagged entry of an HLS master playlist. */
data class HlsVariant(val uri: URI, val bandwidth: Long?)

/** One media segment and its declared duration. */
data class HlsSegment(val uri: URI, val durationMs: Long?)

/**
 * The parts of an HLS playlist that cover thumbnails need. A media playlist is usable for a frame
 * only when it is on-demand ([endList]), unencrypted and has no byte-range or initialization
 * sections ([usable]); live, encrypted and fMP4 streams fall back to the name tile.
 */
sealed interface HlsPlaylist {
    data class Master(val variants: List<HlsVariant>) : HlsPlaylist
    data class Media(val segments: List<HlsSegment>, val endList: Boolean, val encrypted: Boolean,
        val unsupported: Boolean) : HlsPlaylist {
        val usable: Boolean get() = endList && !encrypted && !unsupported && segments.isNotEmpty()
    }
}

object HlsPlaylists {
    /** Null when [text] is not an HLS playlist. Relative URIs resolve against [base]. */
    fun parse(text: String, base: URI): HlsPlaylist? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull()?.removePrefix("﻿") != "#EXTM3U") return null
        val variants = mutableListOf<HlsVariant>()
        val segments = mutableListOf<HlsSegment>()
        var pendingBandwidth: Long? = null
        var pendingVariant = false
        var pendingDuration: Long? = null
        var endList = false
        var encrypted = false
        var unsupported = false
        for (line in lines.drop(1)) {
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    pendingVariant = true
                    pendingBandwidth = attribute(line, "BANDWIDTH")?.toLongOrNull()
                }
                line.startsWith("#EXTINF:") -> pendingDuration = line.removePrefix("#EXTINF:").substringBefore(',')
                    .toDoubleOrNull()?.takeIf { it >= 0 }?.let { (it * 1000).toLong() }
                line == "#EXT-X-ENDLIST" -> endList = true
                line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> if (line.endsWith("VOD")) endList = true
                line.startsWith("#EXT-X-KEY:") -> if (attribute(line, "METHOD")?.equals("NONE", true) != true) encrypted = true
                line.startsWith("#EXT-X-MAP:") || line.startsWith("#EXT-X-BYTERANGE:") -> unsupported = true
                line.startsWith("#") -> Unit
                else -> {
                    val uri = runCatching { base.resolve(line) }.getOrNull()
                    if (pendingVariant) { if (uri != null) variants += HlsVariant(uri, pendingBandwidth); pendingVariant = false }
                    else if (uri != null) segments += HlsSegment(uri, pendingDuration)
                    pendingDuration = null
                }
            }
        }
        return if (variants.isNotEmpty()) HlsPlaylist.Master(variants)
            else HlsPlaylist.Media(segments, endList, encrypted, unsupported)
    }

    /**
     * The variant whose segments give a clear 512-pixel frame without a large download: the highest
     * bandwidth up to [maxBandwidth], else the lowest available.
     */
    fun pickVariant(variants: List<HlsVariant>, maxBandwidth: Long = 2_500_000): HlsVariant? =
        variants.filter { (it.bandwidth ?: Long.MAX_VALUE) <= maxBandwidth }.maxByOrNull { it.bandwidth ?: 0 }
            ?: variants.minByOrNull { it.bandwidth ?: Long.MAX_VALUE }

    /** About a tenth of the way in, skipping the opening segment that is often a logo or black. */
    fun pickSegment(segments: List<HlsSegment>): HlsSegment? =
        segments.getOrNull((segments.size / 10).coerceIn(minOf(1, segments.size - 1), segments.size - 1))

    private fun attribute(line: String, name: String): String? =
        Regex("(?:^|[:,])$name=(\"[^\"]*\"|[^,]*)").find(line)?.groupValues?.get(1)?.trim('"')
}
