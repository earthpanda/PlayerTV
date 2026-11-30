package com.ai.playtv.ui.test.sourceentry

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import kotlin.math.max
import kotlin.random.Random

/**
 * Shared look of the covers generated from names ([LiveChannelArt], [TitleCoverArt]): the palettes,
 * the lighting (dark base lit by two soft glows), the oversized ghost glyph, grain and shade, and the
 * type helpers. Measures are in units of one hundredth of the cover height.
 */
internal object CoverArtKit {
    /** Base (darkest), first glow, second glow, accent for numbers, captions and badges. */
    class Palette(val base: Int, val baseEnd: Int, val glowA: Int, val glowB: Int, val accent: Int)

    private val palettes = listOf(
        Palette(0xFF0B1030.toInt(), 0xFF05070F.toInt(), 0xFF4F46E5.toInt(), 0xFF06B6D4.toInt(), 0xFFA5B4FC.toInt()), // indigo
        Palette(0xFF1A0B1F.toInt(), 0xFF0A040C.toInt(), 0xFFC026D3.toInt(), 0xFFF43F5E.toInt(), 0xFFF5D0FE.toInt()), // orchid
        Palette(0xFF04201F.toInt(), 0xFF020C0C.toInt(), 0xFF0D9488.toInt(), 0xFF22D3EE.toInt(), 0xFF99F6E4.toInt()), // lagoon
        Palette(0xFF1F0A06.toInt(), 0xFF0C0403.toInt(), 0xFFEA580C.toInt(), 0xFFE11D48.toInt(), 0xFFFED7AA.toInt()), // ember
        Palette(0xFF071533.toInt(), 0xFF030914.toInt(), 0xFF2563EB.toInt(), 0xFF7C3AED.toInt(), 0xFFBFDBFE.toInt()), // royal
        Palette(0xFF06180F.toInt(), 0xFF020A06.toInt(), 0xFF059669.toInt(), 0xFF84CC16.toInt(), 0xFFBBF7D0.toInt()), // forest
        Palette(0xFF1C0A0A.toInt(), 0xFF0B0404.toInt(), 0xFFB91C1C.toInt(), 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()), // oxblood
        Palette(0xFF031A2B.toInt(), 0xFF010A12.toInt(), 0xFF0284C7.toInt(), 0xFF10B981.toInt(), 0xFFBAE6FD.toInt()), // ocean
        Palette(0xFF140B2E.toInt(), 0xFF070414.toInt(), 0xFF7C3AED.toInt(), 0xFFEC4899.toInt(), 0xFFDDD6FE.toInt()), // dusk
        Palette(0xFF121316.toInt(), 0xFF060709.toInt(), 0xFF64748B.toInt(), 0xFFF59E0B.toInt(), 0xFFFCD34D.toInt()), // graphite
        Palette(0xFF1B0620.toInt(), 0xFF0A020C.toInt(), 0xFFDB2777.toInt(), 0xFF7C3AED.toInt(), 0xFFFBCFE8.toInt()), // magenta
        Palette(0xFF0A1A24.toInt(), 0xFF040B10.toInt(), 0xFF0EA5E9.toInt(), 0xFFA78BFA.toInt(), 0xFFE0F2FE.toInt()), // arctic
    )

    fun palette(seed: Int): Palette = palettes[Math.floorMod(seed, palettes.size)]

