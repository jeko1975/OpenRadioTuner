package dev.openradiotuner.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import dev.openradiotuner.R
import dev.openradiotuner.RadioApp
import dev.openradiotuner.radio.FakeBeat
import dev.openradiotuner.radio.RadioCheck
import dev.openradiotuner.radio.RadioData
import dev.openradiotuner.radio.RadioDirectory
import dev.openradiotuner.radio.RadioHealth
import dev.openradiotuner.radio.RadioLight
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.RadioResume
import dev.openradiotuner.radio.RadioRules
import dev.openradiotuner.radio.RadioShift
import dev.openradiotuner.radio.Station

/** Le impostazioni, in finestre: stile, ascolto, nazioni, elenchi, prova delle stazioni, dati consumati. */
internal object SettingsUi {

    fun open(a: Activity, onChanged: () -> Unit) {
        val testing = RadioCheck.running
        val rows = listOf<Pair<String, () -> Unit>>(
            "${a.getString(R.string.radio_set_tuner)}: ${RadioStyle.get(a).label}" to { chooseStyle(a) },
            a.getString(R.string.radio_listen) to { chooseListening(a) },
            "${a.getString(R.string.radio_country)}: ${RadioPrefs.countries(a).joinToString { RadioPrefs.countryName(it) }}" to { chooseCountries(a, onChanged) },
            (a.getString(R.string.radio_update) + (RadioPrefs.listDate(a)?.let { " ($it)" } ?: "")) to { toast(a.getString(R.string.radio_loading)); fetch(a, true, onChanged) },
            // Avvia o ferma: quello che dice la riga, anche se intanto la prova e' finita.
            a.getString(if (testing) R.string.radio_check_stop else R.string.radio_check) to { if (testing) RadioCheck.stop() else check(a) },
            RadioData.label(a) to { AlertDialog.Builder(a).setTitle(R.string.radio_data_title).setMessage(RadioData.detail(a)).setPositiveButton(android.R.string.ok, null).show() },
        )
        AlertDialog.Builder(a)
            .setTitle(R.string.radio_settings)
            .setItems(rows.map { it.first }.toTypedArray()) { _, i -> rows[i].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** I dodici stili, ognuno col suo disegno che si muove. */
    private fun chooseStyle(a: Activity) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val now = RadioStyle.get(a)
        val sample = Station("anteprima", "Radio", "")
        val list = ListView(a).apply { divider = null; setPadding(0, dp(8), 0, dp(8)); clipToPadding = false }
        val dialog = AlertDialog.Builder(a).setTitle(R.string.radio_set_tuner).setView(list).setNegativeButton(android.R.string.cancel, null).create()
        list.adapter = object : BaseAdapter() {
            private val views = HashMap<Int, View>() // dodici: si tengono, ognuna ha il suo disegno
            override fun getCount() = RadioStyle.all.size
            override fun getItem(i: Int) = RadioStyle.all[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getItemViewType(i: Int) = IGNORE_ITEM_VIEW_TYPE
            override fun getView(i: Int, old: View?, parent: ViewGroup?): View = views.getOrPut(i) {
                val s = RadioStyle.all[i]
                LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(6), dp(16), dp(6))
                    addView(LinearLayout(a).apply {
                        background = RadioUi.back(a, s)
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        addView(RadioFxView(a, s, FakeBeat).apply { set(sample, true, "") }, LinearLayout.LayoutParams(dp(130), dp(64)))
                    })
                    addView(LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(a).apply { RadioUi.line(this, 16f, if (s === now) s.accent else Color.WHITE, s === now); text = s.label })
                        addView(TextView(a).apply { RadioUi.line(this, 13f, RadioUi.MUTED); maxLines = 2; text = s.hint })
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
                }
            }
        }
        list.setOnItemClickListener { _, _, i, _ -> RadioStyle.set(a, RadioStyle.all[i].id); dialog.dismiss() }
        dialog.show()
        list.setSelection(RadioStyle.all.indexOf(now))
    }

    /** Come si comporta la radio in viaggio: interruttori, di base spenti. */
    private fun chooseListening(a: Activity) {
        val rows = listOf<Triple<Int, Boolean, (Boolean) -> Unit>>(
            Triple(R.string.radio_auto_resume, RadioResume.enabled(a)) { RadioResume.enable(a, it) },
            Triple(R.string.radio_light, RadioLight.enabled(a)) { RadioLight.enable(a, it) },
            Triple(R.string.radio_shift, RadioShift.enabled(a)) { RadioShift.enable(a, it) },
        )
        AlertDialog.Builder(a)
            .setTitle(R.string.radio_listen)
            .setMultiChoiceItems(rows.map { a.getString(it.first) }.toTypedArray(), BooleanArray(rows.size) { rows[it].second }) { _, i, on -> rows[i].third(on) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** Una o piu' nazioni (di base quella di Android): quelle nuove si scaricano subito. Nessuna = come Android. */
    fun chooseCountries(a: Activity, onChanged: () -> Unit) {
        val (choices, on) = RadioPrefs.choices(a)
        AlertDialog.Builder(a)
            .setTitle(R.string.radio_country)
            .setMultiChoiceItems(choices.map { it.second }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                RadioPrefs.setCountries(a, choices.filterIndexed { i, _ -> on[i] }.map { it.first }.ifEmpty { listOf(RadioRules.AUTO) })
                onChanged()
                fetch(a, false, onChanged)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(RadioApp.instance, text, Toast.LENGTH_LONG).show()

    private fun fetch(a: Activity, update: Boolean, onChanged: () -> Unit) {
        val app = a.applicationContext
        val codes = RadioPrefs.countries(a)
        RadioDirectory.many(app, codes, update) { got ->
            toast(codes.joinToString("\n") { c -> got[c]?.let { app.getString(R.string.radio_updated, RadioPrefs.countryName(c), it.all.size) }
                ?: "${RadioPrefs.countryName(c)}: ${app.getString(R.string.radio_no_update)}" })
            if (!a.isDestroyed) onChanged()
        }
    }

    /** Prova tutte le stazioni delle nazioni scelte, o solo quelle che l'ultima volta non hanno suonato. */
    private fun check(a: Activity) {
        val app = a.applicationContext
        RadioDirectory.many(app, RadioPrefs.countries(a), false) { got ->
            if (a.isDestroyed || a.isFinishing) return@many
            val all = got.values.flatMap { it.all }.distinctBy { it.id }
            if (all.isEmpty()) { toast(app.getString(R.string.radio_no_update)); return@many }
            val mute = all.filter(RadioHealth::muted)
            fun go(list: List<Station>) = RadioCheck.start(app, list) { n -> if (n != null) toast(app.getString(R.string.radio_check_done, list.size, n)) }
            AlertDialog.Builder(a)
                .setTitle(R.string.radio_check)
                .setMessage(a.getString(R.string.radio_check_text, all.size, got.keys.joinToString { RadioPrefs.countryName(it) }, maxOf(1, all.size * RadioCheck.KB_EACH / 1000)))
                .setPositiveButton(R.string.radio_check_start) { _, _ -> go(all) }
                .apply { if (mute.isNotEmpty()) setNeutralButton(a.getString(R.string.radio_check_mute, mute.size)) { _, _ -> go(mute) } }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }
}
