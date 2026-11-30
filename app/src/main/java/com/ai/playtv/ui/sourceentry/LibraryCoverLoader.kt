package com.ai.playtv.ui.sourceentry

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import android.view.View
import com.ai.playtv.base.util.pt
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.repository.artwork.LibraryCoverRepository
import com.ai.playtv.support.image.ImageLoader
import com.ai.playtv.support.image.ImageLoadOptions
import com.ai.playtv.support.image.ImageLoadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Screen-scoped binding of library card covers. Only cards that are bound (on screen or about to
 * be) ask for a cover; the caller cancels the job on rebind and recycle, which also cancels any
 * download in progress. Glide owns cover decoding and its caches; generated artwork uses a small
 * screen-scoped bitmap cache.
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
     * Shows the generated title card ([TitleCoverArt]), then replaces it with the real cover when one
     * exists or can be made. The generated image covers the full tile, so its background can be hidden.
     */
    fun bind(view: ImageView, row: LibraryItemRow, kicker: String, width: Int, height: Int,
        awaitIdle: (suspend () -> Unit)? = null): Job? {
        showBackdrop(view, true)
        val artKey = "title|$kicker|${row.name}|$width"
        return scope.launch {
            val art = memory.get(artKey) ?: withContext(Dispatchers.Default) {
                TitleCoverArt.render(row.name, kicker, width, height)
            }.also { memory.put(artKey, it) }
            val options = imageOptions(width, height)
            awaitIdle?.invoke()
            ImageLoader.loadBitmap(view, art, options) { result ->
                if (result == ImageLoadResult.Success) showBackdrop(view, false)
            }
            val file = covers.cover(row.historyId, row.itemId) ?: return@launch
            val signature = withContext(Dispatchers.IO) {
                if (isUnavailableImage(file)) null else "${file.lastModified()}:${file.length()}"
            } ?: return@launch
            awaitIdle?.invoke()
            // Local artwork can contain transparency; keep its background while it loads or displays.
            showBackdrop(view, true)
            ImageLoader.loadFile(view, file, options.copy(cacheScope = signature), fallback = art)
        }
    }

    /** Draws the generated cover for a live channel. */
    fun bindChannel(view: ImageView, row: LibraryItemRow, width: Int, height: Int,
        awaitIdle: (suspend () -> Unit)? = null): Job? {
        showBackdrop(view, true)
        val key = "live|${row.name}|$width"
        return scope.launch {
            val bitmap = memory.get(key) ?: withContext(Dispatchers.Default) {
                LiveChannelArt.render(row.name, width, height)
            }.also { memory.put(key, it) }
            awaitIdle?.invoke()
            ImageLoader.loadBitmap(view, bitmap, imageOptions(width, height)) { result ->
                if (result == ImageLoadResult.Success) showBackdrop(view, false)
            }
        }
    }

    fun clear(view: ImageView) {
        ImageLoader.clear(view)
        showBackdrop(view, true)
    }

    private fun showBackdrop(view: ImageView, visible: Boolean) {
        (view.parent as? View)?.background?.mutate()?.alpha = if (visible) 255 else 0
    }

    override fun close() { scope.cancel(); memory.evictAll() }

    private companion object {
        const val MEMORY_BYTES = 24 * 1024 * 1024
        /**
         * The "image unavailable" picture some image hosts return instead of a cover, seen in device
         * caches (161 × 81). Treated as no cover, so the title card stays. Moved here from the former
         * search artwork loader when the remote search change was merged (2026-11-30).
         */
        const val UNAVAILABLE_IMAGE_SHA256 = "9b5936f4006146e4e1e9025b474c02863c0b5614132ad40db4b925a10e8bfbb9"

        fun imageOptions(width: Int, height: Int) = ImageLoadOptions(widthPx = width, heightPx = height,
            cornerRadiusPx = 12.pt)

        fun isUnavailableImage(file: File): Boolean {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            return bounds.outWidth == 161 && bounds.outHeight == 81 && sha256(file) == UNAVAILABLE_IMAGE_SHA256
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
