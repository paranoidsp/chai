package org.wisefowl.chai.music.piano

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Interactive 88-key overview bar for Chai's Piano module.
 */
class MiniKeyboardScrollbarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onScrollRequested: ((Float) -> Unit)? = null

    private var scrollWhiteUnits: Float = PianoLayout.middleCWhitePosition - 3f
    private var visibleWhiteKeys: Float = PianoKeyboardView.DEFAULT_VISIBLE_WHITE_KEYS
    private var pressedNotes: Set<Int> = emptySet()

    private val density = resources.displayMetrics.density

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EBE5DD")
        style = Paint.Style.FILL
    }
    private val whiteDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#332B24")
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * density
    }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#181310")
        style = Paint.Style.FILL
    }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D98A4E")
        style = Paint.Style.FILL
    }
    private val dimVeilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8C0C0907")
        style = Paint.Style.FILL
    }
    private val viewportBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0B27A")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val frameRect = RectF()

    fun updateViewport(scrollUnits: Float, visibleUnits: Float) {
        if (scrollWhiteUnits == scrollUnits && visibleWhiteKeys == visibleUnits) return
        scrollWhiteUnits = scrollUnits
        visibleWhiteKeys = visibleUnits
        invalidate()
    }

    fun updatePressedNotes(notes: Set<Int>) {
        pressedNotes = notes
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val unitW = w / PianoLayout.TOTAL_WHITE_KEYS
        val blackH = h * 0.58f

        for (key in PianoLayout.whiteKeys) {
            val left = key.positionUnits * unitW
            val right = left + unitW
            val paint = if (pressedNotes.contains(key.midiNote)) pressedPaint else whitePaint
            canvas.drawRect(left, 0f, right, h, paint)
            canvas.drawLine(left, 0f, left, h, whiteDividerPaint)
        }

        for (key in PianoLayout.blackKeys) {
            val left = key.positionUnits * unitW
            val right = left + key.widthUnits * unitW
            val paint = if (pressedNotes.contains(key.midiNote)) pressedPaint else blackPaint
            canvas.drawRect(left, 0f, right, blackH, paint)
        }

        val winLeft = (scrollWhiteUnits * unitW).coerceIn(0f, w)
        val winRight = ((scrollWhiteUnits + visibleWhiteKeys) * unitW).coerceIn(winLeft, w)

        if (winLeft > 0f) {
            canvas.drawRect(0f, 0f, winLeft, h, dimVeilPaint)
        }
        if (winRight < w) {
            canvas.drawRect(winRight, 0f, w, h, dimVeilPaint)
        }

        val strokeInset = viewportBorderPaint.strokeWidth * 0.5f
        frameRect.set(
            winLeft + strokeInset,
            strokeInset,
            (winRight - strokeInset).coerceAtLeast(winLeft + strokeInset),
            h - strokeInset
        )
        canvas.drawRoundRect(frameRect, 3f * density, 3f * density, viewportBorderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val w = width.toFloat().coerceAtLeast(1f)
                val tappedUnit = (event.x / w) * PianoLayout.TOTAL_WHITE_KEYS
                val maxScroll = (PianoLayout.TOTAL_WHITE_KEYS - visibleWhiteKeys).coerceAtLeast(0f)
                val targetScroll = (tappedUnit - visibleWhiteKeys * 0.5f).coerceIn(0f, maxScroll)
                onScrollRequested?.invoke(targetScroll)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
