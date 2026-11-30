package com.ai.playtv.model.bean.domain.playback

/**
 * Where a library item was last watched: [positionMs] of [durationMs] (null for a live stream or a
 * programme without a known length) at [watchedAtMs]. Identified like a search result, by source and item.
 */
data class PlaybackProgress(val historyId: String, val itemId: String, val positionMs: Long, val durationMs: Long?,
    val watchedAtMs: Long) {
    /** Watched share 0–1, or null when the length is unknown. */
    val ratio: Double? get() = durationMs?.takeIf { it > 0 }?.let { (positionMs.toDouble() / it).coerceIn(0.0, 1.0) }
    val permille: Int? get() = ratio?.let { (it * 1000).toInt().coerceIn(0, 1000) }
}

/** Server identity includes the signed-in user; it cannot collide with a saved URL's hash. */
fun embyProgressSource(serverId: String): String = "emby:$serverId"
