package dev.openradiotuner.radio

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.openradiotuner.Diag

/** Conti del timer, in ms. Senza Android (test: RadioSleepTest). */
internal object SleepRules {
    /** Alla fine il volume scende piano. */
    const val FADE_MS = 15_000L
    val CHOICES = listOf(10, 15, 30, 45, 60, 90, 120)

    /** Minuti che mancano, arrotondati in su: l'ultimo minuto e' 1, non 0. */
    fun minutes(left: Long): Int = if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
    fun volume(left: Long): Float = (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
    /** Fra quanto riguardare: al cambio del minuto, o spesso mentre sfuma. */
    fun wait(left: Long): Long = if (left <= FADE_MS) 250 else minOf(left - FADE_MS, (left - 1) % 60_000 + 1)
}

/** Il timer di spegnimento: allo scadere la radio sfuma e si chiude. Non resta fra un avvio e l'altro. Thread principale. */
object RadioSleep {
    private val main = Handler(Looper.getMainLooper())
    private var until = 0L
    private val look = Runnable { look() }

    private val left get() = if (until == 0L) 0 else until - SystemClock.elapsedRealtime()
    /** 0 = spento. */
    val minutes: Int get() = SleepRules.minutes(left)

    fun start(minutes: Int) {
        if (until != 0L) Radio.fade(1f) // forse stava gia' sfumando
        until = SystemClock.elapsedRealtime() + minutes * 60_000L
        Diag.log("Radio: si spegne fra $minutes minuti")
        look()
    }

    fun cancel() {
        if (until == 0L) return
        until = 0
        main.removeCallbacks(look)
        Radio.fade(1f)
        Radio.repaint()
    }

    private fun look() {
        main.removeCallbacks(look)
        if (until == 0L) return
        val l = left
        if (l <= 0) { until = 0; Radio.stop("timer"); Radio.repaint(); return }
        if (l <= SleepRules.FADE_MS) Radio.fade(SleepRules.volume(l)) else Radio.repaint()
        main.postDelayed(look, SleepRules.wait(l))
    }
}
