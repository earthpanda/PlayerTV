package com.ai.playtv.ui.sourceentry

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import android.view.View
import com.ai.playtv.base.util.pt
import com.ai.playtv.model.contract.sourceentry.LibraryItemRow
import com.ai.playtv.model.repository.artwork.LibraryCoverRepository
import com.ai.playtv.support.image.GeneratedImageCache
import com.ai.playtv.support.image.ImageLoader
import com.ai.playtv.support.image.ImageLoadOptions
import com.ai.playtv.support.image.ImageLoadResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * Screen-scoped binding of library card covers. Only cards that are bound (on screen or about to
 * be) ask for a cover; the caller cancels the job on rebind and recycle, which also cancels any
 * download in progress. Glide owns cover decoding. Generated artwork uses an application disk cache
 * and a page-local cache of its encoded images.
 *
 * Live channels get a cover generated from the channel name instead ([LiveChannelArt]); other items
 * use a generated title card ([TitleCoverArt]) while waiting or when no usable cover is available.
 * Episode shelves load a cached cover directly and show a title while a missing cover is generated.
 * Generated covers are drawn off the main thread at the tile's size.
 */
class LibraryCoverLoader(private val covers: LibraryCoverRepository, private val generated: GeneratedImageCache) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderLock = Mutex()
    private val memory = object : LruCache<String, ByteArray>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    /**
     * Shows the generated title card ([TitleCoverArt]), then replaces it with the real cover when one
     * exists or can be made. The generated image covers the full tile, so its background can be hidden.
     */
    fun bind(view: ImageView, row: LibraryItemRow, kicker: String, width: Int, height: Int,
        awaitIdle: (suspend () -> Unit)? = null): Job? {
        showBackdrop(view, true)
        return scope.launch {
            val art = titleArt(view, row.name, kicker, width, height)
            val options = imageOptions(width, height)
            showTitleAndRequestCover(view, row, art, options, awaitIdle)
        }
    }

    /** Load the cached episode directly. A new or failed cover keeps its own title visible. */
    fun bindSeries(view: ImageView, row: LibraryItemRow, kicker: String, width: Int, height: Int,
        awaitIdle: suspend () -> Unit): Job = scope.launch {
        val options = imageOptions(width, height)
        val file = covers.cachedCover(row.historyId, row.itemId)
        if (file == null) {
            val art = titleArt(view, row.name, kicker, width, height)
            showTitleAndRequestCover(view, row, art, options, awaitIdle)
            return@launch
        }
        val signature = coverSignature(file)
        if (signature != null &&
            showSeriesCover(view, file, options.copy(cacheScope = signature), awaitIdle)) {
            showArtwork(view, ImageLoadResult.Success)
            return@launch
        }

        val art = titleArt(view, row.name, kicker, width, height)
        awaitIdle()
        ensureActive()
        showTitle(view, art, options)
    }

    /** Uses episode title art for private file names and keeps the result in page memory. */
    fun bindTitle(view: ImageView, name: String, kicker: String, width: Int, height: Int,
        awaitIdle: suspend () -> Unit): Job {
        showBackdrop(view, true)
        return scope.launch {
            val art = titleArt(view, name, kicker, width, height, persist = false)
            awaitIdle()
            ensureActive()
            showTitle(view, art, imageOptions(width, height).copy(cacheEnabled = false))
        }
    }

    private suspend fun showTitleAndRequestCover(view: ImageView, row: LibraryItemRow, art: ByteArray,
        options: ImageLoadOptions, awaitIdle: (suspend () -> Unit)?) {
        awaitIdle?.invoke()
        showTitle(view, art, options)
        val file = covers.cover(row.historyId, row.itemId) ?: return
        val signature = coverSignature(file) ?: return
        awaitIdle?.invoke()
        showBackdrop(view, true)
        ImageLoader.loadFile(view, file, options.copy(cacheScope = signature), fallback = art) { result ->
            showArtwork(view, result)
        }
    }

    /** Dispatch the continuation after Glide's callback so a failed request can safely be replaced. */
    private suspend fun showSeriesCover(view: ImageView, file: File, options: ImageLoadOptions,
        awaitIdle: suspend () -> Unit): Boolean =
        withContext(Dispatchers.Main) {
            awaitIdle()
            suspendCancellableCoroutine { completion ->
                ImageLoader.loadFile(view, file, options) {
                    if (completion.isActive) completion.resume(it == ImageLoadResult.Success)
                }
            }
        }

    private suspend fun titleArt(view: ImageView, name: String, kicker: String, width: Int, height: Int,
        persist: Boolean = true): ByteArray {
        val key = artworkKey(view, width, height, "title", kicker, name)
        return generatedArt(key, persist) { TitleCoverArt.render(name, kicker, width, height) }
    }

    private suspend fun generatedArt(key: String, persist: Boolean = true, render: () -> Bitmap): ByteArray {
        memory.get(key)?.let { return it }
        return renderLock.withLock {
            memory.get(key)?.let { return@withLock it }
            val cached = if (persist) generated.read(key) else null
            val art = cached ?: withContext(Dispatchers.Default) {
                val bitmap = render()
                try {
                    ByteArrayOutputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                        out.toByteArray()
                    }
                } finally {
                    bitmap.recycle()
                }
            }.also { bytes -> if (persist) scope.launch { generated.write(key, bytes) } }
            memory.put(key, art)
            art
        }
    }

    private fun showTitle(view: ImageView, art: ByteArray, options: ImageLoadOptions) {
        ImageLoader.loadBytes(view, art, options) { result ->
            showArtwork(view, result)
        }
    }

    private fun showArtwork(view: ImageView, result: ImageLoadResult) {
        if (result == ImageLoadResult.Success) {
            view.visibility = View.VISIBLE
            showBackdrop(view, false)
        }
    }

    /** Draws the generated cover for a live channel. */
    fun bindChannel(view: ImageView, row: LibraryItemRow, width: Int, height: Int,
        awaitIdle: (suspend () -> Unit)? = null): Job? {
        showBackdrop(view, true)
        val key = artworkKey(view, width, height, "live", row.name)
        return scope.launch {
            val art = generatedArt(key) {
                LiveChannelArt.render(row.name, width, height)
            }
            awaitIdle?.invoke()
            showTitle(view, art, imageOptions(width, height))
        }
    }

    private fun artworkKey(view: ImageView, width: Int, height: Int, vararg labels: String): String =
        (listOf(ARTWORK_VERSION, width.toString(), height.toString(),
            view.resources.configuration.locales.toLanguageTags()) + labels).joinToString("") { "${it.length}:$it" }

    fun clear(view: ImageView) {
        ImageLoader.clear(view)
        view.visibility = View.GONE
        showBackdrop(view, true)
    }

    private fun showBackdrop(view: ImageView, visible: Boolean) {
        (view.parent as? View)?.background?.mutate()?.alpha = if (visible) 255 else 0
    }

    private suspend fun coverSignature(file: File): String? = withContext(Dispatchers.IO) {
        if (isUnavailableImage(file)) null else "${file.lastModified()}:${file.length()}"
    }

    override fun close() { scope.cancel(); memory.evictAll() }

    private companion object {
        const val MEMORY_BYTES = 4 * 1024 * 1024
        const val ARTWORK_VERSION = "title-art-1"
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
