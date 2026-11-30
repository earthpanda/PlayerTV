package com.ai.playtv.model.bean.domain.source

/** One source and its last discovered candidates; timestamps are epoch milliseconds. */
data class SourceHistoryEntry(
    val id: String,
    val input: String,
    val lastUsedAtMs: Long,
    val items: List<ImportedSource>,
    val partial: Boolean,
    /** Last explicit import; null for entries saved before import times were recorded. */
    val importedAtMs: Long? = null,
)
