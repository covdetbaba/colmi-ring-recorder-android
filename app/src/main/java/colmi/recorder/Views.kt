package colmi.recorder

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The ring drawn as a circle whose colour tells its state: grey not connected, blue spinning while
 * connecting, mint ready, amber on the charger, red dashed unreachable, red breathing while recording.
 * The battery sits in the middle.
 */
class RingView(ctx: Context) : View(ctx) {
    enum class Look { OFF, CONNECTING, READY, CHARGING, UNREACHABLE, RECORDING, SAVING }

    var look = Look.OFF
        set(v) { if (field != v) { field = v; invalidate() } }
    var center = "–"
        set(v) { if (field != v) { field = v; invalidate() } }
    var caption = ""
        set(v) { if (field != v) { field = v; invalidate() } }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Pal.OUTLINE }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Pal.TEXT; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.TEXT2; textAlign = Paint.Align.CENTER }
    private val box = RectF()

    private fun colour() = when (look) {
        Look.OFF -> Pal.MUTED
        Look.CONNECTING, Look.SAVING -> Pal.BLUE
        Look.READY -> Pal.MINT
        Look.CHARGING -> Pal.AMBER
        Look.UNREACHABLE, Look.RECORDING -> Pal.RED
    }

    override fun onDraw(c: Canvas) {
        val size = min(width, height).toFloat()
        val stroke = size * 0.085f
        val r = size / 2f - stroke * 1.4f
        val cx = width / 2f
        val cy = height / 2f
        box.set(cx - r, cy - r, cx + r, cy + r)
        track.strokeWidth = stroke
        c.drawCircle(cx, cy, r, track)
        val col = colour()
        val t = SystemClock.uptimeMillis()
        arc.color = col
        arc.strokeWidth = stroke
        arc.pathEffect = null
        when (look) {
            Look.OFF -> {}
            Look.CONNECTING, Look.SAVING -> c.drawArc(box, (t % 1200) * 360f / 1200f, 100f, false, arc)
            Look.UNREACHABLE -> {
                arc.pathEffect = DashPathEffect(floatArrayOf(stroke * 1.2f, stroke * 1.1f), 0f)
                c.drawCircle(cx, cy, r, arc)
            }
            else -> {
                //soft halo; it breathes while recording
                val breathe = if (look == Look.RECORDING) (0.5f + 0.5f * sin(t * 2 * PI / 1600.0).toFloat()) else 0.6f
                glow.color = Pal.alpha(col, (35 + 55 * breathe).toInt())
                glow.strokeWidth = stroke * (1.8f + 0.8f * breathe)
                c.drawCircle(cx, cy, r, glow)
                c.drawCircle(cx, cy, r, arc)
            }
        }
        big.textSize = size * 0.2f
        small.textSize = size * 0.095f
        val bigY = cy + big.textSize * 0.30f - (if (caption.isNotEmpty()) small.textSize * 0.55f else 0f)
        c.drawText(center, cx, bigY, big)
        if (caption.isNotEmpty()) c.drawText(caption, cx, bigY + small.textSize * 1.45f, small)
        if (look == Look.CONNECTING || look == Look.SAVING || look == Look.RECORDING) postInvalidateOnAnimation()
    }
}

/** One big round button: a red dot to record, a red square to stop, a spinner while saving. */
class RecordButton(ctx: Context) : View(ctx) {
    enum class Mode { OFF, WAITING, IDLE, RECORDING, SAVING }

    var mode = Mode.OFF
        set(v) {
            if (field != v) {
                field = v
                contentDescription = when (v) { Mode.RECORDING -> "Stop"; Mode.SAVING -> "Saving"; else -> "Record" }
                invalidate()
            }
        }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    init { isClickable = true; isFocusable = true; contentDescription = "Record" }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

