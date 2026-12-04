package dev.omalauncher.linux

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import dev.omalauncher.App
import dev.omalauncher.hearing.Tuning
import java.io.File
import kotlinx.coroutines.runBlocking

class AdbBridge : ContentProvider() {
    private val runtime by lazy { (context!!.applicationContext as App).runtime }

    private val shell by lazy { GuestShell(runtime.proot) }

    override fun call(
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle {
        val caller = Binder.getCallingUid()
        if (caller != ADB_SHELL_UID) throw SecurityException("only adb may call this, not uid $caller")
        if (method == "tune") return tune(arg)
        if (method != "exec") throw IllegalArgumentException("unknown method $method; use exec with the command as the argument, or tune")
        val command = requireNotNull(arg) { "exec needs the command as its argument" }
        val timeout = (extras?.getString("timeout")?.toIntOrNull() ?: DEFAULT_TIMEOUT_S).coerceIn(1, MAX_TIMEOUT_S)
        Log.i(TAG, "exec from adb, up to ${timeout}s")
        val result = runBlocking { shell.run(command, timeout, retry = false) }
        return Bundle().apply {
            putInt("code", result.code)
            putString("out", result.out)
            putString("err", result.err)
        }
    }

    private fun tune(arg: String?): Bundle {
        val out =
            when {
                arg.isNullOrBlank() -> Tuning.describe()
                arg == "reset" -> Tuning.reset().let { Tuning.describe() }
                "=" in arg -> Tuning.set(arg.substringBefore('=').trim(), arg.substringAfter('=').trim())
                else -> Tuning.set(arg.trim(), null)
            }
        Log.i(TAG, "tune ${arg ?: ""}")
        return Bundle().apply {
            putInt("code", 0)
            putString("out", out)
        }
    }

    override fun onCreate(): Boolean {
        Tuning.load(File(context!!.filesDir, "hearing-tuning.properties"))
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0

    companion object {
        const val ADB_SHELL_UID = 2000

        private const val DEFAULT_TIMEOUT_S = 60

        private const val MAX_TIMEOUT_S = 600

        private const val TAG = "AdbBridge"
    }
}
