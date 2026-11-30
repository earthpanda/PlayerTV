package com.ai.playtv.ui.embybrowse

import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import com.ai.playtv.base.util.pt
import com.ai.playtv.base.diagnostics.DiagnosticEvent
import com.ai.playtv.base.diagnostics.DiagnosticLevel
import com.ai.playtv.base.diagnostics.DiagnosticLog
import com.ai.playtv.model.bean.domain.emby.EmbyItem
import com.ai.playtv.model.repository.emby.EmbyLibraryRepository
import com.ai.playtv.model.storage.emby.EmbyServerStore
import com.ai.playtv.support.image.ImageLoadOptions
import com.ai.playtv.support.image.ImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Page-scoped Emby poster loading: a few requests at a time, with a small private byte cache keyed by
 * item and image revision. Glide decodes to the target size with no Glide memory or disk cache.
 * The caller cancels the previous job and clears the view before each bind and on recycle.
 */
class EmbyPosterLoader(private val servers: EmbyServerStore, private val library: EmbyLibraryRepository,
    private val serverId: String) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val permits = Semaphore(3)
    private val cache = object : LruCache<String, ByteArray>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private var reportedFailure = false

    fun bind(view: ImageView, item: EmbyItem, widthPx: Int, heightPx: Int): Job? {
        val tag = item.imageTag ?: return null
        val key = "${item.id}|$tag|$widthPx"
        val options = ImageLoadOptions(widthPx = widthPx, heightPx = heightPx, cornerRadiusPx = 12.pt,
            cacheEnabled = false)
        cache.get(key)?.let { ImageLoader.loadBytes(view, it, options); return null }
        return scope.launch {
            try {
                val bytes = permits.withPermit {
                    val server = servers.find(serverId) ?: return@launch
                    val bytes = library.poster(server, item, widthPx).getOrThrow() ?: return@launch
                    bytes.takeIf { withContext(Dispatchers.Default) { validSize(it) } }
                } ?: return@launch
                cache.put(key, bytes)
                ImageLoader.loadBytes(view, bytes, options)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!reportedFailure) {
                    reportedFailure = true
                    DiagnosticLog.write(DiagnosticLevel.WARN, DiagnosticEvent("emby_poster", "load", "failed",
                        errorType = error.javaClass.simpleName))
                }
            }
        }
    }

    fun clear(view: ImageView) = ImageLoader.clear(view)

    override fun close() { scope.cancel(); cache.evictAll() }

    private companion object {
        const val CACHE_BYTES = 24 * 1024 * 1024
        fun validSize(bytes: ByteArray): Boolean {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            return bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 50_000_000L
        }
    }
}
