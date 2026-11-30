package com.ai.playtv.ui.sourcebrowse

import android.content.Intent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.ViewModelProvider
import com.ai.playtv.R
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ActivitySourceBrowseBinding
import com.ai.playtv.di.NetworkDependencies
import com.ai.playtv.di.sourceNetworkConfig
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseEffect
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseEvent
import com.ai.playtv.model.contract.sourcebrowse.SourceBrowseState
import com.ai.playtv.model.network.service.source.GithubSourceService
import com.ai.playtv.model.repository.source.SourceRepository
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.sourceentry.SourceCardLabel
import com.ai.playtv.ui.tvplayback.TvPlaybackActivity
import java.net.URI

/**
 * A saved source browsed like a disk: OK opens a folder or plays a file (with that folder's files
 * as the playlist), Back goes up a level and, at the root, leaves. See docs/feature/source-library.md
 * (来源磁盘浏览).
 */
class SourceBrowseActivity : BaseMviActivity<ActivitySourceBrowseBinding, SourceBrowseState, SourceBrowseEvent,
    SourceBrowseEffect, SourceBrowseViewModel>(ActivitySourceBrowseBinding::inflate) {
    companion object {
        const val EXTRA_HISTORY_ID = "source_history_id"
    }
    override val viewModelClass = SourceBrowseViewModel::class.java
    override fun createViewModelFactory(): ViewModelProvider.Factory = viewModelFactory(viewModelClass) {
        val network = NetworkDependencies(sourceNetworkConfig())
        val app = application as SourcePreviewApplication
        SourceBrowseViewModel(app.sourceHistory,
            SourceRepository(network.service(GithubSourceService::class.java)), network, historyId, app.playbackProgress)
    }
    private val historyId: String by lazy { intent.getStringExtra(EXTRA_HISTORY_ID).orEmpty() }
    private val covers: LibraryCoverLoader by lazy { LibraryCoverLoader((application as SourcePreviewApplication).libraryCovers) }
    private val adapter: SourceBrowseAdapter by lazy {
        SourceBrowseAdapter(historyId, covers, kicker = { category ->
            getString(when (category) {
                LibraryCategory.MOVIE -> R.string.s_cover_kicker_movie
                LibraryCategory.SERIES -> R.string.s_cover_kicker_series
                else -> R.string.s_cover_kicker_other
            })
        }) { entry ->
            when (entry) {
                is SourceBrowseEntry.Folder -> viewModel.onEvent(SourceBrowseEvent.OpenFolder(entry.folder.path))
                is SourceBrowseEntry.File -> viewModel.onEvent(SourceBrowseEvent.Play(entry.item.id))
            }
        }
    }
    private var shownGeneration = 0
    private var shownPath: List<String>? = null
    private var shownProgress: Map<String, Int>? = null

    override fun initView() {
        binding.grid.adapter = adapter
        // A level is replaced as a whole; without change animations no fading-out card can keep focus
        // while the grid's selection has moved to the new listing.
        binding.grid.itemAnimator = null
        binding.grid.setNumColumns(SourceBrowseAdapter.COLUMNS)
        binding.grid.setVerticalSpacing(16.pt)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = viewModel.onEvent(SourceBrowseEvent.Up)
        })
    }

    override fun render(state: SourceBrowseState) {
        binding.title.text = state.input?.let(::label).orEmpty()
        binding.path.text = if (state.path.isEmpty()) {
            if (state.loading || state.missing) "" else resources.getQuantityString(R.plurals.s_browse_total, state.total, state.total)
        } else (listOf(binding.title.text.toString()) + state.path).joinToString(getString(R.string.s_browse_path_separator))
        binding.status.text = when {
            state.refreshing -> getString(R.string.s_browse_refreshing)
            state.refreshFailed -> getString(R.string.s_browse_refresh_failed)
            else -> ""
        }

        val empty = !state.loading && !state.missing && state.folders.isEmpty() && state.files.isEmpty()
        binding.grid.visibility = if (state.loading || state.missing || empty) View.INVISIBLE else View.VISIBLE
        binding.stage.visibility = if (state.loading || state.missing || empty) View.VISIBLE else View.GONE
        if (state.loading) binding.loading.setSpinnerOnlyMode() else binding.loading.hide()
        binding.message.text = when {
            state.missing -> getString(R.string.s_browse_missing)
            empty && state.refreshing -> getString(R.string.s_browse_refreshing)
            empty -> getString(R.string.s_browse_empty)
            else -> ""
        }
        val listingChanged = state.generation != shownGeneration
        if (!listingChanged && state.progress == shownProgress) return
        shownGeneration = state.generation
        shownProgress = state.progress
        val entries = SourceBrowseEntry.of(state.folders, state.files, state.progress)
        if (!listingChanged) { adapter.submitList(entries); return }
        val navigated = state.path != shownPath
        shownPath = state.path
        // A new level focuses the folder just left (going up) or the first card; a refreshed level keeps the focused card.
        val keepKey = if (navigated) null else adapter.currentList.getOrNull(binding.grid.selectedPosition)?.key
        adapter.submitList(entries) {
            val target = when {
                keepKey != null -> entries.indexOfFirst { it.key == keepKey }
                state.focusFolder != null -> entries.indexOfFirst { it is SourceBrowseEntry.Folder && it.folder.name == state.focusFolder }
                else -> 0
            }.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
            if (entries.isEmpty()) return@submitList
            if (navigated || !binding.grid.hasFocus()) {
                binding.grid.selectedPosition = target
                binding.grid.post { binding.grid.requestFocus() }
            } else if (keepKey != null && entries.getOrNull(binding.grid.selectedPosition)?.key != keepKey) {
                binding.grid.selectedPosition = target
            }
        }
    }

    private fun label(input: String): String = runCatching {
        val uri = URI(input)
        SourceCardLabel.parse(uri.host + uri.rawPath.orEmpty()).name
    }.getOrDefault(input)

    override fun handleEffect(effect: SourceBrowseEffect) {
        when (effect) {
            is SourceBrowseEffect.Play -> startActivity(Intent(this, TvPlaybackActivity::class.java)
                .putExtra(TvPlaybackActivity.EXTRA_HISTORY_ID, effect.historyId)
                .putExtra(TvPlaybackActivity.EXTRA_ITEM_ID, effect.itemId)
                .putStringArrayListExtra(TvPlaybackActivity.EXTRA_HISTORY_FOLDER, ArrayList(effect.folder)))
            SourceBrowseEffect.Exit -> finish()
        }
    }

    override fun onDestroy() {
        covers.close()
        super.onDestroy()
    }
}
