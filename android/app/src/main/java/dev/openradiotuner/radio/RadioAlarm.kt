package dev.openradiotuner.radio

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import dev.openradiotuner.AppPrefs
import dev.openradiotuner.Diag
import dev.openradiotuner.RadioApp
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZonedDateTime

/** Una sveglia. [days]: un bit per giorno, dal lunedi'; 0 = una volta sola, il giorno [date]. */
internal data class Alarm(val id: Int, val hour: Int, val minute: Int, val days: Int, val station: Station, val on: Boolean = true, val date: String = "")

/** Quando suona, senza Android (test: RadioAlarmTest). */
internal object AlarmRules {
    const val EVERY = 127

    fun has(days: Int, day: Int) = days shr day and 1 == 1

    /** La prossima volta dopo [now]; null se e' spenta o se e' gia' passata. L'ora che manca al cambio dell'ora legale slitta avanti. */
    fun next(a: Alarm, now: ZonedDateTime): ZonedDateTime? {
        if (!a.on) return null
        val at = { d: LocalDate -> d.atTime(a.hour, a.minute).atZone(now.zone) }
        if (a.days == 0) return runCatching { at(LocalDate.parse(a.date)) }.getOrNull()?.takeIf { it > now }
        return (0L..7L).map { now.toLocalDate().plusDays(it) }.filter { has(a.days, it.dayOfWeek.value - 1) }.map(at).firstOrNull { it > now }
    }

    fun next(list: List<Alarm>, now: ZonedDateTime): Pair<Alarm, ZonedDateTime>? =
        list.mapNotNull { a -> next(a, now)?.let { a to it } }.minByOrNull { it.second }

    /** Accesa: se e' per una volta sola vale per oggi o, se l'ora e' passata, per domani. */
    fun armed(a: Alarm, now: ZonedDateTime): Alarm {
        if (a.days != 0) return a.copy(on = true, date = "")
        val today = a.copy(on = true, date = now.toLocalDate().toString())
        return if (next(today, now) != null) today else today.copy(date = now.toLocalDate().plusDays(1).toString())
    }

    const val SNOOZE_MIN = 10
    /** Il posticipo e' una sveglia in piu', che nell'elenco non c'e'. */
    const val SNOOZED = -1

    /** Fra dieci minuti, al minuto intero. */
    fun snooze(s: Station, now: ZonedDateTime): Alarm = now.plusMinutes(SNOOZE_MIN.toLong()).let { Alarm(SNOOZED, it.hour, it.minute, 0, s, date = it.toLocalDate().toString()) }

    /** Il volume sale piano, come si sente: dal quasi niente al pieno in [RISE_MS]. */
    fun rise(ms: Long): Float = (ms.toFloat() / RISE_MS).coerceIn(0f, 1f).let { maxOf(0.05f, it * it) }
    const val RISE_MS = 45_000L

    fun write(list: List<Alarm>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("h", it.hour).put("m", it.minute).put("days", it.days).put("on", it.on).put("date", it.date).put("station", it.station.toJson())) }
    }.toString()

    fun read(json: String?): List<Alarm> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            Alarm(o.getInt("id"), o.getInt("h").coerceIn(0, 23), o.getInt("m").coerceIn(0, 59), o.optInt("days") and EVERY,
                Station.fromJson(o.getJSONObject("station")) ?: return@mapNotNull null, o.optBoolean("on"), o.optString("date"))
        }
    }.getOrDefault(emptyList())
}

/**
 * La radio che sveglia. Android la chiama all'ora giusta anche a telefono fermo; suona col volume delle sveglie e, se la
 * stazione non risponde, [Radio] suona un tono dell'app. Ad Android si chiede sempre e solo la prossima.
 */
internal object RadioAlarm {
    const val ACTION = "dev.openradiotuner.ALARM"
    private const val KEY = "radio_alarms"
    private const val KEY_SNOOZE = "radio_alarm_snooze"
    /** Nessuno la ferma: dopo tanto si spegne. */
    const val LASTS_MIN = 60

    fun all(c: Context): List<Alarm> = AlarmRules.read(AppPrefs.prefs(c).getString(KEY, null)).sortedBy { it.hour * 60 + it.minute }