    override fun onDraw(c: Canvas) {
        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        c.save()
        if (isPressed) c.scale(0.94f, 0.94f, cx, cy)
        val outer = size * 0.44f
        //halo
        if (mode == Mode.IDLE || mode == Mode.RECORDING) {
            p.style = Paint.Style.FILL
            p.color = Pal.alpha(Pal.RED, 28)
            c.drawCircle(cx, cy, size * 0.5f, p)
        }
        //body and rim
        p.style = Paint.Style.FILL
        p.color = Pal.SURFACE2
        c.drawCircle(cx, cy, outer, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = size * 0.035f
        p.color = when (mode) { Mode.IDLE, Mode.RECORDING -> Pal.TEXT; Mode.WAITING -> Pal.TEXT2; else -> Pal.OUTLINE }
        c.drawCircle(cx, cy, outer, p)
        //the mark
        p.style = Paint.Style.FILL
        when (mode) {
            Mode.OFF -> { p.color = Pal.MUTED; c.drawCircle(cx, cy, size * 0.27f, p) }
            Mode.WAITING -> { p.color = Pal.alpha(Pal.RED, 110); c.drawCircle(cx, cy, size * 0.27f, p) }
            Mode.IDLE -> { p.color = Pal.RED; c.drawCircle(cx, cy, size * 0.29f, p) }
            Mode.RECORDING -> {
                val h = size * 0.17f
                box.set(cx - h, cy - h, cx + h, cy + h)
                p.color = Pal.RED
                c.drawRoundRect(box, h * 0.3f, h * 0.3f, p)
            }
            Mode.SAVING -> {
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                p.strokeWidth = size * 0.05f
                p.color = Pal.BLUE
                val r = size * 0.24f
                box.set(cx - r, cy - r, cx + r, cy + r)
                c.drawArc(box, (SystemClock.uptimeMillis() % 1000) * 0.36f, 110f, false, p)
                postInvalidateOnAnimation()
            }
        }
        c.restore()
    }
}

/**
 * The last few seconds of x, y and z, newest at the right. The scale follows the data, eased so it
 * does not jump. Redraws itself about 25 times a second while [running].
 */
class WaveView(ctx: Context, private val kit: Kit) : View(ctx) {
    var source: LiveTrace? = null
    /** Samples across the width (5 s at the stream rate). */
    var window = 500
    var running = false
        set(v) { field = v; invalidate() }

    private val bx = FloatArray(LiveTrace.CAPACITY)
    private val by = FloatArray(LiveTrace.CAPACITY)
    private val bz = FloatArray(LiveTrace.CAPACITY)
    private val lines = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        strokeWidth = kit.px(1.8f).toFloat(); color = Pal.AXES[it]
    } }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.OUTLINE; strokeWidth = kit.px(1).toFloat() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.MUTED; textSize = kit.px(10).toFloat() }
    private val note = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Pal.MUTED; textSize = kit.px(13).toFloat(); textAlign = Paint.Align.CENTER
    }
    private val paths = Array(3) { Path() }
    private var lo = Float.NaN
    private var hi = Float.NaN

    override fun onDraw(c: Canvas) {
        val n = source?.snapshot(window, bx, by, bz) ?: 0
        val left = kit.px(36).toFloat()
        val top = kit.px(6).toFloat()
        val w = width - left - kit.px(4)
        val h = height - top - kit.px(6)
        if (n < 2) {
            for (k in 0..2) c.drawLine(left, top + h * k / 2f, left + w, top + h * k / 2f, grid)
            c.drawText(if (running) "Waiting for data…" else "No data yet", left + w / 2f, top + h / 2f - kit.px(6), note)
            if (running) postInvalidateDelayed(40)
            return
        }
        var mn = Float.MAX_VALUE
        var mx = -Float.MAX_VALUE
        for (i in 0 until n) {
            mn = min(mn, min(bx[i], min(by[i], bz[i])))
            mx = max(mx, max(bx[i], max(by[i], bz[i])))
        }
        val mid = (mn + mx) / 2f
        val half = max((mx - mn) / 2f * 1.15f, 0.12f)
        val wantLo = mid - half
        val wantHi = mid + half
        if (lo.isNaN()) { lo = wantLo; hi = wantHi }
        //widen at once, narrow slowly
        lo = if (wantLo < lo) wantLo else lo + (wantLo - lo) * 0.06f
        hi = if (wantHi > hi) wantHi else hi + (wantHi - hi) * 0.06f
        val span = hi - lo
        for (k in 0..2) {
            val y = top + h * k / 2f
            c.drawLine(left, y, left + w, y, grid)
            val v = hi - span * k / 2f
            c.drawText(String.format(java.util.Locale.US, "%+.2f", v), 0f, y + label.textSize * 0.35f, label)
        }
        val offset = window - n
        val step = w / (window - 1).coerceAtLeast(1)
        for (k in 0..2) {
            val src = when (k) { 0 -> bx; 1 -> by; else -> bz }
            val path = paths[k]
            path.rewind()
            for (i in 0 until n) {
                val px = left + (offset + i) * step
                val py = top + (hi - src[i]) / span * h
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            c.drawPath(path, lines[k])
        }
        if (running) postInvalidateDelayed(40)
    }
}

