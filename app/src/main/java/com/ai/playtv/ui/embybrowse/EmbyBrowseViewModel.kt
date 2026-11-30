package com.ai.playtv.ui.embybrowse

import com.ai.playtv.domain.BaseMviViewModel
import com.ai.playtv.model.bean.domain.emby.EmbyItemType
import com.ai.playtv.model.bean.domain.emby.EmbyLibrary
import com.ai.playtv.model.bean.domain.emby.EmbyServer
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseEffect
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseEvent
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseState
import com.ai.playtv.model.contract.embybrowse.EmbyChip
import com.ai.playtv.model.repository.emby.EmbyBrowseError
import com.ai.playtv.model.repository.emby.EmbyBrowseException
import com.ai.playtv.model.repository.emby.EmbyLibraryRepository
import com.ai.playtv.model.storage.emby.EmbyServerStore
import com.ai.playtv.model.storage.playback.PlaybackProgressStore
import com.ai.playtv.model.bean.domain.playback.embyProgressSource
import androidx.lifecycle.viewModelScope
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * One Emby page. Without [seriesId]: the server's libraries as chips and the selected library's
 * movies and series, a page at a time. With [seriesId]: that series' seasons as chips and the
 * selected season's episodes. A newer chip selection supersedes an older load.
 */
class EmbyBrowseViewModel(private val servers: EmbyServerStore, private val library: EmbyLibraryRepository,
    private val serverId: String, private val seriesId: String?, seriesName: String?,
    private val progress: PlaybackProgressStore) :
    BaseMviViewModel<EmbyBrowseState, EmbyBrowseEvent, EmbyBrowseEffect>(
        EmbyBrowseState(title = seriesName, episodes = seriesId != null)) {
    private var server: EmbyServer? = null
    private var libraries: List<EmbyLibrary> = emptyList()
    private var loadJob: Job? = null
    private var generation = 0

    init {
        viewModelScope.launch {
            combine(uiState.map { state -> state.items.filter { it.playable }.map { it.id } }.distinctUntilChanged(),
                progress.revision) { ids, _ -> ids }.collectLatest { ids ->
                try {
                    val values = progress.findForSource(embyProgressSource(serverId), ids).mapNotNull { (id, record) ->
                        record.permille?.let { id to it }
                    }.toMap()
                    if (currentState.items.filter { it.playable }.map { it.id } == ids) setState { copy(progress = values) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { Log.w("EmbyBrowse", "progress read failed: ${error.javaClass.simpleName}") }
            }
        }
        start()
    }

    override fun onEvent(event: EmbyBrowseEvent) {
        when (event) {
            is EmbyBrowseEvent.SelectChip -> if (event.id != currentState.selectedChipId) select(event.id, settle = true)
            EmbyBrowseEvent.LoadMore -> loadMore()
            EmbyBrowseEvent.Retry -> if (server == null || currentState.chips.isEmpty()) start()
                else select(currentState.selectedChipId ?: return, settle = false)
            is EmbyBrowseEvent.Open -> open(event)
        }
    }

    private fun start() {
        loadJob?.cancel()
        val token = ++generation
        setState { copy(loading = true, error = null) }
        loadJob = launchSafe {
            val found = server ?: servers.find(serverId)
            if (found == null) { setState { copy(loading = false, error = MISSING_SERVER) }; return@launchSafe }
            server = found
            if (seriesId == null) {
                setState { copy(title = found.name, subtitle = found.userName) }
                libraries = library.libraries(found).getOrElse { fail(token, it); return@launchSafe }
                if (token != generation) return@launchSafe
                setState { copy(chips = libraries.map { EmbyChip(it.id, it.name) }) }
                val first = libraries.firstOrNull()
                if (first == null) setState { copy(loading = false, selectedChipId = null, items = emptyList()) }
                else load(token, first.id, startIndex = 0)
            } else {
                setState { copy(eyebrow = found.name) }
                val seasons = library.seasons(found, seriesId).getOrElse { fail(token, it); return@launchSafe }
                if (token != generation) return@launchSafe
                setState { copy(chips = seasons.map { EmbyChip(it.id, it.name) }) }
                load(token, seasons.firstOrNull()?.id ?: ALL_EPISODES, startIndex = 0)
            }
        }
    }

    private fun select(chipId: String, settle: Boolean) {
        loadJob?.cancel()
        val token = ++generation
        setState { copy(selectedChipId = chipId, items = emptyList(), hasMore = false, loading = true, loadingMore = false, error = null) }
        loadJob = launchSafe {
            // Focus moving across chips selects each one; only the one the user stops on is loaded.
            if (settle) delay(SETTLE_MS)
            load(token, chipId, startIndex = 0)
        }
    }

    private fun loadMore() {
        val state = currentState
        val chip = state.selectedChipId ?: return
        if (!state.hasMore || state.loading || state.loadingMore || state.episodes) return
        val token = generation
        setState { copy(loadingMore = true) }
        loadJob = launchSafe { load(token, chip, startIndex = state.items.size) }
    }

    private suspend fun load(token: Int, chipId: String, startIndex: Int) {
        val found = server ?: return
        setState { copy(selectedChipId = chipId) }
        if (seriesId != null) {
            val episodes = library.episodes(found, seriesId, chipId.takeIf { it != ALL_EPISODES })
                .getOrElse { fail(token, it); return }
            if (token == generation) setState { copy(items = episodes, hasMore = false, loading = false, error = null) }
            return
        }
        val selected = libraries.firstOrNull { it.id == chipId } ?: return
        val page = library.items(found, selected, startIndex).getOrElse { fail(token, it); return }
        if (token != generation) return
        setState {
            val combined = (if (startIndex == 0) page.items else items + page.items).distinctBy { it.id }
            copy(items = combined, hasMore = page.items.isNotEmpty() && combined.size < page.total,
                loading = false, loadingMore = false, error = null)
        }
    }

    private fun fail(token: Int, failure: Throwable) {
        if (token != generation) return
        val reason = (failure as? EmbyBrowseException)?.reason ?: EmbyBrowseError.BAD_RESPONSE
        // A failed extra page keeps what is shown; the next scroll near the end tries again.
        setState { if (loadingMore) copy(loadingMore = false) else copy(loading = false, error = reason.name) }
    }

    private fun open(event: EmbyBrowseEvent.Open) {
        val item = event.item
        when {
            item.type == EmbyItemType.SERIES -> setEffect(EmbyBrowseEffect.OpenSeries(serverId, item.id, item.name))
            item.playable -> {
                val playlist = if (currentState.episodes) currentState.items.filter { it.playable } else listOf(item)
                setEffect(EmbyBrowseEffect.Play(serverId, playlist, item.id))
            }
        }
    }

    companion object {
        const val MISSING_SERVER = "MISSING_SERVER"
        private const val ALL_EPISODES = "*"
        private const val SETTLE_MS = 250L
    }
}
