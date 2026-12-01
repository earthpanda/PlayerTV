package com.ai.playtv.ui.tvplayback

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewConfiguration
import android.util.TypedValue
import android.widget.FrameLayout
import com.ai.playtv.base.util.pt
import com.ai.playtv.model.bean.domain.player.SubtitleSize
import com.ai.playtv.model.bean.domain.playback.embyProgressSource
import com.ai.playtv.model.storage.source.SourceHistoryStore
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ai.playback.SmbCredentials
import com.ai.playback.SmbMediaSource
import com.ai.playtv.R
import com.ai.playtv.ui.sourceentry.MediaTitle
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.base.ui.message.MessageController
import com.ai.playtv.databinding.ActivityTvPlaybackBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.di.NetworkDependencies
import com.ai.playtv.di.sourceNetworkConfig
import com.ai.playtv.model.network.service.source.GithubSourceService
import com.ai.playtv.model.repository.emby.EmbyBrowseError
import com.ai.playtv.model.repository.emby.EmbyBrowseException
import com.ai.playtv.model.repository.source.SourceRepository
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceKind
import com.ai.playtv.model.contract.tvplayback.TvPlaybackEffect
import com.ai.playtv.model.contract.tvplayback.TvPlaybackEvent
import com.ai.playtv.model.contract.tvplayback.TvPlaybackState
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.sourceentry.SourceEntryActivity
import java.util.Locale
import java.io.IOException