/** A small icon drawn in code (no image files): settings sliders or a back arrow. */
class IconView(ctx: Context, private val kit: Kit, private val kind: Kind) : View(ctx) {
    enum class Kind { SLIDERS, BACK }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Pal.TEXT; strokeWidth = kit.px(2).toFloat()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.SURFACE2 }

    init {
        isClickable = true
        isFocusable = true
        background = kit.pressable(kit.rounded(Pal.SURFACE2, 22, Pal.OUTLINE, 1), 22)
        contentDescription = if (kind == Kind.SLIDERS) "Settings" else "Back"
    }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val ox = (width - s) / 2f
        val oy = (height - s) / 2f
        fun x(f: Float) = ox + s * f
        fun y(f: Float) = oy + s * f
        when (kind) {
            Kind.SLIDERS -> for ((row, knob) in listOf(0.33f to 0.62f, 0.5f to 0.4f, 0.67f to 0.56f)) {
                c.drawLine(x(0.3f), y(row), x(0.7f), y(row), p)
                c.drawCircle(x(knob), y(row), s * 0.055f, fill)
                c.drawCircle(x(knob), y(row), s * 0.055f, p)
            }
            Kind.BACK -> {
                c.drawLine(x(0.66f), y(0.5f), x(0.34f), y(0.5f), p)
                c.drawLine(x(0.34f), y(0.5f), x(0.47f), y(0.37f), p)
                c.drawLine(x(0.34f), y(0.5f), x(0.47f), y(0.63f), p)
            }
        }
    }
}

/** One ring on the main screen: the state circle, name, state chip, details and a hint. */
class RingCard(ctx: Context, kit: Kit, name: String, address: String, include: Boolean,
               onToggle: (Boolean) -> Unit) : LinearLayout(ctx) {
    val ring = RingView(ctx)
    val box = CheckBox(ctx).apply { isChecked = include; setOnCheckedChangeListener { _, c -> onToggle(c) } }
    private val chip = kit.chip("NOT CONNECTED", Pal.MUTED)
    private val line1 = kit.text(14f, Pal.TEXT2)
    private val line2 = kit.text(12f, Pal.MUTED, "monospace")
    private val hint = kit.text(13.5f, Pal.TEXT2)
    private val k = kit

    init {
        orientation = VERTICAL
        background = kit.rounded(Pal.SURFACE, 22, Pal.OUTLINE, 1)
        setPadding(kit.px(16), kit.px(16), kit.px(12), kit.px(16))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.px(12) }
        val top = kit.row()
        top.addView(ring, LayoutParams(kit.px(96), kit.px(96)))
        val col = kit.column().apply { setPadding(kit.px(16), 0, 0, 0) }
        val title = kit.row()
        title.addView(kit.weighted(kit.text(18f, Pal.TEXT, "sans-serif-medium").apply { text = name; maxLines = 1 }))
        title.addView(box)
        col.addView(title)
        col.addView(kit.text(12f, Pal.MUTED).apply { text = address; setPadding(0, kit.px(2), 0, kit.px(8)) })
        col.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        col.addView(line1.apply { setPadding(0, kit.px(8), 0, 0) })
        col.addView(line2.apply { setPadding(0, kit.px(4), 0, 0) })
        top.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(top)
        addView(hint.apply { setPadding(kit.px(2), kit.px(12), kit.px(4), 0); gravity = Gravity.START })
    }

    fun show(look: RingView.Look, chipText: String, chipColor: Int, center: String, caption: String,
             l1: String, l2: String, hintText: String, hintColor: Int = Pal.TEXT2) {
        ring.look = look
        ring.center = center
        ring.caption = caption
        k.setChip(chip, chipText, chipColor)
        setText(line1, l1)
        setText(line2, l2)
        setText(hint, hintText)
        hint.setTextColor(hintColor)
    }

    private fun setText(v: TextView, s: String) {
        if (v.text.toString() != s) v.text = s
        v.visibility = if (s.isEmpty()) GONE else VISIBLE
    }
}
