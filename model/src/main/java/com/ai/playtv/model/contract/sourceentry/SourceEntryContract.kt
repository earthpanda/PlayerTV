package com.ai.playtv.model.contract.sourceentry

import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState

/** A saved repository-link source card; [itemCount] is its last discovered candidate count. */
data class SourceHistoryRow(val id: String, val title: String, val lastUsedAtMs: Long, val itemCount: Int = 0)
/** One playable entry on a category shelf; opened as source + item like a search result. */
data class LibraryItemRow(val historyId: String, val itemId: String, val name: String, val progressPermille: Int? = null)
data class LibraryShelf(val category: LibraryCategory, val items: List<LibraryItemRow>)
/** A signed-in Emby server card; selecting it opens the server's libraries. */
data class EmbyServerRow(val id: String, val name: String, val userName: String)
/**
 * Emby form progress; [error] is an [com.ai.playtv.model.repository.emby.EmbyConnectError] name, REQUIRED
 * or STORAGE. [confirmHttpFor] is the local-network HTTP address awaiting the user's confirmation:
 * connecting again with the same address confirms it.
 */
data class EmbyFormState(val connecting: Boolean = false, val error: String? = null, val connectedName: String? = null,
    val confirmHttpFor: String? = null)

/** SMB server root and form state; passwords remain outside the page state. */
data class SmbFormState(val connecting: Boolean = false, val error: String? = null, val connectedHost: String? = null)

data class SourceEntryState(
    val loadingId: Long? = null, val error: String? = null,
    val history: List<SourceHistoryRow> = emptyList(), val historyLoading: Boolean = true,
    val historyFailed: Boolean = false, val historyOpening: Boolean = false,
    val repositorySuggestions: List<String> = emptyList(),
    val shelves: List<LibraryShelf> = emptyList(),
    val embyServers: List<EmbyServerRow> = emptyList(),
    val emby: EmbyFormState = EmbyFormState(),
    val smbServers: List<String> = emptyList(),
    val smb: SmbFormState = SmbFormState(),
    /** `http://ip:port` while the LAN receiver runs; [lanUnavailable] when it could not start. */
    val lanUrl: String? = null, val lanUnavailable: Boolean = false,
) : UiState
sealed interface SourceEntryEvent : UiEvent {
    data class Submit(val url: String) : SourceEntryEvent
    data class Cancel(val id: Long) : SourceEntryEvent
    data class OpenHistory(val id: String) : SourceEntryEvent
    data object ClearError : SourceEntryEvent
    data class OpenItem(val historyId: String, val itemId: String) : SourceEntryEvent
    data class OpenEmby(val id: String) : SourceEntryEvent
    data class OpenSmb(val host: String) : SourceEntryEvent
    class ConnectSmb(val host: String, val username: String, val password: String) : SourceEntryEvent {
        override fun toString(): String = "ConnectSmb(redacted)"
    }
    /** A GenTV desktop library card was chosen; [actionId] is looked up again, so a stale card shows an error. */
    data class OpenDesktopCard(val actionId: String) : SourceEntryEvent
    data class ConnectEmby(val address: String, val username: String, val password: String,
        val confirmedLocalHttp: Boolean = false) : SourceEntryEvent
    /** The page template is the LAN form HTML; the receiver runs only while the add-source page is visible. */
    data class StartLanReceiver(val pageTemplate: String) : SourceEntryEvent
    data object StopLanReceiver : SourceEntryEvent
}
sealed interface SourceEntryEffect : UiEffect {
    data object ServerForbidden : SourceEntryEffect
    data class OpenPlayer(val sessionId: String) : SourceEntryEffect
    data class OpenHistory(val id: String) : SourceEntryEffect
    /** [startMs] > 0 continues the item from there (the desktop's "continue watching"). */
    data class OpenItem(val historyId: String, val itemId: String, val startMs: Long = 0L) : SourceEntryEffect
    /** A phone submitted [url] over the LAN; the page shows it in the field while it is discovered. */
    data class LanReceived(val url: String) : SourceEntryEffect
    data class OpenEmby(val id: String) : SourceEntryEffect
    data class OpenSmb(val host: String) : SourceEntryEffect
}
