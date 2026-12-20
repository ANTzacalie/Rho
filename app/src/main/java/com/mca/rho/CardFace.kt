package com.mca.rho

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.toColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave

/** A common printed face for the wallet thumbnails, editor, and full-size cards. */
class CardFace(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lines = Path()
    private val clip = Path()
    private var shade = "#C5A3FF".toColorInt()
    private var thumbnail: CardKind? = null
    private var gradient: Shader? = null
    private val tapIcon = AppCompatResources.getDrawable(context, R.drawable.ic_tap)
    private val qrIcon = AppCompatResources.getDrawable(context, R.drawable.ic_qr)

    init { setWillNotDraw(false) }

    fun bind(color: String, miniature: CardKind? = null) {
        shade = runCatching { color.toColorInt() }.getOrDefault("#C5A3FF".toColorInt())
        thumbnail = miniature
        updateArt()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = updateArt()

    private fun updateArt() {
        if (width == 0 || height == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = context.dp(if (thumbnail == null) 25 else 9).toFloat()
        clip.reset()
        clip.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW)
        gradient = LinearGradient(0f, 0f, w, h,
            ColorUtils.blendARGB(shade, Color.WHITE, .38f), shade, Shader.TileMode.CLAMP)
        lines.reset()
        repeat(if (thumbnail == null) 24 else 10) { i ->
            val t = i / (if (thumbnail == null) 24f else 10f)
            lines.moveTo(w * (.66f + t * .46f), -.1f * h)
            lines.cubicTo(w * (1.32f - t * .62f), .55f * h, w * (.12f + t * .84f),
                .57f * h, w * (.52f + t * .69f), h * 1.15f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cardWidth = width
        val cardHeight = height
        canvas.withSave {
            paint.alpha = 255
            clipPath(clip)
            paint.shader = gradient
            paint.style = Paint.Style.FILL
            drawPaint(paint)
            paint.shader = null
            paint.color = 0x55ffffff
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = resources.displayMetrics.density * if (thumbnail == null) .85f else .5f
            drawPath(lines, paint)
            thumbnail?.let { kind ->
                if (kind == CardKind.PAYMENT) {
                    scale(cardWidth / 60f, cardHeight / 40f)
                    paint.style = Paint.Style.FILL
                    paint.color = 0xffffe39a.toInt()
                    drawRoundRect(7f, 10f, 20f, 20f, 3f, 3f, paint)
                    paint.color = 0x77493523
                    drawRect(11f, 10f, 11.6f, 20f, paint)
                    drawRect(15.4f, 10f, 16f, 20f, paint)
                    drawRect(7f, 14.7f, 20f, 15.3f, paint)
                    repeat(4) { drawRoundRect(7f + it * 12, 28f, 15f + it * 12, 30f, 1f, 1f, paint) }
                } else {
                    val icon = if (kind == CardKind.NFC_TAG) tapIcon else qrIcon
                    val side = cardHeight * 3 / 5
                    translate((cardWidth - side) / 2f, (cardHeight - side) / 2f)
                    icon?.apply { setBounds(0, 0, side, side); draw(canvas) }
                }
            }
        }
    }
}

/** Empty wallet illustration made from the same miniatures as the saved cards. */
class CardFan(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    init {
        listOf("#FFB94C", "#8CDCC9", "#C5A3FF").forEachIndexed { index, color ->
            val face = CardFace(context, null).apply {
                bind(color, CardKind.entries[2 - index])
                rotation = -18f + index * 14
                translationX = context.dp((index - 1) * 29).toFloat()
                translationY = context.dp(index * 9 - 9).toFloat()
                elevation = context.dp(5).toFloat()
            }
            addView(face, LayoutParams(context.dp(132), context.dp(88), android.view.Gravity.CENTER))
        }
    }
}
