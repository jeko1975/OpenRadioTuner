package dev.openradiotuner.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import dev.openradiotuner.R
import dev.openradiotuner.RadioApp
import dev.openradiotuner.radio.Alarm
import dev.openradiotuner.radio.AlarmRules
import dev.openradiotuner.radio.Group
import dev.openradiotuner.radio.Radio
import dev.openradiotuner.radio.RadioAlarm
import dev.openradiotuner.radio.RadioBackup
import dev.openradiotuner.radio.RadioGroups
import dev.openradiotuner.radio.RadioHistory
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.RadioShortcuts
import dev.openradiotuner.radio.RadioSleep
import dev.openradiotuner.radio.SleepRules
import dev.openradiotuner.radio.Station
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale

/** Le finestre di timer, sveglie, cronologia, gruppi, condivisione e copia delle preferite. */
internal object ExtrasUi {
    private fun toast(text: String) = Toast.makeText(RadioApp.instance, text, Toast.LENGTH_LONG).show()
    private fun menu(a: Activity, title: String, rows: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(a).setTitle(title).setItems(rows.map { it.first }.toTypedArray()) { _, i -> rows[i].second() }
            .setNegativeButton(R.string.radio_close, null).show()
    }

    // ---- timer ----

    fun sleepLabel(a: Activity, off: Int = R.string.radio_sleep): String = RadioSleep.minutes.let { if (it > 0) a.getString(R.string.radio_sleep_left, it) else a.getString(off) }

    fun sleep(a: Activity) = menu(a, sleepLabel(a),
        (if (RadioSleep.minutes > 0) listOf<Pair<String, () -> Unit>>(a.getString(R.string.radio_sleep_off) to { RadioSleep.cancel() }) else emptyList()) +
            SleepRules.CHOICES.map { m -> a.getString(R.string.radio_minutes, m) to { RadioSleep.start(m) } })

    // ---- sveglie ----

    fun alarms(a: Activity) {
        val all = RadioAlarm.all(a)
        val late = RadioAlarm.snoozed(a)
        if (all.isEmpty() && late == null) return edit(a, null)
        menu(a, a.getString(R.string.radio_alarm), listOfNotNull(late?.let { a.getString(R.string.radio_snoozed, time(a, it.hour, it.minute)) to { RadioAlarm.setSnooze(a, null) } }) + all.map { x ->
            val text = listOfNotNull(a.getString(R.string.radio_alarm_off).takeIf { AlarmRules.next(x, ZonedDateTime.now()) == null }, days(a, x.days), x.station.name)
            "${time(a, x.hour, x.minute)}\n${text.joinToString(" · ")}" to { edit(a, x) }
        } + (a.getString(R.string.radio_alarm_new) to { edit(a, null) }))
    }

    /** La sveglia sta suonando. Chiudendo senza scegliere si continua ad ascoltare. */
    fun wake(a: Activity): AlertDialog = AlertDialog.Builder(a).setTitle("${a.getString(R.string.radio_alarm)} · ${Radio.station?.name.orEmpty()}")
        .setItems(arrayOf(a.getString(R.string.radio_snooze, AlarmRules.SNOOZE_MIN), a.getString(R.string.radio_alarm_turn_off), a.getString(R.string.radio_alarm_keep))) { _, i ->
            when (i) { 0 -> RadioAlarm.snooze(a); 1 -> Radio.stop("sveglia spenta"); else -> Radio.keep() }
        }.setOnCancelListener { Radio.keep() }.show()

