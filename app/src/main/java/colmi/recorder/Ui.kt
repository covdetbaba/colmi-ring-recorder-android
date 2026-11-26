package colmi.recorder

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** The app's colours: a dark "night lab" look, one colour per ring state. */
object Pal {
    const val BG = 0xFF0E1116.toInt()
    const val SURFACE = 0xFF171B22.toInt()
    const val SURFACE2 = 0xFF212733.toInt()
    const val OUTLINE = 0xFF2C3340.toInt()
    const val TEXT = 0xFFE9EDF3.toInt()
    const val TEXT2 = 0xFF9AA4B2.toInt()
    const val MUTED = 0xFF687283.toInt()
    const val MINT = 0xFF3DDBB4.toInt()       //ready, connected, accent
    const val AMBER = 0xFFF5B544.toInt()      //on the charger, warnings
    const val RED = 0xFFFF4D5E.toInt()        //recording, unreachable
    const val BLUE = 0xFF5AA9FF.toInt()       //connecting, saving
    const val PINK = 0xFFFF7A90.toInt()

    /** Chart colours for x, y, z. */
    val AXES = intArrayOf(PINK, BLUE, MINT)

    fun alpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
}

/** Small factory for the app's widgets, so both screens share one look. */
class Kit(private val ctx: Context) {
    val density = ctx.resources.displayMetrics.density
    fun px(v: Number) = (v.toFloat() * density + 0.5f).toInt()

    fun rounded(color: Int, radiusDp: Number, strokeColor: Int = 0, strokeDp: Number = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = px(radiusDp).toFloat()
            if (strokeDp.toFloat() > 0f) setStroke(px(strokeDp), strokeColor)
        }

    /** A background that shows a ripple when pressed. */
    fun pressable(content: Drawable, radiusDp: Number): Drawable =
        RippleDrawable(ColorStateList.valueOf(Pal.alpha(Pal.TEXT, 50)), content, rounded(0xFFFFFFFF.toInt(), radiusDp))

    fun text(sizeSp: Float, color: Int = Pal.TEXT, face: String = "sans-serif", bold: Boolean = false) = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Typeface.create(face, if (bold) Typeface.BOLD else Typeface.NORMAL)
        includeFontPadding = false
        fontFeatureSettings = "tnum"            //digits keep their width, so live numbers do not jitter
    }

    fun card(padDp: Int = 16): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Pal.SURFACE, 22, Pal.OUTLINE, 1)
        setPadding(px(padDp), px(padDp), px(padDp), px(padDp))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = px(12) }
    }

    /** A rounded text button. Filled = solid colour with dark text; otherwise outlined. */
    fun pill(label: String, color: Int = Pal.TEXT, filled: Boolean = false, onClick: () -> Unit): TextView =
        text(15f, if (filled) Pal.BG else color, "sans-serif-medium").apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = px(48)
            setPadding(px(18), px(12), px(18), px(12))
            background = pressable(if (filled) rounded(color, 24) else rounded(Pal.SURFACE2, 24, Pal.OUTLINE, 1), 24)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** A small coloured label, e.g. READY. */
    fun chip(label: String, color: Int): TextView = text(11.5f, color, "sans-serif-medium").apply {
        text = label
        letterSpacing = 0.08f
        setPadding(px(10), px(5), px(10), px(5))
        background = rounded(Pal.alpha(color, 40), 12)
    }

    fun setChip(v: TextView, label: String, color: Int) {
        v.text = label
        v.setTextColor(color)
        v.background = rounded(Pal.alpha(color, 40), 12)
    }

    /** A grey chip that opens something when tapped (the settings summary). */
    fun tagChip(label: String, onClick: () -> Unit): TextView = text(13f, Pal.TEXT2).apply {
        text = label
        setPadding(px(12), px(7), px(12), px(7))
        background = pressable(rounded(Pal.SURFACE2, 16, Pal.OUTLINE, 1), 16)
        isClickable = true
        setOnClickListener { onClick() }
    }

    fun input(value: String, numeric: Boolean): EditText = EditText(ctx).apply {
        setText(value)
        setSingleLine()
        setSelectAllOnFocus(true)
        setTextColor(Pal.TEXT)
        setHintTextColor(Pal.MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        background = rounded(Pal.SURFACE2, 12, Pal.OUTLINE, 1)
        setPadding(px(14), px(11), px(14), px(11))
    }

    fun gap(dp: Int, vertical: Boolean = true): View = View(ctx).apply {
        layoutParams = if (vertical) LinearLayout.LayoutParams(1, px(dp)) else LinearLayout.LayoutParams(px(dp), 1)
    }

    fun row(): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun column(): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    /** Weight-1 width inside a row, with a gap after it. */
    fun <T : View> weighted(v: T, marginDp: Int = 0): T = v.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(marginDp) }
    }
}

/** A row of choices, one selected (sampling rate, packing). */
class Segmented(ctx: Context, private val kit: Kit, labels: List<String>, selected: Int,
                private val onChange: (Int) -> Unit = {}) : LinearLayout(ctx) {
    private val items = ArrayList<TextView>()
    var selected = selected
        private set

    init {
        orientation = HORIZONTAL
        background = kit.rounded(Pal.SURFACE2, 14, Pal.OUTLINE, 1)
        setPadding(kit.px(3), kit.px(3), kit.px(3), kit.px(3))
        for ((i, l) in labels.withIndex()) {
            val t = kit.text(14f, Pal.TEXT2, "sans-serif-medium").apply {
                text = l
                gravity = Gravity.CENTER
                setPadding(kit.px(6), kit.px(10), kit.px(6), kit.px(10))
                isClickable = true
                setOnClickListener { select(i); onChange(i) }
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            items.add(t)
            addView(t)
        }
        select(selected)
    }

    fun select(i: Int) {
        selected = i
        for ((k, t) in items.withIndex()) {
            val on = k == i
            t.setTextColor(if (on) Pal.BG else Pal.TEXT2)
            t.background = if (on) kit.rounded(Pal.MINT, 11) else kit.pressable(kit.rounded(0x00000000, 11), 11)
        }
    }
}
