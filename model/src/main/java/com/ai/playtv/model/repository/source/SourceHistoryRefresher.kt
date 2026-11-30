package com.ai.playtv.model.repository.source

import com.ai.playtv.model.bean.domain.source.SourceDiscovery
import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import com.ai.playtv.model.storage.source.SourceHistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A finished refresh: [saved] is the committed entry, or null when the store refused the result. */
data class SourceRefreshOutcome(val saved: SourceHistoryEntry?, val result: SourceDiscovery)

/**
 * Scans a saved source again and commits the result through [SourceHistoryStore]'s refresh
 * reservation, so only one scan per source saves and a newer one supersedes an older one. The
 * caller owns [token] and may release it early with [SourceHistoryStore.end] when its page closes.
 */
class SourceHistoryRefresher(private val repository: SourceRepository, private val store: SourceHistoryStore) {
    /**
     * Null when the reservation was refused (another scan owns the source, or [entry] is no longer
     * current) or [active] turned false before saving. Scan failures are thrown.
     */
    suspend fun refresh(entry: SourceHistoryEntry, token: String, active: () -> Boolean,
        onUpdate: suspend (SourceDiscovery) -> Unit = {}): SourceRefreshOutcome? {
        try {
            if (!store.beginRefresh(entry, token) || !active()) return null
            val result = repository.discover(entry.input) { update ->
                currentCoroutineContext().ensureActive()
                if (!store.ownsRefresh(entry.input, token)) throw CancellationException("Refresh superseded")
                onUpdate(update)
            }
            currentCoroutineContext().ensureActive()
            if (!active()) return null
            return SourceRefreshOutcome(store.finishRefresh(entry, token, result), result)
        } finally {
            store.end(entry.input, token)
        }
    }
}
