package com.ai.playtv.model.contract.sourcesearch

import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState

/** One search result; [category] is the library shelf it would sit on, which picks its cover the same way. */
data class SearchRow(val historyId: String, val itemId: String, val name: String,
    val category: LibraryCategory = LibraryCategory.OTHER, val progressPermille: Int? = null)
data class SourceSearchState(
    val query: String = "", val rows: List<SearchRow> = emptyList(),
    val loading: Boolean = true, val failed: Boolean = false,
    val hasItems: Boolean = false, val partial: Boolean = false, val opening: Boolean = false,
    val searching: Boolean = false, val loadingMore: Boolean = false, val hasMore: Boolean = false,
    val pageFailed: Boolean = false,
) : UiState
sealed interface SourceSearchEvent : UiEvent {
    data class Query(val value: String) : SourceSearchEvent
    data class Open(val row: SearchRow) : SourceSearchEvent
    data object LoadMore : SourceSearchEvent
    data object Resume : SourceSearchEvent
}
sealed interface SourceSearchEffect : UiEffect {
    data class OpenPlayer(val historyId: String, val itemId: String) : SourceSearchEffect
}
