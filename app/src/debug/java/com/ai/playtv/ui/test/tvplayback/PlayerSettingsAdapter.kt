package com.ai.playtv.ui.test.tvplayback

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.databinding.ItemPlayerSettingHeaderBinding
import com.ai.playtv.databinding.ItemPlayerSettingInfoBinding
import com.ai.playtv.databinding.ItemPlayerSettingOptionBinding
import com.ai.playtv.databinding.ItemPlayerSettingRowBinding

/** One line of the settings panel: a group heading, a setting, an option of a setting, or the info block. */
sealed interface SettingsEntry {
    val key: String
    data class Header(val title: String) : SettingsEntry { override val key get() = "h:$title" }
    data class Row(val setting: SettingKey, val label: String, val value: String, val enabled: Boolean,
        val canPrevious: Boolean, val canNext: Boolean) : SettingsEntry { override val key get() = "r:$setting" }
    data class Option(val setting: SettingKey, val id: String, val label: String, val detail: String?,
        val selected: Boolean) : SettingsEntry { override val key get() = "o:$setting:$id" }
    data class Info(val text: String) : SettingsEntry { override val key get() = "i" }
}

/**
 * The player settings list. On a setting row ◀ ▶ step the value in place ([onStep]) and OK opens
 * its full list ([onOpen]); on an option OK chooses it ([onChoose]).
 */
class PlayerSettingsAdapter(
    private val onStep: (SettingKey, Int) -> Unit,
    private val onOpen: (SettingKey) -> Unit,
    private val onChoose: (SettingKey, String) -> Unit,
) : ListAdapter<SettingsEntry, RecyclerView.ViewHolder>(DIFF) {
    private class HeaderHolder(val binding: ItemPlayerSettingHeaderBinding) : RecyclerView.ViewHolder(binding.root)
    private class RowHolder(val binding: ItemPlayerSettingRowBinding) : RecyclerView.ViewHolder(binding.root) {
        var row: SettingsEntry.Row? = null
    }
    private class OptionHolder(val binding: ItemPlayerSettingOptionBinding) : RecyclerView.ViewHolder(binding.root)
    private class InfoHolder(val binding: ItemPlayerSettingInfoBinding) : RecyclerView.ViewHolder(binding.root)

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is SettingsEntry.Header -> HEADER
        is SettingsEntry.Row -> ROW
        is SettingsEntry.Option -> OPTION
        is SettingsEntry.Info -> INFO
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            HEADER -> HeaderHolder(ItemPlayerSettingHeaderBinding.inflate(inflater, parent, false))
            ROW -> RowHolder(ItemPlayerSettingRowBinding.inflate(inflater, parent, false)).also { holder ->
                holder.binding.root.setOnFocusChangeListener { _, _ -> holder.row?.let { showArrows(holder, it) } }
                holder.binding.root.setOnKeyListener { _, keyCode, event ->
                    val row = holder.row
                    val delta = when (keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
                    if (row == null || delta == 0) return@setOnKeyListener false
                    // Consume both directions so focus never leaves the panel sideways.
                    if (event.action == KeyEvent.ACTION_DOWN && row.enabled) onStep(row.setting, delta)
                    true
                }
                holder.binding.root.setOnClickListener { holder.row?.let { if (it.enabled) onOpen(it.setting) } }
            }
            OPTION -> OptionHolder(ItemPlayerSettingOptionBinding.inflate(inflater, parent, false))
            else -> InfoHolder(ItemPlayerSettingInfoBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = getItem(position)) {
            is SettingsEntry.Header -> (holder as HeaderHolder).binding.settingHeader.text = entry.title
            is SettingsEntry.Row -> {
                holder as RowHolder
                holder.row = entry
                holder.binding.root.isEnabled = entry.enabled
                holder.binding.settingLabel.text = entry.label
                holder.binding.settingValue.text = entry.value
                holder.binding.root.contentDescription = "${entry.label} ${entry.value}"
                showArrows(holder, entry)
            }
            is SettingsEntry.Option -> {
                holder as OptionHolder
                holder.binding.root.isSelected = entry.selected
                holder.binding.optionLabel.text = entry.label
                holder.binding.optionDetail.text = entry.detail.orEmpty()
                holder.binding.optionDetail.visibility = if (entry.detail.isNullOrEmpty()) View.GONE else View.VISIBLE
                holder.binding.root.setOnClickListener { onChoose(entry.setting, entry.id) }
            }
            is SettingsEntry.Info -> (holder as InfoHolder).binding.settingInfo.text = entry.text
        }
    }

    /** ‹ › show on the focused row only, and only toward an option that exists. */
    private fun showArrows(holder: RowHolder, row: SettingsEntry.Row) {
        val focused = holder.binding.root.isFocused && row.enabled
        holder.binding.settingPrev.visibility = if (focused && row.canPrevious) View.VISIBLE else View.INVISIBLE
        holder.binding.settingNext.visibility = if (focused && row.canNext) View.VISIBLE else View.INVISIBLE
    }

    private companion object {
        const val HEADER = 0
        const val ROW = 1
        const val OPTION = 2
        const val INFO = 3
        val DIFF = object : DiffUtil.ItemCallback<SettingsEntry>() {
            override fun areItemsTheSame(old: SettingsEntry, new: SettingsEntry) = old.key == new.key
            override fun areContentsTheSame(old: SettingsEntry, new: SettingsEntry) = old == new
        }
    }
}
