package com.ai.playtv.ui.sourcesearch

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.GridLayout
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.SourcePreviewApplication
import com.ai.playtv.base.util.setTextPtSize
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ActivitySourceSearchBinding
import com.ai.playtv.di.viewModelFactory
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourcesearch.*
import com.ai.playtv.ui.BaseMviActivity
import com.ai.playtv.ui.TvGridScrollBehavior
import com.ai.playtv.ui.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.tvplayback.TvPlaybackActivity

class SourceSearchActivity : BaseMviActivity<ActivitySourceSearchBinding, SourceSearchState,
    SourceSearchEvent, SourceSearchEffect, SourceSearchViewModel>(ActivitySourceSearchBinding::inflate) {
    private companion object {
        const val KEY_FOCUS_SCALE = 1.08f
        const val ARTWORK_RESUME_DELAY_MS = 200L
        const val ROW_PREPARE_DELAY_MS = 300L
        const val PREPARED_ROWS = 2
        val DIRECTION_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
    }
    override val viewModelClass = SourceSearchViewModel::class.java
    private var restoredQuery = ""
    private var restoredKey = 9
    private var lastKey: View? = null
    private var lastKeyIndex = 9
    private var covers: LibraryCoverLoader? = null
    private var renderedQuery: String? = null
    private var resetSelection = false
    private var groupedSource: List<SearchRow>? = null
    private var groupedResults: List<List<SearchRow>> = emptyList()
    private val pressedDirections = mutableSetOf<Int>()
    private var focusVisualsSuppressed = false
    private var resultsReady = false
    private var verticalStartColumn: Int? = null
    private var heldColumn: Int? = null
    private var heldQuery: String? = null
    private var focusRequestVersion = 0
    private val scrollBehavior by lazy { TvGridScrollBehavior(resources.displayMetrics.density) }
    private val resumeArtwork = Runnable {
        if (binding.results.scrollState == RecyclerView.SCROLL_STATE_IDLE) adapter.resumeArtwork(binding.results)
    }
    private val prepareRow = object : Runnable {
        override fun run() {
            val results = binding.results
            if (!results.isAttachedToWindow || results.hasFocus() || adapter.currentList.isEmpty() ||
                results.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
            if (results.isComputingLayout) {
                results.postDelayed(this, ROW_PREPARE_DELAY_MS)
                return
            }
            val pool = results.recycledViewPool
            if (pool.getRecycledViewCount(0) < PREPARED_ROWS) {
                pool.putRecycledView(adapter.createViewHolder(results, 0))
                results.postDelayed(this, ROW_PREPARE_DELAY_MS)
            }
        }
    }
    private val adapter = SourceSearchAdapter({ viewModel.onEvent(SourceSearchEvent.Open(it)) },
        { (lastKey ?: keyAt(9))?.requestFocus() }, ::maybeLoadMore, ::moveDown)
    override fun createViewModelFactory(): ViewModelProvider.Factory = viewModelFactory(viewModelClass) {
        val app = application as SourcePreviewApplication
        val index = app.sourceSearchIndex.also { it.prepareInBackground() }
        SourceSearchViewModel(app.sourceHistory, index, app.playbackProgress, restoredQuery)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        restoredQuery = savedInstanceState?.getString("query").orEmpty()
        restoredKey = savedInstanceState?.getInt("key", 9) ?: 9
        super.onCreate(savedInstanceState)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", viewModel.uiState.value.query)
        outState.putInt("key", lastKeyIndex)
        super.onSaveInstanceState(outState)
    }
    override fun initView() {
        covers = (application as SourcePreviewApplication).newLibraryCoverLoader().also { adapter.covers = it }
        adapter.kicker = { category -> getString(when (category) {
            LibraryCategory.MOVIE -> R.string.s_cover_kicker_movie
            LibraryCategory.SERIES -> R.string.s_cover_kicker_series
            else -> R.string.s_cover_kicker_other
        }) }
        // One adapter item is a row of SourceSearchAdapter.COLUMNS cards.
        binding.results.setNumColumns(1)
        binding.results.setSmoothScrollByBehavior(scrollBehavior)
        // Return detached rows to the pool so an advancing grid can reuse them without creating another row.
        binding.results.recycledViewPool.setMaxRecycledViews(0, 5)
        binding.results.setItemViewCacheSize(0)
        binding.results.itemAnimator = null
        binding.results.adapter = adapter
        resultsReady = true
        binding.results.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                recyclerView.removeCallbacks(resumeArtwork)
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    restoreFocusVisualsIfStopped()
                    recyclerView.postDelayed(resumeArtwork, ARTWORK_RESUME_DELAY_MS)
                } else {
                    // A single D-pad move can start a settling scroll; keep its focus animation.
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) suppressFocusVisuals()
                    adapter.pauseArtwork(recyclerView)
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0) {
                    val lastRow = (0 until recyclerView.childCount).maxOfOrNull {
                        recyclerView.getChildAdapterPosition(recyclerView.getChildAt(it))
                    } ?: RecyclerView.NO_POSITION
                    val last = if (lastRow == RecyclerView.NO_POSITION) lastRow else
                        minOf((lastRow + 1) * SourceSearchAdapter.COLUMNS - 1, viewModel.uiState.value.rows.lastIndex)
                    if (recyclerView.scrollState == RecyclerView.SCROLL_STATE_DRAGGING && viewModel.uiState.value.pageFailed) {
                        retryLoadMore(last)
                    } else {
                        maybeLoadMore(last)
                    }
                }
            }
        })
        val keys = "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890"
        keys.forEachIndexed { index, char ->
            val key = TextView(this).apply {
                text = char.toString(); gravity = Gravity.CENTER
                setTextColor(getColorStateList(R.color.tv_preview_focus_text)); setTextPtSize(26f)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setBackgroundResource(R.drawable.source_search_focus)
                isFocusable = true; isClickable = true
                contentDescription = char.toString()
                setOnFocusChangeListener { v, focused ->
                    if (focused) { lastKey = v; lastKeyIndex = index }
                    val scale = if (focused) KEY_FOCUS_SCALE else 1f
                    v.animate().scaleX(scale).scaleY(scale).translationZ(if (focused) 8.pt.toFloat() else 0f)
                        .setDuration(120).start()
                }
                setOnClickListener { updateQuery(viewModel.uiState.value.query + char) }
                setOnKeyListener { _, code, event ->
                    val state = viewModel.uiState.value
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN && index % 6 == 5 &&
                        state.query.isNotBlank() && !state.searching && state.rows.isNotEmpty() && displays(state.rows) &&
                        binding.results.visibility == View.VISIBLE) {
                        binding.results.requestFocus()
                    } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && index >= 30) {
                        (if (index % 6 < 3) binding.clear else binding.delete).requestFocus()
                    } else false
                }
            }
            val cell = FrameLayout(this)
            cell.clipChildren = false
            // Fill the square cell, leaving an even gap between neighbouring keys.
            cell.addView(key, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(6.pt, 6.pt, 6.pt, 6.pt) })
            cell.layoutParams = GridLayout.LayoutParams(GridLayout.spec(index / 6, 1f), GridLayout.spec(index % 6, 1f)).apply {
                width = 0; height = 0
            }
            binding.keyboard.addView(cell)
        }
        binding.clear.setOnClickListener { updateQuery("") }
        binding.delete.setOnClickListener { deleteLastCharacter() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.uiState.value.query.isNotEmpty()) deleteLastCharacter()
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        keyAt(restoredKey)?.requestFocus()
    }
    private fun keyAt(index: Int): View? = (binding.keyboard.getChildAt(index) as? FrameLayout)?.getChildAt(0)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!resultsReady) return super.dispatchKeyEvent(event)
        if (event.keyCode !in DIRECTION_KEYS) {
            if (event.action == KeyEvent.ACTION_DOWN) cancelHeldColumn()
            return super.dispatchKeyEvent(event)
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (binding.results.hasFocus()) scrollBehavior.onKeyDown(event)
                val vertical = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                if (event.repeatCount == 0) {
                    cancelHeldColumn()
                    verticalStartColumn = if (vertical) focusedResultColumn() else null
                } else if (vertical && heldColumn == null && verticalStartColumn != null) {
                    heldColumn = verticalStartColumn
                    heldQuery = viewModel.uiState.value.query
                }
                pressedDirections.add(event.keyCode)
                if (event.repeatCount > 0 && binding.results.hasFocus() && !focusVisualsSuppressed) {
                    suppressFocusVisuals()
                }
            }
            KeyEvent.ACTION_UP -> pressedDirections.remove(event.keyCode)
        }
        val handled = super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) restoreFocusVisualsIfStopped()
        return handled
    }

    private fun suppressFocusVisuals() {
        if (!focusVisualsSuppressed) {
            focusVisualsSuppressed = true
            adapter.setFocusVisualsSuppressed(binding.results, true)
        }
    }

    private fun restoreFocusVisualsIfStopped() {
        if (pressedDirections.isNotEmpty() || binding.results.scrollState != RecyclerView.SCROLL_STATE_IDLE) return
        restoreHeldColumn()
        if (!focusVisualsSuppressed) return
        focusVisualsSuppressed = false
        adapter.setFocusVisualsSuppressed(binding.results, false)
    }

    private fun focusedResultColumn(): Int? {
        val focus = binding.results.findFocus() ?: return null
        val holder = binding.results.findContainingViewHolder(focus) as? SourceSearchAdapter.Holder ?: return null
        return holder.cards.indexOfFirst { it.root.hasFocus() }.takeIf { it >= 0 }
    }

    private fun cancelHeldColumn() {
        focusRequestVersion++
        verticalStartColumn = null
        heldColumn = null
        heldQuery = null
    }

    private fun restoreHeldColumn() {
        val column = heldColumn ?: return
        val query = heldQuery
        heldColumn = null
        heldQuery = null
        verticalStartColumn = null
        val state = viewModel.uiState.value
        if (query != state.query || !displays(state.rows) || !hasWindowFocus()) return
        val row = binding.results.selectedPosition
        val items = adapter.currentList.getOrNull(row) ?: return
        val targetColumn = column.coerceAtMost(items.lastIndex)
        val target = items[targetColumn]
        val version = focusRequestVersion
        val focusTarget: (RecyclerView.ViewHolder) -> Unit = { rawHolder ->
            val holder = rawHolder as? SourceSearchAdapter.Holder
            if (version == focusRequestVersion && pressedDirections.isEmpty() && hasWindowFocus() &&
                viewModel.uiState.value.query == query && displays(viewModel.uiState.value.rows) &&
                binding.results.selectedPosition == row && holder != null && holder.bindingAdapterPosition == row &&
                holder.cards[targetColumn].boundItem == target) {
                holder.cards[targetColumn].root.requestFocus()
            }
        }
        val attached = binding.results.findViewHolderForAdapterPosition(row)
        if (attached != null) focusTarget(attached)
        else binding.results.setSelectedPositionSmooth(row) { focusTarget(it) }
    }

    private fun resetFocusVisuals() {
        pressedDirections.clear()
        cancelHeldColumn()
        focusVisualsSuppressed = false
        adapter.setFocusVisualsSuppressed(binding.results, false, animateRestore = false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && resultsReady) resetFocusVisuals()
    }
    private fun groupResults(items: List<SearchRow>): List<List<SearchRow>> {
        if (groupedSource !== items) {
            groupedSource = items
            groupedResults = items.chunked(SourceSearchAdapter.COLUMNS)
        }
        return groupedResults
    }
    private fun displays(items: List<SearchRow>) = adapter.currentList == groupResults(items)
    private fun updateQuery(value: String) = viewModel.onEvent(SourceSearchEvent.Query(value))
    private fun deleteLastCharacter() {
        val value = viewModel.uiState.value.query
        if (value.isNotEmpty()) {
            val start = Character.offsetByCodePoints(value, value.length, -1)
            updateQuery(value.substring(0, start))
        }
    }
    private fun maybeLoadMore(position: Int) {
        val state = viewModel.uiState.value
        if (state.hasMore && !state.loadingMore && !state.pageFailed && !state.searching &&
            position >= 0 && position >= state.rows.size - 8) viewModel.onEvent(SourceSearchEvent.LoadMore)
    }
    private fun retryLoadMore(position: Int) {
        val state = viewModel.uiState.value
        if (state.pageFailed && state.hasMore && !state.loadingMore && !state.searching &&
            displays(state.rows) && position >= 0 && position >= state.rows.size - 8) {
            viewModel.onEvent(SourceSearchEvent.LoadMore)
        }
    }
    private fun moveDown(position: Int, firstPress: Boolean): Boolean {
        if (firstPress) retryLoadMore(position)
        val state = viewModel.uiState.value
        if (!displays(state.rows)) return false
        val nextRow = position / SourceSearchAdapter.COLUMNS + 1
        val column = position % SourceSearchAdapter.COLUMNS
        val nextItems = adapter.currentList.getOrNull(nextRow) ?: return false
        if (column < nextItems.size) return false

        // The next row has fewer cards: use its last actual card, even if the row is off screen.
        val targetColumn = nextItems.lastIndex
        val target = nextItems[targetColumn]
        val sourceFocus = binding.results.findFocus()
        val focusTarget: (RecyclerView.ViewHolder) -> Unit = { rawHolder ->
            val holder = rawHolder as? SourceSearchAdapter.Holder
            if (holder != null && holder.bindingAdapterPosition == nextRow &&
                displays(viewModel.uiState.value.rows) &&
                holder.cards[targetColumn].boundItem == target &&
                (binding.results.findFocus() === sourceFocus || holder.row.hasFocus())) {
                holder.cards[targetColumn].root.requestFocus()
            }
        }
        val attached = binding.results.findViewHolderForAdapterPosition(nextRow)
        if (attached != null) focusTarget(attached)
        else binding.results.setSelectedPositionSmooth(nextRow) { focusTarget(it) }
        return true
    }
    override fun onResume() {
        super.onResume()
        viewModel.onEvent(SourceSearchEvent.Resume)
    }
    override fun onPause() {
        if (resultsReady) resetFocusVisuals()
        super.onPause()
    }
    override fun render(state: SourceSearchState) {
        if (binding.searchInput.text.toString() != state.query) {
            binding.searchInput.text = state.query
        }
        if (renderedQuery != state.query) resetSelection = true
        renderedQuery = state.query
        adapter.submitList(groupResults(state.rows)) {
            if (viewModel.uiState.value.rows == state.rows && state.rows.isNotEmpty()) {
                binding.results.removeCallbacks(prepareRow)
                binding.results.postDelayed(prepareRow, ROW_PREPARE_DELAY_MS)
            }
            if (resetSelection && state.rows.isNotEmpty() && viewModel.uiState.value.query == state.query &&
                viewModel.uiState.value.rows == state.rows) {
                resetSelection = false
                binding.results.setSelectedPosition(0)
            }
        }
        binding.resultTitle.text = if (state.query.isNotBlank() && !state.failed && !state.loading && !state.searching)
            getString(if (state.hasMore) R.string.s_search_shown else R.string.s_search_count, state.rows.size) else ""
        binding.partial.visibility = if (state.partial && state.query.isNotBlank()) View.VISIBLE else View.GONE
        binding.message.text = when {
            state.loading -> getString(R.string.s_tv_history_loading)
            state.failed -> getString(R.string.s_search_failed)
            state.searching -> getString(R.string.s_search_searching)
            !state.hasItems -> getString(R.string.s_search_empty_sources)
            state.query.isBlank() -> getString(R.string.s_search_default)
            state.rows.isEmpty() -> getString(R.string.s_search_empty_results)
            else -> ""
        }
        binding.message.visibility = if (binding.message.text.isEmpty()) View.GONE else View.VISIBLE
        binding.results.visibility = if (binding.message.visibility == View.GONE) View.VISIBLE else View.GONE
    }
    override fun handleEffect(effect: SourceSearchEffect) {
        when (effect) {
            is SourceSearchEffect.OpenPlayer -> startActivity(Intent(this, TvPlaybackActivity::class.java)
                .putExtra(TvPlaybackActivity.EXTRA_HISTORY_ID, effect.historyId)
                .putExtra(TvPlaybackActivity.EXTRA_ITEM_ID, effect.itemId))
        }
    }
    override fun onDestroy() {
        resultsReady = false
        cancelHeldColumn()
        binding.results.removeCallbacks(resumeArtwork)
        binding.results.removeCallbacks(prepareRow)
        binding.results.adapter = null
        covers?.close()
        covers = null
        adapter.covers = null
        super.onDestroy()
    }
}
