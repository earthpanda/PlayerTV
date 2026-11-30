package com.ai.playtv.ui.test.sourcesearch

import android.text.TextUtils
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.base.util.pt
import com.ai.playtv.model.contract.sourcesearch.SearchRow
import kotlinx.coroutines.Job

/** One recycled item contains four independently focusable search results. */
class SourceSearchAdapter(private val onOpen: (SearchRow) -> Unit, private val onLeft: () -> Unit,
    private val onFocused: (Int) -> Unit, private val onDown: (Int, Boolean) -> Boolean) :
    ListAdapter<List<SearchRow>, SourceSearchAdapter.Holder>(DIFF) {
    var artworkLoader: SearchArtworkLoader? = null

    class Card(val root: SearchResultCard) {
        var artworkJob: Job? = null
        var boundItem: SearchRow? = null
    }

    class Holder(val row: LinearLayout, val cards: List<Card>) : RecyclerView.ViewHolder(row)

    /** Same poster ratio and title style as the search card, without inflating four XML trees on scroll. */
    class SearchResultCard(context: Context) : LinearLayout(context) {
        private val filledBackground = ColorDrawable(Color.rgb(48, 55, 64))
        private val emptyBackground = LayerDrawable(arrayOf(
            ColorDrawable(Color.rgb(48, 55, 64)), ColorDrawable(Color.rgb(66, 73, 82)),
        )).apply {
            val inset = 15.pt
            setLayerInset(1, inset, inset, inset, inset)
        }
        val poster = ImageView(context).apply {
            id = R.id.poster
            background = emptyBackground
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val title = TextView(context).apply {
            id = R.id.title
            setBackgroundResource(R.drawable.source_search_card_title)
            isDuplicateParentStateEnabled = true
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            marqueeRepeatLimit = -1
            setPaddingRelative(8.pt, 0, 8.pt, 0)
            setTextColor(ContextCompat.getColorStateList(context, R.color.source_search_card_title)!!)
            setTextSize(TypedValue.COMPLEX_UNIT_PT, 17f)
        }
        init {
            orientation = VERTICAL
            isFocusable = true
            isClickable = true
            addView(poster, LayoutParams(LayoutParams.MATCH_PARENT, 0))
            addView(title, LayoutParams(LayoutParams.MATCH_PARENT, 42.pt))
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            poster.layoutParams.height = MeasureSpec.getSize(widthMeasureSpec) * 3 / 2
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        fun showArtworkBackground(hasArtwork: Boolean) {
            poster.background = if (hasArtwork) filledBackground else emptyBackground
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clipChildren = false
            clipToPadding = false
        }
        val cards = List(COLUMNS) {
            val card = SearchResultCard(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = 18.pt
                    marginEnd = 18.pt
                    bottomMargin = 36.pt
                }
            }
            row.addView(card)
            Card(card)
        }
        return Holder(row, cards).also { holder ->
            holder.cards.forEachIndexed { column, card ->
                card.root.setOnFocusChangeListener { view, focused ->
                    view.translationZ = if (focused) 12.pt.toFloat() else 0f
                    holder.row.translationZ = if (holder.row.hasFocus()) 12.pt.toFloat() else 0f
                    card.root.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                    card.root.title.isSelected = focused
                    val position = holder.bindingAdapterPosition
                    if (focused && position != RecyclerView.NO_POSITION) onFocused(position * COLUMNS + column)
                    view.animate().scaleX(if (focused) 1.2f else 1f).scaleY(if (focused) 1.2f else 1f)
                        .setDuration(150).start()
                }
                card.root.setOnClickListener { card.boundItem?.let(onOpen) }
                card.root.setOnKeyListener { _, code, event ->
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
                card.root.title.text = item?.name.orEmpty()
                if (item != null && holder.itemView.isAttachedToWindow) bindArtwork(card)
            }
            card.root.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            card.root.isFocusable = item != null
            card.root.isClickable = item != null
        }
    }

    override fun onViewAttachedToWindow(holder: Holder) {
        super.onViewAttachedToWindow(holder)
        holder.cards.forEach { if (it.artworkJob == null) bindArtwork(it) }
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        // A detached holder can remain in RecyclerView's bound cache; keep completed images there.
        holder.cards.forEach { card ->
            if (card.artworkJob?.isActive == true) {
                card.artworkJob?.cancel()
                card.artworkJob = null
            }
        }
        super.onViewDetachedFromWindow(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.cards.forEach { it.root.animate().cancel() }
        return !holder.itemView.hasTransientState()
    }

    override fun onViewRecycled(holder: Holder) {
        holder.cards.forEach { card ->
            clearArtwork(card)
            card.boundItem = null
            card.root.animate().cancel()
            card.root.translationZ = 0f
            card.root.scaleX = 1f
            card.root.scaleY = 1f
            card.root.title.isSelected = false
            card.root.title.ellipsize = TextUtils.TruncateAt.END
        }
        holder.row.translationZ = 0f
        super.onViewRecycled(holder)
    }

    private fun bindArtwork(card: Card) {
        card.boundItem?.let {
            card.artworkJob = artworkLoader?.bind(card.root.poster, it) { card.root.showArtworkBackground(true) }
        }
    }

    private fun clearArtwork(card: Card) {
        card.artworkJob?.cancel()
        card.artworkJob = null
        card.root.poster.setImageDrawable(null)
        card.root.showArtworkBackground(false)
    }

    companion object {
        const val COLUMNS = 4
        private val DIFF = object : DiffUtil.ItemCallback<List<SearchRow>>() {
            override fun areItemsTheSame(old: List<SearchRow>, new: List<SearchRow>) =
                old.first().let { first -> new.first().let { first.historyId == it.historyId && first.itemId == it.itemId } }
            override fun areContentsTheSame(old: List<SearchRow>, new: List<SearchRow>) = old == new
        }
    }
}
