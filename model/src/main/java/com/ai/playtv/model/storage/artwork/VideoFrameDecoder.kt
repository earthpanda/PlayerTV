package com.ai.playtv.model.storage.artwork

import java.io.File

/**
 * A downloaded piece of a video: the first [sampleBytes] of a file whose full size is [totalBytes]
 * (null when the server did not say), or a whole HLS segment ([durationHintMs] from the playlist).
 */
data class VideoSample(val file: File, val sampleBytes: Long, val totalBytes: Long?, val durationHintMs: Long? = null)

/** Picks a representative frame from a [VideoSample]; JPEG bytes, or null when none can be decoded. */
fun interface VideoFrameDecoder {
    fun frame(sample: VideoSample, maxWidthPx: Int): ByteArray?
}