    private fun time(a: Activity, h: Int, m: Int): String = DateFormat.getTimeFormat(a).format(Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }.time)
    private fun day(i: Int, style: TextStyle) = DayOfWeek.of(i + 1).getDisplayName(style, Locale.getDefault())
    private fun days(a: Activity, d: Int) = when (d) {
        0 -> a.getString(R.string.radio_alarm_once)
        AlarmRules.EVERY -> a.getString(R.string.radio_alarm_every)
        else -> (0..6).filter { AlarmRules.has(d, it) }.joinToString(" ") { day(it, TextStyle.SHORT) }
    }

    fun edit(a: Activity, old: Alarm?, station: Station? = null) {
        val s = old?.station ?: station ?: Radio.station ?: RadioPrefs.last(a) ?: RadioPrefs.favorites(a).firstOrNull() ?: return toast(a.getString(R.string.radio_alarm_no_station))
        if (!RadioAlarm.allowed(a)) return allow(a)
        fun form(x: Alarm) {
            AlertDialog.Builder(a).setTitle(if (old == null) R.string.radio_alarm_new else R.string.radio_alarm)
                .setItems(arrayOf(a.getString(R.string.radio_alarm_time, time(a, x.hour, x.minute)), a.getString(R.string.radio_alarm_days, days(a, x.days)), a.getString(R.string.radio_alarm_station, x.station.name), a.getString(R.string.radio_alarm_note))) { _, i ->
                    when (i) {
                        0 -> pickTime(a, x.hour, x.minute, { form(x) }) { h, m -> form(x.copy(hour = h, minute = m)) }
                        1 -> pickDays(a, x.days, { form(x) }) { form(x.copy(days = it)) }
                        2 -> pickStation(a, x.station, { form(x) }) { form(x.copy(station = it)) }
                        else -> form(x)
                    }
                }
                .setPositiveButton(R.string.radio_save) { _, _ ->
                    val set = AlarmRules.armed(x, ZonedDateTime.now())
                    RadioAlarm.save(a, set)
                    AlarmRules.next(set, ZonedDateTime.now())?.let { toast(a.getString(R.string.radio_alarm_set,
                        DateUtils.formatDateTime(a, it.toInstant().toEpochMilli(), DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR))) }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .apply { if (old != null) setNeutralButton(R.string.radio_more) { _, _ -> more(a, old) } }
                .show()
        }
        if (old != null) return form(old)
        pickTime(a, 7, 0, {}) { h, m -> form(Alarm(RadioAlarm.newId(a), h, m, 0, s)) }
    }

    /** Accendere, spegnere, togliere. */
    private fun more(a: Activity, x: Alarm) {
        val on = AlarmRules.next(x, ZonedDateTime.now()) != null
        menu(a, "${time(a, x.hour, x.minute)} · ${x.station.name}", listOf(
            a.getString(if (on) R.string.radio_alarm_turn_off else R.string.radio_alarm_turn_on) to { RadioAlarm.save(a, if (on) x.copy(on = false) else AlarmRules.armed(x, ZonedDateTime.now())); alarms(a) },
            a.getString(R.string.radio_remove) to { RadioAlarm.delete(a, x.id) }))
    }

    private fun allow(a: Activity) {
        AlertDialog.Builder(a).setTitle(R.string.radio_alarm).setMessage(R.string.radio_alarm_allow)
            .setPositiveButton(R.string.radio_alarm_open) { _, _ ->
                if (Build.VERSION.SDK_INT >= 31) runCatching { a.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${a.packageName}"))) }
                    .onFailure { runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) } }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pickTime(a: Activity, h: Int, m: Int, back: () -> Unit, done: (Int, Int) -> Unit) {
        var chosen = false
        TimePickerDialog(a, { _, hh, mm -> chosen = true; done(hh, mm) }, h, m, DateFormat.is24HourFormat(a)).apply { setOnDismissListener { if (!chosen) back() } }.show()
    }

    private fun pickDays(a: Activity, now: Int, back: () -> Unit, done: (Int) -> Unit) {
        val on = BooleanArray(7) { AlarmRules.has(now, it) }
        AlertDialog.Builder(a).setTitle(a.getString(R.string.radio_alarm_days, "").trim().trimEnd(':', ' '))
            .setMultiChoiceItems(Array(7) { day(it, TextStyle.FULL_STANDALONE) }, on) { _, i, yes -> on[i] = yes }
            .setPositiveButton(android.R.string.ok) { _, _ -> done((0..6).filter { on[it] }.sumOf { 1 shl it }) }
            .setOnCancelListener { back() }.show()
    }

    private fun pickStation(a: Activity, now: Station, back: () -> Unit, done: (Station) -> Unit) {
        val list = (listOfNotNull(now, Radio.station) + RadioPrefs.favorites(a) + RadioHistory.stations(a)).distinctBy { it.id }
        AlertDialog.Builder(a).setTitle(a.getString(R.string.radio_alarm_station, "").trim().trimEnd(':', ' '))
            .setItems(list.map { it.name }.toTypedArray()) { _, i -> done(list[i]) }
            .setOnCancelListener { back() }.show()
    }

    // ---- cronologia ----

    fun songs(a: Activity) {
        val l = RadioHistory.songs(a)
        val today = { t: Long -> if (DateUtils.isToday(t)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_NO_YEAR }
        val b = AlertDialog.Builder(a).setTitle(R.string.radio_songs).setPositiveButton(R.string.radio_close, null)
        if (l.isEmpty()) b.setMessage(R.string.radio_songs_none)
        else b.setItems(l.map { "${it.song}\n${DateUtils.formatDateTime(a, it.at, today(it.at))} · ${it.station}" }.toTypedArray()) { _, i -> song(a, l[i].song) }
        if (l.isNotEmpty() || RadioHistory.stations(a).isNotEmpty()) b.setNeutralButton(R.string.radio_history_clear) { _, _ ->
            AlertDialog.Builder(a).setTitle(R.string.radio_history_clear).setMessage(R.string.radio_history_clear_text)
                .setPositiveButton(R.string.radio_remove) { _, _ -> RadioHistory.clear(a) }.setNegativeButton(android.R.string.cancel, null).show()
        }
        b.show()
    }

    private fun song(a: Activity, s: String) = menu(a, s, listOf(
        a.getString(R.string.radio_song_search) to { look(a, s) },
        a.getString(R.string.radio_song_copy) to { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("song", s)); if (Build.VERSION.SDK_INT < 33) toast(a.getString(R.string.radio_copied)) }))

    /** Col motore di ricerca di chi usa il telefono: parte solo toccandolo. */
    private fun look(a: Activity, s: String) {
        try { a.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, s)) }
        catch (e: ActivityNotFoundException) {
            runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(s)))) }
        }
    }

    // ---- una stazione ----

    /** Tenendola premuta, o «Altro» nel lettore. */
    fun station(a: Activity, s: Station) {
        val song = Radio.song.takeIf { it.isNotEmpty() && Radio.station?.id == s.id && Radio.on }
        menu(a, s.name, listOfNotNull(
            song?.let { a.getString(R.string.radio_song_search) to { look(a, it) } },
            a.getString(R.string.radio_groups) to { groupsOf(a, s) },
            a.getString(R.string.radio_alarm_new) to { edit(a, null, s) },
            a.getString(R.string.radio_share) to { share(a, s) },
            a.getString(R.string.radio_pin) to { if (!RadioShortcuts.pin(a, s)) toast(a.getString(R.string.radio_pin_no)) },
            if (song == null) null else a.getString(R.string.radio_songs) to { songs(a) },
        ))
    }

    private fun share(a: Activity, s: Station) = a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, s.name).putExtra(Intent.EXTRA_TEXT, "${s.name}\n${s.url}"), a.getString(R.string.radio_share)))

    /** In quali gruppi sta; mettendola in un gruppo diventa preferita. */
    private fun groupsOf(a: Activity, s: Station) {
        val all = RadioGroups.all(a)
        if (all.isEmpty()) return name(a, "") { n -> put(a, s, listOf(Group(n, setOf(s.id)))) }
        val on = BooleanArray(all.size) { s.id in all[it].ids }
        fun now() = all.mapIndexed { i, g -> g.copy(ids = if (on[i]) g.ids + s.id else g.ids - s.id) }
        AlertDialog.Builder(a).setTitle(s.name)
            .setMultiChoiceItems(all.map { it.name }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
            .setPositiveButton(R.string.radio_save) { _, _ -> put(a, s, now()) }
            .setNeutralButton(R.string.radio_group_new) { _, _ -> name(a, "") { n -> put(a, s, Group.merge(now(), listOf(Group(n, setOf(s.id))))) } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun put(a: Activity, s: Station, groups: List<Group>) {
        if (groups.any { s.id in it.ids } && !RadioPrefs.isFavorite(a, s)) RadioPrefs.toggleFavorite(a, s)
        RadioGroups.save(a, groups)
    }

    private fun name(a: Activity, now: String, done: (String) -> Unit) {
        val d = a.resources.displayMetrics.density
        val field = EditText(a).apply { setText(now); setHint(R.string.radio_group_name); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(a).setTitle(if (now.isEmpty()) R.string.radio_group_new else R.string.radio_group_rename)
            .setView(FrameLayout(a).apply { setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0); addView(field) })
            .setPositiveButton(R.string.radio_save) { _, _ -> Group.clean(field.text.toString()).let { if (it.isNotEmpty()) done(it) } }
            .setNegativeButton(android.R.string.cancel, null).show()
        field.requestFocus()
    }

    /** Un gruppo tenuto premuto. */
    fun group(a: Activity, name: String) = menu(a, name, listOf(
        a.getString(R.string.radio_group_rename) to { name(a, name) { n ->
            val all = RadioGroups.all(a)
            if (all.none { it.name == n }) RadioGroups.save(a, all.map { if (it.name == name) it.copy(name = n) else it })
        } },
        a.getString(R.string.radio_remove) to {
            AlertDialog.Builder(a).setTitle(R.string.radio_remove).setMessage(a.getString(R.string.radio_group_remove_text, name))
                .setPositiveButton(R.string.radio_remove) { _, _ -> RadioGroups.save(a, RadioGroups.all(a).filter { it.name != name }) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }))

    // ---- copia delle preferite ----

    private const val SAVE_JSON = 71
    private const val SAVE_M3U = 72
    private const val READ = 73

    fun save(a: Activity) = menu(a, a.getString(R.string.radio_backup_save), listOf(
        a.getString(R.string.radio_backup_full) to { ask(a, Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "OpenRadioTuner.json"), SAVE_JSON) },
        a.getString(R.string.radio_backup_m3u) to { ask(a, Intent(Intent.ACTION_CREATE_DOCUMENT).setType("audio/x-mpegurl").putExtra(Intent.EXTRA_TITLE, "OpenRadioTuner.m3u"), SAVE_M3U) }))

    // I tipi degli elenchi di radio cambiano da un telefono all'altro: si lascia scegliere qualunque file e si guarda dentro.
    fun read(a: Activity) = ask(a, Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), READ)

    private fun ask(a: Activity, i: Intent, code: Int) {
        try { @Suppress("DEPRECATION") a.startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code) }
        catch (e: ActivityNotFoundException) { toast(a.getString(R.string.radio_backup_fail)) }
    }

    fun result(a: Activity, code: Int, file: Uri) {
        val app = a.applicationContext
        when (code) {
            SAVE_JSON, SAVE_M3U -> RadioBackup.write(app, file, code == SAVE_M3U) { n -> toast(if (n == null) app.getString(R.string.radio_backup_fail) else app.getString(R.string.radio_backup_saved, n)) }
            READ -> RadioBackup.read(app, file) { n -> toast(if (n == null) app.getString(R.string.radio_backup_bad) else app.getString(R.string.radio_backup_got, n.first, n.second)) }
        }
    }
}
