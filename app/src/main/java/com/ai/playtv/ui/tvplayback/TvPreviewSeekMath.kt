package com.ai.playtv.ui.tvplayback

/** Position calculations only; availability and command ownership remain with the player. */
internal object TvPreviewSeekMath {
    private const val INITIAL_RATE = 0.02 // Fraction of the full timeline per second.
    private const val TOP_RATE = 0.18
    private const val RAMP_SECONDS = 4.0

    /** A small initial step, followed by time-based motion once the hold threshold passes. */
    fun remoteTarget(originMs: Long, durationMs: Long, forward: Boolean, movingForMs: Long): Long? {
        if (durationMs <= 0L) return null
        val tapMs = (durationMs / 100L).coerceIn(1_000L, 10_000L)
        val seconds = movingForMs.coerceAtLeast(0L) / 1_000.0
        val rampSeconds = seconds.coerceAtMost(RAMP_SECONDS)
        val rampProgress = rampSeconds / RAMP_SECONDS
        // Integrate the quadratic rise in speed so dropped updates do not change the distance.
        val rampDistance = rampSeconds * (INITIAL_RATE + (TOP_RATE - INITIAL_RATE) * rampProgress * rampProgress / 3)
        val distance = rampDistance + (seconds - rampSeconds) * TOP_RATE
        val offsetMs = (tapMs + durationMs * distance).coerceAtMost(durationMs.toDouble()).toLong()
        return step(originMs, if (forward) offsetMs else -offsetMs, durationMs)
    }

    /** Lock a gesture only after sufficient travel and a clear directional majority. */
    fun axis(dx: Float, dy: Float, slop: Int): Int {
        if (!dx.isFinite() || !dy.isFinite() || slop <= 0) return 0
        val horizontal = kotlin.math.abs(dx)
        val vertical = kotlin.math.abs(dy)
        val threshold = slop * 2f
        return when {
            horizontal >= threshold && horizontal >= vertical * 1.5f -> 1
            vertical >= threshold && vertical >= horizontal * 1.5f -> 2
            else -> 0
        }
    }

    fun opensPlaylist(axis: Int, deltaY: Float, slop: Int): Boolean =
        axis == 2 && slop > 0 && deltaY.isFinite() && deltaY <= -2f * slop

    fun drag(startMs: Long, deltaPx: Float, widthPx: Int, durationMs: Long): Long? {
        if (widthPx <= 0 || durationMs <= 0 || !deltaPx.isFinite()) return null
        return (startMs.toDouble() + deltaPx.toDouble() / widthPx * durationMs)
            .coerceIn(0.0, durationMs.toDouble()).toLong()
    }

    fun track(x: Float, inset: Float, widthPx: Int, durationMs: Long): Long? {
        val usable = widthPx - 2 * inset
        if (durationMs <= 0 || usable <= 0 || !x.isFinite() || !inset.isFinite()) return null
        return (((x - inset) / usable).coerceIn(0f, 1f).toDouble() * durationMs).toLong()
    }

    fun step(positionMs: Long, deltaMs: Long, durationMs: Long): Long? {
        if (durationMs <= 0) return null
        return (positionMs.toDouble() + deltaMs).coerceIn(0.0, durationMs.toDouble()).toLong()
    }
}
