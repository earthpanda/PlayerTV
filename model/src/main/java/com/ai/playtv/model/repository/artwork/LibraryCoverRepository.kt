package com.ai.playtv.model.repository.artwork

import com.ai.playtv.model.bean.domain.library.LibraryCategories
import com.ai.playtv.model.bean.domain.source.ImportedSource
import com.ai.playtv.model.bean.domain.source.SourceKind
import com.ai.playtv.model.network.service.artwork.MediaSampleService
import com.ai.playtv.model.repository.source.SourceRules
import com.ai.playtv.model.storage.artwork.ArtworkFileStore
import com.ai.playtv.model.storage.artwork.ArtworkImageEncoder
import com.ai.playtv.model.storage.artwork.ArtworkSlot
import com.ai.playtv.model.storage.artwork.VideoFrameDecoder
import com.ai.playtv.model.storage.artwork.VideoSample
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.Response

/**
 * Library card covers, one per source item, stored in the shared artwork file store (SMALL slot) so
 * later visits and the search screen reuse them without network. See docs/feature/source-library.md
 * (内容封面).
 *
 * - Items with a channel id or playlist logo get the channel logo through [logos] (iptv-org lookup).
 * - Other on-demand items get a frame from the video itself: the first [MAX_SAMPLE_BYTES] of a file,
 *   or one segment of an unencrypted on-demand HLS playlist, decoded locally by [decoder].
 * - Live HLS without a channel id, DASH, encrypted or fMP4 HLS get nothing; the card keeps its tile.
 *
 * Only one uncached cover is generated at a time. A miss or failure is remembered for [RETRY_AFTER_MS]
 * in this process so scrolling back does not download again. Every address, including redirects and
 * playlist entries, must pass [SourceRules.checkedUrl] (HTTPS only).
 */
