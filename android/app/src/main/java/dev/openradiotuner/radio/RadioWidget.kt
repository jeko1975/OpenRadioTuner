package dev.openradiotuner.radio

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import dev.openradiotuner.Diag
import dev.openradiotuner.R
import dev.openradiotuner.RadioApp
import dev.openradiotuner.ui.RadioUi

/** Il riquadro per la schermata Home: logo, nome, brano e comandi. Si ridisegna solo se cambia qualcosa che si vede. */
class RadioWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { shown = null; refresh() }

    companion object {
        private var shown: List<Any?>? = null

        internal fun refresh() {
            val c = RadioApp.instance
            val s = Radio.station ?: RadioPrefs.last(c)
            val text = if (s == null) c.getString(R.string.radio_pick) else RadioUi.status(c)
            val logo = s?.let(Radio::logo)
            val now = listOf(s?.id, s?.name, text, Radio.on, logo)
            if (now == shown) return
            runCatching {
                val m = AppWidgetManager.getInstance(c)
                val ids = m.getAppWidgetIds(ComponentName(c, RadioWidget::class.java))
                shown = now
                if (ids.isEmpty()) return
                val page = PendingIntent.getActivity(c, 0, Radio.openPage(c), PendingIntent.FLAG_IMMUTABLE)
                fun call(action: String) = if (s == null) page else
                    PendingIntent.getForegroundService(c, action.hashCode(), RadioService.intent(c, action), PendingIntent.FLAG_IMMUTABLE)
                m.updateAppWidget(ids, RemoteViews(c.packageName, R.layout.widget).apply {
                    setTextViewText(R.id.widget_name, s?.name ?: c.getString(R.string.app_name))
                    setTextViewText(R.id.widget_text, text)
                    setViewVisibility(R.id.widget_text, if (text.isEmpty()) View.GONE else View.VISIBLE)
                    if (s == null) setImageViewResource(R.id.widget_logo, R.mipmap.ic_launcher) else setImageViewBitmap(R.id.widget_logo, logo ?: RadioLogos.initials(s))
                    setImageViewResource(R.id.widget_play, if (Radio.on) R.drawable.ic_radio_pause else R.drawable.ic_radio_play)
                    setContentDescription(R.id.widget_play, c.getString(if (Radio.on) R.string.radio_pause else R.string.radio_play))
                    setOnClickPendingIntent(R.id.widget, page)
                    setOnClickPendingIntent(R.id.widget_play, call(RadioService.ACTION_TOGGLE))
                    setOnClickPendingIntent(R.id.widget_previous, call(RadioService.ACTION_PREVIOUS))
                    setOnClickPendingIntent(R.id.widget_next, call(RadioService.ACTION_NEXT))
                })
            }.onFailure { Diag.error("riquadro della Home", it) }
        }
    }
}
