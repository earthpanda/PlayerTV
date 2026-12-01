package com.ai.playtv.model.contract.smb

import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState
import com.ai.playtv.model.bean.domain.smb.SmbLogin

data class SmbBrowserRow(val name: String, val directory: Boolean, val sizeBytes: Long)

/** A server root has no share. Paths are relative to the selected share. */
data class SmbLocation(val host: String, val share: String = "", val path: String = "")

data class SmbBrowserState(
    val busy: Boolean = false,
    val rows: List<SmbBrowserRow> = emptyList(),
    val host: String = "",
    val share: String? = null,
    val path: String = "",
    val dialect: Int = 0,
    val status: String? = null,
    val playing: Boolean = false,
    val phase: String = "IDLE",
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val seekable: Boolean = false,
    val failedLocation: SmbLocation? = null,
    val focusFolder: String? = null,
) : UiState

sealed interface SmbBrowserEvent : UiEvent {
    class Connect(val host: String, val share: String, val username: String, val password: String) : SmbBrowserEvent {
        override fun toString(): String = "Connect(redacted)"
    }
    class ConnectGuest(val host: String, val share: String) : SmbBrowserEvent {
        override fun toString(): String = "ConnectGuest(redacted)"
    }
    data class Open(val row: SmbBrowserRow) : SmbBrowserEvent
    data class OpenServer(val host: String) : SmbBrowserEvent
    class RetryWith(val login: SmbLogin) : SmbBrowserEvent {
        override fun toString(): String = "RetryWith(redacted)"
    }
    data object Retry : SmbBrowserEvent
    data object DismissFailure : SmbBrowserEvent
    data object SuspendBrowse : SmbBrowserEvent
    data object ResumeBrowse : SmbBrowserEvent
    data object Up : SmbBrowserEvent
    data object Toggle : SmbBrowserEvent
    data class SeekBy(val deltaMs: Long) : SmbBrowserEvent
    data object Stop : SmbBrowserEvent
}

sealed interface SmbBrowserEffect : UiEffect {
    data object Exit : SmbBrowserEffect
    /** The player resolves the saved credentials separately; none travel through navigation. */
    data class Play(val file: SmbLocation) : SmbBrowserEffect
}
