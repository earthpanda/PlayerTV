package com.ai.playtv.model.contract.embybrowse

import com.ai.playtv.model.bean.domain.emby.EmbyItem
import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState

/** A library (server page) or season (series page) in the chip row above the grid. */
data class EmbyChip(val id: String, val name: String)

/**
 * One Emby page: a server's libraries with their movies and series, or one series with its seasons
 * and episodes ([episodes] true). [error] is an [com.ai.playtv.model.repository.emby.EmbyBrowseError]
 * name or MISSING_SERVER; [hasMore] means further library pages can be loaded.
 */
data class EmbyBrowseState(
    val eyebrow: String? = null,
    val title: String? = null,
    val subtitle: String? = null,
    val episodes: Boolean = false,
    val chips: List<EmbyChip> = emptyList(),
    val selectedChipId: String? = null,
    val items: List<EmbyItem> = emptyList(),
    val progress: Map<String, Int> = emptyMap(),
    val hasMore: Boolean = false,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
) : UiState

sealed interface EmbyBrowseEvent : UiEvent {
    data class SelectChip(val id: String) : EmbyBrowseEvent
    data object LoadMore : EmbyBrowseEvent
    data object Retry : EmbyBrowseEvent
    data class Open(val item: EmbyItem) : EmbyBrowseEvent
}

sealed interface EmbyBrowseEffect : UiEffect {
    data class OpenSeries(val serverId: String, val seriesId: String, val name: String) : EmbyBrowseEffect
    /** Plays [items] as one playlist (a season's episodes, or a single movie), starting at [startId]. */
    data class Play(val serverId: String, val items: List<EmbyItem>, val startId: String) : EmbyBrowseEffect
}
