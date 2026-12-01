package com.ai.playtv.ui.sourceentry

import androidx.lifecycle.viewModelScope
import com.ai.playtv.di.SourceDiscoveryOwner
import com.ai.playtv.domain.BaseMviViewModel
import com.ai.playtv.model.contract.sourceentry.*
import com.ai.playtv.model.bean.domain.source.ReferenceKind
import com.ai.playtv.model.storage.source.SourceHistoryStore
import com.ai.playtv.model.storage.playback.PlaybackProgressStore
import com.ai.playtv.model.bean.domain.library.LibraryCategories
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.bean.domain.source.SourceHistoryEntry
import com.ai.playtv.model.manager.source.LanSourceReceiver
import com.ai.playtv.model.repository.emby.EmbyConnectError
import com.ai.playtv.model.repository.emby.EmbyConnectException
import com.ai.playtv.model.repository.emby.EmbyRepository
import com.ai.playtv.model.storage.emby.EmbyServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ai.playtv.ui.tvplayback.TvPlaybackViewModel
import com.ai.playtv.service.homecontent.HomeContentActions
import com.ai.playtv.service.homecontent.HomeContentLibrary
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import android.util.Log
import android.content.Context
import com.ai.playtv.model.bean.domain.smb.SmbEndpoint
import com.ai.playtv.model.bean.domain.smb.SmbLogin
import com.ai.playtv.model.storage.smb.SmbCredentialStore
import com.ai.playtv.model.storage.smb.SmbServerStore
import com.ai.playtv.ui.smb.openSmbSession
import com.ai.playtv.ui.smb.smbFailure

