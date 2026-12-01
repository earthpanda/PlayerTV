package com.ai.playtv.model.contract.smb

import com.ai.playtv.model.contract.mvi.UiEffect
import com.ai.playtv.model.contract.mvi.UiEvent
import com.ai.playtv.model.contract.mvi.UiState

data class SmbBrowserRow(val name: String, val directory: Boolean, val sizeBytes: Long)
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
) : UiState

sealed interface SmbBrowserEvent : UiEvent {
    class Connect(val host: String, val share: String, val username: String, val password: String) : SmbBrowserEvent {
        override fun toString(): String = "Connect(redacted)"
    }
    class ConnectGuest(val host: String, val share: String) : SmbBrowserEvent {
        override fun toString(): String = "ConnectGuest(redacted)"
    }
    data class Open(val row: SmbBrowserRow) : SmbBrowserEvent
    data object Up : SmbBrowserEvent
    data object Toggle : SmbBrowserEvent
    data class SeekBy(val deltaMs: Long) : SmbBrowserEvent
    data object Stop : SmbBrowserEvent
}

sealed interface SmbBrowserEffect : UiEffect {
    data object Exit : SmbBrowserEffect
}
