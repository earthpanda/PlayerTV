package com.ai.playtv.service.homecontent

import com.ai.playtv.model.bean.domain.library.LibraryCategories
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import com.ai.playtv.model.storage.playback.PlaybackProgressStore
import com.ai.playtv.model.storage.source.SourceHistoryStore
import com.ai.playtv.ui.test.tvplayback.TvPlaybackViewModel

/**
 * The three library cards of the GenTV desktop row, in order (docs/feature/gentv-desktop-display.md):
 * the latest unfinished video, the latest watched live channel and the latest imported source. Each is
 * looked up again when chosen, so the desktop actions carry no source or item ids.
 */
class HomeContentLibrary(private val history: SourceHistoryStore, private val progress: PlaybackProgressStore) {
    data class Watched(val entry: SourceHistoryEntry, val item: ImportedSource, val progress: PlaybackProgress)
    data class Cards(val video: Watched?, val channel: Watched?, val source: SourceHistoryEntry?) {
        val isEmpty: Boolean get() = video == null && channel == null && source == null
    }

    suspend fun cards(): Cards {
        history.load()
        val entries = history.state.value.entries
        if (entries.isEmpty()) return Cards(null, null, null)
        val byId = entries.associateBy { it.id }
        var video: Watched? = null
        var channel: Watched? = null
        for (record in progress.recent()) {
            if (video != null && channel != null) break
            val entry = byId[record.historyId] ?: continue
            val item = entry.items.firstOrNull { it.id == record.itemId } ?: continue
            if (item.url == TvPlaybackViewModel.KNOWN_CRASHING_WEBM) continue
            if (LibraryCategories.classify(item) == LibraryCategory.LIVE) {
                if (channel == null) channel = Watched(entry, item, record)
            } else if (video == null && record.ratio?.let { it > MIN_RATIO && it < MAX_RATIO } == true) {
                video = Watched(entry, item, record)
            }
        }
        return Cards(video, channel, latestImportedSource(entries))
    }

    private companion object {
        /** "Unfinished": watched more than 10% and less than 90% (user requirement, 2026-11-30). */
        const val MIN_RATIO = 0.10
        const val MAX_RATIO = 0.90
    }
}

/** Old entries have no import time; show the most recently used one until an import is recorded. */
internal fun latestImportedSource(entries: List<SourceHistoryEntry>): SourceHistoryEntry? =
    entries.filter { it.importedAtMs != null }.maxByOrNull { it.importedAtMs!! }
        ?: entries.maxByOrNull { it.lastUsedAtMs }
