package com.ai.playtv.ui.embybrowse

import android.content.Intent
import android.view.KeyEvent
import android.view.View
import androidx.lifecycle.ViewModelProvider
import com.ai.playtv.R
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ActivityEmbyBrowseBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseEffect
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseEvent
import com.ai.playtv.model.contract.embybrowse.EmbyBrowseState
import com.ai.playtv.model.repository.emby.EmbyBrowseError
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.tvplayback.TvPlaybackActivity

/**
 * Browses a signed-in Emby server: libraries → movies and series; a series opens another instance
 * of this page with its seasons → episodes. Playable items open the player, which asks the server
 * for a stream when each item starts. See docs/feature/source-library.md (Emby 浏览与播放).
 */
class EmbyBrowseActivity : BaseMviActivity<ActivityEmbyBrowseBinding, EmbyBrowseState, EmbyBrowseEvent,
    EmbyBrowseEffect, EmbyBrowseViewModel>(ActivityEmbyBrowseBinding::inflate) {
    companion object {
        const val EXTRA_SERVER_ID = "emby_server_id"
        const val EXTRA_SERIES_ID = "emby_series_id"
        const val EXTRA_SERIES_NAME = "emby_series_name"
    }
    override val viewModelClass = EmbyBrowseViewModel::class.java
    override fun createViewModelFactory(): ViewModelProvider.Factory = viewModelFactory(viewModelClass) {
        val app = application as SourcePreviewApplication
        EmbyBrowseViewModel(app.embyServers, app.embyLibrary, serverId, intent.getStringExtra(EXTRA_SERIES_ID),
            intent.getStringExtra(EXTRA_SERIES_NAME), app.playbackProgress)
    }
    private val serverId: String by lazy { intent.getStringExtra(EXTRA_SERVER_ID).orEmpty() }
    private val posters: EmbyPosterLoader by lazy {
        val app = application as SourcePreviewApplication
        EmbyPosterLoader(app.embyServers, app.embyLibrary, serverId)
    }
    private val chipAdapter = EmbyChipAdapter { chip -> viewModel.onEvent(EmbyBrowseEvent.SelectChip(chip.id)) }
    private val cardAdapter: EmbyCardAdapter by lazy {
        EmbyCardAdapter(posters, onSelect = { viewModel.onEvent(EmbyBrowseEvent.Open(it)) }, onFocused = { position ->
            if (position >= cardAdapter.itemCount - columns * 2) viewModel.onEvent(EmbyBrowseEvent.LoadMore)
        })
    }
    private var state = EmbyBrowseState()
    private var columns = EmbyCardAdapter.POSTER_COLUMNS
    private var focusedOnce = false

    override fun initView() {
        binding.chipRow.adapter = chipAdapter
        binding.grid.adapter = cardAdapter
        binding.grid.setItemSpacing(16.pt)
        binding.grid.setNumColumns(columns)
        binding.retry.setOnClickListener { viewModel.onEvent(EmbyBrowseEvent.Retry) }
    }

    override fun render(state: EmbyBrowseState) {
        this.state = state
        binding.eyebrow.text = if (state.episodes) state.eyebrow.orEmpty() else getString(R.string.s_emby_eyebrow)
        binding.title.text = state.title.orEmpty()
        binding.subtitle.text = when {
            !state.episodes -> state.subtitle?.let { getString(R.string.s_emby_signed_in_as, it) }.orEmpty()
            state.loading || state.error != null -> ""
            else -> resources.getQuantityString(R.plurals.s_emby_episode_count, state.items.size, state.items.size)
        }
        val newColumns = if (state.episodes) EmbyCardAdapter.WIDE_COLUMNS else EmbyCardAdapter.POSTER_COLUMNS
        if (newColumns != columns) { columns = newColumns; binding.grid.setNumColumns(columns) }
        cardAdapter.wide = state.episodes
        chipAdapter.submitList(state.chips)
        chipAdapter.selectedId = state.selectedChipId
        binding.chipRow.visibility = if (state.chips.size > 1 || (!state.episodes && state.chips.isNotEmpty())) View.VISIBLE else View.GONE
        cardAdapter.submitList(state.items.map { EmbyCardRow(it, state.progress[it.id]) })

        val empty = !state.loading && state.error == null && state.items.isEmpty()
        binding.grid.visibility = if (state.items.isNotEmpty()) View.VISIBLE else View.INVISIBLE
        binding.stage.visibility = if (state.loading || state.error != null || empty) View.VISIBLE else View.GONE
        if (state.loading) binding.loading.setSpinnerOnlyMode() else binding.loading.hide()
        binding.message.text = when {
            state.loading -> getString(R.string.s_emby_loading)
            state.error != null -> errorText(state.error!!)
            empty && state.chips.isEmpty() && !state.episodes -> getString(R.string.s_emby_no_libraries)
            empty -> getString(R.string.s_emby_empty)
            else -> ""
        }
        binding.retry.visibility = if (state.error != null && state.error != EmbyBrowseViewModel.MISSING_SERVER) View.VISIBLE else View.GONE
        placeInitialFocus()
    }

    /** Lands on the selected chip once the chips arrive, or on the retry action when loading failed. */
    private fun placeInitialFocus() {
        if (state.error != null && binding.retry.visibility == View.VISIBLE && !binding.chipRow.hasFocus()) {
            if (!binding.grid.hasFocus()) binding.retry.requestFocus()
            return
        }
        if (focusedOnce) return
        val target = when {
            binding.chipRow.visibility == View.VISIBLE && state.chips.isNotEmpty() -> binding.chipRow
            state.items.isNotEmpty() -> binding.grid
            else -> return
        }
        focusedOnce = true
        val selected = state.chips.indexOfFirst { it.id == state.selectedChipId }.coerceAtLeast(0)
        if (target === binding.chipRow) binding.chipRow.selectedPosition = selected
        target.post { target.requestFocus() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
            // From the grid's first row, return to the selected chip rather than the nearest one,
            // because focusing a chip switches the library or season.
            KeyEvent.KEYCODE_DPAD_UP -> if (binding.grid.hasFocus() && binding.grid.selectedPosition < columns &&
                binding.chipRow.visibility == View.VISIBLE) {
                binding.chipRow.selectedPosition = state.chips.indexOfFirst { it.id == state.selectedChipId }.coerceAtLeast(0)
                binding.chipRow.requestFocus()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (binding.chipRow.hasFocus()) {
                if (state.items.isNotEmpty()) { binding.grid.selectedPosition = 0; binding.grid.requestFocus() }
                else if (binding.retry.visibility == View.VISIBLE) binding.retry.requestFocus()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun errorText(error: String): String = when (error) {
        EmbyBrowseViewModel.MISSING_SERVER -> getString(R.string.s_emby_error_missing)
        EmbyBrowseError.SIGNED_OUT.name -> getString(R.string.s_emby_error_signed_out)
        EmbyBrowseError.UNREACHABLE.name -> getString(R.string.s_emby_error_unreachable)
        EmbyBrowseError.NOT_FOUND.name -> getString(R.string.s_emby_error_not_found)
        else -> getString(R.string.s_emby_browse_failed)
    }

    override fun handleEffect(effect: EmbyBrowseEffect) {
        when (effect) {
            is EmbyBrowseEffect.OpenSeries -> startActivity(Intent(this, EmbyBrowseActivity::class.java)
                .putExtra(EXTRA_SERVER_ID, effect.serverId).putExtra(EXTRA_SERIES_ID, effect.seriesId)
                .putExtra(EXTRA_SERIES_NAME, effect.name))
            is EmbyBrowseEffect.Play -> startActivity(Intent(this, TvPlaybackActivity::class.java)
                .putExtra(TvPlaybackActivity.EXTRA_EMBY_SERVER_ID, effect.serverId)
                .putStringArrayListExtra(TvPlaybackActivity.EXTRA_EMBY_ITEM_IDS, ArrayList(effect.items.map { it.id }))
                .putStringArrayListExtra(TvPlaybackActivity.EXTRA_NAMES, ArrayList(effect.items.map { item ->
                    item.indexNumber?.takeIf { effect.items.size > 1 }?.let { getString(R.string.s_emby_episode_title, it, item.name) }
                        ?: item.name
                }))
                .putExtra(TvPlaybackActivity.EXTRA_ITEM_ID, effect.startId))
        }
    }

    override fun onDestroy() {
        posters.close()
        super.onDestroy()
    }
}
