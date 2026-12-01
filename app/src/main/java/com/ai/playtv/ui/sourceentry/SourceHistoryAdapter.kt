package com.ai.playtv.ui.sourceentry

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemSourceHistoryBinding
import com.ai.playtv.R
import com.ai.playtv.model.contract.sourceentry.EmbyServerRow
import com.ai.playtv.model.contract.sourceentry.SourceHistoryRow
import com.ai.playtv.ui.TvPreviewCardTiles
import android.content.Context
import android.text.format.DateUtils
import java.util.Calendar

/** A card in the library's "by source" row: a saved repository link or a signed-in Emby server. */
sealed interface LibrarySourceCard {
    val key: String
    data class Repository(val row: SourceHistoryRow) : LibrarySourceCard { override val key get() = "repo:${row.id}" }
    data class Emby(val row: EmbyServerRow) : LibrarySourceCard { override val key get() = "emby:${row.id}" }
    /** SMB root and folders share the same presentation, while their identities remain distinct. */
    data class SmbServer(val host: String) : LibrarySourceCard { override val key get() = "smb:$host" }
    data class SmbFolder(val name: String) : LibrarySourceCard { override val key get() = "folder:$name" }
}

/**
 * Presentation only: the stores own the saved sources and their candidates.
 *
 * Every source, repository or Emby, gets the same card: the reference category tile (vivid
 * name-seeded gradient) with the disk icon centred. Below it a short name ([SourceCardLabel]: the
 * repository or file name rather than the raw address) and the site, item count and day last used.
 */
class SourceHistoryAdapter(private val onSelect: (LibrarySourceCard) -> Unit, private val onFocused: (String) -> Unit) :
    ListAdapter<LibrarySourceCard, SourceHistoryAdapter.Holder>(DIFF) {
    class Holder(val binding: ItemSourceHistoryBinding) : RecyclerView.ViewHolder(binding.root)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemSourceHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also { holder ->
        // Scale from the tile's lower edge so the caption is not covered by the enlarged tile.
        holder.binding.historyTile.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height.toFloat()
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        val context = holder.binding.root.context
        when (item) {
            is LibrarySourceCard.Repository -> {
                val label = SourceCardLabel.parse(item.row.title)
                holder.binding.historyName.text = label.name
                holder.binding.historyTime.text = listOf(label.site,
                    context.resources.getQuantityString(R.plurals.s_library_source_items, item.row.itemCount, item.row.itemCount),
                    day(context, item.row.lastUsedAtMs)).joinToString(" · ")
            }
            is LibrarySourceCard.Emby -> {
                holder.binding.historyName.text = item.row.name
                holder.binding.historyTime.text = context.getString(R.string.s_library_emby_card, item.row.userName)
            }
            is LibrarySourceCard.SmbServer -> {
                holder.binding.historyName.text = item.host
                holder.binding.historyTime.text = "SMB"
            }
            is LibrarySourceCard.SmbFolder -> {
                holder.binding.historyName.text = item.name
                holder.binding.historyTime.text = ""
            }
        }
        // Seeded by the saved address, so a card keeps its colour however its label is derived.
        holder.binding.historyTile.background = TvPreviewCardTiles.vivid(when (item) {
            is LibrarySourceCard.Repository -> item.row.title
            is LibrarySourceCard.Emby -> item.row.name
            is LibrarySourceCard.SmbServer -> item.host
            is LibrarySourceCard.SmbFolder -> item.name
        })
        applyFocus(holder, holder.binding.root.hasFocus(), animate = false)
        holder.binding.root.setOnFocusChangeListener { _, focused ->
            applyFocus(holder, focused, animate = true)
            if (focused) onFocused(item.key)
        }
        if (holder.binding.root.hasFocus()) onFocused(item.key)
        holder.binding.root.setOnClickListener { onSelect(item) }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.binding.root.setOnFocusChangeListener(null)
        applyFocus(holder, false, animate = false)
        super.onViewRecycled(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.binding.historyTile.animate().cancel()
        return !holder.binding.root.hasTransientState()
    }

    /** "Today", "Yesterday", or a short date without the year. */
    private fun day(context: Context, timeMs: Long): String {
        val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        return when {
            timeMs >= today -> context.getString(R.string.s_library_today)
            timeMs >= today - DateUtils.DAY_IN_MILLIS -> context.getString(R.string.s_library_yesterday)
            else -> DateUtils.formatDateTime(context, timeMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
        }
    }

    private fun applyFocus(holder: Holder, focused: Boolean, animate: Boolean) {
        val tile: View = holder.binding.historyTile
        val scale = if (focused) FOCUS_SCALE else 1f
        val lift = if (focused) 20.pt.toFloat() else 0f
        tile.animate().cancel()
        if (animate) {
            tile.animate().scaleX(scale).scaleY(scale).translationZ(lift).setDuration(200L).start()
        } else {
            tile.scaleX = scale
            tile.scaleY = scale
            tile.translationZ = lift
        }
    }

    private companion object {
        /** Reference grid tile focus scale. */
        const val FOCUS_SCALE = 1.05f

        val DIFF = object : DiffUtil.ItemCallback<LibrarySourceCard>() {
            override fun areItemsTheSame(old: LibrarySourceCard, new: LibrarySourceCard) = old.key == new.key
            override fun areContentsTheSame(old: LibrarySourceCard, new: LibrarySourceCard) = old == new
        }
    }
}
