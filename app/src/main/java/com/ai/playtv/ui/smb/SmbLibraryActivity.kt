package com.ai.playtv.ui.smb

import android.content.Intent
import android.view.KeyEvent
import android.view.View
import androidx.activity.OnBackPressedCallback
import com.ai.playtv.R
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.databinding.ActivitySmbLibraryBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.bean.domain.smb.SmbLogin
import com.ai.playtv.model.contract.smb.SmbBrowserEffect
import com.ai.playtv.model.contract.smb.SmbBrowserEvent
import com.ai.playtv.model.contract.smb.SmbBrowserState
import com.ai.playtv.model.contract.smb.SmbLocation
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.sourceentry.LibraryItemAdapter
import com.ai.playtv.ui.sourceentry.LibraryRow
import com.ai.playtv.ui.sourceentry.LibraryRowsAdapter
import com.ai.playtv.ui.sourceentry.LibrarySourceCard
import com.ai.playtv.ui.sourceentry.SourceHistoryAdapter
import com.ai.playtv.ui.tvplayback.TvPlaybackActivity
import java.util.Locale

/** Uses the same shelves and card bindings as the home library. */
class SmbLibraryActivity : BaseMviActivity<ActivitySmbLibraryBinding, SmbBrowserState, SmbBrowserEvent,
    SmbBrowserEffect, SmbBrowserViewModel>(ActivitySmbLibraryBinding::inflate) {
    override val viewModelClass = SmbBrowserViewModel::class.java
    override fun createViewModelFactory() = viewModelFactory(viewModelClass) {
        val app = application as SourcePreviewApplication
        SmbBrowserViewModel(applicationContext, externalPlayback = true, credentialStore = app.smbCredentials)
    }

    private val covers by lazy { (application as SourcePreviewApplication).newLibraryCoverLoader() }
    private lateinit var shelves: LibraryRowsAdapter
    private lateinit var films: LibraryItemAdapter
    private var rendered: SmbBrowserState? = null
    private var passwordLocation: SmbLocation? = null
    private var listingRevision = 0L
    private val folders = SourceHistoryAdapter(onSelect = { card ->
        if (card is LibrarySourceCard.SmbFolder) open(card.name, directory = true)
    }, onFocused = {})

    override fun initView() {
        films = LibraryItemAdapter(covers, LibraryCategory.SERIES, getString(R.string.s_smb_films),
            requestDetails = { shelves.requestDetails() }, awaitIdle = { shelves.awaitIdle() },
            animateFocus = { shelves.animateFocus() }, titleOnly = true) { open(it.name, directory = false) }
        shelves = LibraryRowsAdapter(folders, mapOf(LibraryCategory.SERIES to films),
            sourceTitle = R.string.s_smb_folders, seriesTitle = R.string.s_smb_films, showSourceCount = false)
        binding.smbShelves.setNumColumns(1)
        binding.smbShelves.itemAnimator = null
        binding.smbShelves.adapter = shelves
        binding.smbRetry.setOnClickListener { viewModel.onEvent(SmbBrowserEvent.Retry) }
        binding.smbLogin.setOnClickListener {
            val user = binding.smbDirectoryUser.text.toString()
            val password = binding.smbDirectoryPassword.text.toString()
            if (user.isBlank() && password.isNotEmpty()) {
                binding.smbStatus.setText(R.string.s_smb_username_required)
                binding.smbDirectoryUser.requestFocus()
            } else {
                viewModel.onEvent(SmbBrowserEvent.RetryWith(SmbLogin(user.trim(), password)))
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val state = viewModel.uiState.value
                when {
                    state.host.isEmpty() -> finish()
                    state.failedLocation != null -> {
                        viewModel.onEvent(SmbBrowserEvent.DismissFailure)
                        binding.smbShelves.requestFocus()
                    }
                    else -> viewModel.onEvent(SmbBrowserEvent.Up)
                }
            }
        })
        val host = intent.getStringExtra(EXTRA_HOST)
        if (host.isNullOrBlank()) finish() else viewModel.onEvent(SmbBrowserEvent.OpenServer(host))
    }

    private fun open(name: String, directory: Boolean) {
        viewModel.uiState.value.rows.firstOrNull { it.name == name && it.directory == directory }?.let {
            viewModel.onEvent(SmbBrowserEvent.Open(it))
        }
    }

    override fun render(state: SmbBrowserState) {
        val previous = rendered
        rendered = state
        val host = state.host.ifEmpty { intent.getStringExtra(EXTRA_HOST).orEmpty() }
        binding.smbTitle.text = host
        binding.smbPath.text = listOfNotNull(state.share, state.path.takeIf { it.isNotEmpty() }).joinToString(" / ")
        if (state.busy) binding.smbLoading.setSpinnerOnlyMode() else binding.smbLoading.hide()
        val failed = !state.busy && state.failedLocation != null
        val loginNeeded = failed && state.status in setOf("AUTH_REJECTED", "ACCESS_DENIED")
        // Retain the input through retries for this location and clear it when the attempt ends there.
        if (!state.busy && passwordLocation != state.failedLocation) {
            binding.smbDirectoryPassword.text.clear()
            passwordLocation = state.failedLocation
        }
        binding.smbRecovery.visibility = if (failed) View.VISIBLE else View.GONE
        binding.smbRetry.visibility = if (failed && !loginNeeded) View.VISIBLE else View.GONE
        binding.smbDirectoryUser.visibility = if (loginNeeded) View.VISIBLE else View.GONE
        binding.smbDirectoryPassword.visibility = if (loginNeeded) View.VISIBLE else View.GONE
        binding.smbLogin.visibility = if (loginNeeded) View.VISIBLE else View.GONE
        if (failed && previous?.failedLocation != state.failedLocation) {
            if (loginNeeded) binding.smbDirectoryUser.requestFocus() else binding.smbRetry.requestFocus()
        }
        val hasListing = state.host.isNotEmpty()
        val changed = previous == null || previous.host != state.host || previous.share != state.share ||
            previous.path != state.path || previous.rows != state.rows || previous.focusFolder != state.focusFolder
        if (changed) showListing(state)
        val empty = hasListing && state.rows.none { it.directory || isFilm(it.name) }
        binding.smbStatus.text = when {
            state.status != null -> getString(smbErrorMessage(state.status.orEmpty()))
            !state.busy && empty -> getString(R.string.s_browse_empty)
            else -> ""
        }
    }

    private fun showListing(state: SmbBrowserState) {
        val revision = ++listingRevision
        val folderCards = state.rows.filter { it.directory }.map { LibrarySourceCard.SmbFolder(it.name) }
        val directoryId = "smb:${state.host}/${state.share.orEmpty()}/${state.path}"
        // LibraryItemRow is display data. Its identifiers are scoped to this directory and never saved as history.
        val filmCards = state.rows.filter { !it.directory && isFilm(it.name) }.map {
            LibraryItemRow(directoryId, it.name, it.name)
        }
        val rows = buildList {
            if (folderCards.isNotEmpty()) add(LibraryRow.Sources(folderCards.size))
            if (filmCards.isNotEmpty()) add(LibraryRow.Category(LibraryCategory.SERIES))
        }
        // Child diffs may finish on different frames. Restore focus after both card lists are ready.
        var readyLists = 0
        val onCardsReady: () -> Unit = {
            readyLists++
            if (readyLists == 2 && revision == listingRevision && !isDestroyed) {
                shelves.resetSourcePosition()
                shelves.submitList(rows) {
                    if (rows.isNotEmpty()) restoreListingFocus(revision,
                        folderCards.indexOfFirst { it.name == state.focusFolder }.coerceAtLeast(0))
                }
            }
        }
        folders.submitList(folderCards) { onCardsReady() }
        films.submitList(filmCards) { onCardsReady() }
    }

    private fun restoreListingFocus(revision: Long, position: Int) {
        binding.smbShelves.setSelectedPosition(0)
        binding.smbShelves.post {
            if (isDestroyed || isFinishing || revision != listingRevision ||
                viewModel.uiState.value.failedLocation != null) return@post
            val row = binding.smbShelves.findViewHolderForAdapterPosition(0) as? LibraryRowsAdapter.Holder
            val grid = row?.binding?.shelfRow
            grid?.setSelectedPosition(position)
            if (grid?.requestFocus() != true) binding.smbShelves.requestFocus()
        }
    }

    override fun handleEffect(effect: SmbBrowserEffect) {
        when (effect) {
            SmbBrowserEffect.Exit -> finish()
            is SmbBrowserEffect.Play -> {
                val file = effect.file
                startActivity(Intent(this, TvPlaybackActivity::class.java)
                    .putExtra(TvPlaybackActivity.EXTRA_SMB_HOST, file.host)
                    .putExtra(TvPlaybackActivity.EXTRA_SMB_SHARE, file.share)
                    .putExtra(TvPlaybackActivity.EXTRA_SMB_PATH, file.path))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        shelves.setActive(true)
        val state = viewModel.uiState.value
        if (state.host.isEmpty() && !state.busy && state.failedLocation == null) {
            intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }?.let {
                viewModel.onEvent(SmbBrowserEvent.OpenServer(it))
            }
        } else viewModel.onEvent(SmbBrowserEvent.ResumeBrowse)
    }

    override fun onPause() {
        shelves.setActive(false)
        viewModel.onEvent(SmbBrowserEvent.SuspendBrowse)
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::shelves.isInitialized && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            shelves.onNavigation(event)
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        binding.smbShelves.adapter = null
        covers.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_HOST = "smb_host"
        private val videoExtensions = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "ts", "m2ts", "mts",
            "mpg", "mpeg", "wmv", "flv", "vob", "3gp", "asf", "rm", "rmvb", "ogv")

        private fun isFilm(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExtensions
    }
}

internal fun smbErrorMessage(error: String): Int = when (error) {
    "REQUIRED", "HOST_REQUIRED" -> R.string.s_smb_invalid_address
    "USERNAME_REQUIRED" -> R.string.s_smb_username_required
    "AUTH_REJECTED" -> R.string.s_smb_login_rejected
    "ACCESS_DENIED" -> R.string.s_smb_access_requires_login
    "TIMEOUT" -> R.string.s_smb_connection_timeout
    "STORAGE", "CREDENTIAL_STORE_FAILED" -> R.string.s_smb_save_failed
    else -> R.string.s_smb_connection_failed
}
