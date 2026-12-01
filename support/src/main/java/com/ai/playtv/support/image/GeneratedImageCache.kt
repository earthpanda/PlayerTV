package com.ai.playtv.support.image

import com.ai.playtv.base.diagnostics.DiagnosticEvent
import com.ai.playtv.base.diagnostics.DiagnosticLevel
import com.ai.playtv.base.diagnostics.DiagnosticLog
import com.bumptech.glide.load.engine.cache.DiskLruCacheWrapper
import com.bumptech.glide.signature.ObjectKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Application-owned, bounded disk cache for images with known rendering inputs. */
class GeneratedImageCache(directory: File, maxBytes: Long) {
    private val cache = DiskLruCacheWrapper.create(directory, maxBytes)

    suspend fun read(key: String): ByteArray? = withContext(Dispatchers.IO) {
        val cacheKey = ObjectKey(key)
        val file = cache.get(cacheKey) ?: return@withContext null
        try {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) {
                cache.delete(cacheKey)
                null
            } else bytes
        } catch (failure: IOException) {
            cache.delete(cacheKey)
            DiagnosticLog.write(DiagnosticLevel.WARN,
                DiagnosticEvent("image", "generated_cache_read", "failed", errorType = failure.javaClass.simpleName))
            null
        }
    }

    suspend fun write(key: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        cache.put(ObjectKey(key)) { file ->
            try {
                file.writeBytes(bytes)
                true
            } catch (failure: IOException) {
                DiagnosticLog.write(DiagnosticLevel.WARN,
                    DiagnosticEvent("image", "generated_cache_write", "failed", errorType = failure.javaClass.simpleName))
                false
            }
        }
    }
}