    private val grain: Bitmap by lazy {
        val size = 96
        val random = Random(20261128)
        val pixels = IntArray(size * size) {
            val v = random.nextInt(256)
            Color.argb(random.nextInt(10, 26), v, v, v)
        }
        Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    val heavy: Typeface by lazy { weight(900) }
    val bold: Typeface by lazy { weight(700) }
    val medium: Typeface by lazy { weight(500) }

    private fun weight(value: Int): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(Typeface.SANS_SERIF, value, false)
        else Typeface.create(if (value >= 900) "sans-serif-black" else if (value >= 700) "sans-serif" else "sans-serif-medium",
            if (value >= 700 && value < 900) Typeface.BOLD else Typeface.NORMAL)

    /** Dark base, a cool key glow from the top-left, a warmer fill from the bottom-right and a faint accent bloom. */
    fun light(canvas: Canvas, paint: Paint, w: Float, h: Float, palette: Palette) {
        paint.shader = LinearGradient(0f, 0f, w, h, palette.base, palette.baseEnd, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        glow(canvas, paint, w * 0.14f, -h * 0.10f, w * 0.78f, palette.glowA, 0.78f)
        glow(canvas, paint, w * 1.02f, h * 1.08f, w * 0.70f, palette.glowB, 0.62f)
        glow(canvas, paint, w * 0.62f, h * 0.30f, w * 0.30f, palette.accent, 0.10f)
    }

    /** Oversized faint glyph bleeding off the right edge; Latin and digits get a hairline outline, CJK a soft fill. */
    fun ghost(canvas: Canvas, paint: Paint, w: Float, h: Float, glyph: String) {
        if (glyph.isEmpty()) return
        val u = h / 100f
        paint.shader = null
        paint.typeface = heavy
        paint.textSize = h * if (glyph.length > 2) 0.92f else 1.18f
        paint.letterSpacing = -0.04f
        val x = w - paint.measureText(glyph) * 0.62f
        val y = h * 0.96f
        val outlined = !isCjk(glyph)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (outlined) 12 else 22, 255, 255, 255)
        canvas.drawText(glyph, x, y, paint)
        if (outlined) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, u * 0.45f)
            paint.color = Color.argb(34, 255, 255, 255)
            canvas.drawText(glyph, x, y, paint)
        }
        paint.style = Paint.Style.FILL
        paint.letterSpacing = 0f
    }

    /** Film grain, a shade under the type and a hairline highlight on the top edge. */
    fun finish(canvas: Canvas, paint: Paint, w: Float, h: Float) {
        val u = h / 100f
        paint.shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = LinearGradient(0f, h * 0.38f, 0f, h, Color.TRANSPARENT, Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = LinearGradient(0f, 0f, 0f, u * 1.2f, Color.argb(40, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, u * 1.2f, paint)
        paint.shader = null
    }

    fun glow(canvas: Canvas, paint: Paint, x: Float, y: Float, radius: Float, color: Int, strength: Float) {
        val inner = Color.argb((255 * strength).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        val mid = Color.argb((255 * strength * 0.35f).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        paint.shader = RadialGradient(x, y, radius, intArrayOf(inner, mid, Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, radius, paint)
        paint.shader = null
    }

    /**
     * Largest size from [start] down to [floor] at which [text] fits [maxLines] lines of [maxWidth];
     * words wrap at spaces, CJK text at any character. Leaves the chosen size on [paint].
     */
    fun fitLines(paint: Paint, text: String, maxWidth: Float, start: Float, floor: Float, maxLines: Int): List<String> {
        var size = start
        while (true) {
            paint.textSize = size
            val lines = wrap(paint, text, maxWidth)
            if (lines.size <= maxLines || size <= floor) {
                val kept = lines.take(maxLines).toMutableList()
                if (lines.size > maxLines) kept[kept.lastIndex] = ellipsize(paint, kept.last() + "…", maxWidth)
                return kept.map { ellipsize(paint, it, maxWidth) }
            }
            size = max(floor, size - start * 0.08f)
        }
    }

    private fun wrap(paint: Paint, text: String, maxWidth: Float): List<String> {
        val tokens = if (text.contains(' ')) {
            // A lone separator ("/", "-", "·") travels with the word after it, so no line ends on one.
            text.split(' ').filter { it.isNotEmpty() }.fold(mutableListOf<String>()) { acc, word ->
                if (acc.isNotEmpty() && acc.last().length == 1 && !acc.last()[0].isLetterOrDigit()) acc[acc.lastIndex] = acc.last() + " " + word
                else acc += word
                acc
            }
        } else text.map { it.toString() }
        val joiner = if (text.contains(' ')) " " else ""
        val lines = mutableListOf<String>()
        var current = ""
        for (token in tokens) {
            val candidate = if (current.isEmpty()) token else current + joiner + token
            if (current.isNotEmpty() && paint.measureText(candidate) > maxWidth) { lines += current; current = token }
            else current = candidate
        }
        if (current.isNotEmpty()) lines += current
        return lines
    }

    fun ellipsize(paint: Paint, text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end).trimEnd('…') + "…") > maxWidth) end--
        return text.substring(0, end).trimEnd('…') + "…"
    }

    fun isCjk(text: String): Boolean = text.any { it.code >= 0x2E80 }

    fun djb2(text: String): Int = text.fold(5381) { hash, char -> hash * 33 + char.code }
}