class TvPlaybackActivity : BaseMviActivity<ActivityTvPlaybackBinding, TvPlaybackState,
    TvPlaybackEvent, TvPlaybackEffect, TvPlaybackViewModel>(ActivityTvPlaybackBinding::inflate), SurfaceHolder.Callback {
    companion object {
        const val EXTRA_URLS = "source_urls"
        const val EXTRA_NAMES = "source_names"
        const val EXTRA_KINDS = "source_kinds"
        const val EXTRA_PARTIAL = "source_partial"
        const val EXTRA_SESSION_ID = "source_session_id"
        const val EXTRA_HISTORY_ID = "source_history_id"
        const val EXTRA_ITEM_ID = "source_item_id"
        /** With [EXTRA_HISTORY_ID]: folder of the source's disk page (string list, empty for the root) whose files form the playlist. */
        const val EXTRA_HISTORY_FOLDER = "source_history_folder"
        /** Emby playlist: server id, item ids and [EXTRA_NAMES]; [EXTRA_ITEM_ID] is the item to start. */
        const val EXTRA_EMBY_SERVER_ID = "emby_server_id"
        const val EXTRA_EMBY_ITEM_IDS = "emby_item_ids"
        const val EXTRA_SMB_HOST = "smb_play_host"
        const val EXTRA_SMB_SHARE = "smb_play_share"
        const val EXTRA_SMB_PATH = "smb_play_path"
        /** With [EXTRA_HISTORY_ID] and [EXTRA_ITEM_ID]: position in ms to continue that item from. */
        const val EXTRA_START_MS = "source_start_ms"
        private const val REMOTE_SEEK_UPDATE_MS = 33L
    }
    override val viewModelClass = TvPlaybackViewModel::class.java
    override fun createViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory(viewModelClass) {
            val network = NetworkDependencies(sourceNetworkConfig())
            val app = application as SourcePreviewApplication
            val owner = app.discoveryOwner
            val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
            val session = sessionId?.let(owner::find)
            val urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
            val names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
            val kinds = intent.getStringArrayListExtra(EXTRA_KINDS).orEmpty()
            val sources = urls.mapIndexed { i, url -> ImportedSource(url, names.getOrNull(i) ?: url, url,
                SourceKind.entries.firstOrNull { it.name == kinds.getOrNull(i) } ?: SourceKind.UNKNOWN) }
            val initial = session?.state?.value?.result?.items ?: sources
            val smbHost = intent.getStringExtra(EXTRA_SMB_HOST)
            if (smbHost != null) {
                val share = intent.getStringExtra(EXTRA_SMB_SHARE).orEmpty()
                val path = intent.getStringExtra(EXTRA_SMB_PATH).orEmpty()
                val files = if (share.isBlank() || path.isBlank()) emptyList() else
                    listOf(ImportedSource(path, path.substringAfterLast('/'), "", SourceKind.MEDIA))
                return@viewModelFactory TvPlaybackViewModel(applicationContext,
                    SourceRepository(network.service(GithubSourceService::class.java)), network, files, false,
                    settings = app.playerSettings, smbResolver = { item ->
                        val folder = item.id.substringBeforeLast('/', "")
                        // A successful directory read saved the identity for that exact directory.
                        val login = app.smbCredentials.exact(smbHost, share, folder)
                            ?: throw IOException("SMB directory identity unavailable")
                        SmbMediaSource(smbHost, share, item.id,
                            SmbCredentials(login.username, login.password, login.domain))
                    })
            }
            val embyServerId = intent.getStringExtra(EXTRA_EMBY_SERVER_ID)
            if (embyServerId != null) {
                // Emby items carry no URL here; the server is asked for a stream when each one starts.
                val embyItems = intent.getStringArrayListExtra(EXTRA_EMBY_ITEM_IDS).orEmpty().mapIndexed { i, id ->
                    ImportedSource(id, names.getOrNull(i) ?: id, "", SourceKind.MEDIA)
                }
                return@viewModelFactory TvPlaybackViewModel(applicationContext,
                    SourceRepository(network.service(GithubSourceService::class.java)), network, embyItems, false,
                    initialItemId = intent.getStringExtra(EXTRA_ITEM_ID), settings = app.playerSettings,
                    progress = app.playbackProgress, progressSourceId = embyProgressSource(embyServerId)) { item ->
                    val server = app.embyServers.find(embyServerId)
                        ?: throw EmbyBrowseException(EmbyBrowseError.SIGNED_OUT)
                    app.embyLibrary.streamUrl(server, item.id).getOrThrow()
                }
            }
            TvPlaybackViewModel(applicationContext, SourceRepository(network.service(GithubSourceService::class.java)), network,
                initial, session?.state?.value?.result?.partial ?: intent.getBooleanExtra(EXTRA_PARTIAL, false),
                owner, sessionId, session, app.sourceHistory, intent.getStringExtra(EXTRA_HISTORY_ID),
                intent.getStringExtra(EXTRA_ITEM_ID), intent.getStringArrayListExtra(EXTRA_HISTORY_FOLDER)?.toList(),
                app.playerSettings, app.playbackProgress, intent.getLongExtra(EXTRA_START_MS, 0L),
                progressSourceId = intent.getStringExtra(EXTRA_HISTORY_ID)
                    ?: session?.let { runCatching { SourceHistoryStore.identityForInput(it.input) }.getOrNull() })
        }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var messages: MessageController
    private var state = TvPlaybackState()
    private var previewMs: Long? = null
    private var pendingSeek: PendingSeek? = null
    private var gestureSource: String? = null
    private var downX = 0f
    private var downY = 0f
    private var gestureStartMs = 0L
    private var gestureDurationMs = 0L
    private var touchMode = 0 // 0 undecided, 1 horizontal, 2 vertical
    /** Capture the origin once so playback updates and key repeat do not move it during a hold. */
    private data class RemoteSeek(val keyCode: Int, val downTimeMs: Long, val originMs: Long, val sourceId: String?) {
        val forward: Boolean get() = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
    }
    private val remoteSeekDelayMs = ViewConfiguration.getLongPressTimeout().toLong()
    private var remoteSeek: RemoteSeek? = null
    private var videoTouchActive = false
    private var progressTracking = false
    private var playbackVisible = false
    private var controlsDismissedByUser = false
    private val controlsBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (!state.sourceResolving && state.phase in setOf("INITIALIZING", "BUFFERING", "PLAYING", "PAUSED")) {
                hideControlBars(byUser = true)
            } else {
                isEnabled = false
                try { onBackPressedDispatcher.onBackPressed() } finally { isEnabled = true }
            }
        }
    }
    private val playlistBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closePlaylist()
    }
    private lateinit var settingsPanel: PlayerSettingsPanel
    private val settingsBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { if (!settingsPanel.back()) closeSettings() }
    }
    private val hideControls = Runnable {
        if (canHideControls()) {
            hideControlBars(byUser = false)
        }
    }
    private val seekTimeout = Runnable {
        pendingSeek = null
        render(state)
        scheduleHide()
    }
    private val updateRemoteSeek = object : Runnable {
        override fun run() {
            val seek = remoteSeek ?: return
            val duration = seekableDuration() ?: return
            val movingForMs = SystemClock.uptimeMillis() - seek.downTimeMs - remoteSeekDelayMs
            val target = TvPreviewSeekMath.remoteTarget(seek.originMs, duration, seek.forward, movingForMs) ?: return
            val previous = previewMs
            if (target != previous) {
                previewMs = target
                binding.progress.positionMs = target
                if (previous?.div(1_000) != target / 1_000) binding.elapsed.text = time(target)
            }
            val boundary = if (seek.forward) duration else 0L
            if (target != boundary) {
                handler.postDelayed(this, REMOTE_SEEK_UPDATE_MS)
            }
        }
    }
    private val sourceAdapter = TvPreviewSourceAdapter { row ->
        closePlaylist()
        viewModel.onEvent(TvPlaybackEvent.SelectImported(row.imported))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_SESSION_ID)
        if (id != null && (application as SourcePreviewApplication).discoveryOwner.find(id) == null) {
            startActivity(Intent(this, SourceEntryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }

    override fun initView() {
        messages = MessageController(this)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        binding.video.holder.addCallback(this)
        binding.video.setOnTouchListener { _, event -> onVideoTouch(event) }
        binding.toggle.setOnClickListener { showControls(); togglePlayback() }
        // The playlist callback is registered last so it has priority over the controls.
        onBackPressedDispatcher.addCallback(this, controlsBack)
        onBackPressedDispatcher.addCallback(this, playlistBack)
        onBackPressedDispatcher.addCallback(this, settingsBack)
        settingsPanel = PlayerSettingsPanel(this, binding.settingsOverlay, binding.settingsTitle, binding.settingsSubtitle,
            binding.settingsHint, binding.settingsList) { viewModel.onEvent(it) }
        binding.settingsOverlay.setOnClickListener { closeSettings() }
        binding.settingsButton.setOnClickListener { openSettings() }
        binding.videoFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePicture() }
        binding.bottomControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeSubtitle() }
        binding.playlistOverlay.setOnClickListener { closePlaylist() }
        binding.playlist.setNumColumns(1)
        binding.playlist.adapter = sourceAdapter
        binding.progress.onTracking = { target ->
            resetRemoteSeek()
            progressTracking = true
            handler.removeCallbacks(hideControls)
            showControls(scheduleHide = false)
            gestureSource = state.activeId
            previewMs = target
            if (target == null) binding.hint.setText(R.string.s_tv_preview_seek_unavailable)
            renderProgress()
        }
        binding.progress.onFinishTracking = { target ->
            progressTracking = false
            commitSeek(target, gestureSource)
            previewMs = null
            renderProgress()
            scheduleHide()
        }
    }
    override fun onStart() {
        super.onStart()
        playbackVisible = true
        updateScreenAwake(state)
        viewModel.foreground()
        showControls()
    }
    override fun onStop() {
        playbackVisible = false
        updateScreenAwake(state)
        handler.removeCallbacks(hideControls)
        resetRemoteSeek()
        clearPendingSeek()
        videoTouchActive = false
        progressTracking = false
        previewMs = null
        viewModel.onEvent(TvPlaybackEvent.Background)
        super.onStop()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && resetRemoteSeek()) {
            renderProgress()
            scheduleHide()
        }
    }
    override fun onDestroy() { binding.video.holder.removeCallback(this); viewModel.attachSurface(null); super.onDestroy() }
    override fun surfaceCreated(holder: SurfaceHolder) { viewModel.attachSurface(holder.surface) }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) { viewModel.attachSurface(null) }

    override fun render(state: TvPlaybackState) {
        val previousState = this.state
        val wasPlaying = isPlayingForControls(previousState)
        val previousSourceId = previousState.activeId
        this.state = state
        updateScreenAwake(state)
        val sourceChanged = state.sourceResolving || previousSourceId != state.activeId
        val remoteSeekCanceled = (sourceChanged || seekableDuration() == null) && resetRemoteSeek()
        if (sourceChanged) previewMs = null
        val pending = pendingSeek
        if (pending != null && (state.activeId != pending.sourceId || state.sourceResolving ||
                state.phase in setOf("FAILED", "ENDED", "IDLE", "RELEASING", "RELEASED") ||
                (state.error != null && state.error != pending.initialError) ||
                (pending.appearsReached(state.positionMs, state.durationMs) &&
                    state.phase == (if (pending.playing) "PLAYING" else "PAUSED")))) {
            clearPendingSeek()
        }
        val isPlaying = isPlayingForControls(state)
        if (!isPlaying) {
            handler.removeCallbacks(hideControls)
            val playbackChanged = previousSourceId != state.activeId || previousState.phase != state.phase ||
                previousState.error != state.error || previousState.sourceResolving != state.sourceResolving
            if (wasPlaying || playbackChanged ||
                (!controlsDismissedByUser && binding.bottomControls.visibility != View.VISIBLE)) {
                showControls(scheduleHide = false)
            }
        } else if (!wasPlaying || previousSourceId != state.activeId) {
            if (binding.playlistOverlay.visibility != View.VISIBLE) showControls()
        }
        binding.buffering.visibility = if (state.phase == "BUFFERING") View.VISIBLE else View.GONE
        binding.videoCover.visibility = if (state.hideVideo) View.VISIBLE else View.GONE
        binding.audioWithoutVideo.visibility = if (state.audioWithoutVideo && !state.sourceResolving && state.error == null)
            View.VISIBLE else View.GONE
        binding.buffering.text = getString(R.string.s_tv_preview_buffer_percent, state.bufferedPercent.coerceIn(0, 100))
        val shownPhase = displayedPhase(state)
        val status = getString(when (shownPhase) {
            "INITIALIZING" -> R.string.s_tv_preview_initializing
            "IDLE" -> R.string.s_tv_preview_idle
            "PREPARING" -> R.string.s_tv_preview_preparing
            "PLAYING" -> R.string.s_tv_preview_playing
            "PAUSED" -> R.string.s_tv_preview_paused
            "BUFFERING" -> R.string.s_tv_preview_buffering
            "ENDED" -> R.string.s_tv_preview_ended
            "FAILED" -> R.string.s_tv_preview_failed
            "RELEASING" -> R.string.s_tv_preview_releasing
            "RELEASED" -> R.string.s_tv_preview_released
            else -> R.string.s_tv_preview_status_unknown
        })
        binding.status.text = if (state.sourceResolving) getString(R.string.s_tv_preview_preparing) else if (state.error == "STOP_FAILED") {
            getString(R.string.s_tv_preview_stop_failed)
        } else if (state.error == SOURCE_UNAVAILABLE) {
            getString(R.string.s_tv_preview_source_unavailable)
        } else if (state.error == SOURCE_UNREACHABLE) {
            getString(R.string.s_tv_preview_source_unreachable)
        } else if (state.error == EMBY_NO_STREAM) {
            getString(R.string.s_emby_play_no_stream)
        } else if (state.error == EMBY_SIGNED_OUT) {
            getString(R.string.s_emby_error_signed_out)
        } else if (state.error != null) {
            getString(R.string.s_tv_preview_status_with_error, status)
        } else status
        val sourceName = state.activeName ?: getString(R.string.s_tv_preview_no_source)
        // One steady label above the title; the status chip already says playing, paused or buffering.
        binding.eyebrow.setText(R.string.s_tv_preview_source_label)
        binding.title.text = state.activeName?.let(MediaTitle::label) ?: sourceName
        binding.toggle.setText(if (shownPhase in setOf("PLAYING", "BUFFERING", "PREPARING"))
            R.string.s_tv_preview_pause else R.string.s_tv_preview_play)
        sourceAdapter.submitList(state.imported.map {
            TvPreviewSourceRow(it, it.id == state.activeId, it.id == state.activeId && state.phase == "PLAYING")
        })
        binding.importStatus.text = when {
            state.discoveryRateLimited -> getString(R.string.s_tv_import_rate_limit)
            state.historyFailed -> getString(R.string.s_tv_history_failed)
            state.discoveryRunning -> getString(R.string.s_tv_import_discovering)
            state.discoveryFailed -> getString(R.string.s_tv_import_discovery_failed)
            state.importPartial -> getString(R.string.s_tv_import_partial)
            else -> ""
        }
        binding.importStatus.visibility = if (binding.importStatus.text.isEmpty()) View.GONE else View.VISIBLE
        renderProgress()
        renderSettings(state)
        if (remoteSeekCanceled || (pending != null && pendingSeek == null)) scheduleHide()
    }

    /** Keep the display awake only while this page is visible and playback is active. */
    private fun updateScreenAwake(state: TvPlaybackState) {
        val active = when (state.phase) {
            "PREPARING", "PLAYING", "BUFFERING" -> true
            else -> false
        }
        binding.video.keepScreenOn = playbackVisible && state.error == null && active
    }

    /** Subtitle text and size, picture geometry and the open settings panel follow the page state. */
    private fun renderSettings(state: TvPlaybackState) {
        val text = state.subtitleText
        binding.subtitle.text = text.orEmpty()
        binding.subtitle.visibility = if (text.isNullOrBlank() || state.hideVideo) View.GONE else View.VISIBLE
        val size = when (state.preferences.subtitleSize) {
            SubtitleSize.SMALL -> 32
            SubtitleSize.STANDARD -> 42
            SubtitleSize.LARGE -> 54
            SubtitleSize.EXTRA -> 68
        }
        binding.subtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, size.pt.toFloat())
        placePicture()
        settingsPanel.render(state)
    }

    /** Lays the video view out at the picture's ratio and scales it for the chosen aspect mode. */
    private fun placePicture() {
        val frame = PictureGeometry.frame(state.preferences.picture, state.videoAspect,
            binding.videoFrame.width, binding.videoFrame.height)
        if (frame.width <= 0 || frame.height <= 0) return
        val params = binding.video.layoutParams as FrameLayout.LayoutParams
        if (params.width != frame.width || params.height != frame.height) {
            params.width = frame.width
            params.height = frame.height
            binding.video.layoutParams = params
        }
        binding.video.scaleX = frame.scaleX
        binding.video.scaleY = frame.scaleY
    }

    /** Subtitles sit above the progress bar while the controls show, at the bottom otherwise. */
    private fun placeSubtitle() {
        val controls = binding.bottomControls
        // Leave the fade-in gradient and the status chip clear above the controls.
        val lift = if (controls.visibility == View.VISIBLE) (controls.height - 224.pt).coerceAtLeast(0) else 0
        binding.subtitle.animate().translationY(-lift.toFloat()).setDuration(180L).start()
    }

    private fun openSettings() {
        if (binding.playlistOverlay.visibility == View.VISIBLE) closePlaylist()
        if (resetRemoteSeek()) renderProgress()
        handler.removeCallbacks(hideControls)
        if (isPlayingForControls(state)) hideControlBars(byUser = false)
        settingsBack.isEnabled = true
        settingsPanel.render(state)
        settingsPanel.open()
    }

    private fun closeSettings() {
        settingsBack.isEnabled = false
        settingsPanel.close()
        showControls()
    }

    private fun renderProgress() {
        val duration = if (state.sourceResolving) null else state.durationMs?.takeIf { it > 0 } ?: pendingSeek?.durationMs
        val position = previewMs ?: pendingSeek?.targetMs ?: state.positionMs
        binding.progress.durationMs = duration
        binding.progress.canSeek = !state.sourceResolving && state.seekable && duration != null
        binding.progress.positionMs = if (duration != null) position else 0L
        val unknown = getString(R.string.s_tv_preview_unknown_time)
        binding.elapsed.text = if (duration != null) time(position) else unknown
        binding.duration.text = duration?.let(::time) ?: unknown
    }

    private fun showControls(scheduleHide: Boolean = true) {
        controlsDismissedByUser = false
        binding.topControls.visibility = View.VISIBLE
        binding.bottomControls.visibility = View.VISIBLE
        controlsBack.isEnabled = true
        placeSubtitle()
        binding.hint.setText(R.string.s_tv_preview_controls_hint)
        handler.removeCallbacks(hideControls)
        if (scheduleHide) scheduleHide()
    }

    private fun hideControlBars(byUser: Boolean) {
        handler.removeCallbacks(hideControls)
        if (byUser) {
            resetRemoteSeek()
            videoTouchActive = false
            progressTracking = false
            binding.progress.cancelTracking()
            gestureSource = null
            previewMs = null
            renderProgress()
        }
        controlsDismissedByUser = byUser
        binding.topControls.visibility = View.GONE
        binding.bottomControls.visibility = View.GONE
        controlsBack.isEnabled = false
        placeSubtitle()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideControls)
        if (canHideControls()) handler.postDelayed(hideControls, 5_000L)
    }

    private fun displayedPhase(state: TvPlaybackState): String {
        val pending = pendingSeek
        return if (pending != null && pending.sourceId == state.activeId && !state.sourceResolving &&
            state.phase in setOf("PLAYING", "PAUSED", "BUFFERING")) {
            if (pending.playing) "PLAYING" else "PAUSED"
        } else state.phase
    }

    private fun isPlayingForControls(state: TvPlaybackState): Boolean =
        displayedPhase(state) == "PLAYING" && !state.sourceResolving && state.error == null

    private fun canHideControls(): Boolean = isPlayingForControls(state) &&
        binding.playlistOverlay.visibility != View.VISIBLE && !settingsPanel.visible && remoteSeek == null &&
        !videoTouchActive && !progressTracking && pendingSeek == null

    private fun togglePlayback() {
        val pending = pendingSeek
        if (pending == null) viewModel.onEvent(TvPlaybackEvent.Toggle)
        else {
            val playing = !pending.playing
            pendingSeek = pending.copy(playing = playing)
            viewModel.onEvent(TvPlaybackEvent.SetPlaying(playing))
            render(state)
        }
    }

    private fun clearPendingSeek() {
        handler.removeCallbacks(seekTimeout)
        pendingSeek = null
    }

    private fun openPlaylist() {
        if (resetRemoteSeek()) renderProgress()
        handler.removeCallbacks(hideControls)
        if (isPlayingForControls(state)) {
            hideControlBars(byUser = false)
        }
        binding.playlistOverlay.visibility = View.VISIBLE
        playlistBack.isEnabled = true
        binding.playlist.post {
            if (!isFinishing && !isDestroyed && binding.playlistOverlay.visibility == View.VISIBLE) {
                val index = sourceAdapter.currentList.indexOfFirst { it.id == state.activeId }.coerceAtLeast(0)
                binding.playlist.setSelectedPosition(index)
                binding.playlist.post {
                    if (!isFinishing && !isDestroyed && binding.playlistOverlay.visibility == View.VISIBLE) {
                        binding.playlist.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
                            ?: binding.playlist.requestFocus()
                    }
                }
            }
        }
    }

    private fun closePlaylist() {
        playlistBack.isEnabled = false
        binding.playlistOverlay.visibility = View.GONE
        showControls()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (binding.playlistOverlay.visibility == View.VISIBLE || settingsPanel.visible) return super.dispatchKeyEvent(event)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openSettings()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openPlaylist()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    showControls()
                    togglePlayback()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                handleRemoteSeek(event)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleRemoteSeek(event: KeyEvent) {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount != 0 || videoTouchActive || progressTracking) return
                val origin = previewMs ?: pendingSeek?.targetMs ?: state.positionMs
                resetRemoteSeek()
                showControls(scheduleHide = false)
                val duration = seekableDuration()
                if (duration == null) {
                    binding.hint.setText(R.string.s_tv_preview_seek_unavailable)
                    scheduleHide()
                    return
                }
                val seek = RemoteSeek(event.keyCode, event.downTime, origin, state.activeId)
                remoteSeek = seek
                previewMs = TvPreviewSeekMath.remoteTarget(seek.originMs, duration, seek.forward, movingForMs = 0L)
                renderProgress()
                handler.postAtTime(updateRemoteSeek, seek.downTimeMs + remoteSeekDelayMs + REMOTE_SEEK_UPDATE_MS)
            }
            KeyEvent.ACTION_UP -> {
                val seek = remoteSeek ?: return
                if (event.keyCode != seek.keyCode || event.downTime != seek.downTimeMs) return
                val target = previewMs
                resetRemoteSeek()
                if (!event.isCanceled) commitSeek(target, seek.sourceId)
                renderProgress()
                scheduleHide()
            }
        }
    }

    private fun resetRemoteSeek(): Boolean {
        if (remoteSeek == null) return false
        handler.removeCallbacks(updateRemoteSeek)
        remoteSeek = null
        previewMs = null
        return true
    }

    private fun onVideoTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (resetRemoteSeek()) renderProgress()
                videoTouchActive = true
                downX = event.x; downY = event.y; touchMode = 0
                gestureStartMs = pendingSeek?.targetMs ?: state.positionMs
                gestureDurationMs = state.durationMs ?: pendingSeek?.durationMs ?: 0L
                gestureSource = state.activeId
                showControls(scheduleHide = false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!videoTouchActive) return true
                val dx = event.x - downX
                val dy = event.y - downY
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                if (touchMode == 0) touchMode = TvPreviewSeekMath.axis(dx, dy, slop)
                if (touchMode == 1) {
                    if (state.seekable && gestureDurationMs > 0 && binding.video.width > 0 && gestureSource == state.activeId) {
                        previewMs = TvPreviewSeekMath.drag(gestureStartMs, dx, binding.video.width, gestureDurationMs)
                        renderProgress()
                    } else binding.hint.setText(R.string.s_tv_preview_seek_unavailable)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!videoTouchActive) return true
                videoTouchActive = false
                if (touchMode == 1) commitSeek(previewMs, gestureSource)
                else if (TvPreviewSeekMath.opensPlaylist(touchMode, event.y - downY,
                        ViewConfiguration.get(this).scaledTouchSlop)) openPlaylist()
                previewMs = null
                renderProgress()
                if (binding.playlistOverlay.visibility != View.VISIBLE) scheduleHide()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                videoTouchActive = false
                previewMs = null
                renderProgress()
                scheduleHide()
                return true
            }
        }
        return false
    }

    private fun seekableDuration(): Long? =
        state.durationMs?.takeIf { it > 0L && state.seekable && !state.sourceResolving }

    private fun commitSeek(target: Long?, sourceId: String?) {
        if (target != null && sourceId == state.activeId) {
            val duration = seekableDuration() ?: return
            val oldPending = pendingSeek
            pendingSeek = PendingSeek(state.activeId, target.coerceIn(0L, duration), state.positionMs, duration,
                state.error, oldPending?.playing ?: (state.phase in setOf("PLAYING", "BUFFERING", "PREPARING")))
            handler.removeCallbacks(seekTimeout)
            handler.postDelayed(seekTimeout, 15_000L)
            viewModel.onEvent(TvPlaybackEvent.SeekTo(target))
        }
    }
    override fun handleEffect(effect: TvPlaybackEffect) {
        when (effect) {
            TvPlaybackEffect.ServerForbidden -> messages.show(getString(R.string.s_tv_http_forbidden))
            is TvPlaybackEffect.SettingRejected -> messages.show(getString(when (effect.setting) {
                "SPEED" -> R.string.s_setting_rejected_speed
                "AUDIO" -> R.string.s_setting_rejected_audio
                "SUBTITLE" -> R.string.s_setting_rejected_subtitle
                "LOOP" -> R.string.s_setting_rejected_loop
                else -> R.string.s_setting_rejected_save
            }))
            TvPlaybackEffect.SleepFinished -> finish()
        }
    }
    private fun time(ms: Long): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }
}
