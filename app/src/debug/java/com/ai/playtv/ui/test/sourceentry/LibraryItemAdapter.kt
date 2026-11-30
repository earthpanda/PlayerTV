package com.ai.playtv.ui.test.sourceentry

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemLibraryItemBinding
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.ui.test.TvPreviewCardTiles
import kotlinx.coroutines.Job

/**
 * One category shelf of the library; selecting an entry opens it like a search result. On the live
 * shelf every card gets the cover generated from its channel name; on the others a generated title card
 * (headed by [kicker]) shows until the real cover arrives from [covers], or stays when there is none.
 * File names read as titles under the card ([MediaTitle.label]).
 */
class LibraryItemAdapter(private val covers: LibraryCoverLoader, private val live: Boolean, private val kicker: String,
    private val onSelect: (LibraryItemRow) -> Unit) :
    ListAdapter<LibraryItemRow, LibraryItemAdapter.Holder>(DIFF) {
    class Holder(val binding: ItemLibraryItemBinding) : RecyclerView.ViewHolder(binding.root) { var cover: Job? = null }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemLibraryItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also { holder ->
        holder.binding.itemTile.clipToOutline = true
        holder.binding.itemTile.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height.toFloat()
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        holder.binding.itemName.text = if (live) item.name else MediaTitle.label(item.name)
        holder.binding.itemTile.background = TvPreviewCardTiles.fill(item.name)
        holder.cover?.cancel()
        holder.binding.itemImage.setImageDrawable(null)
        val width = TILE_WIDTH_PT.pt
        holder.cover = if (live) covers.bindChannel(holder.binding.itemImage, item, width, width * 9 / 16)
            else covers.bind(holder.binding.itemImage, item, kicker, width, width * 9 / 16)
        applyFocus(holder, holder.binding.root.hasFocus(), animate = false)
        holder.binding.root.setOnFocusChangeListener { _, focused -> applyFocus(holder, focused, animate = true) }
        holder.binding.root.setOnClickListener { onSelect(item) }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.cover?.cancel()
        holder.cover = null
        holder.binding.itemImage.setImageDrawable(null)
        holder.binding.root.setOnFocusChangeListener(null)
        applyFocus(holder, false, animate = false)
        super.onViewRecycled(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.binding.itemTile.animate().cancel()
        return !holder.binding.root.hasTransientState()
    }

    private fun applyFocus(holder: Holder, focused: Boolean, animate: Boolean) {
        val tile = holder.binding.itemTile
        val scale = if (focused) FOCUS_SCALE else 1f
        val lift = if (focused) 16.pt.toFloat() else 0f
        tile.animate().cancel()
        if (animate) tile.animate().scaleX(scale).scaleY(scale).translationZ(lift).setDuration(200L).start()
        else { tile.scaleX = scale; tile.scaleY = scale; tile.translationZ = lift }
    }

    private companion object {
        const val FOCUS_SCALE = 1.05f
        /** item_library_item width; the tile is 16:9 of it. */
        const val TILE_WIDTH_PT = 300
        val DIFF = object : DiffUtil.ItemCallback<LibraryItemRow>() {
            override fun areItemsTheSame(old: LibraryItemRow, new: LibraryItemRow) =
                old.historyId == new.historyId && old.itemId == new.itemId
            override fun areContentsTheSame(old: LibraryItemRow, new: LibraryItemRow) = old == new
        }
    }
}
