package com.ai.playtv.ui.embybrowse

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemEmbyCardBinding
import com.ai.playtv.databinding.ItemEmbyChipBinding
import com.ai.playtv.model.bean.domain.emby.EmbyItem
import com.ai.playtv.model.bean.domain.emby.EmbyItemType
import com.ai.playtv.model.contract.embybrowse.EmbyChip
import com.ai.playtv.ui.TvPreviewCardTiles
import kotlinx.coroutines.Job

/** Library or season chips; focusing a chip selects it, like the home tabs. */
class EmbyChipAdapter(private val onFocused: (EmbyChip) -> Unit) : ListAdapter<EmbyChip, EmbyChipAdapter.Holder>(CHIP_DIFF) {
    class Holder(val binding: ItemEmbyChipBinding) : RecyclerView.ViewHolder(binding.root)
    var selectedId: String? = null
        set(value) {
            if (field == value) return
            field = value
            notifyItemRangeChanged(0, itemCount, SELECTION)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemEmbyChipBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val chip = getItem(position)
        holder.binding.chip.text = chip.name
        holder.binding.chip.isSelected = chip.id == selectedId
        holder.binding.chip.setOnFocusChangeListener { _, focused -> if (focused) onFocused(chip) }
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == SELECTION }) holder.binding.chip.isSelected = getItem(position).id == selectedId
        else onBindViewHolder(holder, position)
    }

    private companion object {
        val SELECTION = Any()
        val CHIP_DIFF = object : DiffUtil.ItemCallback<EmbyChip>() {
            override fun areItemsTheSame(old: EmbyChip, new: EmbyChip) = old.id == new.id
            override fun areContentsTheSame(old: EmbyChip, new: EmbyChip) = old == new
        }
    }
}

/**
 * Poster cards (2:3, movies and series) or episode cards (16:9, [wide]). The name-seeded tile and
 * name stay visible until a poster arrives; posters load through [posters].
 */
data class EmbyCardRow(val item: EmbyItem, val progressPermille: Int?)

class EmbyCardAdapter(private val posters: EmbyPosterLoader, private val onSelect: (EmbyItem) -> Unit,
    private val onFocused: (Int) -> Unit) : ListAdapter<EmbyCardRow, EmbyCardAdapter.Holder>(CARD_DIFF) {
    class Holder(val binding: ItemEmbyCardBinding) : RecyclerView.ViewHolder(binding.root) { var job: Job? = null }
    var wide = false
        set(value) {
            if (field == value) return
            field = value
            notifyItemRangeChanged(0, itemCount)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemEmbyCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also { holder ->
        holder.binding.cardFrame.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height.toFloat()
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val item = row.item
        val binding = holder.binding
        val context = binding.root.context
        val width = (if (wide) WIDE_WIDTH else POSTER_WIDTH).pt
        binding.root.layoutParams = binding.root.layoutParams.apply { this.width = width }
        (binding.cardFrame.layoutParams as ConstraintLayout.LayoutParams).dimensionRatio = if (wide) "H,16:9" else "H,2:3"
        binding.cardFrame.requestLayout()
        binding.cardFrame.background = TvPreviewCardTiles.fill(item.name)
        binding.cardFallback.text = item.name
        binding.cardProgress.permille = if (item.playable) row.progressPermille else null
        binding.cardTitle.text = if (item.type == EmbyItemType.EPISODE && item.indexNumber != null)
            context.getString(R.string.s_emby_episode_title, item.indexNumber, item.name) else item.name
        binding.cardSubtitle.text = when {
            item.type == EmbyItemType.SERIES -> context.getString(R.string.s_emby_series_label) +
                (item.year?.let { " · $it" } ?: "")
            item.runTimeMs != null -> context.getString(R.string.s_emby_minutes, ((item.runTimeMs!! + 59_999) / 60_000).toInt()) +
                (item.year?.takeIf { !wide }?.let { " · $it" } ?: "")
            else -> item.year?.toString().orEmpty()
        }
        holder.job?.cancel()
        posters.clear(binding.cardImage)
        holder.job = posters.bind(binding.cardImage, item, width, if (wide) width * 9 / 16 else width * 3 / 2)
        applyFocus(holder, binding.root.hasFocus(), animate = false)
        binding.root.setOnFocusChangeListener { _, focused ->
            applyFocus(holder, focused, animate = true)
            if (focused) holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let(onFocused)
        }
        binding.root.setOnClickListener { onSelect(item) }
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PROGRESS }) {
            val row = getItem(position)
            holder.binding.cardProgress.permille = if (row.item.playable) row.progressPermille else null
        } else onBindViewHolder(holder, position)
    }

    override fun onViewRecycled(holder: Holder) {
        holder.job?.cancel()
        holder.job = null
        posters.clear(holder.binding.cardImage)
        holder.binding.cardProgress.permille = null
        holder.binding.root.setOnFocusChangeListener(null)
        applyFocus(holder, false, animate = false)
        super.onViewRecycled(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.binding.cardFrame.animate().cancel()
        return !holder.binding.root.hasTransientState()
    }

    private fun applyFocus(holder: Holder, focused: Boolean, animate: Boolean) {
        val frame = holder.binding.cardFrame
        val scale = if (focused) FOCUS_SCALE else 1f
        val lift = if (focused) 8.pt.toFloat() else 0f
        frame.animate().cancel()
        if (animate) frame.animate().scaleX(scale).scaleY(scale).translationZ(lift).setDuration(200L).start()
        else { frame.scaleX = scale; frame.scaleY = scale; frame.translationZ = lift }
    }

    companion object {
        /** Seven posters or four episode cards fit the 1920-wide preview between the page margins. */
        const val POSTER_COLUMNS = 7
        const val WIDE_COLUMNS = 4
        private const val POSTER_WIDTH = 112
        private const val WIDE_WIDTH = 206
        private const val FOCUS_SCALE = 1.06f
        private val PROGRESS = Any()
        private val CARD_DIFF = object : DiffUtil.ItemCallback<EmbyCardRow>() {
            override fun areItemsTheSame(old: EmbyCardRow, new: EmbyCardRow) = old.item.id == new.item.id
            override fun areContentsTheSame(old: EmbyCardRow, new: EmbyCardRow) = old == new
            override fun getChangePayload(old: EmbyCardRow, new: EmbyCardRow): Any? =
                if (old.item == new.item) PROGRESS else null
        }
    }
}
