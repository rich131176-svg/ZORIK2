package ru.zhorik.app.stt

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineToneCtcModelConfig
import java.io.File

/**
 * Streaming Russian T-one recognizer. Model files are supplied by the caller;
 * this class never silently downloads a 138 MB model or falls back to a network API.
 */
class TOneBargeInRecognizer(
    modelFile: File,
    tokensFile: File,
) : AutoCloseable {
    private val recognizer: OnlineRecognizer
    private val stream: com.k2fsa.sherpa.onnx.OnlineStream

    init {
        require(modelFile.isFile && modelFile.length() > 0L) { "T-one model file is missing." }
        require(tokensFile.isFile && tokensFile.length() > 0L) { "T-one tokens file are missing." }

        recognizer = OnlineRecognizer(
            config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = INPUT_SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    toneCtc = OnlineToneCtcModelConfig(model = modelFile.absolutePath),
                    tokens = tokensFile.absolutePath,
                    numThreads = 2,
                    provider = "cpu",
                ),
                enableEndpoint = false,
                decodingMethod = "greedy_search",
            ),
        )
        stream = recognizer.createStream()
    }

    /** Accepts normalized mono float PCM in [-1, 1] at 16 kHz. */
    @Synchronized
    fun accept(samples: FloatArray): String {
        if (samples.isEmpty()) return recognizer.getResult(stream).text
        stream.acceptWaveform(samples, INPUT_SAMPLE_RATE)
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        return recognizer.getResult(stream).text
    }

    @Synchronized
    fun finish(): String {
        stream.inputFinished()
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        return recognizer.getResult(stream).text
    }

    @Synchronized
    override fun close() {
        stream.release()
        recognizer.release()
    }

    companion object {
        const val INPUT_SAMPLE_RATE = 16_000
    }
}
