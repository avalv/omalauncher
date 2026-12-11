package dev.omalauncher.hearing

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.WorkerThread
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserDpdfNetModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiserConfig
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.voice.ModelFiles
import dev.omalauncher.voice.ModelFiles.Part
import java.io.File

internal object Denoise {
    private const val TAG = "hearing"

    private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models"

    private class Kind(
        val file: String,
        val files: ModelFiles,
        val config: (String) -> OfflineSpeechDenoiserModelConfig,
    )

    private val kinds =
        mapOf(
            1 to
                Kind(
                    "gtcrn_simple.onnx",
                    ModelFiles("denoise-gtcrn", "denoise-gtcrn", listOf(Part("gtcrn_simple.onnx", "$URL/gtcrn_simple.onnx", 535_638, "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534")), "denoise-gtcrn"),
                ) { path -> OfflineSpeechDenoiserModelConfig(gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = path), numThreads = 1) },
            2 to
                Kind(
                    "dpdfnet2.onnx",
                    ModelFiles("denoise-dpdfnet2", "denoise-dpdfnet2", listOf(Part("dpdfnet2.onnx", "$URL/dpdfnet2.onnx", 10_249_356, "ce35d6025fc71df0ef10d1540e1b7916837bbfe5f6896deb744508d2cad487a9")), "denoise-dpdfnet2"),
                ) { path -> OfflineSpeechDenoiserModelConfig(dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(model = path), numThreads = 1) },
        )

    @WorkerThread
    fun open(context: Context): Stream? {
        val kind = kinds[Tuning.TURNS_DENOISE.int] ?: return null
        if (!kind.files.downloaded(context)) {
            Log.i(TAG, "${kind.file} isn't downloaded yet, downloading it; listening without cleaning the sound this time")
            Handler(Looper.getMainLooper()).post { kind.files.download(context) }
            return null
        }
        val path = File(kind.files.dir(context), kind.file).path
        return Stream(OnlineSpeechDenoiser(null, OnlineSpeechDenoiserConfig(model = kind.config(path))), kind.file)
    }

    class Stream(
        private val denoiser: OnlineSpeechDenoiser,
        private val name: String,
    ) {
        private var spare = FloatArray(0)

        private var heard = 0L

        private var spentNs = 0L

        @WorkerThread
        fun clean(samples: FloatArray): List<FloatArray> {
            val t = System.nanoTime()
            val out = denoiser.run(samples, AudioBus.RATE).samples
            spentNs += System.nanoTime() - t
            heard += samples.size
            if (heard >= AudioBus.RATE * 30L) {
                Log.i(TAG, "$name cleaned 30 s of sound in ${spentNs / 1_000_000} ms")
                heard = 0
                spentNs = 0
            }
            spare = if (spare.isEmpty()) out else spare + out
            val frames = ArrayList<FloatArray>()
            var at = 0
            while (spare.size - at >= AudioBus.FRAME) {
                frames += spare.copyOfRange(at, at + AudioBus.FRAME)
                at += AudioBus.FRAME
            }
            spare = spare.copyOfRange(at, spare.size)
            return frames
        }

        fun release() = denoiser.release()
    }
}
