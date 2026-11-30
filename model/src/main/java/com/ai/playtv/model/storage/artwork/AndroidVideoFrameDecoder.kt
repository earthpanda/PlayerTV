package com.ai.playtv.model.storage.artwork

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.ByteArrayOutputStream

/**
 * Decodes a frame with the platform retriever from a local sample file only (never a remote URL),
 * so the download size stays under the caller's control.
 *
 * Several positions inside the downloaded part are tried, avoiding the very start; the first frame
 * that is not mostly dark wins, otherwise the brightest one. HLS segment timestamps rarely start at
 * zero, so "any representative frame" and the first frame are tried last. Letterbox bars are cropped.
 */
class AndroidVideoFrameDecoder : VideoFrameDecoder {
    override fun frame(sample: VideoSample, maxWidthPx: Int): ByteArray? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(sample.file.absolutePath)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            val coveredMs = coveredMs(retriever, sample)
            val times = listOf(0.7, 0.4, 0.95, 0.15).map { (coveredMs * it * 1000).toLong() } + listOf(-1L, 0L)
            var best: Bitmap? = null
            var bestScore = -1
            for (timeUs in times.distinct()) {
                val frame = grab(retriever, timeUs, maxWidthPx)?.let(::cropLetterbox) ?: continue
                val score = brightness(frame)
                if (score >= BRIGHT_ENOUGH) { best?.recycle(); return jpeg(frame) }
                if (score > bestScore) { best?.recycle(); best = frame; bestScore = score } else frame.recycle()
            }
            return best?.let(::jpeg)
        } catch (_: RuntimeException) {
            return null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** How much playback time the sample holds; never past a tenth of a full-length title. */
    private fun coveredMs(retriever: MediaMetadataRetriever, sample: VideoSample): Long {
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?.takeIf { it > 0 } ?: sample.durationHintMs ?: return 0
        val total = sample.totalBytes
        if (total == null || total <= sample.sampleBytes) {
            if (sample.durationHintMs != null || total != null) return duration
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
                ?.takeIf { it > 0 } ?: return minOf(duration, 20_000)
            return minOf(duration, sample.sampleBytes * 8_000 / bitrate)
        }
        return minOf(duration * sample.sampleBytes / total, duration / 10)
    }

    private fun grab(retriever: MediaMetadataRetriever, timeUs: Long, maxWidthPx: Int): Bitmap? = runCatching {
        val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(timeUs, option, maxWidthPx, maxWidthPx)
        else retriever.getFrameAtTime(timeUs, option)?.let { full ->
            if (full.width <= maxWidthPx) full
            else Bitmap.createScaledBitmap(full, maxWidthPx, (full.height.toLong() * maxWidthPx / full.width).toInt().coerceAtLeast(1), true)
                .also { if (it !== full) full.recycle() }
        }
    }.getOrNull()

    /** Removes black bars above and below the picture when each is under a third of the height. */
    private fun cropLetterbox(bitmap: Bitmap): Bitmap {
        fun rowIsBlack(y: Int) = (0 until 16).all { luma(bitmap.getPixel(bitmap.width * (2 * it + 1) / 32, y)) < BAR_LUMA }
        var top = 0
        while (top < bitmap.height / 3 && rowIsBlack(top)) top++
        var bottom = bitmap.height - 1
        while (bottom > bitmap.height * 2 / 3 && rowIsBlack(bottom)) bottom--
        if (top == 0 && bottom == bitmap.height - 1 || bottom - top < bitmap.height / 3) return bitmap
        return Bitmap.createBitmap(bitmap, 0, top, bitmap.width, bottom - top + 1).also { if (it !== bitmap) bitmap.recycle() }
    }

    /** 85th-percentile luminance of a sample grid: high when a fair part of the picture is visible. */
    private fun brightness(bitmap: Bitmap): Int {
        val values = IntArray(64)
        var i = 0
        for (y in 1..8) for (x in 1..8) values[i++] = luma(bitmap.getPixel(bitmap.width * x / 9, bitmap.height * y / 9))
        values.sort()
        return values[54]
    }

    private fun luma(pixel: Int) = (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000

    private fun jpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
        bitmap.recycle()
        out.toByteArray()
    }

    private companion object {
        const val BRIGHT_ENOUGH = 60
        const val BAR_LUMA = 18
    }
}
