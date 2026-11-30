package com.ai.playtv.service.homecontent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.ContextCompat
import com.ai.playtv.R
import com.ai.playtv.ui.test.TvPreviewCardTiles
import com.ai.playtv.ui.test.sourceentry.CoverArtKit
import com.ai.playtv.ui.test.sourceentry.MediaTitle
import java.util.Locale
import java.io.File

/**
 * Images of the GenTV desktop cards, drawn in the player home's card styles at the host's item image
 * size (GHCP §6: decoded to at most about 480 × 300, centre-cropped by the host, no transparency).
 * The host draws titles, progress, focus and the open button itself, so the pictures carry no
 * labels beyond what the home cover already shows.
 */
internal object HomeCardArt {
    const val WIDTH = 480
    /** 16:9 like the home tiles; the host's wider slot keeps the middle band. */
    const val HEIGHT = 270
    /** Square, transparent glyph for hosts with `itemIcon`; the host decodes icons at up to 320 px. */
    const val ICON_SIZE = 320

    /**
     * Line icons of the three shortcuts, by action id: the approved mockup's original artwork, added at
     * the user's request (2026-11-30; docs/rule/design-resource-map.md). A shortcut without one shows
     * its surface alone, and `summary` icons are sent only when all three exist.
     */
    private val SHORTCUT_ICONS: Map<String, Int> = mapOf(
        HomeContentActions.SHARE_CODE to R.drawable.icon_home_share_code,
        HomeContentActions.HISTORY to R.drawable.icon_home_history,
        HomeContentActions.SEARCH to R.drawable.icon_home_search,
    )

    fun hasIcon(id: String): Boolean = id in SHORTCUT_ICONS

    /** A downloaded cover from the library's cover cache, scaled to fill the card. */
    fun cover(file: File): Bitmap? {
        val source = BitmapFactory.decodeFile(file.path) ?: return null
        return fill(source).also { if (it !== source) source.recycle() }
    }

    /**
     * The home title card's look without the title, for a video with no cached frame: the same palette,
     * lighting and ghost initial as [TitleCoverArt], and the shelf [kicker] at the top left.
     */
    fun untitled(name: String, kicker: String): Bitmap {
        val title = MediaTitle.parse(name)
        val palette = CoverArtKit.palette(CoverArtKit.djb2(title.title))
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = WIDTH.toFloat()
        val h = HEIGHT.toFloat()
        val u = h / 100f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        CoverArtKit.light(canvas, paint, w, h, palette)
        CoverArtKit.ghost(canvas, paint, w, h, title.title.take(1).uppercase(Locale.ROOT))
        CoverArtKit.finish(canvas, paint, w, h)
        val pad = u * 9f
        paint.color = palette.accent
        val rule = RectF(pad, pad + u * 1.6f, pad + u * 7f, pad + u * 3.2f)
        canvas.drawRoundRect(rule, rule.height() / 2, rule.height() / 2, paint)
        paint.typeface = CoverArtKit.bold
        paint.textSize = u * 7f
        paint.letterSpacing = if (CoverArtKit.isCjk(kicker)) 0.30f else 0.24f
        paint.color = Color.argb(210, 255, 255, 255)
        canvas.drawText(kicker, rule.right + u * 3.4f, pad + u * 4.9f, paint)
        return bitmap
    }

    /** The home source card: the name-seeded vivid tile with the disk icon in the middle. */
    fun source(context: Context, title: String): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Bounds past the edges push the tile's rounded corners off the picture; the host rounds its own card.
        TvPreviewCardTiles.vivid(title).apply { setBounds(-24, -24, WIDTH + 24, HEIGHT + 24); draw(canvas) }
        ContextCompat.getDrawable(context, R.drawable.icon_source_disk)?.mutate()?.let { icon ->
            // The home tile gives the 52pt icon 26% of its 200pt width.
            val size = (WIDTH * 0.26f).toInt()
            val left = (WIDTH - size) / 2
            val top = (HEIGHT - size) / 2
            icon.setBounds(left, top, left + size, top + size)
            icon.draw(canvas)
        }
        return bitmap
    }

    /**
     * Shortcut card: a deep glass surface with the shortcut's icon drawn large and partly off the right
     * edge, fading out to the left, like the ghost glyph on the channel covers.
     */
    fun shortcut(context: Context, id: String): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = WIDTH.toFloat()
        val h = HEIGHT.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(0x26, 0x3A, 0x5C), Color.rgb(0x0E, 0x18, 0x2A), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = RadialGradient(w * 0.12f, 0f, w * 0.75f, Color.argb(46, 160, 196, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)

        SHORTCUT_ICONS[id]?.let { ContextCompat.getDrawable(context, it) }?.mutate()?.let { icon ->
            // About 1.15 × the card height, a third of it past the right edge, centred a little high.
            val size = h * 1.15f
            val box = RectF(w - size * 0.67f, (h - size) / 2f - h * 0.02f, w + size * 0.33f, (h + size) / 2f - h * 0.02f)
            val layer = canvas.saveLayer(0f, 0f, w, h, null)
            icon.setTint(Color.WHITE)
            icon.alpha = 112
            icon.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
            icon.draw(canvas)
            paint.shader = LinearGradient(box.left, 0f, box.left + box.width() * 0.34f, 0f, Color.TRANSPARENT, Color.BLACK,
                Shader.TileMode.CLAMP)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.xfermode = null
            canvas.restoreToCount(layer)
        }

        // A light shade at the bottom, as on the home tiles.
        paint.shader = LinearGradient(0f, h * 0.55f, 0f, h, Color.TRANSPARENT, Color.argb(64, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        return bitmap
    }

    /** The shortcut's icon alone in white on transparent; null while the icon has not been supplied. */
    fun icon(context: Context, id: String): Bitmap? {
        val icon = SHORTCUT_ICONS[id]?.let { ContextCompat.getDrawable(context, it) }?.mutate() ?: return null
        val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        icon.setTint(Color.WHITE)
        icon.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
        icon.draw(Canvas(bitmap))
        return bitmap
    }

    /** Crops [source] to the card's aspect from the middle and scales it to the card size. */
    private fun fill(source: Bitmap): Bitmap {
        val scale = maxOf(WIDTH.toFloat() / source.width, HEIGHT.toFloat() / source.height)
        val cropW = (WIDTH / scale).toInt().coerceIn(1, source.width)
        val cropH = (HEIGHT / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - cropW) / 2
        val top = (source.height - cropH) / 2
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawBitmap(source, Rect(left, top, left + cropW, top + cropH), Rect(0, 0, WIDTH, HEIGHT),
            Paint(Paint.FILTER_BITMAP_FLAG))
        return bitmap
    }
}
