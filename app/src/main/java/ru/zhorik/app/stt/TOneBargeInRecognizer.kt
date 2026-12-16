package ru.zhorik.app.stt

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineToneCtcModelConfig
import java.io.File

/**
 * Streaming Russian T-one recognizer. The published T-one model expects 8 kHz input.
 * The microphone pipeline resamples the 16 kHz AudioRecord stream before passing it here.
 */
class TOneBargeInRecognizer(
    modelFile: File,
    tokensFile: File,
) : AutoCloseable {
    private val recognizer: OnlineRecognizer
    private var stream: com.k2fsa.sherpa.onnx.OnlineStream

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

    /** Accepts normalized mono float PCM in [-1, 1] at 8 kHz. */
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

    /** Starts a clean utterance after a rejected TTS echo. */
    @Synchronized
    fun reset() {
        stream.release()
        stream = recognizer.createStream()
    }

    @Synchronized
    override fun close() {
        stream.release()
        recognizer.release()
    }

    companion object {
        const val INPUT_SAMPLE_RATE = 8_000
    }
}
