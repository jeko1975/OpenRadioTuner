package dev.openradiotuner.ui

import android.os.SystemClock
import android.view.View

/**
 * Il tempo dei disegni animati: circa 30 fotogrammi al secondo, solo mentre la vista e' attaccata e la finestra si vede.
 * L'orologio e' suo e non un Animator: con le animazioni di Android spente un Animator salta subito alla fine.
 */
internal class IconClock(private val view: View) {
    /** Secondi di animazione, avvolti su un'ora (i float restano precisi dopo giorni). */
    var t = 0f
        private set
    private var running = false
    private var from = 0f
    private var start = 0L
    private var drawn = 0L
    private val seen = android.graphics.Rect()
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            if (now - drawn >= FRAME_MS) {
                drawn = now
                t = (from + (now - start) / 1000f) % 3600f
                if (view.getGlobalVisibleRect(seen)) view.invalidate()
            }
            view.postOnAnimation(this)
        }
    }

    fun update(active: Boolean) {
        val run = active && view.isAttachedToWindow && view.windowVisibility == View.VISIBLE
        if (run == running) return
        running = run
        view.removeCallbacks(tick)
        if (run) { from = t; start = SystemClock.uptimeMillis(); view.postOnAnimation(tick) }
    }

    fun stop() { running = false; view.removeCallbacks(tick) }

    private companion object { const val FRAME_MS = 30L }
}
