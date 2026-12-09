package dev.omalauncher.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import dev.omalauncher.linux.Proot
import dev.omalauncher.wayland.GuestImages
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

class PhotoTaker(
    private val activity: ComponentActivity,
    proot: () -> Proot,
) {
    private val dir by lazy { File(proot().home, ".cache/omalauncher/widget-photos") }

    private val guestPath: (File) -> String? = { proot().guestPath(it) }

    private val gallery by lazy { GuestImages(activity, dir, guestPath, prefix = "picked") }

    private var waiting: ((String?) -> Unit)? = null

    private var shot: File? = null

    private val camera = activity.registerForActivityResult(ActivityResultContracts.TakePicture()) { taken -> tookPhoto(taken) }

    private val picker = activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> picked(uri) }

    fun take(
        fromGallery: Boolean,
        done: (String?) -> Unit,
    ) {
        waiting?.invoke(null)
        waiting = done
        if (fromGallery) {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            return
        }
        dir.mkdirs()
        val file = File(dir, "photo-${LocalDateTime.now().format(NAME_TIME)}.jpg")
        shot = file
        camera.launch(FileProvider.getUriForFile(activity, "${activity.packageName}.files", file))
    }

    private fun tookPhoto(taken: Boolean) {
        val file = shot
        shot = null
        val ok = taken && file != null && file.length() > 0
        if (!ok) file?.delete()
        finish(if (ok) file?.let(guestPath) else null)
    }

    private fun picked(uri: Uri?) {
        if (uri == null) return finish(null)
        thread(name = "widget-photo", isDaemon = true) {
            val path = gallery.save(uri)?.let(guestPath)
            activity.runOnUiThread { finish(path) }
        }
    }

    private fun finish(path: String?) {
        val done = waiting
        waiting = null
        if (path != null) keepNewest()
        done?.invoke(path)
    }

    private fun keepNewest() {
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
    }

    companion object {
        const val KEEP = 20

        private val NAME_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
