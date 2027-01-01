package dev.openradiotuner

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.annotation.StringRes
import androidx.car.app.connection.CarConnection
import dev.openradiotuner.radio.RadioAlarm
import dev.openradiotuner.radio.RadioResume

class RadioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        // La radio si ferma con l'auto e, se si vuole, riparte: serve sapere quando Android Auto e' collegato.
        runCatching {
            CarConnection(this).type.observeForever { t ->
                RadioResume.onConnection(t == CarConnection.CONNECTION_TYPE_PROJECTION || t == CarConnection.CONNECTION_TYPE_NATIVE)
            }
        }.onFailure { Diag.error("stato di Android Auto", it) }
        RadioAlarm.schedule(this)
        dev.openradiotuner.radio.RadioWidget.refresh() // il riquadro puo' mostrare ancora la volta prima
    }

    companion object {
        lateinit var instance: RadioApp
            private set
    }
}

/** Testo tradotto. */
fun tr(@StringRes id: Int, vararg args: Any): String =
    if (args.isEmpty()) RadioApp.instance.getString(id) else RadioApp.instance.getString(id, *args)

object AppPrefs {
    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("radio", Context.MODE_PRIVATE)
}

/** Registro, in logcat: `adb logcat -s OpenRadioTuner`. */
object Diag {
    private const val TAG = "OpenRadioTuner"
    fun log(msg: String) { Log.i(TAG, msg) }
    fun error(what: String, t: Throwable) { Log.e(TAG, "ERRORE $what", t) }
}
