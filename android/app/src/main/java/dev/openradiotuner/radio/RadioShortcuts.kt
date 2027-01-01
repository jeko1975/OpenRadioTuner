package dev.openradiotuner.radio

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import dev.openradiotuner.Diag
import dev.openradiotuner.ui.TunerActivity
import org.json.JSONObject

/** Le prime preferite tenendo premuta l'icona dell'app, e una radio messa nella Home. */
internal object RadioShortcuts {
    const val ACTION = "dev.openradiotuner.PLAY"
    private const val EXTRA = "station"
    private var shown: List<String>? = null

    fun refresh(c: Context) {
        val l = RadioPrefs.favorites(c).take(4)
        val key = l.map { it.id + it.name + (Radio.art(it) {} != null) }
        if (key == shown) return
        shown = key
        runCatching { c.getSystemService(ShortcutManager::class.java).dynamicShortcuts = l.map { info(c, it) } }.onFailure { Diag.error("scorciatoie", it) }
    }

    /** false se la Home non le accetta. */
    fun pin(c: Context, s: Station): Boolean = runCatching { c.getSystemService(ShortcutManager::class.java).let { it.isRequestPinShortcutSupported && it.requestPinShortcut(info(c, s), null) } }.getOrDefault(false)

    private fun info(c: Context, s: Station) = ShortcutInfo.Builder(c, s.id).setShortLabel(s.name.ifBlank { "Radio" })
        .setIcon(Icon.createWithBitmap(Radio.art(s) {} ?: RadioLogos.initials(s)))
        .setIntent(Intent(c, TunerActivity::class.java).setAction(ACTION).putExtra(EXTRA, s.toJson().toString()))
        .build()

    fun station(i: Intent): Station? = if (i.action != ACTION) null else runCatching { Station.fromJson(JSONObject(i.getStringExtra(EXTRA)!!)) }.getOrNull()
}
