package com.ai.playtv.model.storage.playback

import com.ai.playtv.model.bean.domain.playback.PlaybackProgress
import com.ai.playtv.model.database.playback.PlaybackProgressDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Installation-scoped positions in a private no-backup database.
 */
class PlaybackProgressStore(private val directory: suspend () -> File) {
    private val mutex = Mutex()
    private var database: PlaybackProgressDatabase? = null
    private val mutableRevision = MutableStateFlow(0L)
    /** Changes only after a successful write; observers re-read the records they display. */
    val revision = mutableRevision.asStateFlow()

    /** Newest first, retaining the existing bounded desktop query. */
    suspend fun recent(): List<PlaybackProgress> = operation { it.recent(RECENT_LIMIT) }

    suspend fun find(historyId: String, itemId: String): PlaybackProgress? =
        operation { it.find(historyId, itemId) }

    /** Only the requested items are read; callers may group visible items by source. */
    suspend fun findForSource(historyId: String, itemIds: Collection<String>): Map<String, PlaybackProgress> =
        if (itemIds.isEmpty()) emptyMap() else operation { it.findForSource(historyId, itemIds) }

    suspend fun findForSources(keys: Collection<Pair<String, String>>): Map<Pair<String, String>, PlaybackProgress> =
        if (keys.isEmpty()) emptyMap() else operation { db ->
            buildMap {
                keys.groupBy({ it.first }, { it.second }).forEach { (source, ids) ->
                    db.findForSource(source, ids).forEach { (item, record) -> put(source to item, record) }
                }
            }
        }

    suspend fun record(progress: PlaybackProgress) = operation {
        if (it.record(progress)) mutableRevision.value += 1L
    }

    private suspend fun <T> operation(block: (PlaybackProgressDatabase) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            val db = database ?: run {
                val location = directory()
                PlaybackProgressDatabase(location).also { database = it }
            }
            block(db)
        }
    }

    companion object {
        private const val RECENT_LIMIT = 50
    }
}
