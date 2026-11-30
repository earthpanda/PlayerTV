package com.ai.playtv.ui.test.sourceentry

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.bold
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.heavy
import com.ai.playtv.ui.test.sourceentry.CoverArtKit.medium
import java.util.Locale

/**
 * Generated cover for an on-demand item that has no picture (yet): a title card in the same visual
 * family as [LiveChannelArt]. The [CoverArtKit] lighting and the title's initial as the ghost glyph;
 * top-left a short accent rule with the shelf's [kicker] ("FILM", "SERIES"...); bottom-left the
 * [MediaTitle] in heavy white over a caption with the year and episode in the accent colour.
 *
 * Shown while the real cover loads and kept when there is none. Typography and gradients only.
 */
object TitleCoverArt {
    fun render(name: String, kicker: String, width: Int, height: Int, includeLabels: Boolean = true): Bitmap {
        val title = MediaTitle.parse(name)
        val palette = CoverArtKit.palette(CoverArtKit.djb2(title.title))
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val u = h / 100f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        CoverArtKit.light(canvas, paint, w, h, palette)
        CoverArtKit.ghost(canvas, paint, w, h, title.title.take(1).uppercase(Locale.ROOT))
        CoverArtKit.finish(canvas, paint, w, h)
        if (!includeLabels) return bitmap

        val pad = u * 9f
        // Kicker: an accent rule, then the shelf name spaced out.
        paint.color = palette.accent
        val rule = RectF(pad, pad + u * 1.6f, pad + u * 7f, pad + u * 3.2f)
        canvas.drawRoundRect(rule, rule.height() / 2, rule.height() / 2, paint)
        paint.typeface = bold
        paint.textSize = u * 7f
        paint.letterSpacing = if (CoverArtKit.isCjk(kicker)) 0.30f else 0.24f
        paint.color = Color.argb(210, 255, 255, 255)
        canvas.drawText(kicker, rule.right + u * 3.4f, pad + u * 4.9f, paint)

        // Title block, bottom-left.
        val maxWidth = w - pad * 2
        val caption = listOfNotNull(title.year, title.episode).joinToString("  ·  ").ifEmpty { null }
        val captionSize = u * 7.2f
        val bottom = h - pad
        val titleBaseline = if (caption != null) bottom - captionSize - u * 5.5f else bottom
        val cjk = CoverArtKit.isCjk(title.title)
        paint.typeface = heavy
        paint.color = Color.WHITE
        paint.letterSpacing = if (cjk) 0.03f else -0.01f
        val lines = CoverArtKit.fitLines(paint, title.title, maxWidth * 0.9f, u * (if (cjk) 23f else 21f), u * 11f, 2)
        val lineHeight = paint.textSize * 1.1f
        lines.forEachIndexed { index, line ->
            canvas.drawText(line, pad, titleBaseline - lineHeight * (lines.size - 1 - index), paint)
        }

        caption?.let {
            paint.typeface = medium
            paint.textSize = captionSize
            paint.letterSpacing = if (CoverArtKit.isCjk(it)) 0.30f else 0.18f
            paint.color = palette.accent
            paint.alpha = 225
            canvas.drawText(CoverArtKit.ellipsize(paint, it, maxWidth), pad + u * 0.4f, bottom, paint)
            paint.alpha = 255
        }
        return bitmap
    }
}
