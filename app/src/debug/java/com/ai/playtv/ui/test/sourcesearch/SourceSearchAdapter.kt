package com.ai.playtv.ui.test.sourcesearch

import android.text.TextUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemSourceSearchBinding
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.contract.sourcesearch.SearchRow
import com.ai.playtv.ui.test.TvPreviewCardTiles
import com.ai.playtv.ui.test.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import kotlinx.coroutines.Job

/**
 * Search result grid. One recycled item is a row of [COLUMNS] independently focusable cards, so fast
 * focus movement rebinds a few rows rather than many single cards (remote change "group result cards
 * into reusable rows").
 *
 * Cards use the home shelf covers ([LibraryCoverLoader]): live channels get the name-drawn cover, other
 * items the title card for their shelf until a real cover arrives; titles read like the shelves
 * ([MediaTitle.label] except for live channels). Each card is the 16:9 `item_source_search` layout,
 * inflated once per row when the row is created, not on every bind.
 */
class SourceSearchAdapter(private val onOpen: (SearchRow) -> Unit, private val onLeft: () -> Unit,
    private val onFocused: (Int) -> Unit, private val onDown: (Int, Boolean) -> Boolean) :
    ListAdapter<List<SearchRow>, SourceSearchAdapter.Holder>(DIFF) {
    var covers: LibraryCoverLoader? = null
    var kicker: (LibraryCategory) -> String = { "" }

    class Card(val binding: ItemSourceSearchBinding) {
        var cover: Job? = null
        var boundItem: SearchRow? = null
    }

    class Holder(val row: LinearLayout, val cards: List<Card>) : RecyclerView.ViewHolder(row)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clipChildren = false
            clipToPadding = false
        }
        val inflater = LayoutInflater.from(parent.context)
        val cards = List(COLUMNS) {
            val binding = ItemSourceSearchBinding.inflate(inflater, row, false)
            // Equal columns; the card layout keeps its own side and bottom margins.
            (binding.root.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f }
            // Round the artwork with the card shape; scale from the lower edge so the caption stays clear.
            binding.posterFrame.clipToOutline = true
            binding.posterFrame.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                view.pivotX = view.width / 2f
                view.pivotY = view.height.toFloat()
            }
            row.addView(binding.root)
            Card(binding)
        }
        return Holder(row, cards).also { holder ->
            holder.cards.forEachIndexed { column, card ->
                val root = card.binding.root
                root.setOnFocusChangeListener { _, focused ->
                    holder.row.translationZ = if (holder.row.hasFocus()) 10.pt.toFloat() else 0f
                    card.binding.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                    card.binding.title.isSelected = focused
                    val position = holder.bindingAdapterPosition
                    if (focused && position != RecyclerView.NO_POSITION) onFocused(position * COLUMNS + column)
                    val scale = if (focused) FOCUS_SCALE else 1f
                    card.binding.posterFrame.animate().scaleX(scale).scaleY(scale)
                        .translationZ(if (focused) 10.pt.toFloat() else 0f).setDuration(200).start()
                }
                root.setOnClickListener { card.boundItem?.let(onOpen) }
                root.setOnKeyListener { _, code, event ->
                    val position = holder.bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION && card.boundItem != null && event.action == KeyEvent.ACTION_DOWN) {
                        if (code == KeyEvent.KEYCODE_DPAD_DOWN && onDown(position * COLUMNS + column, event.repeatCount == 0)) {
                            return@setOnKeyListener true
                        }
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT && column == 0) {
                            onLeft()
                            return@setOnKeyListener true
                        }
                    }
                    false
                }
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val items = getItem(position)
        holder.cards.forEachIndexed { column, card ->
            val item = items.getOrNull(column)
            if (card.boundItem != item) {
                clearArtwork(card)
                card.boundItem = item
                card.binding.title.text = when {
                    item == null -> ""
                    item.category == LibraryCategory.LIVE -> item.name
                    else -> MediaTitle.label(item.name)
                }
                if (item != null && holder.itemView.isAttachedToWindow) bindArtwork(card)
            }
            val focused = card.binding.root.hasFocus()
            val poster = card.binding.posterFrame
            poster.animate().cancel()
            poster.scaleX = if (focused) FOCUS_SCALE else 1f
            poster.scaleY = poster.scaleX
            poster.translationZ = if (focused) 10.pt.toFloat() else 0f
            card.binding.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
            card.binding.title.isSelected = focused
            card.binding.root.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            card.binding.root.isFocusable = item != null
            card.binding.root.isClickable = item != null
        }
    }

    override fun onViewAttachedToWindow(holder: Holder) {
        super.onViewAttachedToWindow(holder)
        holder.cards.forEach { if (it.cover == null) bindArtwork(it) }
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        // A detached holder can remain in RecyclerView's bound cache; keep completed images there.
        holder.cards.forEach { card ->
            if (card.cover?.isActive == true) {
                card.cover?.cancel()
                card.cover = null
            }
        }
        super.onViewDetachedFromWindow(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.cards.forEach { it.binding.posterFrame.animate().cancel() }
        return !holder.itemView.hasTransientState()
    }

    override fun onViewRecycled(holder: Holder) {
        holder.cards.forEach { card ->
            clearArtwork(card)
            card.boundItem = null
            card.binding.posterFrame.animate().cancel()
            card.binding.posterFrame.translationZ = 0f
            card.binding.posterFrame.scaleX = 1f
            card.binding.posterFrame.scaleY = 1f
            card.binding.title.isSelected = false
            card.binding.title.ellipsize = TextUtils.TruncateAt.END
        }
        holder.row.translationZ = 0f
        super.onViewRecycled(holder)
    }

    private fun bindArtwork(card: Card) {
        val row = card.boundItem ?: return
        card.binding.posterFrame.background = TvPreviewCardTiles.fill(row.name)
        val loader = covers ?: return
        val item = LibraryItemRow(row.historyId, row.itemId, row.name)
        val width = TILE_WIDTH_PT.pt
        // A loader that set the picture from memory returns no job; mark the card bound so attach does not redo it.
        card.cover = (if (row.category == LibraryCategory.LIVE) loader.bindChannel(card.binding.poster, item, width, width * 9 / 16)
            else loader.bind(card.binding.poster, item, kicker(row.category), width, width * 9 / 16)) ?: BOUND
    }

    private fun clearArtwork(card: Card) {
        card.cover?.cancel()
        card.cover = null
        card.binding.poster.setImageDrawable(null)
    }

    companion object {
        const val COLUMNS = 4
        /** Reference grid tile focus scale. */
        private const val FOCUS_SCALE = 1.05f
        /** Covers are drawn at the home shelf card width (item_library_item) so they look the same there and here. */
        private const val TILE_WIDTH_PT = 150
        /** Stands for a cover set straight from memory, which has nothing to cancel. */
        private val BOUND: Job = Job().apply { complete() }
        private val DIFF = object : DiffUtil.ItemCallback<List<SearchRow>>() {
            override fun areItemsTheSame(old: List<SearchRow>, new: List<SearchRow>) =
                old.first().let { first -> new.first().let { first.historyId == it.historyId && first.itemId == it.itemId } }
            override fun areContentsTheSame(old: List<SearchRow>, new: List<SearchRow>) = old == new
        }
    }
}
