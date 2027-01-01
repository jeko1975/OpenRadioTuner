package dev.openradiotuner.radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.session.MediaSessionCompat
import androidx.media.MediaBrowserServiceCompat
import dev.openradiotuner.Diag
import dev.openradiotuner.R

/**
 * Tiene viva la radio con lo schermo spento (servizio in primo piano, con la notifica dei comandi) e la dichiara ad Android
 * Auto come musica: elenco da sfogliare ([Browse]), ricerca, tasti del volante, assistente. Chi suona e' [Radio].
 */
class RadioService : MediaBrowserServiceCompat() {

    private var front = false

    override fun onCreate() {
        super.onCreate()
        current = this
        sessionToken = MediaSessionCompat.Token.fromToken(Radio.token())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Radio.toggle()
            ACTION_NEXT -> Radio.step(1)
            ACTION_PREVIOUS -> Radio.step(-1)
            ACTION_BACK -> Radio.rewind()
            ACTION_LIVE -> Radio.goLive()
            ACTION_SNOOZE -> RadioAlarm.snooze(this)
        }
        // Chiamato con startForegroundService: la notifica va messa comunque, anche se intanto si e' spenta.
        toFront()
        update()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    /** Tolta l'app dalle recenti: se non suona si chiude. */
    override fun onTaskRemoved(rootIntent: Intent?) { if (!Radio.on) Radio.stop("app chiusa") }

    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot? {
        val ok = client in TRUSTED || uid == android.os.Process.myUid() || uid == android.os.Process.SYSTEM_UID
        Diag.log("Radio: $client chiede la sorgente${if (ok) "" else " (rifiutato)"}")
        return if (ok) BrowserRoot(BrowseRules.ROOT, Browse.hints()) else null
    }

    override fun onLoadChildren(parentId: String, result: Result<List<MediaItem>>) {
        result.detach()
        Browse.children(this, parentId) { result.sendResult(it) }
    }

    override fun onSearch(query: String, extras: Bundle?, result: Result<List<MediaItem>>) {
        result.detach()
        Browse.search(this, query) { result.sendResult(it) }
    }

    private fun toFront() {
        if (front) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, notification())
            front = true
        }.onFailure { Diag.error("radio in primo piano", it) }
    }

    private fun update() {
        when (Radio.state) {
            Radio.State.CONNECTING, Radio.State.PLAYING -> {
                toFront()
                getSystemService(NotificationManager::class.java).notify(ID, notification())
            }
            // In pausa la notifica resta, ma si puo' scacciare: non serve piu' tenere vivo il processo, se non si scarica.
            Radio.State.PAUSED, Radio.State.FAILED -> {
                if (front && !Radio.filling) { stopForeground(STOP_FOREGROUND_DETACH); front = false }
                getSystemService(NotificationManager::class.java).notify(ID, notification())
            }
            Radio.State.OFF -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                front = false
                getSystemService(NotificationManager::class.java).cancel(ID)
                stopSelf()
            }
        }
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        fun act(icon: Int, text: String, action: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), text,
            PendingIntent.getService(this, action.hashCode(), Intent(this, RadioService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build()
        val s = Radio.station
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle(Radio.song.ifEmpty { s?.name ?: getString(R.string.app_name) })
            .setContentText(Radio.problem?.let(::getString) ?: if (Radio.song.isEmpty()) "" else s?.name)
            .setLargeIcon(s?.let(Radio::logo))
            .setContentIntent(PendingIntent.getActivity(this, 0, Radio.openPage(this), PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(if (Radio.alarming) act(R.drawable.ic_snooze, getString(R.string.radio_snooze, AlarmRules.SNOOZE_MIN), ACTION_SNOOZE) else act(R.drawable.ic_radio_previous, getString(R.string.radio_previous), ACTION_PREVIOUS))
            .addAction(if (Radio.on) act(R.drawable.ic_radio_pause, getString(R.string.radio_pause), ACTION_TOGGLE) else act(R.drawable.ic_radio_play, getString(R.string.radio_play), ACTION_TOGGLE))
            .addAction(act(R.drawable.ic_radio_next, getString(R.string.radio_next), ACTION_NEXT))
            .apply {
                if (Radio.canRewind) addAction(act(R.drawable.ic_radio_back30, getString(R.string.radio_back30), ACTION_BACK))
                if (Radio.lag() > 0) addAction(act(R.drawable.ic_radio_live, getString(R.string.radio_live), ACTION_LIVE))
            }
            .setStyle(Notification.MediaStyle().setMediaSession(Radio.token()).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    companion object {
        private const val ID = 7330
        private const val CHANNEL = "radio"
        internal const val ACTION_TOGGLE = "dev.openradiotuner.radio.TOGGLE"
        internal const val ACTION_NEXT = "dev.openradiotuner.radio.NEXT"
        internal const val ACTION_PREVIOUS = "dev.openradiotuner.radio.PREVIOUS"
        private const val ACTION_BACK = "dev.openradiotuner.radio.BACK"
        private const val ACTION_LIVE = "dev.openradiotuner.radio.LIVE"
        private const val ACTION_SNOOZE = "dev.openradiotuner.radio.SNOOZE"
        private val TRUSTED = setOf(
            "com.google.android.projection.gearhead", // Android Auto
            "com.google.android.carassistant",
            "com.google.android.googlequicksearchbox", // Assistente
        )
        private var current: RadioService? = null

        internal fun intent(context: Context, action: String) = Intent(context, RadioService::class.java).setAction(action)

        /** Android 12+ puo' rifiutarlo se l'app e' dietro: la radio suona lo stesso finche' il processo vive. */
        internal fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, RadioService::class.java)) }
                .onFailure { Diag.error("avvio del servizio radio", it) }
        }

        internal fun stateChanged() { current?.takeIf { it.front || !Radio.on }?.update() }

        /** Solo il testo della notifica (brano, logo). */
        internal fun refresh() { current?.takeIf { it.front }?.update() }

        internal fun favoritesChanged() { current?.runCatching { notifyChildrenChanged(BrowseRules.ROOT); notifyChildrenChanged(BrowseRules.FAVORITES) } }
    }
}
