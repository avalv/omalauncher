package dev.omalauncher.hearing

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.WorkerThread

internal object Loaded {
    private const val UNLOAD_MS = 2 * 60 * 1000L

    private class Entry(
        val value: Any,
        val free: () -> Unit,
        var users: Int,
    )

    private val entries = HashMap<String, Entry>()

    private val main = Handler(Looper.getMainLooper())

    @WorkerThread
    fun <T : Any> acquire(
        id: String,
        load: () -> T,
        free: (T) -> Unit,
    ): T =
        synchronized(this) {
            main.removeCallbacksAndMessages(id)
            entries[id]?.let {
                it.users++
                @Suppress("UNCHECKED_CAST")
                return it.value as T
            }
            val t = SystemClock.elapsedRealtime()
            val value = load()
            Log.i("hearing", "$id loaded in ${SystemClock.elapsedRealtime() - t}ms")
            entries[id] = Entry(value, { free(value) }, 1)
            value
        }

    fun release(id: String) {
        synchronized(this) {
            val e = entries[id] ?: return
            if (--e.users > 0) return
            main.postDelayed({ unload(id) }, id, UNLOAD_MS)
        }
    }

    private fun unload(id: String) {
        synchronized(this) {
            val e = entries[id] ?: return
            if (e.users > 0) return
            entries.remove(id)
            e.free()
        }
        Log.i("hearing", "$id unloaded")
    }
}
