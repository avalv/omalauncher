package dev.omalauncher.assistant

import android.content.Context
import android.util.Log
import androidx.annotation.WorkerThread
import dev.omalauncher.voice.ModelFiles
import dev.omalauncher.voice.ModelFiles.Part
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

internal object PhoneModel {
    const val NAME = "Qwen3.5 4B"

    private const val HF = "https://huggingface.co/unsloth"
    private const val MAIN = "Qwen3.5-4B-Q4_K_M.gguf"
    private const val DRAFT = "Qwen3.5-0.8B-Q4_K_M.gguf"

    val files =
        ModelFiles(
            "phone-model",
            "phone-model",
            listOf(
                Part(MAIN, "$HF/Qwen3.5-4B-GGUF/resolve/main/$MAIN", 2_740_937_888, "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"),
                Part(DRAFT, "$HF/Qwen3.5-0.8B-GGUF/resolve/main/$DRAFT", 532_517_120, "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"),
            ),
            pref = "phone-model",
        )

    fun ready(context: Context) = files.used(context) && binary(context).canExecute()

    private fun binary(
        context: Context,
        gpu: Boolean = false,
    ) = File(context.applicationInfo.nativeLibraryDir, if (gpu) "libllama-server-gpu.so" else "libllama-server.so")

    class Server(
        val port: Int,
        private val process: Process,
    ) {
        val alive get() = process.isAlive

        fun stop() {
            process.destroy()
        }

        fun url(path: String) = URL("http://127.0.0.1:$port$path")
    }

    @WorkerThread
    fun start(context: Context): Server? = start(context, gpu = true) ?: start(context, gpu = false)

    @WorkerThread
    private fun start(
        context: Context,
        gpu: Boolean,
    ): Server? {
        if (!binary(context, gpu).canExecute()) return null
        val dir = files.dir(context)
        val slots = File(context.noBackupFilesDir, "phone-model-slots").apply { mkdirs() }
        val port = ServerSocket(0).use { it.localPort }
        val cmd =
            listOf(
                binary(context, gpu).path,
                "-m", File(dir, MAIN).path,
                "-md", File(dir, DRAFT).path,
                "--draft-max", "8",
                "--host", "127.0.0.1",
                "--port", port.toString(),
                "--jinja",
                "-c", "8192",
                "-t", THREADS.toString(),
                "-np", "1",
                "--slot-save-path", slots.path + "/",
                "--no-webui",
            ) + if (gpu) listOf("-ngl", "99", "-ngld", "99") else emptyList()
        val p =
            runCatching { ProcessBuilder(cmd).redirectErrorStream(true).start() }.getOrElse {
                Log.w(TAG, "llama-server didn't start", it)
                return null
            }
        Thread({ runCatching { p.inputStream.bufferedReader().forEachLine { if (it.contains("error", true) || it.contains("loaded", true)) Log.i(TAG, it) } } }, "phone-model-log")
            .apply { isDaemon = true }.start()
        val server = Server(port, p)
        val until = System.currentTimeMillis() + LOAD_MS
        while (System.currentTimeMillis() < until && p.isAlive) {
            val ok = runCatching { (server.url("/health").openConnection() as HttpURLConnection).run { connectTimeout = 500; readTimeout = 500; responseCode == 200 } }.getOrDefault(false)
            if (ok) {
                restore(server)
                return server
            }
            Thread.sleep(250)
        }
        Log.w(TAG, "llama-server didn't come up" + if (gpu) " on the GPU" else "")
        p.destroy()
        return null
    }

    @WorkerThread
    private fun restore(server: Server) {
        runCatching { post(server, "/slots/0?action=restore", JSONObject().put("filename", WARM)) }
    }

    @WorkerThread
    fun save(server: Server) {
        runCatching { post(server, "/slots/0?action=save", JSONObject().put("filename", WARM)) }
    }

    @WorkerThread
    private fun post(
        server: Server,
        path: String,
        body: JSONObject,
    ): String {
        val c = server.url(path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private const val TAG = "phone-model"
    private const val THREADS = 8
    private const val LOAD_MS = 60_000L
    private const val WARM = "warm.bin"
}