class LibraryCoverRepository(
    private val findItem: suspend (String, String) -> ImportedSource?,
    private val logos: suspend (String, String) -> File?,
    private val service: MediaSampleService,
    private val files: ArtworkFileStore,
    private val encoder: ArtworkImageEncoder,
    private val decoder: VideoFrameDecoder,
    private val tempDirectory: () -> File,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Why an item got no cover: a short reason and, for failures, the exception type. Never the address. */
    private val onMiss: (reason: String, errorType: String?) -> Unit = { _, _ -> },
) {
    private class Miss(val reason: String) : Exception(reason)

    private val generationLock = Mutex()
    private val misses = mutableMapOf<String, Long>()

    /** Read the existing image without waiting for the cover generation queue. */
    suspend fun cachedCover(historyId: String, itemId: String): File? = try {
        files.find(historyId, itemId, ArtworkSlot.SMALL)
    } catch (error: IOException) {
        onMiss("cache", error.javaClass.simpleName)
        null
    }

    /** The cached cover file, a newly made one, or null when this item has none (yet). */
    suspend fun cover(historyId: String, itemId: String): File? {
        cachedCover(historyId, itemId)?.let { return it }
        return generationLock.withLock {
            val key = "$historyId\u0000$itemId"
            val result = try {
                files.find(historyId, itemId, ArtworkSlot.SMALL)?.let { return@withLock it }
                val lastMiss = misses[key]
                if (lastMiss != null && nowMs() - lastMiss < RETRY_AFTER_MS) return@withLock null
                val item = findItem(historyId, itemId) ?: throw Miss("item")
                if (item.logoUrl != null || item.channelId != null) logos(historyId, itemId) ?: throw Miss("logo")
                else frame(historyId, itemId, item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (miss: Miss) {
                onMiss(miss.reason, null)
                null
            } catch (error: Exception) {
                onMiss("error", error.javaClass.simpleName)
                null
            }
            if (result == null) misses[key] = nowMs() else misses.remove(key)
            result
        }
    }

    private suspend fun frame(historyId: String, itemId: String, item: ImportedSource): File? {
        val url = checked(item.url) ?: throw Miss("address")
        val kind = if (item.kind == SourceKind.UNKNOWN) LibraryCategories.kindFromPath(url.path.orEmpty()) else item.kind
        if (kind == SourceKind.DASH) throw Miss("dash")
        val directory = withContext(Dispatchers.IO) { tempDirectory().apply { mkdirs() } }
        val sampleFile = File(directory, "sample-${UUID.randomUUID()}")
        try {
            val sample = if (kind == SourceKind.HLS) hlsSample(url, sampleFile) else fileSample(url, sampleFile)
            sample ?: throw Miss(if (kind == SourceKind.HLS) "playlist" else "download")
            currentCoroutineContext().ensureActive()
            val jpeg = withContext(Dispatchers.Default) { decoder.frame(sample, FRAME_WIDTH_PX) } ?: throw Miss("decode")
            if (findItem(historyId, itemId) != item) throw Miss("item")
            val ticket = files.ticket(historyId, itemId)
            return files.save(ticket, ArtworkSlot.SMALL, jpeg.inputStream(), encoder)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { sampleFile.delete() }
        }
    }

    /** The first part of a media file. A playlist served without an .m3u8 suffix is followed as HLS. */
    private suspend fun fileSample(url: URI, target: File): VideoSample? {
        val head = download(url, MAX_SAMPLE_BYTES, ranged = true, target) ?: return null
        if (head.looksLikePlaylist) return hlsSample(url, target)
        return VideoSample(target, head.size, head.totalBytes)
    }

    /** One segment of an on-demand, unencrypted HLS stream; follows a master playlist once. */
    private suspend fun hlsSample(url: URI, target: File): VideoSample? {
        var playlistUrl = url
        repeat(2) {
            val text = download(playlistUrl, MAX_PLAYLIST_BYTES, ranged = false, target = null)?.text ?: return null
            when (val playlist = HlsPlaylists.parse(text, playlistUrl) ?: return null) {
                is HlsPlaylist.Master -> playlistUrl = HlsPlaylists.pickVariant(playlist.variants)?.uri
                    ?.let { checked(it.toString()) } ?: return null
                is HlsPlaylist.Media -> {
                    if (!playlist.usable) throw Miss(when {
                        !playlist.endList -> "live"
                        playlist.encrypted -> "encrypted"
                        else -> "playlist"
                    })
                    val segment = HlsPlaylists.pickSegment(playlist.segments) ?: return null
                    val segmentUrl = checked(segment.uri.toString()) ?: return null
                    val data = download(segmentUrl, MAX_SAMPLE_BYTES, ranged = false, target) ?: throw Miss("segment")
                    if (data.looksLikePlaylist) return null
                    return VideoSample(target, data.size, null, segment.durationMs)
                }
            }
        }
        return null
    }

    /** [text] is set for in-memory reads (playlists); file reads keep only the first bytes for sniffing. */
    private class Downloaded(val size: Long, val totalBytes: Long?, val contentType: String?, val head: ByteArray,
        val text: String?) {
        val looksLikePlaylist: Boolean get() = contentType?.contains("mpegurl", ignoreCase = true) == true ||
            head.size >= 7 && String(head, 0, 7, Charsets.US_ASCII) == "#EXTM3U"
    }

    /**
     * GET with at most five HTTPS redirects, reading no more than [limit] bytes into [target] (or into
     * memory when null). A ranged request asks for only the first [limit] bytes; servers that ignore
     * Range are read up to [limit] and the connection is closed.
     */
    private suspend fun download(url: URI, limit: Long, ranged: Boolean, target: File?): Downloaded? {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            currentCoroutineContext().ensureActive()
            val response: Response<ResponseBody> = service.get(current.toString(), if (ranged) "bytes=0-${limit - 1}" else null)
            val body = response.body()
            try {
                if (response.code() in 300..399) {
                    val location = response.headers()["Location"] ?: return null
                    current = checked(runCatching { current.resolve(location).toString() }.getOrNull() ?: return null) ?: return null
                    return@repeat
                }
                if (!response.isSuccessful || body == null) return null
                val type = body.contentType()?.toString()
                if (type != null && (type.startsWith("text/html", true) || type.startsWith("image/", true))) return null
                val total = if (response.code() == 206) response.headers()["Content-Range"]?.substringAfterLast('/')?.toLongOrNull()
                    else body.contentLength().takeIf { it > 0 }
                return withContext(Dispatchers.IO) {
                    if (target == null) {
                        val bytes = java.io.ByteArrayOutputStream().also { copy(body, it, limit) }.toByteArray()
                        Downloaded(bytes.size.toLong(), total, type, bytes.copyOf(minOf(bytes.size, 16)), String(bytes, Charsets.UTF_8))
                    } else {
                        val head = ByteArray(16)
                        var headSize = 0
                        val size = target.outputStream().buffered().use { out ->
                            copy(body, object : OutputStream() {
                                override fun write(b: Int) { if (headSize < head.size) head[headSize++] = b.toByte(); out.write(b) }
                                override fun write(b: ByteArray, off: Int, len: Int) {
                                    val n = minOf(len, head.size - headSize)
                                    if (n > 0) { System.arraycopy(b, off, head, headSize, n); headSize += n }
                                    out.write(b, off, len)
                                }
                            }, limit)
                        }
                        Downloaded(size, total, type, head.copyOf(headSize), null)
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { body?.close(); response.errorBody()?.close() }
            }
        }
        return null
    }

    /** Copies at most [limit] bytes and returns how many were copied; empty bodies are errors. */
    private fun copy(body: ResponseBody, output: OutputStream, limit: Long): Long {
        val input = body.byteStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total < limit) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
            if (count < 0) break
            output.write(buffer, 0, count)
            total += count
        }
        if (total == 0L) throw IOException("Empty media sample")
        return total
    }

    private fun checked(value: String): URI? = runCatching { SourceRules.checkedUrl(value) }.getOrNull()

    companion object {
        const val MAX_SAMPLE_BYTES = 8L * 1024 * 1024
        const val MAX_PLAYLIST_BYTES = 512L * 1024
        const val RETRY_AFTER_MS = 30 * 60 * 1000L
        const val FRAME_WIDTH_PX = 512
        private const val MAX_REDIRECTS = 5
    }
}
