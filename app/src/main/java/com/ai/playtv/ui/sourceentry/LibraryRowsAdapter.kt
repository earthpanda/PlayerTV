package com.ai.playtv.ui.sourceentry

import android.view.LayoutInflater
import android.view.ViewGroup
import android.os.SystemClock
import android.view.KeyEvent
import androidx.leanback.widget.BaseGridView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ViewLibraryShelfBinding
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.ui.TvGridScrollBehavior
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Rows are keyed independently of their content, so updates keep the focused shelf in place. */
sealed interface LibraryRow {
    val key: String
    data class Sources(val count: Int) : LibraryRow { override val key = "sources" }
    data class Category(val category: LibraryCategory) : LibraryRow { override val key = category.name }
}

/** Recycles vertical shelves while each shelf's existing adapter handles its horizontal cards. */
class LibraryRowsAdapter(
    private val sources: SourceHistoryAdapter,
    private val categories: Map<LibraryCategory, LibraryItemAdapter>,
    private val sourceTitle: Int = R.string.s_library_by_source,
    private val seriesTitle: Int = R.string.s_library_series,
    private val showSourceCount: Boolean = true,
) : ListAdapter<LibraryRow, LibraryRowsAdapter.Holder>(DIFF) {
    class Holder(val binding: ViewLibraryShelfBinding) : RecyclerView.ViewHolder(binding.root) {
        var rowKey: String? = null
    }

    private val positions = mutableMapOf<String, Int>()
    private val sourcePool = RecyclerView.RecycledViewPool()
    private val itemPool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 8) }
    private var outer: BaseGridView? = null
    private var scrollBehavior: TvGridScrollBehavior? = null
    private var active = false
    private val pressedDirections = mutableSetOf<Int>()
    private var nextDetailsAtMs = 0L
    private var detailsScheduled = false
    private var lastNavigationMs = -QUIET_MS
    private val artworkReady = MutableStateFlow(false)
    private val loadDetails = Runnable {
        detailsScheduled = false
        val list = outer ?: return@Runnable
        if (!active || !list.isAttachedToWindow || pressedDirections.isNotEmpty() || isScrolling(list)) return@Runnable
        val delay = nextDetailsAtMs - SystemClock.uptimeMillis()
        if (delay > 0 || list.isComputingLayout) {
            scheduleDetails(delay.coerceAtLeast(16L))
            return@Runnable
        }
        artworkReady.value = true
        if (bindVisibleDetails(list)) scheduleDetails(DETAIL_INTERVAL_MS)
    }
    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState != RecyclerView.SCROLL_STATE_IDLE) deferDetails()
            else requestDetails()
        }
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        val grid = recyclerView as BaseGridView
        outer = grid
        val behavior = TvGridScrollBehavior(grid.resources.displayMetrics.density)
        scrollBehavior = behavior
        grid.setSmoothScrollByBehavior(behavior)
        grid.setSmoothScrollMaxPendingMoves(3)
        grid.addOnScrollListener(scrollListener)
        requestDetails()
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        setActive(false)
        recyclerView.removeOnScrollListener(scrollListener)
        outer = null
        scrollBehavior = null
        super.onDetachedFromRecyclerView(recyclerView)
    }

    /** Only the foreground library can apply artwork or fill visible placeholders. */
    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (value) requestDetails() else {
            pressedDirections.clear()
            artworkReady.value = false
            outer?.removeCallbacks(loadDetails)
            detailsScheduled = false
        }
    }

    fun onNavigation(event: KeyEvent) {
        if (!active) return
        if (event.action == KeyEvent.ACTION_DOWN) {
            scrollBehavior?.onKeyDown(event)
            lastNavigationMs = SystemClock.uptimeMillis()
            pressedDirections.add(event.keyCode)
            deferDetails()
        } else if (event.action == KeyEvent.ACTION_UP) {
            pressedDirections.remove(event.keyCode)
            requestDetails()
        }
    }

    fun animateFocus(): Boolean = SystemClock.uptimeMillis() - lastNavigationMs >= QUIET_MS ||
        scrollBehavior?.isSinglePress != false

    suspend fun awaitIdle() {
        while (!artworkReady.value) artworkReady.first { it }
    }

    fun requestDetails() = scheduleDetails(0L)

    private fun deferDetails() {
        artworkReady.value = false
        nextDetailsAtMs = SystemClock.uptimeMillis() + QUIET_MS
    }

    private fun scheduleDetails(delay: Long) {
        val list = outer ?: return
        if (!active || detailsScheduled) return
        detailsScheduled = true
        list.postDelayed(loadDetails, delay)
    }

    private fun isScrolling(list: RecyclerView): Boolean {
        if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return true
        for (index in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(index)) as Holder
            if (holder.binding.shelfRow.scrollState != RecyclerView.SCROLL_STATE_IDLE) return true
        }
        return false
    }

    /** Leanback also attaches cards beyond the viewport. Keep those cards as placeholders. */
    private fun bindVisibleDetails(list: RecyclerView): Boolean {
        val focusedView = list.findFocus()
        val focusedRow = focusedView?.let(list::findContainingViewHolder) as? Holder
        val focusedGrid = focusedRow?.binding?.shelfRow
        val focusedCard = focusedView?.let { focusedGrid?.findContainingViewHolder(it) } as? LibraryItemAdapter.Holder
        if (focusedCard != null && (focusedGrid?.adapter as? LibraryItemAdapter)?.bindDetails(focusedCard) == true) return true
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index)
            if (row.bottom <= 0 || row.top >= list.height) continue
            val holder = list.getChildViewHolder(row) as Holder
            val grid = holder.binding.shelfRow
            val adapter = grid.adapter as? LibraryItemAdapter ?: continue
            for (cardIndex in 0 until grid.childCount) {
                val card = grid.getChildAt(cardIndex)
                if (card.right <= 0 || card.left >= grid.width) continue
                if (adapter.bindDetails(grid.getChildViewHolder(card) as LibraryItemAdapter.Holder)) return true
            }
        }
        return false
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ViewLibraryShelfBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also {
            it.binding.shelfRow.itemAnimator = null
            it.binding.shelfRow.setHasFixedSize(true)
            it.binding.shelfRow.setFocusScrollStrategy(BaseGridView.FOCUS_SCROLL_ALIGNED)
            it.binding.shelfRow.setSmoothScrollByBehavior(scrollBehavior)
            it.binding.shelfRow.setSmoothScrollMaxPendingMoves(3)
            it.binding.shelfRow.addOnScrollListener(scrollListener)
        }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val binding = holder.binding
        val source = row is LibraryRow.Sources
        if (holder.rowKey != row.key) {
            savePosition(holder)
            binding.shelfRow.adapter = null
            binding.shelfRow.setRecycledViewPool(if (source) sourcePool else itemPool)
            binding.shelfRow.setExtraLayoutSpace(if (source) 0 else AHEAD_PT.pt)
            binding.shelfRow.setInitialPrefetchItemCount(if (source) 2 else 6)
            binding.shelfRow.adapter = when (row) {
                is LibraryRow.Sources -> sources
                is LibraryRow.Category -> categories.getValue(row.category)
            }
            holder.rowKey = row.key
            val last = (binding.shelfRow.adapter?.itemCount ?: 0) - 1
            if (last >= 0) binding.shelfRow.setSelectedPosition((positions[row.key] ?: 0).coerceIn(0, last))
        }
        val params = binding.root.layoutParams as ViewGroup.MarginLayoutParams
        val margin = if (source) 0 else 28.pt
        if (params.topMargin != margin) { params.topMargin = margin; binding.root.layoutParams = params }
        val rowParams = binding.shelfRow.layoutParams
        val height = (if (source) 324 else 236).pt
        if (rowParams.height != height) { rowParams.height = height; binding.shelfRow.layoutParams = rowParams }
        binding.shelfRow.setPaddingRelative(16.pt, (if (source) 16 else 12).pt, 0, 8.pt)
        binding.shelfTitle.setText(when (row) {
            is LibraryRow.Sources -> sourceTitle
            is LibraryRow.Category -> when (row.category) {
                LibraryCategory.MOVIE -> R.string.s_library_movie
                LibraryCategory.SERIES -> seriesTitle
                LibraryCategory.LIVE -> R.string.s_library_live
                LibraryCategory.OTHER -> R.string.s_library_other
            }
        })
        binding.shelfCount.text = if (row is LibraryRow.Sources && showSourceCount)
            binding.root.resources.getQuantityString(R.plurals.s_library_count, row.count, row.count) else ""
        requestDetails()
    }

    override fun onViewRecycled(holder: Holder) {
        savePosition(holder)
        holder.binding.shelfRow.adapter = null
        holder.rowKey = null
        requestDetails()
        super.onViewRecycled(holder)
    }

    private fun savePosition(holder: Holder) {
        val key = holder.rowKey ?: return
        val selected = holder.binding.shelfRow.selectedPosition
        if (selected >= 0) positions[key] = selected
    }

    /** A new source moved to the front; future recycled bindings should also start there. */
    fun resetSourcePosition() { positions["sources"] = 0 }

    private companion object {
        const val AHEAD_PT = 2 * (LIBRARY_TILE_WIDTH_PT + 28)
        const val DETAIL_INTERVAL_MS = 32L
        const val QUIET_MS = 140L
        val DIFF = object : DiffUtil.ItemCallback<LibraryRow>() {
            override fun areItemsTheSame(old: LibraryRow, new: LibraryRow) = old.key == new.key
            override fun areContentsTheSame(old: LibraryRow, new: LibraryRow) = old == new
        }
    }
}