    /** Sveglie precise: da Android 12 serve il permesso, che si da' nelle impostazioni. */
    fun allowed(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun save(c: Context, a: Alarm) = write(c, all(c).filter { it.id != a.id } + a)
    fun delete(c: Context, id: Int) = write(c, all(c).filter { it.id != id })
    fun newId(c: Context) = (all(c).maxOfOrNull { it.id } ?: 0) + 1

    /** Il posticipo che deve ancora suonare. */
    fun snoozed(c: Context): Alarm? = AlarmRules.read(AppPrefs.prefs(c).getString(KEY_SNOOZE, null)).firstOrNull()?.takeIf { AlarmRules.next(it, ZonedDateTime.now()) != null }

    /** «Ancora 10 minuti»: la radio tace e poi risuona. */
    fun snooze(c: Context) {
        val s = Radio.station ?: return
        if (!Radio.alarming) return
        setSnooze(c, AlarmRules.snooze(s, ZonedDateTime.now()))
        Radio.stop("posticipo")
    }

    fun setSnooze(c: Context, a: Alarm?) {
        AppPrefs.prefs(c).edit().putString(KEY_SNOOZE, a?.let { AlarmRules.write(listOf(it)) }).commit()
        schedule(c)
    }

    private fun write(c: Context, list: List<Alarm>) {
        // Subito su disco: se il telefono si spegne la sveglia non si deve perdere.
        AppPrefs.prefs(c).edit().putString(KEY, AlarmRules.write(list)).commit()
        schedule(c)
    }

    /** Dice ad Android la prossima. Da rifare dopo un riavvio, un cambio d'ora o di fuso. */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val next = AlarmRules.next(all(c) + listOfNotNull(snoozed(c)), ZonedDateTime.now())
        val call = PendingIntent.getBroadcast(c, 0, Intent(c, AlarmReceiver::class.java).setAction(ACTION).putExtra("id", next?.first?.id ?: 0),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (next == null || !allowed(c)) { am.cancel(call); return }
        runCatching {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(next.second.toInstant().toEpochMilli(), PendingIntent.getActivity(c, 1, Radio.openPage(c), PendingIntent.FLAG_IMMUTABLE)), call)
            Diag.log("Sveglia: ${next.second}")
        }.onFailure { Diag.error("sveglia", it) }
    }

    fun fire(c: Context, id: Int) {
        val late = AlarmRules.read(AppPrefs.prefs(c).getString(KEY_SNOOZE, null))
        val a = (all(c) + late).firstOrNull { it.id == id && it.on }
        if (a != null) {
            Diag.log("Sveglia: suona ${a.station.name}")
            Radio.play(a.station, RadioPrefs.favorites(c), true)
            RadioSleep.start(LASTS_MIN)
            if (late.isNotEmpty()) AppPrefs.prefs(c).edit().remove(KEY_SNOOZE).apply() // e' questa, o una che viene prima
        }
        schedule(c)
    }
}

/** L'ora della sveglia, e cio' dopo cui va ridetta ad Android. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == RadioAlarm.ACTION) RadioAlarm.fire(c.applicationContext, i.getIntExtra("id", 0)) else RadioAlarm.schedule(c.applicationContext)
    }
}

/** L'audio per la sveglia si chiede da qui: il lettore lo fa da solo soltanto per la musica. Durante una telefonata suona piano. */
internal object AlarmFocus {
    private var asked: AudioFocusRequest? = null
    private val audio get() = RadioApp.instance.getSystemService(AudioManager::class.java)

    fun take() {
        if (asked != null) return
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { f ->
                when (f) {
                    AudioManager.AUDIOFOCUS_LOSS -> Radio.pause(Radio.By.OTHER_APP)
                    AudioManager.AUDIOFOCUS_GAIN -> Radio.fade(1f)
                    else -> Radio.fade(QUIET)
                }
            }.build()
        asked = r
        if (audio.requestAudioFocus(r) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) Radio.fade(QUIET)
    }

    fun drop() { asked?.let { audio.abandonAudioFocusRequest(it) }; asked = null }
    private const val QUIET = 0.15f
}
