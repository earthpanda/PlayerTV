package com.ai.playtv.model.contract.sourcebrowse

import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceFolders
import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState

/**
 * A saved source browsed like a disk (docs/feature/source-library.md, 来源磁盘浏览): the [folders]
 * and [files] directly inside [path]. [input] is the saved address, for the page title. [refreshing]
 * while the source is scanned again in the background; [refreshFailed] when that scan could not be
 * saved and the listing is the last saved one. [missing] when the source no longer exists.
 * [focusFolder] names the folder to focus after going up; [generation] changes with every new listing.
 */
data class SourceBrowseState(
    val input: String? = null,
    val path: List<String> = emptyList(),
    val folders: List<SourceFolders.Folder> = emptyList(),
    val files: List<ImportedSource> = emptyList(),
    val progress: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val loading: Boolean = true,
    val missing: Boolean = false,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val focusFolder: String? = null,
    val generation: Int = 0,
) : UiState

sealed interface SourceBrowseEvent : UiEvent {
    data class OpenFolder(val path: List<String>) : SourceBrowseEvent
    data class Play(val itemId: String) : SourceBrowseEvent
    /** Back: up one level, or leave the page at the root. */
    data object Up : SourceBrowseEvent
}

sealed interface SourceBrowseEffect : UiEffect {
    /** Plays the files of [folder] in source [historyId], starting at [itemId]. */
    data class Play(val historyId: String, val folder: List<String>, val itemId: String) : SourceBrowseEffect
    data object Exit : SourceBrowseEffect
}
