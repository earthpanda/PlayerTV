package com.ai.playtv.ui.test.sourcesearch

import android.view.LayoutInflater
import android.view.KeyEvent
import android.view.ViewGroup
import android.text.TextUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.databinding.ItemSourceSearchBinding
import com.ai.playtv.ui.test.TvPreviewCardTiles
import com.ai.playtv.base.util.pt
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.contract.sourcesearch.SearchRow
import com.ai.playtv.ui.test.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import kotlinx.coroutines.Job

/**
 * Search result grid. Cards use the home shelf covers ([LibraryCoverLoader]): live channels get the
 * name-drawn cover, other items the title card for their shelf until a real cover arrives; titles read
 * like the shelves ([MediaTitle.label] except for live channels).
 */
class SourceSearchAdapter(private val onOpen: (SearchRow) -> Unit, private val onLeft: () -> Unit,
    private val onFocused: (Int) -> Unit, private val onDown: (Int) -> Unit) :
    ListAdapter<SearchRow, SourceSearchAdapter.Holder>(DIFF) {
    var covers: LibraryCoverLoader? = null
    var kicker: (LibraryCategory) -> String = { "" }
    class Holder(val binding: ItemSourceSearchBinding) : RecyclerView.ViewHolder(binding.root) {
        var cover: Job? = null
        var boundRow: SearchRow? = null
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemSourceSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also { holder ->
            // Round the artwork with the card shape; scale from the lower edge so the caption stays clear.
            holder.binding.posterFrame.clipToOutline = true
            holder.binding.posterFrame.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                view.pivotX = view.width / 2f
                view.pivotY = view.height.toFloat()
            }
        }
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        clearArtwork(holder)
        holder.boundRow = row
        bindArtwork(holder)
        holder.binding.title.text = if (row.category == LibraryCategory.LIVE) row.name else MediaTitle.label(row.name)
        val focused = holder.binding.root.hasFocus()
        val poster = holder.binding.posterFrame
        poster.animate().cancel()
        poster.scaleX = if (focused) FOCUS_SCALE else 1f
        poster.scaleY = poster.scaleX
        poster.translationZ = if (focused) 10.pt.toFloat() else 0f
        holder.binding.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
        holder.binding.title.isSelected = focused
        holder.binding.root.setOnFocusChangeListener { _, focused ->
            holder.binding.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
            holder.binding.title.isSelected = focused
            if (focused && holder.bindingAdapterPosition != RecyclerView.NO_POSITION) onFocused(holder.bindingAdapterPosition)
            val scale = if (focused) FOCUS_SCALE else 1f
            poster.animate().scaleX(scale).scaleY(scale).translationZ(if (focused) 10.pt.toFloat() else 0f)
                .setDuration(200).start()
        }
        holder.binding.root.setOnClickListener { onOpen(row) }
        holder.binding.root.setOnKeyListener { _, code, event ->
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                onDown(holder.bindingAdapterPosition)
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN &&
                holder.bindingAdapterPosition != RecyclerView.NO_POSITION && holder.bindingAdapterPosition % 4 == 0) {
                onLeft(); true
            } else false
        }
    }
    override fun onViewAttachedToWindow(holder: Holder) {
        super.onViewAttachedToWindow(holder)
        if (holder.cover == null) bindArtwork(holder)
    }
    override fun onViewDetachedFromWindow(holder: Holder) {
        clearArtwork(holder)
        super.onViewDetachedFromWindow(holder)
    }
    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.binding.posterFrame.animate().cancel()
        return !holder.binding.root.hasTransientState()
    }
    override fun onViewRecycled(holder: Holder) {
        clearArtwork(holder)
        holder.boundRow = null
        holder.binding.posterFrame.animate().cancel()
        holder.binding.root.setOnFocusChangeListener(null)
        holder.binding.posterFrame.translationZ = 0f
        holder.binding.posterFrame.scaleX = 1f
        holder.binding.posterFrame.scaleY = 1f
        holder.binding.title.isSelected = false
        holder.binding.title.ellipsize = TextUtils.TruncateAt.END
        super.onViewRecycled(holder)
    }
    private fun bindArtwork(holder: Holder) {
        val row = holder.boundRow ?: return
        holder.binding.posterFrame.background = TvPreviewCardTiles.fill(row.name)
        val loader = covers ?: return
        val item = LibraryItemRow(row.historyId, row.itemId, row.name)
        val width = TILE_WIDTH_PT.pt
        // A loader that set the picture from memory returns no job; mark the card bound so attach does not redo it.
        holder.cover = (if (row.category == LibraryCategory.LIVE) loader.bindChannel(holder.binding.poster, item, width, width * 9 / 16)
            else loader.bind(holder.binding.poster, item, kicker(row.category), width, width * 9 / 16)) ?: BOUND
    }
    private fun clearArtwork(holder: Holder) {
        holder.cover?.cancel()
        holder.cover = null
        holder.binding.poster.setImageDrawable(null)
    }
    private companion object {
        /** Reference grid tile focus scale. */
        const val FOCUS_SCALE = 1.05f
        /** Covers are drawn at the home shelf card width (item_library_item) so they look the same there and here. */
        const val TILE_WIDTH_PT = 150
        /** Stands for a cover set straight from memory, which has nothing to cancel. */
        val BOUND: Job = Job().apply { complete() }
        val DIFF = object : DiffUtil.ItemCallback<SearchRow>() {
            override fun areItemsTheSame(old: SearchRow, new: SearchRow) = old.historyId == new.historyId && old.itemId == new.itemId
            override fun areContentsTheSame(old: SearchRow, new: SearchRow) = old == new
        }
    }
}
