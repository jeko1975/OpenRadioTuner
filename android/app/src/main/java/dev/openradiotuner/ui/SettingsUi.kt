package dev.openradiotuner.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.openradiotuner.R
import dev.openradiotuner.RadioApp
import dev.openradiotuner.radio.FakeBeat
import dev.openradiotuner.radio.Radio
import dev.openradiotuner.radio.RadioAdd
import dev.openradiotuner.radio.RadioBluetooth
import dev.openradiotuner.radio.RadioCheck
import dev.openradiotuner.radio.RadioData
import dev.openradiotuner.radio.RadioDirectory
import dev.openradiotuner.radio.RadioEq
import dev.openradiotuner.radio.RadioHealth
import dev.openradiotuner.radio.RadioLight
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.RadioResume
import dev.openradiotuner.radio.RadioRules
import dev.openradiotuner.radio.RadioShift
import dev.openradiotuner.radio.Station

/** Le impostazioni, in finestre: stile, ascolto, nazioni, elenchi, prova delle stazioni, dati consumati. */
internal object SettingsUi {
    private const val PRIVACY = "https://github.com/jeko1975/OpenRadioTuner/blob/main/PRIVACY.md"

    fun open(a: Activity, onChanged: () -> Unit) {
        val testing = RadioCheck.running
        val rows = listOf<Pair<String, () -> Unit>>(
            "${a.getString(R.string.radio_set_tuner)}: ${RadioStyle.get(a).label}" to { chooseStyle(a) },
            a.getString(R.string.radio_eq) to { equalizer(a) },
            a.getString(R.string.radio_listen) to { chooseListening(a) },
            "${a.getString(R.string.radio_country)}: ${RadioPrefs.countries(a).joinToString { RadioPrefs.countryName(it) }}" to { chooseCountries(a, onChanged) },
            (a.getString(R.string.radio_update) + (RadioPrefs.listDate(a)?.let { " ($it)" } ?: "")) to { toast(a.getString(R.string.radio_loading)); fetch(a, true, onChanged) },
            a.getString(R.string.radio_add) to { add(a) },
            ExtrasUi.sleepLabel(a) to { ExtrasUi.sleep(a) },
            a.getString(R.string.radio_alarm) to { ExtrasUi.alarms(a) },
            a.getString(R.string.radio_cast) to { CastUi.choose(a) },
            a.getString(R.string.radio_songs) to { ExtrasUi.songs(a) },
            a.getString(R.string.radio_backup_save) to { ExtrasUi.save(a) },
            a.getString(R.string.radio_backup_read) to { ExtrasUi.read(a) },
            // Avvia o ferma: quello che dice la riga, anche se intanto la prova e' finita.
            a.getString(if (testing) R.string.radio_check_stop else R.string.radio_check) to { if (testing) RadioCheck.stop() else check(a) },
            RadioData.label(a) to { AlertDialog.Builder(a).setTitle(R.string.radio_data_title).setMessage(RadioData.detail(a)).setPositiveButton(android.R.string.ok, null).show() },
            // Il Play Store la vuole anche dentro l'app.
            a.getString(R.string.radio_privacy) to {
                try { a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY))) }
                catch (e: android.content.ActivityNotFoundException) { toast(PRIVACY) }
            },
        )
        AlertDialog.Builder(a)
            .setTitle(R.string.radio_settings)
            .setItems(rows.map { it.first }.toTypedArray()) { _, i -> rows[i].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** L'equalizzatore: si sente mentre si sposta. */
    fun equalizer(a: Activity, onChanged: () -> Unit = {}) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = RadioStyle.get(a).accent
        val chips = LinkedHashMap<RadioEq.Preset, TextView>()
        fun lit() {
            val now = RadioEq.gains(a)
            for ((p, v) in chips) p.gains.contentEquals(now).let {
                v.background = GradientDrawable().apply { setColor(if (it) accent else 0xFF2A313C.toInt()); cornerRadius = 19 * d }
                v.setTextColor(if (it) 0xFF1A1016.toInt() else Color.WHITE)
            }
            onChanged()
        }
        val view = EqView(a, accent, RadioEq.gains(a)) { RadioEq.set(a, it); lit() }
        val row = LinearLayout(a).apply { setPadding(dp(20), 0, dp(20), 0) }
        for (p in RadioEq.PRESETS) row.addView(TextView(a).apply {
            RadioUi.line(this, 14f, Color.WHITE)
            setText(p.label)
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { RadioEq.set(a, p.gains); view.show(p.gains); lit() }
            chips[p] = this
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(6) })
        lit()
        val high = minOf(240, (a.resources.displayMetrics.heightPixels / d).toInt() - 210).coerceAtLeast(120)
        AlertDialog.Builder(a).setTitle(R.string.radio_eq).setView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) })
            addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(high)).apply { setMargins(dp(12), dp(14), dp(12), 0) })
        }).setPositiveButton(R.string.radio_close, null).show()
    }

    /** I canali della stessa emittente. Resta aperta: si passa dall'uno all'altro ascoltando. */
    fun channels(a: Activity, all: List<Station>) {
        if (all.isEmpty()) return
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = RadioStyle.get(a).accent
        class Row(val art: StationArt, val name: TextView, val sub: TextView)
        val list = ListView(a).apply { divider = null; setPadding(0, dp(8), 0, 0); clipToPadding = false }
        val rows = object : BaseAdapter() {
            override fun getCount() = all.size
            override fun getItem(i: Int) = all[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup?): View {
                val view = old ?: LinearLayout(a).apply {
                    val r = Row(StationArt(a), TextView(a).apply { RadioUi.line(this, 17f, Color.WHITE) }, TextView(a).apply { RadioUi.line(this, 13f, RadioUi.MUTED) })
                    tag = r
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(20), dp(8), dp(20), dp(8))
                    addView(r.art, LinearLayout.LayoutParams(dp(46), dp(46)))
                    addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(r.name); addView(r.sub) },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
                }
                val s = all[i]
                val now = Radio.station?.id == s.id && Radio.state != Radio.State.OFF
                val mute = if (now) null else RadioHealth.mutedAt(s)
                (view.tag as Row).run {
                    art.set(s)
                    name.text = s.name
                    name.setTextColor(if (now) accent else Color.WHITE)
                    sub.text = if (now) RadioUi.status(a) else if (mute != null) a.getString(R.string.radio_mute_since, RadioHealth.day(a, mute)) else s.quality
                    for (v in listOf(art, name, sub)) v.alpha = if (mute == null) 1f else 0.45f
                }
                return view
            }
        }
        list.adapter = rows
        list.setOnItemClickListener { _, _, i, _ -> Radio.play(all[i], all) }
        val changed: () -> Unit = { rows.notifyDataSetChanged() }
        Radio.addListener(changed)
        AlertDialog.Builder(a).setTitle(a.getString(R.string.radio_channels, all.size)).setView(list).setPositiveButton(R.string.radio_close, null)
            .setOnDismissListener { Radio.removeListener(changed) }.show()
        list.setSelection(all.indexOfFirst { it.id == Radio.station?.id }.coerceAtLeast(0))
    }

    /** Gli stili, ognuno col suo disegno che si muove. */
    fun chooseStyle(a: Activity) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val now = RadioStyle.get(a)
        val sample = Station("anteprima", "Radio", "")
        val list = ListView(a).apply { divider = null; setPadding(0, dp(8), 0, dp(8)); clipToPadding = false }
        val dialog = AlertDialog.Builder(a).setTitle(R.string.radio_set_tuner).setView(list).setNegativeButton(android.R.string.cancel, null).create()
        list.adapter = object : BaseAdapter() {
            private val views = HashMap<Int, View>() // poche decine: si tengono, ognuna ha il suo disegno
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
            Triple(R.string.radio_bluetooth, RadioBluetooth.enabled(a)) { if (it) bluetooth(a) else RadioBluetooth.choose(a, emptySet()) },
            Triple(R.string.radio_light, RadioLight.enabled(a)) { RadioLight.enable(a, it) },
            Triple(R.string.radio_shift, RadioShift.enabled(a)) { RadioShift.enable(a, it) },
        )
        listening = AlertDialog.Builder(a)
            .setTitle(R.string.radio_listen)
            .setMultiChoiceItems(rows.map { a.getString(it.first) }.toTypedArray(), BooleanArray(rows.size) { rows[it].second }) { _, i, on -> rows[i].third(on) }
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { listening = null }
            .show()
    }
    private var listening: AlertDialog? = null

    private const val BLUETOOTH = 81

    /** Con quale Bluetooth riparte. Da Android 12 prima serve il permesso; senza, non si accende niente. */
    private fun bluetooth(a: Activity) {
        listening?.dismiss()
        if (!RadioBluetooth.allowed(a)) return a.requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), BLUETOOTH)
        val all = RadioBluetooth.paired(a)
        if (all.isEmpty()) { AlertDialog.Builder(a).setTitle(R.string.radio_bluetooth_which).setMessage(R.string.radio_bluetooth_none).setPositiveButton(android.R.string.ok, null).show(); return }
        val chosen = RadioBluetooth.chosen(a)
        val on = BooleanArray(all.size) { all[it].first in chosen }
        AlertDialog.Builder(a).setTitle(R.string.radio_bluetooth_which)
            .setMultiChoiceItems(all.map { it.second }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
            .setPositiveButton(R.string.radio_save) { _, _ -> RadioBluetooth.choose(a, all.filterIndexed { i, _ -> on[i] }.map { it.first }.toSet()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun allowed(a: Activity, code: Int, yes: Boolean) {
        if (code != BLUETOOTH) return
        if (yes) bluetooth(a) else toast(a.getString(R.string.radio_bluetooth_allow))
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

    /** Una radio che manca dall'elenco, col suo indirizzo: se risponde va fra le preferite e suona. */
    fun add(a: Activity, address: String = "", called: String = "") {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun field(hint: Int, type: Int) = EditText(a).apply { setHint(hint); inputType = type; setSingleLine(); imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        val url = field(R.string.radio_add_url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val name = field(R.string.radio_add_name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        url.setText(address)
        name.setText(called)
        val note = TextView(a).apply { textSize = 14f; setTextColor(RadioUi.MUTED); setText(R.string.radio_add_hint); setPadding(dp(4), dp(8), dp(4), 0) }
        val dialog = AlertDialog.Builder(a).setTitle(R.string.radio_add).setView(ScrollView(a).apply {
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(url); addView(name); addView(note) })
        }).setPositiveButton(R.string.radio_add_ok, null).setNegativeButton(android.R.string.cancel, null).show()
        // Messo dopo: la finestra resta aperta finche' non si sa se risponde.
        val go = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        go.setOnClickListener {
            if (url.text.isBlank()) { url.requestFocus(); return@setOnClickListener }
            go.isEnabled = false
            note.setText(R.string.radio_connecting)
            RadioAdd.add(a.applicationContext, url.text.toString(), name.text.toString(), RadioPrefs.country(a)) { s ->
                go.isEnabled = true
                if (s == null) note.setText(R.string.radio_add_none)
                else if (dialog.isShowing && !a.isDestroyed) { dialog.dismiss(); Radio.play(s, RadioPrefs.favorites(a)) }
            }
        }
    }

    /** La stella. Una radio aggiunta a mano, fuori dalle preferite, non sta da nessuna parte: prima si chiede. */
    fun star(a: Activity, s: Station) {
        if (!RadioAdd.mine(s) || !RadioPrefs.isFavorite(a, s)) return RadioPrefs.toggleFavorite(a, s)
        AlertDialog.Builder(a).setTitle(R.string.radio_remove).setMessage(a.getString(R.string.radio_remove_text, s.name))
            .setPositiveButton(R.string.radio_remove) { _, _ -> if (RadioPrefs.isFavorite(a, s)) RadioPrefs.toggleFavorite(a, s) }
            .setNegativeButton(android.R.string.cancel, null).show()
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
