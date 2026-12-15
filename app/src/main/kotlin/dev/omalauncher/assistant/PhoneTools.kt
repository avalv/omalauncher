package dev.omalauncher.assistant

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.Settings
import androidx.annotation.MainThread
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.system.declares
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.Modes
import dev.omalauncher.widgets.runtime.Volume
import org.json.JSONObject
import kotlin.math.roundToInt

@MainThread
internal class PhoneTools(
    private val context: Context,
    private val apps: AndroidAppCatalog,
) {
    private val modes by lazy { Modes(context) }
    private val volume by lazy { Volume(context) }

    fun run(
        name: String,
        a: JSONObject,
    ): String =
        when (name) {
            "set_timer" -> timer(a.optDouble("minutes", 0.0), a.optString("label"))
            "set_alarm" -> alarm(a.optString("time"), a.optString("label"))
            "open_app" -> openApp(a.optString("name"))
            "phone_setting" -> setting(a.optString("setting"), a.optString("value"))
            else -> "error: no tool $name"
        }

    private fun start(intent: Intent): Boolean =
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }

    private fun timer(
        minutes: Double,
        label: String,
    ): String {
        val seconds = (minutes * 60).roundToInt()
        if (seconds <= 0) return "error: how many minutes?"
        if (!context.declares(SET_ALARM)) return "error: this launcher build can't set timers"
        val intent =
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label) }
        return if (start(intent)) "timer set for $seconds s" else "error: no clock app takes timers"
    }

    private fun alarm(
        time: String,
        label: String,
    ): String {
        val m = Regex("""(\d{1,2})[:.](\d{2})""").find(time) ?: return "error: time as HH:MM"
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        if (hour !in 0..23 || minute !in 0..59) return "error: time as HH:MM"
        if (!context.declares(SET_ALARM)) return "error: this launcher build can't set alarms"
        val intent =
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label) }
        return if (start(intent)) "alarm set for %02d:%02d".format(hour, minute) else "error: no clock app takes alarms"
    }

    private fun openApp(name: String): String {
        val want = name.trim().lowercase()
        if (want.isEmpty()) return "error: which app?"
        val all = apps.apps.toList()
        val app =
            all.firstOrNull { it.label.lowercase() == want }
                ?: all.firstOrNull { it.label.lowercase().startsWith(want) }
                ?: all.firstOrNull { want in it.label.lowercase() || it.label.lowercase() in want }
                ?: all.firstOrNull { want.replace(" ", "") in it.component.packageName.lowercase() }
                ?: return "error: no app called $name; the apps: " + all.take(APP_HINTS).joinToString { it.label }
        apps.open(app)
        return "opened ${app.label}"
    }

    private fun setting(
        setting: String,
        value: String,
    ): String {
        val v = value.trim().lowercase()
        val on = v in setOf("on", "true", "1", "вкл", "включи") || (v.toDoubleOrNull() ?: 0.0) > 0
        return when (setting) {
            "flashlight" -> {
                modes.torch(Bool(on))
                "flashlight ${if (on) "on" else "off"}"
            }
            "volume" -> {
                val level = v.removeSuffix("%").toDoubleOrNull()
                when {
                    level != null -> volume.control(Num(level.coerceIn(0.0, 100.0)))
                    v in setOf("up", "louder", "громче") -> volume.control(Str("up"))
                    v in setOf("down", "quieter", "тише") -> volume.control(Str("down"))
                    v in setOf("off", "mute") -> volume.control(Str("mute"))
                    else -> return "error: volume as a percent, up, down or mute"
                }
                "volume ${level?.let { "${it.roundToInt()}%" } ?: v}"
            }
            "do_not_disturb" ->
                if (modes.dnd(Bool(on)) {}) {
                    "do not disturb ${if (on) "on" else "off"}"
                } else {
                    start(Intent("android.settings.ZEN_MODE_SETTINGS"))
                    "opened the Do Not Disturb settings: the launcher needs notification access to switch it itself"
                }
            "wifi" -> panel(Settings.Panel.ACTION_WIFI, "Wi-Fi")
            "bluetooth" -> panel(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth")
            "brightness" -> panel(Settings.ACTION_DISPLAY_SETTINGS, "brightness")
            else -> "error: no setting $setting"
        }
    }

    private fun panel(
        action: String,
        what: String,
    ): String =
        if (start(Intent(action))) {
            "opened the $what panel: Android doesn't let apps switch it themselves, the user taps it"
        } else {
            "error: couldn't open the $what settings"
        }

    private companion object {
        const val SET_ALARM = "com.android.alarm.permission.SET_ALARM"
        const val APP_HINTS = 40
    }
}
