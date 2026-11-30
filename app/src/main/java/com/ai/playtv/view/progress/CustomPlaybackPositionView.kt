package com.ai.playtv.view.progress

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Thin, non-interactive watched-position indicator; null means the duration is unavailable. */
class CustomPlaybackPositionView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progressGradient: LinearGradient? = null
    var permille: Int? = null
        set(value) {
            val next = value?.coerceIn(0, 1000)
            if (field == next) return
            field = next
            visibility = if (next == null) GONE else VISIBLE
            updateGradient()
            invalidate()
        }

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGradient()
    }

    private fun updateGradient() {
        val progressWidth = width * (permille ?: 0) / 1000f
        progressGradient = if (progressWidth > 0f) LinearGradient(
            0f, 0f, progressWidth, 0f, 0xFF1677FF.toInt(), 0xFF67D7FF.toInt(), Shader.TileMode.CLAMP,
        ) else null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val value = permille ?: return
        val radius = height / 2f
        paint.shader = null
        paint.color = 0x40FFFFFF
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        if (value > 0) {
            paint.color = 0xFFFFFFFF.toInt()
            paint.shader = progressGradient
            canvas.drawRoundRect(0f, 0f, width * value / 1000f, height.toFloat(), radius, radius, paint)
        }
    }
}
