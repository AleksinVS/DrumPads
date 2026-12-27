package dev.drumpads

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.SparseIntArray
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import kotlin.math.min
import kotlin.math.roundToInt

/** One touch router for the whole playing surface, one accessibility node per pad. */
class PadGrid(context: Context) : ViewGroup(context) {
    private val spacing = (8 * resources.displayMetrics.density).roundToInt()
    private val pointers = SparseIntArray(32)
    private var bounds: List<PadBounds> = emptyList()

    var onHit: (Int) -> Unit = {}

    var count: Int = 12
        set(value) {
            require(value in 1..PadGeometry.MAX_COUNT)
            if (value == field) return
            clearTouches()
            field = value
            bounds = emptyList()
            for (i in pads.indices) pads[i].visibility = if (i < value) VISIBLE else GONE
            requestLayout()
        }

    var labels: List<String> = emptyList()
        set(value) {
            field = value
            for (i in pads.indices) pads[i].label = value.getOrNull(i).orEmpty()
        }

    private val pads = Array(PadGeometry.MAX_COUNT) { index ->
        PadFace(context, index).apply {
            visibility = if (index < count) VISIBLE else GONE
            // Mouse/keyboard accessibility actions bypass the touch router.
            setOnClickListener { trigger(index) }
            isFocusable = true
            isSoundEffectsEnabled = false
            this@PadGrid.addView(this)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        val h = getDefaultSize(suggestedMinimumHeight, heightMeasureSpec)
        setMeasuredDimension(w, h)
        bounds = PadGeometry.layout(
            w - paddingLeft - paddingRight, h - paddingTop - paddingBottom, count, spacing
        )
        for (i in bounds.indices) {
            val rect = bounds[i]
            pads[i].measure(
                MeasureSpec.makeMeasureSpec(rect.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rect.height, MeasureSpec.EXACTLY)
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until count) {
            val rect = bounds.getOrNull(i)
            if (rect == null) pads[i].layout(0, 0, 0, 0)
            else pads[i].layout(
                paddingLeft + rect.left, paddingTop + rect.top,
                paddingLeft + rect.right, paddingTop + rect.bottom
            )
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) clearTouches()
        for (i in 0 until childCount) getChildAt(i).isEnabled = enabled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility") // Each child handles its own performClick.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val action = event.actionMasked
        val pointer = event.actionIndex
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) {
                    clearTouches()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                val pad = PadGeometry.hitTest(
                    bounds, event.getX(pointer) - paddingLeft, event.getY(pointer) - paddingTop
                )
                if (pad >= 0) {
                    pointers.put(event.getPointerId(pointer), pad)
                    pads[pad].fingers++
                    trigger(pad)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(pointer)
                val pad = pointers.get(id, -1)
                if (pad >= 0) {
                    pads[pad].fingers--
                    pointers.delete(id)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> clearTouches()
            // Fingers stay assigned to the original pad. Motion never retriggers a hit.
        }
        return true
    }

    private fun trigger(index: Int) {
        if (!isEnabled || index !in 0 until count) return
        onHit(index)
        flash(index)
    }

    /** UI thread only. Play back a visual pulse without queuing a new sound. */
    fun flash(index: Int) {
        if (index in 0 until count) pads[index].flash()
    }

    private fun clearTouches() {
        for (i in 0 until pointers.size()) pads[pointers.valueAt(i)].fingers = 0
        pointers.clear()
    }

    override fun onDetachedFromWindow() {
        clearTouches()
        super.onDetachedFromWindow()
    }
}

private class PadFace(context: Context, index: Int) : View(context) {
    private val dp = resources.displayMetrics.density
    private val number = (index + 1).toString().padStart(2, '0')
    private val glyph = instrument(index)
    private val accent = when (index) {
        0, 1, 4, 16 -> 0xFFFF865C
        2, 3, 9, 10, 11, 15, 22, 24 -> 0xFFF8CE63
        5, 6, 7, 19, 20 -> 0xFF8CD4C2
        else -> 0xFFACA3FA
    }.toInt()
    private val ink = 0xFF191B1D.toInt()
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ink
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        color = ink
        textAlign = Paint.Align.CENTER
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = ink
        alpha = 175
    }

    private var lastHit = -1000L
    private var radius = 0f
    private var depth = 0f
    private var faceHeight = 0f
    private var iconSize = 0f
    private var iconY = 0f
    private var labelBaseline = 0f
    private var caption = ""
    private var showNumber = false

    var label = ""
        set(value) {
            field = value
            contentDescription = if (value.isBlank()) number else "$number, $value"
            resizeContents()
            invalidate()
        }

    var fingers = 0
        set(value) {
            field = value
            invalidate()
        }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    fun flash() {
        lastHit = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = resizeContents()

    private fun resizeContents() {
        if (width <= 0 || height <= 0) return
        val side = min(width, height).toFloat()
        depth = min(4f * dp, side * 0.055f)
        faceHeight = height - depth
        radius = min(dp * 15, side * 0.17f)
        val text = label.ifBlank { number }
        val maxWidth = width - min(12f * dp, width * 0.16f)
        labelPaint.textSize = (side * 0.16f).coerceIn(12f * dp, 20f * dp)
        val textWidth = labelPaint.measureText(text)
        if (textWidth > maxWidth) {
            labelPaint.textSize = (labelPaint.textSize * maxWidth / textWidth).coerceAtLeast(10f * dp)
        }
        labelPaint.textSize = min(labelPaint.textSize, faceHeight * 0.62f)
        caption = TextUtils.ellipsize(text, labelPaint, maxWidth, TextUtils.TruncateAt.END).toString()
        val padding = min(14f * dp, faceHeight * 0.1f)
        labelBaseline = faceHeight - padding - labelPaint.descent()
        val labelTop = labelBaseline + labelPaint.ascent()
        numberPaint.textSize = (side * 0.10f).coerceIn(10f * dp, 13f * dp)
        showNumber = width >= 77f * dp && faceHeight >= 72f * dp && label.isNotBlank()
        val top = if (showNumber) numberPaint.textSize + 7f * dp else 0f
        iconSize = minOf(labelTop - top, width * 0.54f, 90f * dp)
        iconY = (labelTop + top) * 0.5f
        if (iconSize < 21f * dp) {
            iconSize = 0f
            labelBaseline = (faceHeight - labelPaint.ascent() - labelPaint.descent()) * 0.5f
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val fade = (1f - (SystemClock.uptimeMillis() - lastHit) / 145f).coerceIn(0f, 1f)
        val held = fingers > 0 || isPressed
        facePaint.color = accent
        facePaint.alpha = 148
        canvas.drawRoundRect(0f, depth, w, height.toFloat(), radius, radius, facePaint)
        canvas.save()
        canvas.translate(0f, depth * if (held) 1f else fade)
        facePaint.color = accent
        canvas.drawRoundRect(0f, 0f, w, faceHeight, radius, radius, facePaint)
        if (held || fade > 0f) {
            facePaint.color = Color.WHITE
            facePaint.alpha = (fade * 126).toInt() + if (held) 40 else 0
            canvas.drawRoundRect(0f, 0f, w, faceHeight, radius, radius, facePaint)
            if (fade > 0f) postInvalidateOnAnimation()
        }
        if (isFocused) {
            linePaint.strokeWidth = 2f * dp
            val inset = 3f * dp
            canvas.drawRoundRect(inset, inset, w - inset, faceHeight - inset, radius, radius, linePaint)
        }
        if (showNumber) canvas.drawText(number, 10f * dp, 8f * dp - numberPaint.ascent(), numberPaint)
        canvas.drawText(caption, w / 2, labelBaseline, labelPaint)
        if (iconSize > 0f) {
            val scale = iconSize / 40f
            canvas.translate(w / 2 - iconSize / 2, iconY - iconSize / 2)
            canvas.scale(scale, scale)
            linePaint.strokeWidth = (2.35f * scale).coerceIn(1.35f * dp, 3.5f * dp) / scale
            canvas.drawPath(glyph, linePaint)
        }
        canvas.restore()
    }
}

/** Custom strokes in a 40 × 40 box, built once per instrument. */
private fun instrument(index: Int) = Path().apply {
    fun stroke(vararg xy: Int) {
        moveTo(xy[0].toFloat(), xy[1].toFloat())
        for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
    }
    fun ring(x: Int, y: Int, r: Int) =
        addCircle(x.toFloat(), y.toFloat(), r.toFloat(), Path.Direction.CW)
    fun oval(left: Int, top: Int, right: Int, bottom: Int) =
        addOval(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), Path.Direction.CW)
    fun drum(x: Int, y: Int, w: Int, h: Int) {
        oval(x, y, x + w, y + 8)
        stroke(x, y + 4, x, y + h)
        rCubicTo(0f, 6f, w.toFloat(), 6f, w.toFloat(), 0f)
        rLineTo(0f, 4f - h)
    }
    fun cymbal(y: Int) {
        moveTo(4f, y.toFloat())
        rCubicTo(22f, -2f, 10f, -12f, 22f, -4f)
        rLineTo(10f, 4f)
        close()
    }

    when (index) {
        0 -> { // Kick
            ring(20, 19, 15)
            ring(20, 19, 11)
            ring(24, 23, 2)
            stroke(8, 29, 5, 35)
            stroke(32, 29, 35, 35)
        }
        1 -> { // Snare
            drum(4, 8, 32, 20)
            stroke(9, 17, 15, 30, 21, 17, 27, 30, 32, 17)
            stroke(5, 24, 35, 24)
        }
        2, 3 -> { // Closed and open hats
            val y = if (index == 2) 21 else 15
            cymbal(y)
            stroke(20, 5, 20, y - 6)
            stroke(4, 25, 36, 25)
            stroke(20, 25, 20, 35)
            stroke(15, 35, 25, 35)
        }
        4 -> { // Clap
            stroke(3, 24, 12, 31, 16, 29, 16, 16, 13, 14, 11, 23, 4, 17)
            stroke(37, 24, 28, 31, 24, 29, 24, 16, 27, 14, 29, 23, 36, 17)
            stroke(20, 4, 20, 10)
            stroke(10, 6, 14, 10)
            stroke(30, 6, 26, 10)
        }
        5, 6, 7 -> { // Floor, rack and high toms
            val inset = (index - 5) * 2
            drum(6 + inset, 5 + inset, 28 - inset * 2, 21 - inset * 2)
            stroke(12 + inset, 15 + inset, 12 + inset, 24 - inset)
            stroke(28 - inset, 15 + inset, 28 - inset, 24 - inset)
            if (index == 5) {
                stroke(9, 30, 7, 36)
                stroke(31, 30, 33, 36)
            } else {
                stroke(20, 30 - inset, 20, 35)
                stroke(14, 35, 26, 35)
            }
        }
        8 -> { // Rim
            oval(4, 16, 36, 33)
            oval(9, 20, 31, 29)
            stroke(17, 24, 34, 6)
            stroke(13, 8, 16, 12)
            stroke(7, 11, 10, 14)
        }
        9 -> { // Crash
            stroke(5, 8, 11, 13)
            stroke(16, 4, 17, 9)
            stroke(27, 8, 24, 12)
            stroke(3, 28, 16, 20, 18, 16, 22, 16, 24, 18, 36, 17, 3, 28)
            stroke(20, 24, 20, 36)
        }
        10 -> { // Ride
            cymbal(19)
            stroke(20, 6, 20, 12)
            stroke(20, 19, 20, 35)
            stroke(11, 35, 20, 29, 29, 35)
        }
        11 -> { // Shaker
            stroke(6, 24, 24, 6, 34, 16, 16, 34, 6, 24)
            stroke(11, 19, 21, 29)
            stroke(19, 11, 29, 21)
            stroke(8, 8, 11, 11)
            stroke(29, 29, 32, 32)
        }
        12 -> { // Cowbell
            stroke(17, 10, 17, 5, 23, 5, 23, 10)
            stroke(5, 30, 13, 10, 27, 10, 35, 30)
            oval(5, 26, 35, 34)
        }
        13 -> { // Claves
            stroke(5, 14, 8, 9, 35, 27, 32, 32, 5, 14)
            stroke(20, 17, 32, 9, 35, 14, 26, 20)
            stroke(20, 24, 8, 32, 5, 27, 14, 20)
        }
        14 -> { // Snap
            stroke(20, 3, 23, 15, 35, 10, 27, 20, 36, 28, 23, 25,
                20, 37, 17, 25, 4, 29, 13, 20, 5, 11, 17, 15, 20, 3)
        }
        15 -> { // Tambourine
            ring(20, 20, 15)
            ring(20, 20, 8)
            ring(20, 8, 2)
            ring(20, 32, 2)
            ring(8, 20, 2)
            ring(32, 20, 2)
        }
        16 -> { // Sub
            moveTo(3f, 20f)
            cubicTo(9f, -14f, 14f, 54f, 20f, 20f)
            cubicTo(26f, -14f, 31f, 54f, 37f, 20f)
        }
        17 -> { // Sticks
            stroke(4, 32, 19, 11)
            stroke(17, 34, 32, 13)
            ring(21, 8, 3)
            ring(34, 10, 3)
        }
        18 -> { // Bell
            ring(20, 6, 2)
            moveTo(5f, 29f)
            cubicTo(14f, 21f, 6f, 9f, 20f, 9f)
            cubicTo(34f, 9f, 26f, 21f, 35f, 29f)
            close()
            stroke(18, 34, 22, 34)
        }
        19 -> { // Bongos
            drum(3, 8, 15, 19)
            drum(22, 11, 15, 15)
            stroke(18, 21, 22, 21)
        }
        20 -> { // Conga
            oval(10, 4, 30, 12)
            stroke(10, 8, 8, 17, 14, 34, 26, 34, 32, 17, 30, 8)
            stroke(9, 18, 31, 18)
        }
        21 -> { // Wood block
            addRoundRect(4f, 18f, 36f, 32f, 3f, 3f, Path.Direction.CW)
            stroke(4, 25, 26, 25)
            stroke(18, 12, 32, 5)
            ring(15, 13, 3)
        }
        22 -> { // Cabasa
            drum(7, 4, 26, 17)
            stroke(16, 26, 16, 35, 24, 35, 24, 26)
            for (x in 12..28 step 4) stroke(x, 15, x, 20)
        }
        23 -> stroke(23, 3, 7, 23, 19, 23, 16, 37, 33, 16, 21, 16, 23, 3)
        24 -> { // Splash
            oval(4, 17, 36, 27)
            oval(14, 13, 26, 22)
            stroke(20, 27, 20, 36)
            stroke(20, 4, 20, 8)
            stroke(9, 7, 12, 11)
            stroke(31, 7, 28, 11)
        }
    }
}
