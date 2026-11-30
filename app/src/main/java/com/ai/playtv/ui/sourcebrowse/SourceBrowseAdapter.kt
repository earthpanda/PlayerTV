package com.ai.playtv.ui.sourcebrowse

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.base.util.pt
import com.ai.playtv.databinding.ItemLibraryItemBinding
import com.ai.playtv.databinding.ItemSourceBrowseFolderBinding
import com.ai.playtv.model.bean.domain.library.LibraryCategories
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceFolders
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.ui.TvPreviewCardTiles
import com.ai.playtv.ui.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.sourceentry.MediaTitle
import kotlinx.coroutines.Job

/** One card of the disk page grid. */
sealed interface SourceBrowseEntry {
    val key: String
    data class Folder(val folder: SourceFolders.Folder) : SourceBrowseEntry {
        override val key get() = "d:" + SourceFolders.encode(folder.path)
    }
    data class File(val item: ImportedSource, val category: LibraryCategory, val progressPermille: Int? = null) : SourceBrowseEntry {
        override val key get() = "f:" + item.id
    }
    companion object {
        fun of(folders: List<SourceFolders.Folder>, files: List<ImportedSource>, progress: Map<String, Int>): List<SourceBrowseEntry> =
            folders.map(::Folder) + files.map { File(it, LibraryCategories.classify(it), progress[it.id]) }
    }
}

/**
 * Folders, then files, of one disk page level. Folders are name-seeded vivid tiles with the name set
 * in them; files carry the same covers as the library shelves (live channels get the name-drawn
 * cover, other items the title card until a real cover arrives). Focus scales a card like the shelves.
 */
class SourceBrowseAdapter(private val historyId: String, private val covers: LibraryCoverLoader,
    private val kicker: (LibraryCategory) -> String, private val onSelect: (SourceBrowseEntry) -> Unit) :
    ListAdapter<SourceBrowseEntry, SourceBrowseAdapter.Holder>(DIFF) {
    sealed class Holder(root: View) : RecyclerView.ViewHolder(root) {
        abstract val tile: View
        class Folder(val binding: ItemSourceBrowseFolderBinding) : Holder(binding.root) { override val tile: View get() = binding.folderTile }
        class File(val binding: ItemLibraryItemBinding) : Holder(binding.root) {
            override val tile: View get() = binding.itemTile
            var cover: Job? = null
        }
    }

    override fun getItemViewType(position: Int): Int = if (getItem(position) is SourceBrowseEntry.Folder) FOLDER else FILE

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val inflater = LayoutInflater.from(parent.context)
        val holder = if (viewType == FOLDER) Holder.Folder(ItemSourceBrowseFolderBinding.inflate(inflater, parent, false))
            else Holder.File(ItemLibraryItemBinding.inflate(inflater, parent, false))
        holder.tile.clipToOutline = holder is Holder.Folder
        holder.tile.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.pivotX = view.width / 2f
            view.pivotY = view.height.toFloat()
        }
        return holder
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = getItem(position)
        when (holder) {
            is Holder.Folder -> {
                val folder = (entry as SourceBrowseEntry.Folder).folder
                holder.binding.folderTile.background = TvPreviewCardTiles.vivid(folder.name)
                holder.binding.folderLabel.text = folder.name
                holder.binding.folderCount.text = holder.itemView.resources.getQuantityString(
                    R.plurals.s_browse_folder_count, folder.count, folder.count)
                holder.itemView.contentDescription = folder.name
            }
            is Holder.File -> {
                val file = entry as SourceBrowseEntry.File
                val live = file.category == LibraryCategory.LIVE
                val row = LibraryItemRow(historyId, file.item.id, file.item.name)
                holder.binding.itemProgress.permille = file.progressPermille
                holder.binding.itemName.text = if (live) file.item.name else MediaTitle.label(file.item.name)
                holder.binding.itemTile.background = TvPreviewCardTiles.fill(file.item.name)
                holder.cover?.cancel()
                covers.clear(holder.binding.itemImage)
                val width = TILE_WIDTH_PT.pt
                holder.cover = if (live) covers.bindChannel(holder.binding.itemImage, row, width, width * 9 / 16)
                    else covers.bind(holder.binding.itemImage, row, kicker(file.category), width, width * 9 / 16)
            }
        }
        applyFocus(holder, holder.itemView.hasFocus(), animate = false)
        holder.itemView.setOnFocusChangeListener { _, focused -> applyFocus(holder, focused, animate = true) }
        holder.itemView.setOnClickListener { onSelect(entry) }
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (holder is Holder.File && payloads.isNotEmpty() && payloads.all { it == PROGRESS }) {
            val file = getItem(position) as SourceBrowseEntry.File
            holder.binding.itemProgress.permille = file.progressPermille
        } else onBindViewHolder(holder, position)
    }

    override fun onViewRecycled(holder: Holder) {
        if (holder is Holder.File) {
            holder.cover?.cancel()
            holder.cover = null
            covers.clear(holder.binding.itemImage)
            holder.binding.itemProgress.permille = null
        }
        holder.itemView.setOnFocusChangeListener(null)
        applyFocus(holder, false, animate = false)
        super.onViewRecycled(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.tile.animate().cancel()
        return !holder.itemView.hasTransientState()
    }

    private fun applyFocus(holder: Holder, focused: Boolean, animate: Boolean) {
        val tile = holder.tile
        val scale = if (focused) FOCUS_SCALE else 1f
        val lift = if (focused) 8.pt.toFloat() else 0f
        tile.animate().cancel()
        if (animate) tile.animate().scaleX(scale).scaleY(scale).translationZ(lift).setDuration(200L).start()
        else { tile.scaleX = scale; tile.scaleY = scale; tile.translationZ = lift }
    }

    companion object {
        const val COLUMNS = 5
        private const val FOLDER = 0
        private const val FILE = 1
        private const val FOCUS_SCALE = 1.05f
        private val PROGRESS = Any()
        /** item_library_item / item_source_browse_folder width; the tile is 16:9 of it. */
        private const val TILE_WIDTH_PT = 300
        private val DIFF = object : DiffUtil.ItemCallback<SourceBrowseEntry>() {
            override fun areItemsTheSame(old: SourceBrowseEntry, new: SourceBrowseEntry) = old.key == new.key
            override fun areContentsTheSame(old: SourceBrowseEntry, new: SourceBrowseEntry) = old == new
            override fun getChangePayload(old: SourceBrowseEntry, new: SourceBrowseEntry): Any? =
                if (old is SourceBrowseEntry.File && new is SourceBrowseEntry.File &&
                    old.copy(progressPermille = new.progressPermille) == new) PROGRESS else null
        }
    }
}
