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
import java.io.File
import java.security.MessageDigest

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
            val bitmap = withContext(Dispatchers.IO) { decodeCover(file) } ?: return@launch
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

    private companion object {
        const val MEMORY_BYTES = 24 * 1024 * 1024
        /**
         * The "image unavailable" picture some image hosts return instead of a cover, seen in device
         * caches (161 × 81). Treated as no cover, so the title card stays. Moved here from the former
         * search artwork loader when the remote search change was merged (2026-11-30).
         */
        const val UNAVAILABLE_IMAGE_SHA256 = "9b5936f4006146e4e1e9025b474c02863c0b5614132ad40db4b925a10e8bfbb9"

        fun decodeCover(file: File): Bitmap? {
            val bitmap = BitmapFactory.decodeFile(file.path) ?: return null
            if (bitmap.width == 161 && bitmap.height == 81 && sha256(file) == UNAVAILABLE_IMAGE_SHA256) {
                bitmap.recycle()
                return null
            }
            return bitmap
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
