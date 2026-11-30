package com.ai.playtv.ui.test

import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import com.ai.playtv.base.util.pt

/**
 * Placeholder fill for debug preview cards that have no artwork (library items, search posters), and
 * the vivid source tile ([vivid]).
 *
 * Follows the user-designated reference style: a diagonal gradient whose hue comes from the
 * card's name, under a top-to-bottom darkening scrim, in the card's continuous-corner shape
 * ([ContinuousCornerDrawable], the Apple squircle corner). The same
 * name always gets the same colours. Purely decorative: it carries no data and is not an icon.
 *
 * Usage: `tile.background = TvPreviewCardTiles.fill(row.title)` at bind time.
 */
object TvPreviewCardTiles {
    /** Card corner (nominal radius of the continuous corner); same value as `@dimen/tv_preview_card_corner`. */
    const val CORNER_PT = 12f
    private val corner: Float get() = CORNER_PT.pt

    fun fill(name: String): Drawable {
        val hue = Math.floorMod(name.trim().hashCode(), 360).toFloat()
        val gradient = diagonal(hsb(hue, 0.38f, 0.16f), hsb(hue + 36f, 0.46f, 0.30f))
        // Reference grid tile scrim: clear at the top to black 0.68 at the bottom.
        val scrim = vertical(Color.TRANSPARENT, Color.argb(173, 0, 0, 0))
        return LayerDrawable(arrayOf(gradient, scrim))
    }

    /**
     * Library source tile: the reference category-tile gradient (one of ten vivid pairs, chosen by a
     * djb2 hash of the name, top-left to bottom-right), with a soft light from the top-left and a light
     * shade at the bottom so a white icon and the focus ring read on every colour.
     */
    fun vivid(name: String): Drawable {
        val pair = VIVID[Math.floorMod(name.fold(5381) { hash, char -> hash * 33 + char.code }, VIVID.size)]
        val gradient = diagonal(pair[0], pair[1])
        val lightRadius = 300f.pt
        val light = ContinuousCornerDrawable(corner, shader = { box ->
            RadialGradient(box.left + box.width() * 0.15f, box.top, lightRadius,
                Color.argb(56, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        })
        val shade = vertical(Color.TRANSPARENT, Color.argb(64, 0, 0, 0))
        return LayerDrawable(arrayOf(gradient, light, shade))
    }

    /** Reference category-tile gradient pairs. */
    private val VIVID = arrayOf(
        intArrayOf(0xFF6366F1.toInt(), 0xFF9333EA.toInt()), intArrayOf(0xFF0EA5E9.toInt(), 0xFF38BDF8.toInt()),
        intArrayOf(0xFF14B8A6.toInt(), 0xFF2DD4BF.toInt()), intArrayOf(0xFFF59E0B.toInt(), 0xFFF9C04D.toInt()),
        intArrayOf(0xFFEC4899.toInt(), 0xFFF472B6.toInt()), intArrayOf(0xFFEF4444.toInt(), 0xFFF87171.toInt()),
        intArrayOf(0xFF8B5CF6.toInt(), 0xFFA78BFA.toInt()), intArrayOf(0xFF22C55E.toInt(), 0xFF4ADE80.toInt()),
        intArrayOf(0xFF06B6D4.toInt(), 0xFF22D3EE.toInt()), intArrayOf(0xFFF43F5E.toInt(), 0xFFFB7185.toInt()),
    )

    /** Top-left to bottom-right gradient in the card shape. */
    private fun diagonal(start: Int, end: Int) = ContinuousCornerDrawable(corner, shader = { box: RectF ->
        LinearGradient(box.left, box.top, box.right, box.bottom, start, end, Shader.TileMode.CLAMP)
    })

    /** Top to bottom gradient in the card shape. */
    private fun vertical(top: Int, bottom: Int) = ContinuousCornerDrawable(corner, shader = { box: RectF ->
        LinearGradient(0f, box.top, 0f, box.bottom, top, bottom, Shader.TileMode.CLAMP)
    })

    private fun hsb(hue: Float, saturation: Float, brightness: Float): Int =
        Color.HSVToColor(floatArrayOf(((hue % 360f) + 360f) % 360f, saturation, brightness))
}
