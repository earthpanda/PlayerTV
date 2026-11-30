package com.ai.playtv.model.bean.domain.emby

/** A top-level Emby library ("view"), e.g. Movies or TV shows. */
data class EmbyLibrary(val id: String, val name: String, val collectionType: String?)

enum class EmbyItemType { MOVIE, SERIES, SEASON, EPISODE, VIDEO, FOLDER, OTHER }

/**
 * A browsable or playable Emby item. [imageTag] is the primary image revision, null when the item
 * has no poster. [indexNumber] is the episode or season number; [parentIndexNumber] the season of
 * an episode.
 */
data class EmbyItem(
    val id: String,
    val name: String,
    val type: EmbyItemType,
    val year: Int? = null,
    val indexNumber: Int? = null,
    val parentIndexNumber: Int? = null,
    val runTimeMs: Long? = null,
    val imageTag: String? = null,
) {
    val playable: Boolean get() = type == EmbyItemType.MOVIE || type == EmbyItemType.EPISODE || type == EmbyItemType.VIDEO
}

/** One page of a library; [total] is the server's count, so callers know whether more pages exist. */
data class EmbyPage(val items: List<EmbyItem>, val total: Int)
