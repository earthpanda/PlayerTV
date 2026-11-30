package com.ai.playtv.ui.test.embybrowse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import com.ai.playtv.base.diagnostics.DiagnosticEvent
import com.ai.playtv.base.diagnostics.DiagnosticLevel
import com.ai.playtv.base.diagnostics.DiagnosticLog
import com.ai.playtv.model.bean.domain.emby.EmbyItem
import com.ai.playtv.model.repository.emby.EmbyLibraryRepository
import com.ai.playtv.model.storage.emby.EmbyServerStore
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
 * Page-scoped Emby poster loading: a few requests at a time, decoded down to the card width and
 * kept in a small memory cache keyed by item and image revision. Nothing is written to disk.
 * The caller cancels the previous job and clears the view before each bind and on recycle.
 */
class EmbyPosterLoader(private val servers: EmbyServerStore, private val library: EmbyLibraryRepository,
    private val serverId: String) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val permits = Semaphore(3)
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private var reportedFailure = false

    fun bind(view: ImageView, item: EmbyItem, widthPx: Int): Job? {
        val tag = item.imageTag ?: return null
        val key = "${item.id}|$tag|$widthPx"
        cache.get(key)?.let { view.setImageBitmap(it); return null }
        return scope.launch {
            try {
                val bitmap = permits.withPermit {
                    val server = servers.find(serverId) ?: return@launch
                    val bytes = library.poster(server, item, widthPx).getOrThrow() ?: return@launch
                    withContext(Dispatchers.Default) { decode(bytes, widthPx) }
                } ?: return@launch
                cache.put(key, bitmap)
                view.setImageBitmap(bitmap)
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

    override fun close() { scope.cancel(); cache.evictAll() }

    private companion object {
        const val CACHE_BYTES = 24 * 1024 * 1024
        fun decode(bytes: ByteArray, widthPx: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 50_000_000L) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
