package com.example.cru

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

class AssistantAvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var animationPhase = 0f
    private var listening = false
    private var speaking = false
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2_400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            animationPhase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setListening(active: Boolean) {
        listening = active
        invalidate()
    }

    fun setSpeaking(active: Boolean) {
        speaking = active
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimation()
    }

    private fun updateAnimation() {
        if (isShown && !animator.isStarted) animator.start()
        else if (!isShown && animator.isStarted) animator.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width / 200f, height / 200f)
        if (scale <= 0f) return
        canvas.save()
        canvas.translate((width - 200f * scale) / 2f, (height - 200f * scale) / 2f)
        canvas.scale(scale, scale)

        paint.shader = RadialGradient(
            100f,
            94f,
            94f,
            intArrayOf(Color.rgb(255, 216, 236), Color.rgb(255, 126, 182), Color.rgb(201, 79, 134)),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(100f, 100f, 94f, paint)
        paint.shader = null

        if (listening || speaking) {
            val pulse = (sin(animationPhase * Math.PI * 2.0).toFloat() + 1f) / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.argb(if (speaking) 150 else 95, 255, 126, 182)
            canvas.drawCircle(100f, 100f, 78f + pulse * 10f, paint)
            paint.style = Paint.Style.FILL
        }

        paint.shader = LinearGradient(
            0f,
            95f,
            0f,
            200f,
            Color.rgb(248, 218, 228),
            Color.rgb(225, 160, 181),
            Shader.TileMode.CLAMP
        )
        val shoulders = Path().apply {
            moveTo(41f, 196f)
            cubicTo(44f, 162f, 66f, 149f, 100f, 149f)
            cubicTo(134f, 149f, 156f, 162f, 159f, 196f)
            close()
        }
        canvas.drawPath(shoulders, paint)
        paint.shader = null

        paint.color = Color.rgb(49, 39, 61)
        canvas.drawOval(48f, 25f, 152f, 162f, paint)
        paint.color = Color.rgb(255, 235, 222)
        canvas.drawOval(58f, 43f, 142f, 151f, paint)

        paint.shader = LinearGradient(
            45f,
            22f,
            154f,
            112f,
            Color.rgb(72, 53, 78),
            Color.rgb(35, 34, 52),
            Shader.TileMode.CLAMP
        )
        val hair = Path().apply {
            moveTo(50f, 105f)
            cubicTo(42f, 38f, 66f, 15f, 104f, 18f)
            cubicTo(146f, 15f, 163f, 49f, 150f, 104f)
            cubicTo(143f, 86f, 135f, 71f, 131f, 57f)
            cubicTo(112f, 73f, 82f, 76f, 65f, 63f)
            cubicTo(64f, 80f, 59f, 94f, 50f, 105f)
            close()
        }
        canvas.drawPath(hair, paint)
        paint.shader = null
        paint.color = Color.rgb(235, 157, 184)
        for (index in 0..4) {
            val angle = index * Math.PI * 2.0 / 5.0
            canvas.drawCircle(
                137f + kotlin.math.cos(angle).toFloat() * 5f,
                50f + kotlin.math.sin(angle).toFloat() * 5f,
                3.5f,
                paint
            )
        }
        paint.color = Color.rgb(255, 227, 155)
        canvas.drawCircle(137f, 50f, 2.5f, paint)

        paint.color = Color.rgb(235, 157, 167)
        canvas.drawOval(64f, 111f, 81f, 118f, paint)
        canvas.drawOval(119f, 111f, 136f, 118f, paint)

        val blink = abs(sin(animationPhase * Math.PI * 5.0)).toFloat() > 0.985f
        paint.color = Color.rgb(57, 48, 69)
        if (blink) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            canvas.drawLine(76f, 98f, 88f, 98f, paint)
            canvas.drawLine(112f, 98f, 124f, 98f, paint)
            paint.style = Paint.Style.FILL
        } else {
            canvas.drawOval(75f, 91f, 89f, 104f, paint)
            canvas.drawOval(111f, 91f, 125f, 104f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(84f, 95f, 3f, paint)
            canvas.drawCircle(120f, 95f, 3f, paint)
        }

        paint.color = Color.rgb(170, 104, 119)
        val mouthHeight = if (speaking) 4f + abs(sin(animationPhase * Math.PI * 7.0)).toFloat() * 12f else 4f
        canvas.drawOval(92f, 124f, 108f, 124f + mouthHeight, paint)

        paint.color = Color.argb(120, 255, 255, 255)
        canvas.drawOval(70f, 48f, 83f, 91f, paint)
        canvas.restore()
    }
}
