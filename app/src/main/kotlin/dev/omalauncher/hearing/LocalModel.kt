package dev.omalauncher.hearing

import android.content.Context
import androidx.annotation.WorkerThread
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.omalauncher.voice.ModelFiles
import dev.omalauncher.voice.ModelFiles.Part
import dev.omalauncher.voice.ParakeetModel
import java.io.File

internal class LocalModel(
    val id: String,
    val name: String,
    val files: ModelFiles,
    val languages: Set<String>,
    private val folder: String,
    private val vad: String,
    private val config: (dir: File, threads: Int) -> OfflineModelConfig,
) {
    fun model(
        context: Context,
        threads: Int,
    ) = config(File(files.dir(context), folder), threads)

    fun vad(context: Context) = File(files.dir(context), vad).path

    fun ready(context: Context) = files.used(context)

    @WorkerThread
    fun acquire(context: Context): OfflineRecognizer = Loaded.acquire(id, { OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = model(context, THREADS))) }, OfflineRecognizer::release)

    fun release() = Loaded.release(id)

    companion object {
        private const val THREADS = 4

        private const val SILERO_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

        private const val SILERO_SHA = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

        private const val SILERO_SIZE = 643_854L

        val PARAKEET =
            LocalModel(
                "parakeet",
                "Parakeet",
                ParakeetModel.files,
                setOf("bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "sk", "sl", "es", "sv", "ru", "uk"),
                ParakeetModel.MODEL,
                ParakeetModel.VAD,
            ) { dir, threads ->
                OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(encoder = "$dir/encoder.int8.onnx", decoder = "$dir/decoder.int8.onnx", joiner = "$dir/joiner.int8.onnx"),
                    tokens = "$dir/tokens.txt",
                    modelType = "nemo_transducer",
                    numThreads = threads,
                )
            }

        private const val SENSE_VOICE_DIR = "sense-voice-2024-07-17-int8"

        private const val SENSE_VOICE_HF = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main"

        val SENSE_VOICE =
            LocalModel(
                "sensevoice",
                "SenseVoice",
                ModelFiles(
                    "sensevoice",
                    "sensevoice",
                    listOf(
                        Part("$SENSE_VOICE_DIR/model.int8.onnx", "$SENSE_VOICE_HF/model.int8.onnx", 239_233_841, "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
                        Part("$SENSE_VOICE_DIR/tokens.txt", "$SENSE_VOICE_HF/tokens.txt", 315_894, "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
                        Part(ParakeetModel.VAD, SILERO_URL, SILERO_SIZE, SILERO_SHA),
                    ),
                    pref = "sensevoice",
                ),
                setOf("zh", "yue", "en", "ja", "ko"),
                SENSE_VOICE_DIR,
                ParakeetModel.VAD,
            ) { dir, threads ->
                OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(model = "$dir/model.int8.onnx", language = "", useInverseTextNormalization = true),
                    tokens = "$dir/tokens.txt",
                    numThreads = threads,
                )
            }

        val ALL = listOf(PARAKEET, SENSE_VOICE)

        fun cover(
            ready: List<LocalModel>,
            asked: List<String>,
            canTellApart: Boolean,
        ): List<LocalModel>? {
            ready.firstOrNull { m -> asked.all { it in m.languages } }?.let { return listOf(it) }
            if (!canTellApart) return null
            return asked.map { l -> ready.firstOrNull { l in it.languages } ?: return null }.distinct()
        }
    }
}
