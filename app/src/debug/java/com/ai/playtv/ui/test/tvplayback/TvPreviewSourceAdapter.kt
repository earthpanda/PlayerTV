package com.ai.playtv.ui.test.tvplayback

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.BuildConfig
import com.ai.playtv.databinding.ItemTvPreviewSourceBinding
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import java.util.Locale

/** State flags distinguish the selected source, active playback and Android's current focus. */
data class TvPreviewSourceRow(val imported: ImportedSource, val selected: Boolean, val playing: Boolean) {
    val id: String get() = imported.id
}

class TvPreviewSourceAdapter(private val onSelect: (TvPreviewSourceRow) -> Unit) :
    ListAdapter<TvPreviewSourceRow, TvPreviewSourceAdapter.Holder>(DIFF) {
    class Holder(val binding: ItemTvPreviewSourceBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemTvPreviewSourceBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = getItem(position)
        val available = BuildConfig.TEST_WEBM_CANDIDATE ||
            row.imported.url != TvPlaybackViewModel.KNOWN_CRASHING_WEBM
        holder.binding.root.isEnabled = available
        holder.binding.root.isSelected = row.selected
        holder.binding.root.isActivated = row.playing
        holder.binding.sourceIndex.text = String.format(Locale.ROOT, "%02d", position + 1)
        holder.binding.sourceName.text = MediaTitle.label(row.imported.name)
        holder.binding.sourceName.isSelected = row.playing
        // Only meaningful states get a label; ordinary rows stay quiet.
        val label = when {
            !available -> R.string.s_tv_preview_crashing_sample
            row.playing -> R.string.s_tv_preview_playing_label
            row.selected -> R.string.s_tv_preview_selected_label
            else -> null
        }
        holder.binding.sourceState.visibility = if (label == null) View.GONE else View.VISIBLE
        if (label != null) holder.binding.sourceState.setText(label)
        holder.binding.sourceState.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (row.playing && available) R.drawable.tv_preview_playing_dot else 0, 0, 0, 0)
        holder.binding.root.setOnClickListener { onSelect(row) }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<TvPreviewSourceRow>() {
            override fun areItemsTheSame(old: TvPreviewSourceRow, new: TvPreviewSourceRow) = old.id == new.id
            override fun areContentsTheSame(old: TvPreviewSourceRow, new: TvPreviewSourceRow) = old == new
        }
    }
}
