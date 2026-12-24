package org.wisefowl.chai.music.piano

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.SparseIntArray
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.ceil
import kotlin.math.floor

class PianoKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onNoteOn(midiNote: Int, velocity: Float)
        fun onNoteOff(midiNote: Int)
        fun onViewportChanged(scrollWhiteUnits: Float, visibleWhiteKeys: Float)
        fun onPressedKeysChanged(pressedMidiNotes: Set<Int>)
    }

    var listener: Listener? = null

    var visibleWhiteKeys: Float = DEFAULT_VISIBLE_WHITE_KEYS
        set(value) {
            val clamped = value.coerceIn(MIN_VISIBLE_WHITE_KEYS, MAX_VISIBLE_WHITE_KEYS)
            if (clamped == field) return
            val center = scrollWhiteUnits + field / 2f
            field = clamped
            scrollWhiteUnits = (center - field / 2f).coerceIn(0f, maxScrollUnits())
            notifyViewport()
            invalidate()
        }

    var scrollWhiteUnits: Float = (PianoLayout.middleCWhitePosition - 3f)
        set(value) {
            val clamped = value.coerceIn(0f, maxScrollUnits())
            if (clamped == field) return
            field = clamped
            notifyViewport()
            invalidate()
        }

    var labelMode: LabelMode = LabelMode.C_ONLY
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val pointerToNote = SparseIntArray()
    private val noteHoldCounts = HashMap<Int, Int>()
    private val pressedNotes = HashSet<Int>()

    private var scrollAnimator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private val feltHeightPx = 5f * density
    private val whiteCornerRadius = 6f * density
    private val blackCornerRadius = 4f * density

    private val feltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A1C22")
        style = Paint.Style.FILL
    }

    private val whiteKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val whiteKeyPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val whiteKeyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C7BEB5")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val whitePressedAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D98A4E")
        style = Paint.Style.FILL
    }

    private val blackKeyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44000000")
        style = Paint.Style.FILL
    }
    private val blackKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blackKeyPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blackKeyHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#28FFFFFF")
        style = Paint.Style.FILL
    }
    private val blackPressedAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0B27A")
        style = Paint.Style.FILL
    }

    private val whiteLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6E6359")
        textAlign = Paint.Align.CENTER
    }
    private val whiteLabelCPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8672B")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val whiteLabelPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A4716")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val blackLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A89E94")
        textAlign = Paint.Align.CENTER
    }

    private val tempRect = RectF()
    private val shadowRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGradients(h.toFloat())
        notifyViewport()
    }

    private fun rebuildGradients(viewHeight: Float) {
        if (viewHeight <= 0f) return
        val top = feltHeightPx
        val blackBottom = top + (viewHeight - top) * PianoLayout.BLACK_KEY_HEIGHT_RATIO

        whiteKeyPaint.shader = LinearGradient(
            0f, top, 0f, viewHeight,
            intArrayOf(
                Color.parseColor("#ECE8E2"),
                Color.parseColor("#FAF8F5"),
                Color.parseColor("#F2EFEA")
            ),
            floatArrayOf(0f, 0.08f, 1f),
            Shader.TileMode.CLAMP
        )

        whiteKeyPressedPaint.shader = LinearGradient(
            0f, top, 0f, viewHeight,
            intArrayOf(
                Color.parseColor("#F5DEC8"),
                Color.parseColor("#FAE9D7"),
                Color.parseColor("#F0D4B8")
            ),
            floatArrayOf(0f, 0.15f, 1f),
            Shader.TileMode.CLAMP
        )

        blackKeyPaint.shader = LinearGradient(
            0f, top, 0f, blackBottom,
            intArrayOf(
                Color.parseColor("#2E2722"),
                Color.parseColor("#1A1512"),
                Color.parseColor("#0E0B09")
            ),
            floatArrayOf(0f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )

        blackKeyPressedPaint.shader = LinearGradient(
            0f, top, 0f, blackBottom,
            intArrayOf(
                Color.parseColor("#6E4627"),
                Color.parseColor("#4D301A"),
                Color.parseColor("#382212")
            ),
            floatArrayOf(0f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    fun maxScrollUnits(): Float = (PianoLayout.TOTAL_WHITE_KEYS - visibleWhiteKeys).coerceAtLeast(0f)

    fun animateScrollTo(targetUnits: Float) {
        val clamped = targetUnits.coerceIn(0f, maxScrollUnits())
        scrollAnimator?.cancel()
        scrollAnimator = ValueAnimator.ofFloat(scrollWhiteUnits, clamped).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                scrollWhiteUnits = anim.animatedValue as Float
            }
            start()
        }
    }

    fun scrollByOctave(direction: Int) {
        val step = if (direction < 0) -7f else 7f
        animateScrollTo(scrollWhiteUnits + step)
    }

    fun centerOnMiddleC() {
        animateScrollTo(PianoLayout.middleCWhitePosition - (visibleWhiteKeys * 0.35f))
    }

    fun visibleNoteRangeLabel(): String {
        val startWhite = floor(scrollWhiteUnits).toInt().coerceIn(0, PianoLayout.TOTAL_WHITE_KEYS - 1)
        val endWhite = (ceil(scrollWhiteUnits + visibleWhiteKeys).toInt() - 1)
            .coerceIn(startWhite, PianoLayout.TOTAL_WHITE_KEYS - 1)
        val firstKey = PianoLayout.whiteKeys[startWhite]
        val lastKey = PianoLayout.whiteKeys[endWhite]
        return "${firstKey.fullLabel} – ${lastKey.fullLabel}"
    }

    fun releaseAllKeys() {
        if (pointerToNote.size() == 0 && pressedNotes.isEmpty()) return
        val notesToRelease = pressedNotes.toList()
        pointerToNote.clear()
        noteHoldCounts.clear()
        pressedNotes.clear()
        for (midi in notesToRelease) {
            listener?.onNoteOff(midi)
        }
        listener?.onPressedKeysChanged(emptySet())
        invalidate()
    }

    private fun notifyViewport() {
        listener?.onViewportChanged(scrollWhiteUnits, visibleWhiteKeys)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val whiteKeyWidth = w / visibleWhiteKeys
        val keyTop = feltHeightPx
        val keyHeight = h - keyTop
        val blackKeyHeight = keyHeight * PianoLayout.BLACK_KEY_HEIGHT_RATIO

        val firstVisibleUnit = scrollWhiteUnits - 1f
        val lastVisibleUnit = scrollWhiteUnits + visibleWhiteKeys + 1f

        val labelTextSize = (whiteKeyWidth * 0.25f).coerceIn(10f * density, 15f * density)
        whiteLabelPaint.textSize = labelTextSize
        whiteLabelCPaint.textSize = labelTextSize
        whiteLabelPressedPaint.textSize = labelTextSize
        blackLabelPaint.textSize = (labelTextSize * 0.72f).coerceAtLeast(8f * density)

        for (key in PianoLayout.whiteKeys) {
            if (key.positionUnits + key.widthUnits < firstVisibleUnit) continue
            if (key.positionUnits > lastVisibleUnit) break

            val left = (key.positionUnits - scrollWhiteUnits) * whiteKeyWidth
            val right = left + whiteKeyWidth
            val isPressed = pressedNotes.contains(key.midiNote)

            tempRect.set(left, keyTop - whiteCornerRadius, right, h - 1f)
            canvas.drawRoundRect(
                tempRect,
                whiteCornerRadius,
                whiteCornerRadius,
                if (isPressed) whiteKeyPressedPaint else whiteKeyPaint
            )

            if (isPressed) {
                val accentH = 4f * density
                canvas.drawRect(left + 1f, h - accentH - 1f, right - 1f, h - 1f, whitePressedAccentPaint)
            }

            canvas.drawRoundRect(tempRect, whiteCornerRadius, whiteCornerRadius, whiteKeyBorderPaint)

            val showLabel = when (labelMode) {
                LabelMode.C_ONLY -> key.isC
                LabelMode.ALL -> true
                LabelMode.OFF -> false
            }
            if (showLabel) {
                val paint = when {
                    isPressed -> whiteLabelPressedPaint
                    key.isC -> whiteLabelCPaint
                    else -> whiteLabelPaint
                }
                val text = if (labelMode == LabelMode.C_ONLY || key.isC) key.fullLabel else key.noteName
                canvas.drawText(
                    text,
                    (left + right) * 0.5f,
                    h - 14f * density,
                    paint
                )
            }
        }

        val shadowOffsetX = 2.5f * density
        val shadowOffsetY = 4f * density
        for (key in PianoLayout.blackKeys) {
            if (key.positionUnits + key.widthUnits < firstVisibleUnit) continue
            if (key.positionUnits > lastVisibleUnit) break

            val left = (key.positionUnits - scrollWhiteUnits) * whiteKeyWidth
            val right = left + key.widthUnits * whiteKeyWidth
            val bottom = keyTop + blackKeyHeight
            val isPressed = pressedNotes.contains(key.midiNote)

            if (!isPressed) {
                shadowRect.set(
                    left + shadowOffsetX,
                    keyTop,
                    right + shadowOffsetX,
                    bottom + shadowOffsetY
                )
                canvas.drawRoundRect(shadowRect, blackCornerRadius, blackCornerRadius, blackKeyShadowPaint)
            }

            tempRect.set(left, keyTop - blackCornerRadius, right, bottom)
            canvas.drawRoundRect(
                tempRect,
                blackCornerRadius,
                blackCornerRadius,
                if (isPressed) blackKeyPressedPaint else blackKeyPaint
            )

            if (!isPressed) {
                val inset = 2.5f * density
                tempRect.set(left + inset, keyTop + 2f, right - inset, bottom - 7f * density)
                canvas.drawRoundRect(tempRect, 2f * density, 2f * density, blackKeyHighlightPaint)
            } else {
                val accentH = 3.5f * density
                canvas.drawRect(left + 2f, bottom - accentH - 1f, right - 2f, bottom - 1f, blackPressedAccentPaint)
            }

            if (labelMode == LabelMode.ALL && whiteKeyWidth >= 34f * density) {
                canvas.drawText(
                    key.noteName,
                    (left + right) * 0.5f,
                    bottom - 10f * density,
                    blackLabelPaint
                )
            }
        }

        canvas.drawRect(0f, 0f, w, feltHeightPx, feltPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val x = event.getX(idx)
                val y = event.getY(idx)
                val note = findNoteAt(x, y)
                if (note != NO_NOTE) {
                    pointerToNote.put(pointerId, note)
                    pressNote(note, computeVelocity(y))
                }
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)
                    val oldNote = pointerToNote.get(pointerId, NO_NOTE)
                    val newNote = findNoteAt(x, y)
                    if (newNote != oldNote) {
                        if (oldNote != NO_NOTE) {
                            releaseNote(oldNote)
                        }
                        if (newNote != NO_NOTE) {
                            pointerToNote.put(pointerId, newNote)
                            pressNote(newNote, computeVelocity(y))
                        } else {
                            pointerToNote.delete(pointerId)
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pointerId = event.getPointerId(idx)
                val oldNote = pointerToNote.get(pointerId, NO_NOTE)
                if (oldNote != NO_NOTE) {
                    pointerToNote.delete(pointerId)
                    releaseNote(oldNote)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                releaseAllKeys()
            }
        }
        return true
    }

    private fun computeVelocity(y: Float): Float {
        val h = height.toFloat().coerceAtLeast(1f)
        val normY = ((y - feltHeightPx) / (h - feltHeightPx)).coerceIn(0f, 1f)
        return 0.72f + 0.28f * normY
    }

    private fun pressNote(midiNote: Int, velocity: Float) {
        val prevCount = noteHoldCounts[midiNote] ?: 0
        noteHoldCounts[midiNote] = prevCount + 1
        if (prevCount == 0) {
            pressedNotes.add(midiNote)
            listener?.onNoteOn(midiNote, velocity)
            listener?.onPressedKeysChanged(pressedNotes)
            invalidate()
        }
    }

    private fun releaseNote(midiNote: Int) {
        val prevCount = noteHoldCounts[midiNote] ?: return
        if (prevCount <= 1) {
            noteHoldCounts.remove(midiNote)
            pressedNotes.remove(midiNote)
            listener?.onNoteOff(midiNote)
            listener?.onPressedKeysChanged(pressedNotes)
            invalidate()
        } else {
            noteHoldCounts[midiNote] = prevCount - 1
        }
    }

    private fun findNoteAt(x: Float, y: Float): Int {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return NO_NOTE
        if (x < 0f || x > w || y < 0f || y > h) return NO_NOTE

        val whiteKeyWidth = w / visibleWhiteKeys
        val unitX = scrollWhiteUnits + (x / whiteKeyWidth)
        val blackKeyBottom = feltHeightPx + (h - feltHeightPx) * PianoLayout.BLACK_KEY_HEIGHT_RATIO

        if (y <= blackKeyBottom) {
            val hitPad = 0.04f
            for (key in PianoLayout.blackKeys) {
                if (unitX >= key.positionUnits - hitPad &&
                    unitX <= key.positionUnits + key.widthUnits + hitPad
                ) {
                    return key.midiNote
                }
            }
        }

        val whiteIndex = floor(unitX).toInt()
        if (whiteIndex in 0 until PianoLayout.TOTAL_WHITE_KEYS) {
            return PianoLayout.whiteKeys[whiteIndex].midiNote
        }

        return NO_NOTE
    }

    companion object {
        const val MIN_VISIBLE_WHITE_KEYS = 7f
        const val MAX_VISIBLE_WHITE_KEYS = 21f
        const val DEFAULT_VISIBLE_WHITE_KEYS = 12f
        private const val NO_NOTE = -1
    }
}
