package com.ai.playtv.ui.sourcebrowse

import androidx.lifecycle.viewModelScope
import com.ai.playtv.di.NetworkDependencies
import com.ai.playtv.domain.BaseMviViewModel
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceFolders
import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseEffect
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseEvent
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseState
import com.ai.playtv.model.repository.source.SourceHistoryRefresher
import com.ai.playtv.model.repository.source.SourceRepository
import com.ai.playtv.model.storage.source.SourceHistoryStore
import com.ai.playtv.model.storage.playback.PlaybackProgressStore
import android.util.Log
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * One saved source browsed like a disk: its items grouped by their recorded folders, one level at
 * a time. Opening the page scans the source again in the background (as opening a source did
 * before); the saved result replaces the listing, keeping the user in the deepest folder that still
 * exists. Items saved before folders were recorded are listed at the root until then.
 */
class SourceBrowseViewModel(private val history: SourceHistoryStore, private val repository: SourceRepository,
    private val network: NetworkDependencies, private val historyId: String, private val progress: PlaybackProgressStore) :
    BaseMviViewModel<SourceBrowseState, SourceBrowseEvent, SourceBrowseEffect>(SourceBrowseState()) {
    private var items: List<ImportedSource> = emptyList()
    private val refreshActive = AtomicBoolean(true)
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshToken: Pair<String, String>? = null

    init {
        viewModelScope.launch {
            combine(uiState.map { state -> state.files.map { it.id } }.distinctUntilChanged(), progress.revision) { ids, _ -> ids }
                .collectLatest { ids ->
                    try {
                        val values = progress.findForSource(historyId, ids).mapNotNull { (id, record) ->
                            record.permille?.let { id to it }
                        }.toMap()
                        if (currentState.files.map { it.id } == ids) setState { copy(progress = values) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Log.w("SourceBrowse", "progress read failed: ${error.javaClass.simpleName}") }
                }
        }
        launchSafe {
            val entry = try { history.find(historyId) } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (entry == null) { setState { copy(loading = false, missing = true) }; return@launchSafe }
            show(entry.items, emptyList(), focusFolder = null)
            setState { copy(input = entry.input) }
            refresh(entry)
        }
    }

    override fun onEvent(event: SourceBrowseEvent) {
        when (event) {
            is SourceBrowseEvent.OpenFolder -> show(items, event.path, focusFolder = null)
            is SourceBrowseEvent.Play -> {
                val state = currentState
                if (state.files.any { it.id == event.itemId }) setEffect(SourceBrowseEffect.Play(historyId, state.path, event.itemId))
            }
            SourceBrowseEvent.Up -> {
                val path = currentState.path
                if (path.isEmpty()) setEffect(SourceBrowseEffect.Exit) else show(items, path.dropLast(1), focusFolder = path.last())
            }
        }
    }

    private fun show(all: List<ImportedSource>, path: List<String>, focusFolder: String?) {
        items = all
        val listing = SourceFolders.listing(all, path)
        setState { copy(path = path, folders = listing.folders, files = listing.files, total = all.size, loading = false,
            focusFolder = focusFolder, generation = generation + 1) }
    }

    private fun refresh(entry: SourceHistoryEntry) {
        val token = UUID.randomUUID().toString()
        refreshToken = entry.input to token
        setState { copy(refreshing = true, refreshFailed = false) }
        refreshScope.launch {
            val saved = try {
                SourceHistoryRefresher(repository, history).refresh(entry, token, refreshActive::get)?.saved
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            if (!refreshActive.get()) return@launch
            viewModelScope.launch {
                if (saved == null) { setState { copy(refreshing = false, refreshFailed = true) }; return@launch }
                val path = SourceFolders.nearestExisting(saved.items, currentState.path)
                // Staying in the same folder keeps the focus where it is; a vanished folder lands on its parent.
                val focus = if (path == currentState.path) null else currentState.path.getOrNull(path.size)
                if (saved.items != items || path != currentState.path) show(saved.items, path, focus)
                setState { copy(refreshing = false) }
            }
        }
    }

    override fun onCleared() {
        refreshActive.set(false)
        refreshToken?.let { (input, token) -> history.end(input, token) }
        CoroutineScope(Dispatchers.IO).launch { refreshScope.cancel() }
        network.close()
        super.onCleared()
    }
}
