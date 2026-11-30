package com.ai.playtv.ui.sourcesearch

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ai.playtv.R
import com.ai.playtv.base.util.pt
import com.ai.playtv.base.util.setTextPtSize
import com.ai.playtv.model.bean.domain.library.LibraryCategory
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.contract.sourcesearch.SearchRow
import com.ai.playtv.ui.sourceentry.LibraryCoverLoader
import com.ai.playtv.ui.sourceentry.MediaTitle
import com.ai.playtv.view.progress.CustomPlaybackPositionView
import kotlinx.coroutines.Job

/**
 * Search result grid. One recycled item is a row of [COLUMNS] independently focusable cards, so fast
 * focus movement rebinds a few rows rather than many single cards (remote change "group result cards
 * into reusable rows").
 *
 * Cards use the home shelf covers ([LibraryCoverLoader]): live channels get the name-drawn cover, other
 * items the title card for their shelf until a real cover arrives; titles read like the shelves
 * ([MediaTitle.label] except for live channels). Cards use a lightweight 16:9 view constructed once
 * per row, avoiding four XML inflations whenever a new row is needed during scrolling.
 */
class SourceSearchAdapter(private val onOpen: (SearchRow) -> Unit, private val onLeft: () -> Unit,
    private val onFocused: (Int) -> Unit, private val onDown: (Int, Boolean) -> Boolean) :
    ListAdapter<List<SearchRow>, SourceSearchAdapter.Holder>(DIFF) {
    var covers: LibraryCoverLoader? = null
    var kicker: (LibraryCategory) -> String = { "" }
    private var artworkPaused = false
    private var focusVisualsSuppressed = false

    fun setFocusVisualsSuppressed(results: RecyclerView, suppressed: Boolean, animateRestore: Boolean = true) {
        if (focusVisualsSuppressed == suppressed) return
        focusVisualsSuppressed = suppressed
        forEachAttachedCard(results) { it.root.setFocusVisualsSuppressed(suppressed, animateRestore) }
    }

    fun pauseArtwork(results: RecyclerView) {
        artworkPaused = true
        forEachAttachedCard(results) { card -> cancelPendingArtwork(card) }
    }

    fun resumeArtwork(results: RecyclerView) {
        artworkPaused = false
        forEachAttachedCard(results) { card -> if (card.cover == null) bindArtwork(card) }
    }

    private inline fun forEachAttachedCard(results: RecyclerView, action: (Card) -> Unit) {
        for (index in 0 until results.childCount) {
            val holder = results.getChildViewHolder(results.getChildAt(index)) as? Holder ?: continue
            holder.cards.forEach(action)
        }
    }

    class Card(val root: SearchResultCard) {
        var cover: Job? = null
        var boundItem: SearchRow? = null
    }

    class Holder(val row: LinearLayout, val cards: List<Card>) : RecyclerView.ViewHolder(row)

    /** The same image, focus ring and caption as the library cards, with a width determined by the row. */
    class SearchResultCard(context: Context) : LinearLayout(context) {
        val posterFrame = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.tv_preview_card_background)
            foreground = ContextCompat.getDrawable(context, R.drawable.tv_preview_card_focus_ring)
            isDuplicateParentStateEnabled = true
            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                view.pivotX = view.width / 2f
                view.pivotY = view.height.toFloat()
            }
        }
        private val focusRing = posterFrame.foreground
        val poster = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val progress = CustomPlaybackPositionView(context)
        val title = TextView(context).apply {
            isDuplicateParentStateEnabled = true
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            marqueeRepeatLimit = -1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ContextCompat.getColorStateList(context, R.color.source_search_card_title)!!)
            setTextPtSize(21f)
        }

        init {
            orientation = VERTICAL
            isFocusable = true
            isClickable = true
            clipChildren = false
            clipToPadding = false
            posterFrame.addView(poster, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            posterFrame.addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6.pt, Gravity.BOTTOM).apply {
                marginStart = 14.pt; marginEnd = 14.pt; bottomMargin = 12.pt
            })
            addView(posterFrame, LayoutParams(LayoutParams.MATCH_PARENT, 0))
            addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 12.pt })
        }

        fun setFocusVisualsSuppressed(suppressed: Boolean, animateRestore: Boolean = false) {
            posterFrame.foreground = if (suppressed) null else focusRing
            posterFrame.animate().cancel()
            val scale = if (!suppressed && hasFocus()) FOCUS_SCALE else 1f
            val lift = if (!suppressed && hasFocus()) 10.pt.toFloat() else 0f
            if (animateRestore && !suppressed && hasFocus()) {
                posterFrame.animate().scaleX(scale).scaleY(scale).translationZ(lift)
                    .setDuration(FOCUS_DURATION_MS).setInterpolator(FOCUS_INTERPOLATOR).start()
            } else {
                posterFrame.scaleX = scale
                posterFrame.scaleY = scale
                posterFrame.translationZ = lift
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = width * 9 / 16
            if (posterFrame.layoutParams.height != height) posterFrame.layoutParams.height = height
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clipChildren = false
            clipToPadding = false
        }
        val cards = List(COLUMNS) {
            val card = SearchResultCard(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = 10.pt
                    marginEnd = 10.pt
                    bottomMargin = 34.pt
                }
            }
            row.addView(card)
            Card(card)
        }
        return Holder(row, cards).also { holder ->
            holder.cards.forEachIndexed { column, card ->
                val root = card.root
                root.setOnFocusChangeListener { _, focused ->
                    holder.row.translationZ = if (holder.row.hasFocus()) 10.pt.toFloat() else 0f
                    root.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
                    root.title.isSelected = focused
                    val position = holder.bindingAdapterPosition
                    if (focused && position != RecyclerView.NO_POSITION) onFocused(position * COLUMNS + column)
                    if (focusVisualsSuppressed) {
                        root.setFocusVisualsSuppressed(true)
                    } else {
                        val scale = if (focused) FOCUS_SCALE else 1f
                        root.posterFrame.animate().cancel()
                        root.posterFrame.animate().scaleX(scale).scaleY(scale)
                            .translationZ(if (focused) 10.pt.toFloat() else 0f)
                            .setDuration(FOCUS_DURATION_MS).setInterpolator(FOCUS_INTERPOLATOR).start()
                    }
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
            val previous = card.boundItem
            val changed = previous?.copy(progressPermille = null) != item?.copy(progressPermille = null)
            if (changed) {
                clearArtwork(card)
                card.boundItem = item
                card.root.title.text = when {
                    item == null -> ""
                    item.category == LibraryCategory.LIVE -> item.name
                    else -> MediaTitle.label(item.name)
                }
                if (item != null && holder.itemView.isAttachedToWindow) bindArtwork(card)
            }
            val focused = card.root.hasFocus()
            card.boundItem = item
            card.root.progress.permille = item?.progressPermille
            if (changed) card.root.setFocusVisualsSuppressed(focusVisualsSuppressed)
            card.root.title.ellipsize = if (focused) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
            card.root.title.isSelected = focused
            card.root.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            card.root.isFocusable = item != null
            card.root.isClickable = item != null
        }
    }

    override fun onViewAttachedToWindow(holder: Holder) {
        super.onViewAttachedToWindow(holder)
        holder.cards.forEach {
            it.root.setFocusVisualsSuppressed(focusVisualsSuppressed,
                animateRestore = !focusVisualsSuppressed && it.root.hasFocus())
            if (it.cover == null) bindArtwork(it)
        }
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        // A detached holder can remain in RecyclerView's bound cache; keep completed images there.
        holder.cards.forEach(::cancelPendingArtwork)
        super.onViewDetachedFromWindow(holder)
    }

    override fun onFailedToRecycleView(holder: Holder): Boolean {
        holder.cards.forEach { it.root.posterFrame.animate().cancel() }
        return !holder.itemView.hasTransientState()
    }

    override fun onViewRecycled(holder: Holder) {
        holder.cards.forEach { card ->
            clearArtwork(card)
            card.boundItem = null
            card.root.posterFrame.animate().cancel()
            card.root.posterFrame.translationZ = 0f
            card.root.posterFrame.scaleX = 1f
            card.root.posterFrame.scaleY = 1f
            card.root.progress.permille = null
            card.root.title.isSelected = false
            card.root.title.ellipsize = TextUtils.TruncateAt.END
        }
        holder.row.translationZ = 0f
        super.onViewRecycled(holder)
    }

    private fun bindArtwork(card: Card) {
        if (artworkPaused) return
        val row = card.boundItem ?: return
        val loader = covers ?: return
        val item = LibraryItemRow(row.historyId, row.itemId, row.name)
        val width = TILE_WIDTH_PT.pt
        // A loader that set the picture from memory returns no job; mark the card bound so attach does not redo it.
        card.cover = (if (row.category == LibraryCategory.LIVE) loader.bindChannel(card.root.poster, item, width, width * 9 / 16)
            else loader.bind(card.root.poster, item, kicker(row.category), width, width * 9 / 16)) ?: BOUND
    }

    private fun cancelPendingArtwork(card: Card) {
        if (card.cover?.isActive == true) {
            card.cover?.cancel()
            card.cover = null
        }
    }

    private fun clearArtwork(card: Card) {
        card.cover?.cancel()
        card.cover = null
        covers?.clear(card.root.poster)
    }

    companion object {
        const val COLUMNS = 4
        /** Reference grid tile focus scale. */
        private const val FOCUS_SCALE = 1.05f
        private const val FOCUS_DURATION_MS = 200L
        private val FOCUS_INTERPOLATOR = PathInterpolator(0.3f, 0.35f, 0.15f, 0.89f)
        /** Four columns fit the result panel; generated artwork is close to the visible card width. */
        private const val TILE_WIDTH_PT = 270
        /** Stands for a cover set straight from memory, which has nothing to cancel. */
        private val BOUND: Job = Job().apply { complete() }
        private val DIFF = object : DiffUtil.ItemCallback<List<SearchRow>>() {
            override fun areItemsTheSame(old: List<SearchRow>, new: List<SearchRow>) =
                old.first().let { first -> new.first().let { first.historyId == it.historyId && first.itemId == it.itemId } }
            override fun areContentsTheSame(old: List<SearchRow>, new: List<SearchRow>) = old == new
        }
    }
}
