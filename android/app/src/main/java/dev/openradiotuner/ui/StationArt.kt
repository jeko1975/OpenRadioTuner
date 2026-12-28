package dev.openradiotuner.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.openradiotuner.R
import dev.openradiotuner.radio.Radio
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.Station

/** I pezzi della pagina. */
internal object RadioUi {
    /** Rosa acceso, quello del logo. */
    const val ACCENT = 0xFFFF7FA8.toInt()
    const val MUTED = 0xFF9AA4B1.toInt()

    fun line(t: TextView, size: Float, color: Int, bold: Boolean = false) {
        t.textSize = size
        t.setTextColor(color)
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
    }

    /** Il brano in onda, o a che punto e' il collegamento. */
    fun status(context: Context): String = if (dev.openradiotuner.radio.RadioResume.waiting) context.getString(R.string.radio_waiting_net) else when (Radio.state) {
        Radio.State.PLAYING -> Radio.text(context)
        Radio.State.CONNECTING -> context.getString(R.string.radio_connecting)
        Radio.State.PAUSED -> context.getString(if (Radio.held) R.string.radio_held else R.string.radio_paused)
        Radio.State.FAILED -> context.getString(Radio.problem ?: R.string.radio_not_answering)
        Radio.State.OFF -> ""
    }

    fun button(context: Context, icon: Int, label: Int, strong: Boolean = false, accent: Int = ACCENT, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        contentDescription = context.getString(label)
        scaleType = ImageView.ScaleType.CENTER
        val d = resources.displayMetrics.density
        val shape = GradientDrawable().apply { setColor(if (strong) accent else 0xFF2A313C.toInt()); cornerRadius = 21 * d }
        if (strong) setColorFilter(0xFF1A1016.toInt())
        background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x40FFFFFF), shape, null)
        setOnClickListener { onClick() }
    }

    /** Il fondo del riquadro nello stile, con un po' del suo colore. */
    fun back(context: Context, style: RadioStyle.Style): GradientDrawable {
        fun mix(s: Int) = ((style.back shr s and 0xFF) * 23 + (style.accent shr s and 0xFF) * 2) / 25 shl s
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF000000.toInt() or mix(16) or mix(8) or mix(0), style.back))
            .apply { cornerRadius = 18 * context.resources.displayMetrics.density }
    }

    /** «In diretta»: spento quando ci si e' gia'. */
    fun live(context: Context, text: String, size: Float, onClick: () -> Unit) = TextView(context).apply {
        line(this, size, Color.WHITE, true)
        this.text = text
        contentDescription = context.getString(R.string.radio_live)
        gravity = Gravity.CENTER
        setOnClickListener { onClick() }
    }

    fun live(t: TextView, on: Boolean, accent: Int) {
        val shape = GradientDrawable().apply { setColor(if (on) accent else 0xFF1C222B.toInt()); cornerRadius = 21 * t.resources.displayMetrics.density }
        t.background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x40FFFFFF), shape, null)
        t.setTextColor(if (on) 0xFF1A1016.toInt() else MUTED)
        t.isEnabled = on
    }

    /** "IT" → 🇮🇹; "" se non e' una nazione. */
    fun flag(code: String): String = if (code.length != 2) "" else code.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    fun playing(b: ImageView, on: Boolean = Radio.on) {
        b.setImageResource(if (on) R.drawable.ic_radio_pause else R.drawable.ic_radio_play)
        b.contentDescription = b.context.getString(if (on) R.string.radio_pause else R.string.radio_play)
    }
}

/** Il logo di una radio; se non c'e', le iniziali su un colore suo, sempre lo stesso. [fake]: anteprima, non cerca loghi. */
@SuppressLint("ViewConstructor")
class StationArt(context: Context, private val fake: Boolean = false) : View(context) {
    private var station: Station? = null
    private var logo: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    var round = false
    /** Colore dell'anello attorno (quella che suona), 0 = nessuno. */
    var ring = 0
        set(v) { if (field != v) { field = v; invalidate() } }

    fun set(s: Station?) {
        if (s?.id == station?.id && (logo != null || s == null)) return
        station = s
        logo = if (fake) null else s?.let { Radio.art(it) { if (station?.id == it.id) { logo = Radio.art(it) {}; invalidate() } } }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val side = minOf(width, height).toFloat()
        val m = if (ring != 0) side * 0.08f else 0f
        rect.set((width - side) / 2 + m, (height - side) / 2 + m, (width + side) / 2 - m, (height + side) / 2 - m)
        paint.style = Paint.Style.FILL
        paint(c, rect, if (round) side else minOf(side * 0.2f, 12 * resources.displayMetrics.density), logo, station, paint)
        if (station == null) {
            val i = (side * 0.24f).toInt()
            context.getDrawable(R.drawable.ic_radio)?.apply { setBounds(i, i, width - i, height - i); setTint(RadioUi.ACCENT); draw(c) }
        }
        if (ring == 0) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = side * 0.055f
        paint.color = ring
        if (round) c.drawCircle(width / 2f, height / 2f, side * 0.47f, paint) else c.drawRoundRect(rect, side * 0.2f, side * 0.2f, paint)
    }

    companion object {
        /** Logo o iniziali dentro [rect], con gli angoli tondi di [round]. Lo usa anche [RadioFxView]. */
        fun paint(c: Canvas, rect: RectF, round: Float, logo: Bitmap?, s: Station?, paint: Paint) {
            paint.shader = logo?.let {
                BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(rect.width() / it.width, rect.height() / it.height); postTranslate(rect.left, rect.top) })
                }
            }
            paint.color = if (logo != null) Color.WHITE else if (s == null) 0xFF2A313C.toInt()
                else Color.HSVToColor(floatArrayOf(Math.floorMod(s.name.hashCode(), 360).toFloat(), 0.45f, 0.5f))
            c.drawRoundRect(rect, round, round, paint)
            paint.shader = null
            if (logo != null || s == null) return
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = rect.height() * 0.36f
            c.drawText(initials(s.name), rect.centerX(), rect.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
        }

        /** "Radio Deejay" → "D", "Rai Radio 1" → "R1", "RTL 102.5" → "R1". */
        fun initials(name: String): String {
            val words = name.split(' ', '-', '|').filter { w -> w.any { it.isLetterOrDigit() } && !w.equals("radio", true) }
            return words.take(2).map { w -> w.first { it.isLetterOrDigit() } }.joinToString("").uppercase().ifEmpty { "R" }
        }
    }
}
