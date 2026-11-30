package com.ai.playtv.ui.test

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import com.ai.playtv.R
import org.xmlpull.v1.XmlPullParser
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Rounded rectangle with continuous ("squircle") corners, the shape Apple uses for app icons and
 * cards: the curvature eases in from the straight edge instead of jumping onto a circular arc, so a
 * corner of the same nominal [radius] reads softer and starts further along the edge.
 *
 * Fills with [color] or a [shader] made for the current bounds, or strokes the outline when
 * [strokeWidth] is above zero (the stroke stays inside the bounds). Its outline is the same path, so
 * a view with `clipToOutline` clips its content to it (Android 13 and later; older versions clip to a
 * circular corner of the same radius).
 *
 * In XML: `<drawable class="com.ai.playtv.ui.test.ContinuousCornerDrawable" app:ccRadius="6pt"
 * app:ccColor="..." app:ccStrokeWidth="..." />`.
 */
class ContinuousCornerDrawable() : Drawable() {
    var radius = 0f
        set(value) { field = value; rebuild() }
    var color = 0
        set(value) { field = value; invalidateSelf() }
    var strokeWidth = 0f
        set(value) { field = value; rebuild() }
    /** Optional fill shader, made again whenever the bounds change. */
    var shader: ((RectF) -> Shader)? = null
        set(value) { field = value; rebuild() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()
    private var drawableAlpha = 255

    constructor(radius: Float, color: Int = 0, strokeWidth: Float = 0f, shader: ((RectF) -> Shader)? = null) : this() {
        this.radius = radius
        this.color = color
        this.strokeWidth = strokeWidth
        this.shader = shader
    }

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        val values = if (theme != null) theme.obtainStyledAttributes(attrs, R.styleable.ContinuousCornerDrawable, 0, 0)
            else r.obtainAttributes(attrs, R.styleable.ContinuousCornerDrawable)
        try {
            radius = values.getDimension(R.styleable.ContinuousCornerDrawable_ccRadius, 0f)
            color = values.getColor(R.styleable.ContinuousCornerDrawable_ccColor, 0)
            strokeWidth = values.getDimension(R.styleable.ContinuousCornerDrawable_ccStrokeWidth, 0f)
        } finally {
            values.recycle()
        }
    }

    override fun onBoundsChange(bounds: Rect) = rebuild()

    private fun rebuild() {
        val bounds = bounds
        val inset = strokeWidth / 2f
        box.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        ContinuousCorners.build(path, box, radius - inset)
        paint.shader = if (box.isEmpty) null else shader?.invoke(box)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (path.isEmpty) return
        paint.style = if (strokeWidth > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = strokeWidth
        paint.color = if (paint.shader == null) color else Color.BLACK
        paint.alpha = paint.alpha * drawableAlpha / 255
        canvas.drawPath(path, paint)
    }

    override fun getOutline(outline: Outline) {
        if (bounds.isEmpty) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && strokeWidth == 0f) outline.setPath(path)
        else outline.setRoundRect(bounds, radius)
    }

    override fun setAlpha(alpha: Int) { drawableAlpha = alpha; invalidateSelf() }
    override fun getAlpha(): Int = drawableAlpha
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Path of a rounded rectangle with continuous corners. Each corner is a cubic easing off the edge, a
 * short circular arc across the diagonal and a mirrored cubic back onto the next edge; with
 * [smoothing] 0.6 it matches the iOS continuous corner, with 0 it is the plain circular corner. The
 * corner spans `(1 + smoothing) * radius` along each edge and both shrink to fit small boxes.
 */
internal object ContinuousCorners {
    const val APPLE_SMOOTHING = 0.6f

    fun build(path: Path, box: RectF, radius: Float, smoothing: Float = APPLE_SMOOTHING) {
        path.reset()
        if (box.isEmpty) return
        val half = min(box.width(), box.height()) / 2f
        val r = radius.coerceIn(0f, half)
        if (r <= 0f) {
            path.addRect(box, Path.Direction.CW)
            return
        }
        val p = min((1f + smoothing.coerceIn(0f, 1f)) * r, half)
        val s = p / r - 1f
        val arc = Math.toRadians(90.0 * (1f - s))
        val arcLength = (sin(arc / 2) * r * sqrt(2.0)).toFloat()
        val alpha = (Math.PI / 2 - arc) / 2
        val beta = Math.toRadians(45.0 * s)
        val c = (r * tan(alpha / 2) * cos(beta)).toFloat()
        val d = (c * tan(beta)).toFloat()
        val b = (p - arcLength - c - d) / 3f
        val a = 2f * b
        // Corner-local points: u runs back along the edge arriving at the corner, v along the edge leaving it.
        val a0 = Math.PI / 4 - arc / 2
        val a1 = Math.PI / 4 + arc / 2
        val k = (4.0 / 3.0 * tan(arc / 4) * r).toFloat()
        val p0u = (r - r * sin(a0)).toFloat(); val p0v = (r - r * cos(a0)).toFloat()
        val p3u = (r - r * sin(a1)).toFloat(); val p3v = (r - r * cos(a1)).toFloat()
        val local = floatArrayOf(
            p, 0f,
            p - a, 0f, p - a - b, 0f, p0u, p0v,
            p0u - k * cos(a0).toFloat(), p0v + k * sin(a0).toFloat(),
            p3u + k * cos(a1).toFloat(), p3v - k * sin(a1).toFloat(), p3u, p3v,
            0f, p - a - b, 0f, p - a, 0f, p,
        )
        val (left, top, right, bottom) = listOf(box.left, box.top, box.right, box.bottom)
        val corners: List<(Float, Float) -> Pair<Float, Float>> = listOf(
            { u, v -> right - u to top + v },    // top-right
            { u, v -> right - v to bottom - u }, // bottom-right
            { u, v -> left + u to bottom - v },  // bottom-left
            { u, v -> left + v to top + u },     // top-left
        )
        path.moveTo(left + p, top)
        for (map in corners) {
            val pts = (local.indices step 2).map { map(local[it], local[it + 1]) }
            path.lineTo(pts[0].first, pts[0].second)
            for (i in 0 until 3) {
                val (c1, c2, end) = Triple(pts[1 + i * 3], pts[2 + i * 3], pts[3 + i * 3])
                path.cubicTo(c1.first, c1.second, c2.first, c2.second, end.first, end.second)
            }
        }
        path.close()
    }
}
