package com.ai.playtv.ui.sourceentry

import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemLibraryItemBinding
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import kotlinx.coroutines.Job

/** Matches the media card width in item_library_item. */
internal const val LIBRARY_TILE_WIDTH_PT = 300

/**
 * One category shelf of the library; selecting an entry opens it like a search result. On the live
 * shelf each card gets a cover generated from its channel name. Episodes display cached covers directly
 * and use title cards when a cover needs to be generated or cannot load. Other categories show title cards
 * (headed by [kicker]) while waiting for real covers from [covers].
 * File names read as titles under the card ([MediaTitle.label]).
 */
class LibraryItemAdapter(private val covers: LibraryCoverLoader, private val category: LibraryCategory, private val kicker: String,
    private val requestDetails: () -> Unit, private val awaitIdle: suspend () -> Unit,
    private val animateFocus: () -> Boolean,
    private val titleOnly: Boolean = false,
    private val onSelect: (LibraryItemRow) -> Unit) :
    ListAdapter<LibraryItemRow, LibraryItemAdapter.Holder>(DIFF) {
    class Holder(val binding: ItemLibraryItemBinding) : RecyclerView.ViewHolder(binding.root) {
        var cover: Job? = null
        var hasDetails = false
        var item: LibraryItemRow? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemLibraryItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also { holder ->
        holder.binding.itemName.setLines(1)
        holder.binding.root.setOnFocusChangeListener { _, focused ->
            val owner = holder.bindingAdapter as? LibraryItemAdapter ?: return@setOnFocusChangeListener
            owner.applyFocus(holder, focused, owner.animateFocus())
        }
        holder.binding.root.setOnClickListener {
            // The shared pool can move this holder between category adapters.
            val owner = holder.bindingAdapter as? LibraryItemAdapter ?: return@setOnClickListener
            if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) holder.item?.let(owner.onSelect)
        }
        holder.binding.itemTile.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height.toFloat()
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        clearDetails(holder)
        val item = getItem(position)
        holder.item = item
        holder.itemView.contentDescription = item.name
        applyFocus(holder, holder.binding.root.hasFocus(), animate = false)
        requestDetails()
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PROGRESS }) {
            val item = getItem(position)
            holder.item = item
            if (holder.hasDetails) holder.binding.itemProgress.permille = item.progressPermille
        } else onBindViewHolder(holder, position)
    }

    override fun onViewAttachedToWindow(holder: Holder) {
        super.onViewAttachedToWindow(holder)
        if (!holder.hasDetails) requestDetails()
    }

    /** The parent calls this only for a card visible after scrolling has stopped. */
    fun bindDetails(holder: Holder): Boolean {
        if (holder.hasDetails || holder.bindingAdapter !== this || holder.bindingAdapterPosition == RecyclerView.NO_POSITION) return false
        val item = holder.item ?: return false
        holder.hasDetails = true
        holder.itemView.contentDescription = null
        holder.binding.itemName.text = if (category == LibraryCategory.LIVE) item.name else MediaTitle.label(item.name)
        holder.binding.itemProgress.permille = item.progressPermille
        val width = LIBRARY_TILE_WIDTH_PT.pt
        val height = (LIBRARY_TILE_WIDTH_PT * 9f / 16f).pt.toInt().coerceAtLeast(1)
        val view = holder.binding.itemImage
        holder.cover = when {
            titleOnly -> covers.bindTitle(view, item.name, kicker, width, height, awaitIdle)
            category == LibraryCategory.LIVE -> covers.bindChannel(view, item, width, height, awaitIdle)
            category == LibraryCategory.SERIES -> covers.bindSeries(view, item, kicker, width, height, awaitIdle)
            else -> covers.bind(view, item, kicker, width, height, awaitIdle)
        }
        return true
    }

    override fun onViewRecycled(holder: Holder) {
        clearDetails(holder)
        holder.item = null
        holder.itemView.contentDescription = null
        applyFocus(holder, false, animate = false)
        super.onViewRecycled(holder)
    }

    private fun clearDetails(holder: Holder) {
        if (!holder.hasDetails) return
        holder.hasDetails = false
        holder.cover?.cancel()
        holder.cover = null
        covers.clear(holder.binding.itemImage)
        holder.binding.itemName.text = null
        holder.binding.itemProgress.permille = null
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
        if (animate) tile.animate().scaleX(scale).scaleY(scale).translationZ(lift)
            .setInterpolator(FOCUS_INTERPOLATOR).setDuration(170L).start()
        else { tile.scaleX = scale; tile.scaleY = scale; tile.translationZ = lift }
    }

    private companion object {
        const val FOCUS_SCALE = 1.05f
        val PROGRESS = Any()
        val FOCUS_INTERPOLATOR = PathInterpolator(0.3f, 0.35f, 0.15f, 0.89f)
        val DIFF = object : DiffUtil.ItemCallback<LibraryItemRow>() {
            override fun areItemsTheSame(old: LibraryItemRow, new: LibraryItemRow) =
                old.historyId == new.historyId && old.itemId == new.itemId
            override fun areContentsTheSame(old: LibraryItemRow, new: LibraryItemRow) = old == new
            override fun getChangePayload(old: LibraryItemRow, new: LibraryItemRow): Any? =
                if (old.copy(progressPermille = new.progressPermille) == new) PROGRESS else null
        }
    }
}
