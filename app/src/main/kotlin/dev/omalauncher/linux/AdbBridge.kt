package dev.omalauncher.linux

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import dev.omalauncher.App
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
        if (method != "exec") throw IllegalArgumentException("unknown method $method; use exec with the command as the argument")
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

    override fun onCreate() = true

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
