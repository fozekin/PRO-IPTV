package com.proiptv.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Native, resolution-independent Purple Premium decoration.
 * All artwork is drawn with Canvas rather than device-dependent font glyphs.
 */
class PremiumBackdrop : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, w, h,
            intArrayOf(Color.rgb(30, 9, 51), Color.rgb(11, 6, 27), Color.rgb(27, 8, 44)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(b, paint)
        paint.shader = RadialGradient(w * .03f, 0f, w * .54f,
            intArrayOf(0x993E116E.toInt(), 0x33240D44, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(b, paint)
        paint.shader = RadialGradient(w * .95f, h * 1.03f, w * .60f,
            intArrayOf(0xAA550A98.toInt(), 0x44240D44, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(b, paint)
        paint.shader = null
        // Thin luminous wave strands, kept behind controls and cards.
        for (i in 0..6) {
            val offset = i * h * .011f
            paint.color = when (i) {
                0 -> 0xC8DA54FF.toInt()
                1 -> 0x88A32EEE.toInt()
                else -> 0x325D18A0
            }
            paint.strokeWidth = if (i == 0) 2.3f else 1f
            paint.style = Paint.Style.STROKE
            val p = Path().apply {
                moveTo(0f, h * .18f + offset)
                cubicTo(w * .18f, h * -.07f + offset,
                    w * .29f, h * .04f + offset, w * .47f, h * -.025f + offset)
            }
            canvas.drawPath(p, paint)
            val p2 = Path().apply {
                moveTo(w * .60f, h * 1.06f + offset)
                cubicTo(w * .75f, h * .88f + offset,
                    w * .86f, h * 1.05f + offset, w, h * .78f + offset)
            }
            canvas.drawPath(p2, paint)
        }
        paint.style = Paint.Style.FILL
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

class NeonCardDrawable(private val selected: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        val rect = RectF(b.left.toFloat()+4f, b.top.toFloat()+4f,
            b.right.toFloat()-4f, b.bottom.toFloat()-4f)
        val r = min(rect.width(), rect.height()) * .09f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            if(selected) intArrayOf(0xFF59217F.toInt(), 0xFF2A1248.toInt(), 0xFF411462.toInt())
            else intArrayOf(0xFF321947.toInt(), 0xFF1A102D.toInt(), 0xFF3B1550.toInt()),
            null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect,r,r,paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if(selected) 5f else 2f
        paint.color = if(selected) 0xFFE261FF.toInt() else 0xFF9B5ABF.toInt()
        canvas.drawRoundRect(rect,r,r,paint)
        if (selected) {
            paint.strokeWidth = 12f
            paint.color = 0x448F21FF
            canvas.drawRoundRect(rect,r,r,paint)
            paint.strokeWidth = 2f
            paint.color = 0xFFECB6FF.toInt()
            canvas.drawRoundRect(rect,r,r,paint)
        }
        paint.style = Paint.Style.FILL
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
