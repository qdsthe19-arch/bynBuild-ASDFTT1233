package com.dolphinbot.bot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * شاشة قص: تعرض لقطة الشاشة المجمّدة وتسحب عليها مستطيل حول الزر اللي تريده.
 * عند رفع الإصبع ينادي onDone بالمستطيل بإحداثيات اللقطة (أو null للإلغاء).
 */
class SelectionView(
    context: Context,
    private val shot: Bitmap,
    private val onDone: (Rect?) -> Unit
) : View(context) {

    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val border = Paint().apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val text = Paint().apply {
        color = Color.WHITE
        textSize = 40f
        isAntiAlias = true
    }
    private val cancelBg = Paint().apply { color = Color.parseColor("#EF4444") }

    private var sx = 0f
    private var sy = 0f
    private var ex = 0f
    private var ey = 0f
    private var dragging = false
    private var hasSel = false
    private var startedOnCancel = false

    private val cancelRect = RectF(20f, 60f, 360f, 170f)

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(shot, null, Rect(0, 0, width, height), null)
        if (hasSel) {
            val r = selRect()
            canvas.save()
            canvas.clipOutRect(r)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            canvas.restore()
            canvas.drawRect(r, border)
        } else {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            canvas.drawText("Drag around the button", 40f, height / 2f, text)
        }
        canvas.drawRoundRect(cancelRect, 20f, 20f, cancelBg)
        canvas.drawText("Cancel", cancelRect.left + 70f, cancelRect.centerY() + 14f, text)
    }

    private fun selRect() = RectF(min(sx, ex), min(sy, ey), max(sx, ex), max(sy, ey))

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                startedOnCancel = cancelRect.contains(e.x, e.y)
                sx = e.x; sy = e.y; ex = e.x; ey = e.y
                dragging = true
                hasSel = false
            }
            MotionEvent.ACTION_MOVE -> {
                ex = e.x; ey = e.y
                hasSel = abs(ex - sx) > 4 && abs(ey - sy) > 4
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                if (startedOnCancel && cancelRect.contains(e.x, e.y)) {
                    onDone(null)
                    return true
                }
                val r = selRect()
                if (r.width() < 24f || r.height() < 24f) {
                    // مستطيل صغير جدًا: نلغي ونخلي المستخدم يحاول مرة ثانية
                    hasSel = false
                    invalidate()
                    return true
                }
                val kx = shot.width / width.toFloat()
                val ky = shot.height / height.toFloat()
                val out = Rect(
                    (r.left * kx).toInt().coerceIn(0, shot.width - 1),
                    (r.top * ky).toInt().coerceIn(0, shot.height - 1),
                    (r.right * kx).toInt().coerceIn(1, shot.width),
                    (r.bottom * ky).toInt().coerceIn(1, shot.height)
                )
                onDone(out)
            }
        }
        return true
    }
}
