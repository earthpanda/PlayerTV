package com.ai.playtv.ui.test.sourceentry

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.repository.artwork.LibraryCoverRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen-scoped binding of library card covers. Only cards that are bound (on screen or about to
 * be) ask for a cover; the caller cancels the job on rebind and recycle, which also cancels any
 * download in progress. Decoded covers are kept in a small memory cache for this screen.
 *
 * Live channels get a cover generated from the channel name instead ([LiveChannelArt]); other items
 * show a generated title card ([TitleCoverArt]) until their real cover arrives, or for good when there
 * is none. Generated covers are drawn off the main thread at the tile's size, kept only in memory.
 */
class LibraryCoverLoader(private val covers: LibraryCoverRepository) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val memory = object : LruCache<String, Bitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /**
     * Shows the generated title card ([TitleCoverArt]) at once, then replaces it with the real cover
     * when one exists or can be made. Null when the real cover was already cached in memory.
     */
    fun bind(view: ImageView, row: LibraryItemRow, kicker: String, width: Int, height: Int): Job? {
        val key = "${row.historyId}|${row.itemId}"
        memory.get(key)?.let { view.setImageBitmap(it); return null }
        val artKey = "title|$kicker|${row.name}|$width"
        val cachedArt = memory.get(artKey)
        cachedArt?.let(view::setImageBitmap)
        return scope.launch {
            var covered = false
            if (cachedArt == null) launch {
                val art = withContext(Dispatchers.Default) { TitleCoverArt.render(row.name, kicker, width, height) }
                memory.put(artKey, art)
                if (!covered) view.setImageBitmap(art)
            }
            val file = covers.cover(row.historyId, row.itemId) ?: return@launch
            val bitmap = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) } ?: return@launch
            memory.put(key, bitmap)
            covered = true
            view.setImageBitmap(bitmap)
        }
    }

    /** Draws the generated cover for a live channel; null when it was already cached in memory. */
    fun bindChannel(view: ImageView, row: LibraryItemRow, width: Int, height: Int): Job? {
        val key = "live|${row.name}|$width"
        memory.get(key)?.let { view.setImageBitmap(it); return null }
        return scope.launch {
            val bitmap = withContext(Dispatchers.Default) { LiveChannelArt.render(row.name, width, height) }
            memory.put(key, bitmap)
            view.setImageBitmap(bitmap)
        }
    }

    override fun close() { scope.cancel(); memory.evictAll() }

    private companion object { const val MEMORY_BYTES = 24 * 1024 * 1024 }
}
