package com.ai.playtv.ui.test.tvplayback

import com.ai.playtv.model.bean.domain.player.PictureMode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the video view goes for a [PictureMode]. The player draws the picture at its own aspect
 * ratio inside its surface, so the view is laid out at exactly that ratio ([width] × [height],
 * centred) and then scaled: equally for fill (the parent clips the overflow), unequally for stretch
 * and forced ratios. Nothing is reloaded.
 */
data class PictureFrame(val width: Int, val height: Int, val scaleX: Float, val scaleY: Float)

object PictureGeometry {
    fun frame(mode: PictureMode, videoAspect: Double?, viewWidth: Int, viewHeight: Int): PictureFrame {
        if (viewWidth <= 0 || viewHeight <= 0) return PictureFrame(viewWidth, viewHeight, 1f, 1f)
        // Until the picture's ratio is known, use the whole screen as before.
        val aspect = videoAspect?.takeIf { it.isFinite() && it > 0 } ?: return PictureFrame(viewWidth, viewHeight, 1f, 1f)
        val (fitWidth, fitHeight) = fit(aspect, viewWidth, viewHeight)
        val (targetWidth, targetHeight) = when (mode) {
            PictureMode.FIT -> fitWidth.toFloat() to fitHeight.toFloat()
            PictureMode.FILL -> {
                val scale = max(viewWidth / fitWidth.toFloat(), viewHeight / fitHeight.toFloat())
                fitWidth * scale to fitHeight * scale
            }
            PictureMode.STRETCH -> viewWidth.toFloat() to viewHeight.toFloat()
            PictureMode.RATIO_16_9 -> fit(16.0 / 9.0, viewWidth, viewHeight).let { it.first.toFloat() to it.second.toFloat() }
            PictureMode.RATIO_4_3 -> fit(4.0 / 3.0, viewWidth, viewHeight).let { it.first.toFloat() to it.second.toFloat() }
        }
        return PictureFrame(fitWidth, fitHeight, targetWidth / fitWidth, targetHeight / fitHeight)
    }

    /** Largest box of [aspect] inside the view. */
    private fun fit(aspect: Double, viewWidth: Int, viewHeight: Int): Pair<Int, Int> =
        if (viewWidth.toDouble() / viewHeight > aspect) (viewHeight * aspect).roundToInt().coerceAtLeast(1) to viewHeight
        else viewWidth to (viewWidth / aspect).roundToInt().coerceAtLeast(1)
}
