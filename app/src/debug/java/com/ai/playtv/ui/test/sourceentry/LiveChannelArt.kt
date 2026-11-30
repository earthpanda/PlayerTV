package com.ai.playtv.ui.test.sourceentry

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.bold
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.heavy
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.medium
import kotlin.math.max

/**
 * Generated cover for a live channel, drawn from its name alone (no network, no image assets).
 *
 * Composition, back to front: the [CoverArtKit] lighting, an oversized faint glyph (the channel
 * number or the mark's first character) bleeding off the right edge, grain and shade; then a red
 * "LIVE" mark top-left, a quality badge top-right, and the [ChannelTitle] set bottom-left: mark in
 * white with the number in the palette's accent, caption spaced out below in the accent. The same name
 * always draws the same cover; channels of one network sweep through neighbouring palettes by number.
 *
 * Purely decorative typography and gradients; it draws no icon or illustration.
 */
object LiveChannelArt {
    private const val LIVE_RED = 0xFFFF4D4F.toInt()

    fun render(name: String, width: Int, height: Int, includeLabels: Boolean = true): Bitmap {
        val title = ChannelTitle.parse(name)
        val palette = CoverArtKit.palette(CoverArtKit.djb2(title.family) + title.step)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val u = h / 100f // one hundredth of the height; every measure below is in these units
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        CoverArtKit.light(canvas, paint, w, h, palette)
        CoverArtKit.ghost(canvas, paint, w, h, title.number ?: title.mark.take(1))
        CoverArtKit.finish(canvas, paint, w, h)
        if (!includeLabels) return bitmap

        val pad = u * 9f
        // LIVE: a red dot with a soft halo, then the word, spaced out.
        val dotX = pad + u * 2.2f
        val dotY = pad + u * 2.6f
        paint.shader = RadialGradient(dotX, dotY, u * 6f, Color.argb(120, 255, 77, 79), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(dotX, dotY, u * 6f, paint)
        paint.shader = null
        paint.color = LIVE_RED
        canvas.drawCircle(dotX, dotY, u * 2.2f, paint)
        paint.typeface = bold
        paint.textSize = u * 7.4f
        paint.letterSpacing = 0.22f
        paint.color = Color.argb(235, 255, 255, 255)
        canvas.drawText("LIVE", dotX + u * 5.2f, dotY + u * 2.6f, paint)

        // Quality badge: a hairline capsule in the accent colour.
        title.badge?.let { badge ->
            paint.typeface = bold
            paint.textSize = u * 6.8f
            paint.letterSpacing = 0.10f
            val textWidth = paint.measureText(badge)
            val box = RectF(w - pad - textWidth - u * 7f, pad - u * 2f, w - pad, pad + u * 7.4f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, u * 0.5f)
            paint.color = palette.accent
            paint.alpha = 190
            canvas.drawRoundRect(box, box.height() / 2, box.height() / 2, paint)
            paint.style = Paint.Style.FILL
            canvas.drawText(badge, box.left + u * 3.5f, box.bottom - u * 2.6f, paint)
            paint.alpha = 255
        }

        // Title block, bottom-left.
        val maxWidth = w - pad * 2
        val captionSize = u * 7.2f
        val bottom = h - pad
        val markBaseline = if (title.caption != null) bottom - captionSize - u * 6f else bottom
        val cjkMark = CoverArtKit.isCjk(title.mark)
        paint.color = Color.WHITE
        paint.letterSpacing = if (cjkMark) 0.04f else -0.01f
        paint.typeface = heavy
        if (title.number != null) {
            // Mark and number share one baseline; the number is set larger, in the accent colour.
            var size = u * 24f
            fun widthAt(s: Float): Float {
                paint.textSize = s; val markWidth = paint.measureText(title.mark)
                paint.textSize = s * 1.32f; return markWidth + u * 2.5f + paint.measureText(title.number)
            }
            while (size > u * 12f && widthAt(size) > maxWidth) size -= u
            paint.textSize = size
            canvas.drawText(title.mark, pad, markBaseline, paint)
            val numberX = pad + paint.measureText(title.mark) + u * 2.5f
            paint.textSize = size * 1.32f
            paint.color = palette.accent
            canvas.drawText(title.number, numberX, markBaseline, paint)
            paint.color = Color.WHITE
        } else {
            val lines = CoverArtKit.fitLines(paint, title.mark, maxWidth * 0.86f, u * (if (cjkMark) 27f else 25f), u * 12f,
                if (title.caption != null) 1 else 2)
            val lineHeight = paint.textSize * 1.08f
            lines.forEachIndexed { index, line ->
                canvas.drawText(line, pad, markBaseline - lineHeight * (lines.size - 1 - index), paint)
            }
        }

        title.caption?.let { caption ->
            paint.typeface = medium
            paint.textSize = captionSize
            paint.letterSpacing = if (CoverArtKit.isCjk(caption)) 0.36f else 0.22f
            paint.color = palette.accent
            paint.alpha = 225
            canvas.drawText(CoverArtKit.ellipsize(paint, caption, maxWidth), pad + u * 0.4f, bottom, paint)
            paint.alpha = 255
        }
        return bitmap
    }
}
