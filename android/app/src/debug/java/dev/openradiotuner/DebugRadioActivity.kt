package dev.openradiotuner

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import dev.openradiotuner.radio.Radio
import dev.openradiotuner.radio.RadioDirectory
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.Station

/**
 * Prove della radio, solo debug:
 * `am start --display 0 -n dev.openradiotuner/.DebugRadioActivity --ei giro 60 [--ei da 0] [--ez hls true]` suona una dopo
 * l'altra le stazioni del paese scelto e scrive nel log quali partono e in quanto tempo. `--es nome "deejay"` ne suona una,
 * `--es rotta http://…` prova un indirizzo qualunque, `--es fai pausa|play|avanti|indietro|indietro30|diretta|stato|auto_via|auto_torna|spegni` un comando.
 * `--es fai albero` sfoglia la radio come fa Android Auto (cartelle, loghi, ricerca) e scrive nel log che cosa riceve.
 * `--es stile vinyl` lo stile della pagina, `--ei tiene 40` la memoria in secondi (0 = quella vera),
 * `--ei sveglia 1` la sveglia fra tanti minuti sull'ultima radio (o su `rotta`), `--ei dorme 1` il timer in minuti,
 * `--es altra http://…` fa suonare altro insieme ("" lo ferma).
 */
class DebugRadioActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("nome")?.let { Radio.playNamed(it) }
        intent.getIntExtra("tiene", -1).let { if (it >= 0) Radio.testSpan = it * 1000L }
        if (!intent.hasExtra("sveglia")) intent.getStringExtra("rotta")?.let { Radio.play(Station("prova", "Radio di prova", it, hls = it.endsWith(".m3u8"),
            country = "ZZ", codec = "MP3", bitrate = 128, site = "prova.it")) }
        // Una versione leggera finta della radio di prova.
        intent.getStringExtra("leggera")?.let { u -> dev.openradiotuner.radio.RadioLight.fake(this, u) }
        intent.getStringExtra("altra")?.let { other(it) }
        intent.getIntExtra("dorme", 0).let { if (it > 0) dev.openradiotuner.radio.RadioSleep.start(it) }
        // La sveglia vera, ma col minuto pieno che viene: l'ora si sceglie al minuto.
        if (intent.hasExtra("sveglia")) {
            val t = java.time.ZonedDateTime.now().plusMinutes(intent.getIntExtra("sveglia", 1).toLong())
            val s = intent.getStringExtra("rotta")?.let { Station("prova", "Radio di prova", it) } ?: RadioPrefs.last(this)
            if (s != null) dev.openradiotuner.radio.RadioAlarm.save(this, dev.openradiotuner.radio.AlarmRules.armed(dev.openradiotuner.radio.Alarm(999, t.hour, t.minute, 0, s), java.time.ZonedDateTime.now()))
        }
        when (intent.getStringExtra("fai")) {
            "pausa" -> Radio.pause()
            "play" -> Radio.resume()
            "avanti" -> Radio.step(1)
            "indietro30" -> Radio.rewind()
            "diretta" -> Radio.goLive()
            "stato" -> Radio.debug()
            // Come se Android Auto si scollegasse e tornasse: il DHU non lo fa a comando.
            "auto_via" -> dev.openradiotuner.radio.RadioResume.onConnection(false)
            "auto_torna" -> dev.openradiotuner.radio.RadioResume.onConnection(true)
            // Come se il Bluetooth dell'auto se ne andasse e tornasse.
            "bt_via" -> dev.openradiotuner.radio.RadioResume.onBluetooth(false)
            "bt_torna" -> dev.openradiotuner.radio.RadioResume.onBluetooth(true)
            "cerca_cast" -> dev.openradiotuner.radio.RadioCast.look { Diag.log("Chromecast trovati: $it") }
            "cast" -> dev.openradiotuner.radio.RadioCast.look { l -> l.firstOrNull { it.model == "Prova" }?.let { dev.openradiotuner.radio.RadioCast.quiet(); dev.openradiotuner.radio.RadioCast.open(it) } }
            "qui" -> dev.openradiotuner.radio.RadioCast.leave()
            "indietro" -> Radio.step(-1)
            "prova" -> RadioDirectory.lists(this, RadioPrefs.country(this)) { l -> dev.openradiotuner.radio.RadioCheck.start(this, l?.all.orEmpty().let { a -> intent.getIntExtra("n", 0).let { n -> if (n > 0) a.take(n) else a } }) {} }
            "loghi" -> RadioDirectory.lists(this, RadioPrefs.country(this)) { l ->
                val from = intent.getIntExtra("da", 0)
                l?.all.orEmpty().drop(from).take(intent.getIntExtra("n", 200)).forEach { dev.openradiotuner.radio.Radio.art(it) {} }
            }
            "pagina" -> startActivity(Radio.openPage(this))
            "albero" -> tree(applicationContext)
            // La finestra di Android per mettere il riquadro nella Home.
            "riquadro" -> android.appwidget.AppWidgetManager.getInstance(this).requestPinAppWidget(android.content.ComponentName(this, dev.openradiotuner.radio.RadioWidget::class.java), null, null)
            "sveglie" -> Diag.log("Sveglie: ${dev.openradiotuner.radio.RadioAlarm.all(this)}")
            "ferma" -> dev.openradiotuner.radio.RadioCheck.stop()
            "spegni" -> Radio.stop("prova")
        }
        intent.getStringExtra("stile")?.let { dev.openradiotuner.ui.RadioStyle.set(this, it) }
        val n = intent.getIntExtra("giro", 0)
        val hls = intent.getBooleanExtra("hls", false)
        if (n > 0) RadioDirectory.lists(this, RadioPrefs.country(this)) { l ->
            tour(l?.all.orEmpty().filter { !hls || it.hls }.drop(intent.getIntExtra("da", 0)).take(n))
        }
        finish()
    }

    /** Lo stesso giro di Android Auto: si collega al servizio, apre ogni cartella, legge il logo della prima voce, cerca. */
    private fun tree(c: android.content.Context) {
        lateinit var b: MediaBrowserCompat
        fun logo(i: MediaBrowserCompat.MediaItem?) = i?.description?.iconUri?.let { u ->
            runCatching { c.contentResolver.openInputStream(u)?.use { it.readBytes().size } }.getOrElse { it.toString() }
        }
        fun open(id: String, depth: Int) {
            b.subscribe(id, object : MediaBrowserCompat.SubscriptionCallback() {
                override fun onChildrenLoaded(parent: String, l: MutableList<MediaBrowserCompat.MediaItem>) {
                    b.unsubscribe(parent)
                    val f = l.firstOrNull()
                    kotlin.concurrent.thread {
                        Diag.log("Albero: [$parent] ${l.size} voci, prima «${f?.description?.title}» ${f?.mediaId} suona=${f?.isPlayable} logo=${logo(f)}")
                    }
                    if (depth < 3) l.filter { it.isBrowsable }.take(if (depth == 0) 9 else 3).forEach { open(it.mediaId!!, depth + 1) }
                }
                override fun onError(parent: String) { Diag.log("Albero: [$parent] errore") }
            })
        }
        b = MediaBrowserCompat(c, android.content.ComponentName(c, dev.openradiotuner.radio.RadioService::class.java), object : MediaBrowserCompat.ConnectionCallback() {
            override fun onConnected() {
                open(b.root, 0)
                b.search("deejay", null, object : MediaBrowserCompat.SearchCallback() {
                    override fun onSearchResult(q: String, e: Bundle?, l: MutableList<MediaBrowserCompat.MediaItem>) =
                        Diag.log("Albero: cerca «$q» ${l.size}: ${l.take(3).map { it.description.title }}")
                    override fun onError(q: String, e: Bundle?) = Diag.log("Albero: cerca «$q» errore")
                })
                Handler(Looper.getMainLooper()).postDelayed({ b.disconnect() }, 15_000)
            }
            override fun onConnectionFailed() { Diag.log("Albero: rifiutato") }
        }, null)
        b.connect()
    }

    /** Un lettore che non c'entra con la radio, come se suonasse un'altra app; "" lo ferma. */
    private fun other(url: String) {
        val audio = getSystemService(android.media.AudioManager::class.java)
        val asks = music?.second ?: android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener { }.build()
        music?.first?.release()
        music = null
        if (url.isEmpty()) { audio.abandonAudioFocusRequest(asks); return }
        audio.requestAudioFocus(asks)
        music = android.media.MediaPlayer().apply { setDataSource(url); setOnPreparedListener { it.start(); Diag.log("Radio, prova: suona altro") }; prepareAsync() } to asks
    }

    private fun tour(list: List<Station>) {
        val h = Handler(Looper.getMainLooper())
        var ok = 0
        fun next(i: Int) {
            val s = list.getOrNull(i)
            if (s == null) { Radio.stop("fine giro"); Diag.log("Giro radio: $ok su ${list.size}"); return }
            val t0 = SystemClock.elapsedRealtime()
            Radio.play(s, list)
            fun look() {
                val ms = SystemClock.elapsedRealtime() - t0
                when {
                    Radio.state == Radio.State.PLAYING -> { ok++; Diag.log("Giro radio $i ok ${ms} ms ${s.name}"); h.postDelayed({ next(i + 1) }, 300) }
                    ms > 9_000 || Radio.state != Radio.State.CONNECTING -> { Diag.log("Giro radio $i NO ${s.name} ${s.codec} hls=${s.hls} ${s.url}"); next(i + 1) }
                    else -> h.postDelayed({ look() }, 100)
                }
            }
            h.postDelayed({ look() }, 100)
        }
        next(0)
    }

    private companion object { var music: Pair<android.media.MediaPlayer, android.media.AudioFocusRequest>? = null }
}
