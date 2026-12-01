package com.ai.playtv.ui.smb

import android.content.Context
import android.view.Surface
import androidx.lifecycle.viewModelScope
import com.ai.playback.AndroidPlayer
import com.ai.playback.CommandResult
import com.ai.playback.PlaybackOptions
import com.ai.playback.PlaybackPhase
import com.ai.playback.SmbCredentials
import com.ai.playback.SmbMediaSource
import com.ai.playback.SmbSession
import com.ai.playtv.domain.BaseMviViewModel
import com.ai.playtv.model.bean.domain.smb.SmbLogin
import com.ai.playtv.model.contract.smb.*
import com.ai.playtv.model.storage.smb.SmbCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SmbBrowserViewModel(private val context: Context, private val externalPlayback: Boolean = false,
    private val credentialStore: SmbCredentialStore = SmbCredentialStore(context)) :
    BaseMviViewModel<SmbBrowserState, SmbBrowserEvent, SmbBrowserEffect>(SmbBrowserState()) {
    private var session: SmbSession? = null
    private var credentials = SmbLogin()
    private var job: Job? = null
    private var generation = 0L
    private var deniedPath: String? = null
    private var openingPlayback = false
    private var player: AndroidPlayer? = null
    private var playerGeneration = -1L
    private var surface: Surface? = null

    init {
        if (!externalPlayback) viewModelScope.launch {
            try {
                val instance = AndroidPlayer.create(context)
                player = instance
                surface?.let { instance.setSurface(it) }
                instance.state.collect { snapshot ->
                    if (currentState.playing && snapshot.generation == playerGeneration) setState { copy(phase = snapshot.phase.name,
                        positionMs = snapshot.positionMs, durationMs = snapshot.durationMs, seekable = snapshot.seekable,
                        status = if (snapshot.phase == PlaybackPhase.FAILED) "PLAY_FAILED" else status) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { setState { copy(status = "PLAYER_FAILED") } }
        }
    }

    fun surface(value: Surface?) {
        surface = value
        player?.setSurface(value)
    }

    override fun onEvent(event: SmbBrowserEvent) {
        when (event) {
            is SmbBrowserEvent.Connect -> {
                val explicit = if (event.username.isNotEmpty() || event.password.isNotEmpty())
                    SmbLogin(event.username, event.password) else null
                connect(event.host, event.share, explicit)
            }
            is SmbBrowserEvent.ConnectGuest -> connect(event.host, event.share, SmbLogin())
            is SmbBrowserEvent.OpenServer -> if (!currentState.busy && currentState.host.isEmpty()) {
                openConnection(event.host, "", "")
            }
            SmbBrowserEvent.Retry -> if (!currentState.busy) currentState.failedLocation?.let {
                openConnection(it.host, it.share, it.path)
            }
            is SmbBrowserEvent.RetryWith -> if (!currentState.busy) currentState.failedLocation?.let {
                openConnection(it.host, it.share, it.path, event.login)
            }
            SmbBrowserEvent.DismissFailure -> setState { copy(status = null, failedLocation = null) }
            SmbBrowserEvent.SuspendBrowse -> {
                generation++
                openingPlayback = false
                job?.cancel()
                session?.close()
                session = null
                setState { copy(busy = false) }
            }
            SmbBrowserEvent.ResumeBrowse -> {
                val state = currentState
                if (session == null && !state.busy && state.host.isNotEmpty() && state.failedLocation == null) {
                    openConnection(state.host, state.share.orEmpty(), state.path, focusFolder = state.focusFolder)
                }
            }
            is SmbBrowserEvent.Open -> {
                if (currentState.busy || currentState.playing || openingPlayback) return
                val share = currentState.share
                if (share == null) openConnection(currentState.host, event.row.name, "")
                else if (event.row.directory) openConnection(currentState.host, share, join(currentState.path, event.row.name))
                else if (externalPlayback) {
                    if (currentState.status == "CREDENTIAL_STORE_FAILED") return
                    val file = SmbLocation(currentState.host, share, join(currentState.path, event.row.name))
                    // Free the browsing tree connection before the player opens its own file session.
                    session?.close()
                    session = null
                    openingPlayback = setEffect(SmbBrowserEffect.Play(file))
                }
                else play(share, join(currentState.path, event.row.name))
            }
            SmbBrowserEvent.Up -> {
                if (currentState.playing) stopPlayer()
                else if (currentState.busy) {
                    generation++
                    job?.cancel()
                    session?.close()
                    session = null
                    setState { copy(busy = false) }
                }
                else if (currentState.share == null) setEffect(SmbBrowserEffect.Exit)
                else if (currentState.path.isNotEmpty())
                    openConnection(currentState.host, currentState.share.orEmpty(), currentState.path.substringBeforeLast('/', ""),
                        focusFolder = currentState.path.substringAfterLast('/'))
                else openConnection(currentState.host, "", "", focusFolder = currentState.share)
            }
            SmbBrowserEvent.Toggle -> player?.let {
                if (it.state.value.phase == PlaybackPhase.PLAYING) it.pause() else it.play()
            }
            is SmbBrowserEvent.SeekBy -> player?.let {
                val snapshot = it.state.value
                if (snapshot.seekable && snapshot.durationMs != null)
                    it.seekTo((snapshot.positionMs + event.deltaMs).coerceIn(0, snapshot.durationMs!!))
            }
            SmbBrowserEvent.Stop -> stopPlayer()
        }
    }

    private fun connect(rawHost: String, rawShare: String, explicit: SmbLogin?) {
        if (currentState.playing || currentState.busy) return
        val host = rawHost.trim()
        if (host.isEmpty()) { setState { copy(status = "HOST_REQUIRED") }; return }
        val sameHost = host.equals(currentState.host, ignoreCase = true)
        val share = rawShare.trim().ifEmpty { if (sameHost) currentState.share.orEmpty() else "" }
        val path = if (sameHost && share == currentState.share) deniedPath ?: currentState.path else ""
        openConnection(host, share, path, explicit)
    }

    private fun openConnection(host: String, share: String, path: String, explicit: SmbLogin? = null,
        focusFolder: String? = null) {
        val request = ++generation
        job?.cancel()
        val previousSession = session
        val sameHost = host.equals(currentState.host, ignoreCase = true)
        val sameShare = sameHost && share == currentState.share.orEmpty()
        val previousLogin = credentials
        val previousDialect = currentState.dialect
        setState { copy(busy = true, status = null, failedLocation = null) }
        job = viewModelScope.launch {
            var storageFailed = false
            val saved = try {
                credentialStore.candidates(host, share, path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                storageFailed = true
                emptyList()
            }
            val attempts = if (explicit != null) {
                if (externalPlayback) listOf(explicit) else listOf(explicit, SmbLogin()).distinct()
            } else {
                (saved + listOfNotNull(previousLogin.takeIf { sameHost }) + SmbLogin()).distinct()
            }
            var failure = "CONNECT_FAILED"
            var rejected = false
            var canReusePrevious = sameShare && previousSession != null
            for (login in attempts) {
                if (request != generation) return@launch
                var candidate: SmbSession? = null
                try {
                    val reuse = canReusePrevious && login == previousLogin
                    if (externalPlayback && !reuse) {
                        // Pages keep their last listing even when the old tree has to close first.
                        session?.close()
                        session = null
                        canReusePrevious = false
                    }
                    val current = if (reuse) checkNotNull(previousSession)
                        else openSmbSession(context, host, share, login).also { candidate = it }
                    val dialect = if (reuse) previousDialect else current.connect()
                    val entries = if (share.isEmpty()) current.shares() else current.list(path)
                    if (request != generation) return@launch
                    try {
                        // A failed explicit login must not replace another saved identity with guest.
                        if (externalPlayback || !(login.isGuest && rejected && saved.isNotEmpty())) {
                            credentialStore.remember(host, share, path, login)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        storageFailed = true
                    }
                    if (request != generation) return@launch
                    if (!reuse) {
                        session?.close()
                        session = candidate
                        candidate = null
                    }
                    credentials = login
                    deniedPath = null
                    setState { copy(busy = false, host = host, share = share.ifEmpty { null }, path = path,
                        rows = entries.map { SmbBrowserRow(it.name, it.directory, it.sizeBytes) },
                        dialect = dialect, status = if (storageFailed) "CREDENTIAL_STORE_FAILED" else null,
                        focusFolder = focusFolder) }
                    return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failure = smbFailure(error)
                    if (failure == "AUTH_REJECTED" && !login.isGuest) {
                        rejected = true
                        try {
                            credentialStore.forgetRejected(host, share, path, login)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            storageFailed = true
                        }
                    }
                    if (failure != "AUTH_REJECTED" && failure != "ACCESS_DENIED") break
                } finally {
                    candidate?.close()
                }
            }
            if (request == generation) {
                if (sameShare && (failure == "ACCESS_DENIED" || rejected)) deniedPath = path
                val status = when {
                    storageFailed -> "CREDENTIAL_STORE_FAILED"
                    rejected -> "AUTH_REJECTED"
                    else -> failure
                }
                setState { copy(busy = false, status = status, failedLocation = SmbLocation(host, share, path)) }
            }
        }
    }

    private fun play(share: String, path: String) {
        val instance = player ?: run { setState { copy(status = "PLAYER_FAILED") }; return }
        val login = credentials
        val result = instance.loadSmb(SmbMediaSource(currentState.host, share, path,
            SmbCredentials(login.username, login.password, login.domain)),
            PlaybackOptions(playWhenReady = true))
        if (result is CommandResult.Accepted) {
            playerGeneration = instance.state.value.generation
            setState { copy(playing = true, phase = "PREPARING", status = null) }
        }
        else setState { copy(status = "PLAY_FAILED") }
    }

    private fun stopPlayer() {
        player?.stop()
        playerGeneration = -1L
        setState { copy(playing = false, phase = "IDLE", positionMs = 0, durationMs = null, seekable = false) }
    }

    private fun join(parent: String, name: String) = if (parent.isEmpty()) name else "$parent/$name"
    override fun onCleared() {
        generation++
        job?.cancel()
        session?.close()
        session = null
        player?.close()
        player = null
        credentials = SmbLogin()
        super.onCleared()
    }

}