class SourceEntryViewModel(private val owner: SourceDiscoveryOwner,
    private val history: SourceHistoryStore, private val embyServers: EmbyServerStore,
    private val emby: EmbyRepository, private val desktop: HomeContentLibrary, private val progress: PlaybackProgressStore,
    private val smbServers: SmbServerStore, private val smbCredentials: SmbCredentialStore, private val context: Context) :
    BaseMviViewModel<SourceEntryState, SourceEntryEvent, SourceEntryEffect>(SourceEntryState()) {
    private var sequence = 0L
    private var job: Job? = null
    private var sessionId: String? = null
    private var handedOff = false
    /** Runs only while the add-source page is visible; owned here so it closes with the screen. */
    private var lanReceiver: LanSourceReceiver? = null
    private var lanStarting = false
    private var embyJob: Job? = null
    private var smbJob: Job? = null
    private var lastProgress = emptyMap<Pair<String, String>, Int>()
    init {
        viewModelScope.launch {
            combine(history.state, progress.revision) { snapshot, _ -> snapshot }.collectLatest { snapshot ->
                // Classification walks every saved candidate (up to 1,000 per source): keep it off the main thread.
                val base = withContext(Dispatchers.Default) { shelves(snapshot.entries) }
                val keys = base.flatMap { shelf -> shelf.items.map { it.historyId to it.itemId } }
                val positions = try {
                    progress.findForSources(keys).mapNotNull { (key, record) -> record.permille?.let { key to it } }.toMap()
                        .also { lastProgress = it }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    Log.w("SourceEntry", "progress read failed: ${error.javaClass.simpleName}")
                    lastProgress
                }
                val shelves = base.map { shelf -> shelf.copy(items = shelf.items.map { row ->
                    row.copy(progressPermille = positions[row.historyId to row.itemId])
                }) }
                setState { copy(history = snapshot.entries.map { entry ->
                    val uri = URI(entry.input)
                    SourceHistoryRow(entry.id, uri.host + uri.rawPath.orEmpty(), entry.lastUsedAtMs, entry.items.size)
                }, shelves = shelves, repositorySuggestions = snapshot.entries.mapNotNull { entry ->
                    val uri = URI(entry.input)
                    if (uri.host.equals("github.com", ignoreCase = true) &&
                        uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }.size == 2)
                        entry.input.substringBefore('?') else null
                }.distinct(), historyLoading = snapshot.loading, historyFailed = snapshot.failed) }
            }
        }
        viewModelScope.launch {
            try { history.load() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Store publishes the failure to the screen. */ }
        }
        viewModelScope.launch {
            embyServers.servers.collect { servers ->
                setState { copy(embyServers = servers.map { EmbyServerRow(it.id, it.name, it.userName) }) }
            }
        }
        viewModelScope.launch {
            try { embyServers.load() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* An unreadable file shows no Emby cards; adding again rewrites it. */ }
        }
        viewModelScope.launch { smbServers.servers.collect { servers -> setState { copy(smbServers = servers) } } }
        viewModelScope.launch {
            try { smbServers.load() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { setState { copy(smb = SmbFormState(error = "STORAGE")) } }
        }
    }
    override fun onEvent(event: SourceEntryEvent) {
        when (event) {
            is SourceEntryEvent.Submit -> {
                if (currentState.loadingId != null || currentState.historyOpening) return
                if (event.url.isBlank()) {
                    setState { copy(error = "REQUIRED") }
                    return
                }
                val id = ++sequence
                setState { copy(loadingId = id, error = null) }
                job?.cancel()
                val (newSessionId, session) = owner.start(event.url)
                sessionId = newSessionId
                handedOff = false
                job = viewModelScope.launch {
                    var errorReported = false
                    session.state.collect { snapshot ->
                        val result = snapshot.result
                        val first = result?.items?.firstOrNull {
                            it.url != TvPlaybackViewModel.KNOWN_CRASHING_WEBM
                        }
                        if (!handedOff && first != null) {
                            if (setEffect(SourceEntryEffect.OpenPlayer(newSessionId))) {
                                handedOff = true
                                setState { copy(loadingId = null) }
                            } else {
                                handedOff = true
                                owner.close(newSessionId)
                                setState { copy(loadingId = null, error = "FAILED") }
                            }
                        } else if (!handedOff && !snapshot.running) {
                            if (!errorReported && snapshot.error == "HTTP_403") {
                                errorReported = true
                                setEffect(SourceEntryEffect.ServerForbidden)
                            }
                            setState { copy(loadingId = null, error = snapshot.error ?: when {
                                ReferenceKind.CLOUD_SHARE in result?.references.orEmpty() -> "CLOUD"
                                ReferenceKind.WEBSITE in result?.references.orEmpty() -> "WEBSITE"
                                result?.partial == true -> "PARTIAL_EMPTY"
                                else -> "EMPTY"
                            }) }
                            owner.close(newSessionId)
                        }
                    }
                }
            }
            is SourceEntryEvent.Cancel -> if (currentState.loadingId == event.id) {
                job?.cancel()
                sessionId?.let(owner::close)
                sessionId = null
                setState { copy(loadingId = null) }
            }
            is SourceEntryEvent.OpenHistory -> {
                if (currentState.loadingId != null || currentState.historyOpening) return
                setState { copy(historyOpening = true) }
                viewModelScope.launch {
                    try {
                        val entry = history.open(event.id)
                        if (entry != null && !setEffect(SourceEntryEffect.OpenHistory(entry.id))) {
                            setState { copy(error = "FAILED") }
                        } else if (entry == null) setState { copy(error = "FAILED") }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { setState { copy(error = "HISTORY_FAILED") } }
                    finally { setState { copy(historyOpening = false) } }
                }
            }
            SourceEntryEvent.ClearError -> setState { copy(error = null) }
            is SourceEntryEvent.OpenItem -> setEffect(SourceEntryEffect.OpenItem(event.historyId, event.itemId))
            is SourceEntryEvent.OpenEmby -> setEffect(SourceEntryEffect.OpenEmby(event.id))
            is SourceEntryEvent.OpenSmb -> setEffect(SourceEntryEffect.OpenSmb(event.host))
            is SourceEntryEvent.ConnectSmb -> connectSmb(event)
            is SourceEntryEvent.OpenDesktopCard -> openDesktopCard(event.actionId)
            is SourceEntryEvent.ConnectEmby -> connectEmby(event)
            is SourceEntryEvent.StartLanReceiver -> startLan(event.pageTemplate)
            SourceEntryEvent.StopLanReceiver -> stopLan()
        }
    }

    private fun connectSmb(event: SourceEntryEvent.ConnectSmb) {
        if (currentState.smb.connecting) return
        val host = SmbEndpoint.parse(event.host)
        if (host == null) {
            setState { copy(smb = SmbFormState(error = "REQUIRED")) }
            return
        }
        if (event.username.isBlank() && event.password.isNotEmpty()) {
            setState { copy(smb = SmbFormState(error = "USERNAME_REQUIRED")) }
            return
        }
        setState { copy(smb = SmbFormState(connecting = true)) }
        smbJob = viewModelScope.launch {
            try {
                val login = SmbLogin(event.username.trim(), event.password)
                // Release the validation session before the browser opens its own session.
                openSmbSession(context, host, "", login).use { session ->
                    session.connect()
                    session.shares()
                }
                try {
                    smbCredentials.remember(host, "", "", login)
                    smbServers.save(host)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setState { copy(smb = SmbFormState(error = "STORAGE")) }
                    return@launch
                }
                setState { copy(smb = SmbFormState(connectedHost = host)) }
                setEffect(SourceEntryEffect.OpenSmb(host))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { setState { copy(smb = SmbFormState(error = smbFailure(error))) } }
        }
    }

    /** Opens what the desktop card shows now: continue the video, play the channel, or open the source's disk page. */
    private fun openDesktopCard(actionId: String) {
        viewModelScope.launch {
            val cards = try { desktop.cards() } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { setState { copy(error = "HISTORY_FAILED") }; return@launch }
            val opened = when (actionId) {
                HomeContentActions.CONTINUE_WATCHING -> cards.video?.let {
                    setEffect(SourceEntryEffect.OpenItem(it.entry.id, it.item.id, it.progress.positionMs))
                }
                HomeContentActions.RECENT_CHANNEL -> cards.channel?.let { setEffect(SourceEntryEffect.OpenItem(it.entry.id, it.item.id)) }
                HomeContentActions.RECENT_SOURCE -> cards.source?.let { onEvent(SourceEntryEvent.OpenHistory(it.id)); true }
                else -> return@launch
            }
            if (opened == null) setState { copy(error = "DESKTOP_GONE") }
        }
    }

    private fun connectEmby(event: SourceEntryEvent.ConnectEmby) {
        if (currentState.emby.connecting) return
        if (event.address.isBlank() || event.username.isBlank()) {
            setState { copy(emby = EmbyFormState(error = "REQUIRED")) }
            return
        }
        setState { copy(emby = EmbyFormState(connecting = true)) }
        embyJob = viewModelScope.launch {
            val result = emby.connect(event.address, event.username, event.password, event.confirmedLocalHttp,
                System.currentTimeMillis())
            val server = result.getOrNull()
            val error = when {
                server != null -> try { embyServers.save(server); null }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { "STORAGE" }
                else -> (result.exceptionOrNull() as? EmbyConnectException)?.reason?.name ?: "BAD_RESPONSE"
            }
            setState { copy(emby = EmbyFormState(error = error, connectedName = if (error == null) server?.name else null,
                confirmHttpFor = event.address.trim().takeIf { error == EmbyConnectError.HTTP_CONFIRM.name })) }
        }
    }

    private fun startLan(pageTemplate: String) {
        if (lanReceiver != null || lanStarting) return
        lanStarting = true
        viewModelScope.launch {
            // Interface lookup and binding touch the network stack: not on the main thread.
            val receiver = withContext(Dispatchers.IO) {
                LanSourceReceiver.open(pageTemplate) { url ->
                    viewModelScope.launch(Dispatchers.Main) {
                        if (lanReceiver == null) return@launch
                        setEffect(SourceEntryEffect.LanReceived(url))
                        onEvent(SourceEntryEvent.Submit(url))
                    }
                }
            }
            lanStarting = false
            if (receiver == null) {
                setState { copy(lanUrl = null, lanUnavailable = true) }
                return@launch
            }
            lanReceiver = receiver
            receiver.start()
            setState { copy(lanUrl = receiver.url, lanUnavailable = false) }
        }
    }

    private fun stopLan() {
        lanReceiver?.close()
        lanReceiver = null
        setState { copy(lanUrl = null) }
    }

    /** Category shelves after the source row; at most [SHELF_LIMIT] entries each, newest source first. */
    private fun shelves(entries: List<SourceHistoryEntry>): List<LibraryShelf> {
        val buckets = LibraryCategory.values().associateWith { mutableListOf<LibraryItemRow>() }
        entries.sortedByDescending { it.lastUsedAtMs }.forEach { entry ->
            entry.items.forEach { item ->
                if (item.url == TvPlaybackViewModel.KNOWN_CRASHING_WEBM) return@forEach
                val bucket = buckets.getValue(LibraryCategories.classify(item))
                if (bucket.size < SHELF_LIMIT) bucket += LibraryItemRow(entry.id, item.id, item.name)
            }
        }
        return LibraryCategory.values().mapNotNull { category ->
            buckets.getValue(category).takeIf { it.isNotEmpty() }?.let { LibraryShelf(category, it) }
        }
    }

    private companion object { const val SHELF_LIMIT = 30 }
    override fun onCleared() {
        lanReceiver?.close()
        lanReceiver = null
        embyJob?.cancel()
        smbJob?.cancel()
        job?.cancel()
        if (!handedOff) sessionId?.let(owner::close)
        super.onCleared()
    }
}
