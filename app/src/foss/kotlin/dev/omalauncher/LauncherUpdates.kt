package dev.omalauncher

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.net.httpGet
import dev.omalauncher.system.installerOf
import dev.omalauncher.system.openUrl
import dev.omalauncher.system.registerNotExported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest

/** An install an F-Droid client made never asks GitHub: F-Droid ships each release some days later and updates it itself. */
class LauncherUpdates(
    private val context: Context,
) {
    private val fromFdroid = installerOf(context) in FDROID_CLIENTS
    private val scope = MainScope()
    private var checkedAt = 0L

    private var release: Release? = null

    var available by mutableStateOf(false)
        private set

    var checking by mutableStateOf(false)
        private set

    var failed by mutableStateOf(false)
        private set

    var version by mutableStateOf<String?>(null)
        private set

    init {
        context.registerNotExported(IntentFilter(INSTALLED)) { intent ->
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    @Suppress("DEPRECATION")
                    (intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                PackageInstaller.STATUS_SUCCESS -> {}
                else -> {
                    Log.w(TAG, "install failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    failed = true
                }
            }
        }
    }

    fun check(force: Boolean = false) {
        if (fromFdroid || checking) return
        if (!force && System.currentTimeMillis() - checkedAt < CHECK_EVERY) return
        checking = true
        scope.launch {
            try {
                val json = withContext(Dispatchers.IO) { String(httpGet(RELEASES)) }
                val newer = newerRelease(json, BuildConfig.VERSION_NAME)
                release = newer
                version = newer?.version
                available = newer != null
                checkedAt = System.currentTimeMillis()
            } catch (e: Exception) {
                Log.w(TAG, "checking GitHub for a release failed", e)
            } finally {
                checking = false
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun start(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        val release = release ?: return
        if (release.apk == null || release.sums == null) {
            if (!context.openUrl(release.page)) Log.w(TAG, "no app opens ${release.page}")
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            context.startActivity(settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        failed = false
        checking = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { install(download(release.apk, release.sums)) }
            } catch (e: Exception) {
                Log.w(TAG, "updating to ${release.version} failed", e)
                failed = true
            } finally {
                checking = false
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun onResult(resultCode: Int) {}

    private fun download(
        apk: String,
        sums: String,
    ): File {
        val bytes = httpGet(apk, readTimeout = 120_000)
        val expected = String(httpGet(sums)).trim().substringBefore(' ').lowercase()
        val had = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(had == expected) { "the APK's SHA-256 is $had, the release says $expected" }
        return File(context.cacheDir, "update.apk").also { it.writeBytes(bytes) }
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params =
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("launcher.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val done = PendingIntent.getBroadcast(context, id, Intent(INSTALLED).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(done.intentSender)
        }
        apk.delete()
    }

    data class Release(
        val version: String,
        val page: String,
        val apk: String?,
        val sums: String?,
    )

    internal companion object {
        const val TAG = "LauncherUpdates"
        const val RELEASES = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=20"
        const val CHECK_EVERY = 60 * 60_000L
        private const val INSTALLED = "dev.omalauncher.UPDATE_INSTALLED"

        val FDROID_CLIENTS = setOf("org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid")

        private val TAG_VERSION = Regex("""v?(\d+(?:\.\d+)*)(?:-[a-z]+\.(\d+))?""")

        /** GitHub releases also hold drafts, pre-releases and tags that aren't the app's, like mesa-zink-…; the app's are like v1.5.0 or 1.5.0-avalv.2. */
        fun newerRelease(
            json: String,
            current: String,
        ): Release? {
            val releases = JSONArray(json)
            val found =
                (0 until releases.length()).mapNotNull { i ->
                    val r = releases.getJSONObject(i)
                    if (r.optBoolean("draft") || r.optBoolean("prerelease")) return@mapNotNull null
                    val tag = r.optString("tag_name").takeIf { TAG_VERSION.matches(it) } ?: return@mapNotNull null
                    val assets = r.optJSONArray("assets") ?: JSONArray()
                    val urls = (0 until assets.length()).map { assets.getJSONObject(it) }.associate { it.optString("name") to it.optString("browser_download_url") }
                    val apk = urls.keys.firstOrNull { it.endsWith(".apk") }
                    Release(tag.removePrefix("v"), r.optString("html_url"), apk?.let(urls::get), apk?.let { urls["$it.sha256"] })
                }
            return found.filter { compareVersions(it.version, current) > 0 }.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        }

        fun compareVersions(
            a: String,
            b: String,
        ): Int {
            val x = key(a)
            val y = key(b)
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }

        private fun key(version: String): List<Int> {
            val m = TAG_VERSION.matchEntire(version) ?: return version.split('.').map { it.toIntOrNull() ?: 0 }
            val numbers = m.groupValues[1].split('.').map { it.toInt() }
            return numbers + List((3 - numbers.size).coerceAtLeast(0)) { 0 } + (m.groupValues[2].toIntOrNull() ?: 0)
        }
    }
}
