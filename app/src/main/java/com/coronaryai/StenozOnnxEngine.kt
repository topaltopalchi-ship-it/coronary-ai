package com.coronaryai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local ONNX inference wrapper for the two public Stenoz research models.
 * Input: grayscale, min-max normalized, reflect-padded, H/W divisible by 16.
 * No patient identifiers are accepted or stored by this class.
 */
class StenozOnnxEngine(
    private val stenosisModelPath: String,
    private val vesselModelPath: String
) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions()
    private val stenosisSession = environment.createSession(stenosisModelPath, options)
    private val vesselSession = try {
        environment.createSession(vesselModelPath, options)
    } catch (error: Exception) {
        // Do not leak the first native session if the second model cannot load.
        stenosisSession.close()
        options.close()
        throw error
    }
    private val closed = AtomicBoolean(false)

    data class ProbabilityMap(
        val height: Int,
        val width: Int,
        val probabilities: FloatArray
    )

    data class FrameAnalysis(
        val stenosis: ProbabilityMap,
        val vessels: ProbabilityMap
    )

    /** Analyze one frame independently; no patient identity is used. */
    fun analyzeFrame(bitmap: android.graphics.Bitmap): FrameAnalysis {
        check(!closed.get()) { "Inference engine is already closed." }
        val prepared = StenozPreprocessor.prepare(bitmap)
        val stenosisPadded = detectStenosis(
            prepared.values, prepared.paddedHeight, prepared.paddedWidth
        )
        val vesselsPadded = segmentVessels(
            prepared.values, prepared.paddedHeight, prepared.paddedWidth
        )
        val stenosis = StenozPreprocessor.cropToOriginal(stenosisPadded.probabilities, prepared)
        val vessels = StenozPreprocessor.cropToOriginal(vesselsPadded.probabilities, prepared)
        return FrameAnalysis(
            stenosis = ProbabilityMap(prepared.originalHeight, prepared.originalWidth, stenosis),
            vessels = ProbabilityMap(prepared.originalHeight, prepared.originalWidth, vessels)
        )
    }

    fun detectStenosis(normalizedPaddedGray: FloatArray, height: Int, width: Int): ProbabilityMap =
        run(stenosisSession, normalizedPaddedGray, height, width)

    fun segmentVessels(normalizedPaddedGray: FloatArray, height: Int, width: Int): ProbabilityMap =
        run(vesselSession, normalizedPaddedGray, height, width)

    private fun run(
        session: OrtSession,
        input: FloatArray,
        height: Int,
        width: Int
    ): ProbabilityMap {
        check(!closed.get()) { "Inference engine is already closed." }
        require(height > 0 && width > 0 && height % 16 == 0 && width % 16 == 0) {
            "Image dimensions must be positive multiples of 16."
        }
        require(input.size == height * width) {
            "Input pixel count does not match image dimensions."
        }

        val tensor = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(1L, 1L, height.toLong(), width.toLong())
        )
        tensor.use {
            session.run(mapOf("grayscale_normalized" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val logits = result[0].value as Array<Array<Array<FloatArray>>>
                require(logits.size == 1 && logits[0].size == 1 &&
                    logits[0][0].size == height &&
                    logits[0][0].all { it.size == width }) {
                    "Unexpected ONNX output shape; expected [1, 1, $height, $width]."
                }
                val rowData = logits[0][0]
                val probabilities = FloatArray(height * width)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val value = rowData[y][x].toDouble()
                        probabilities[y * width + x] =
                            (1.0 / (1.0 + kotlin.math.exp(-value))).toFloat()
                    }
                }
                return ProbabilityMap(height, width, probabilities)
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            stenosisSession.close()
            vesselSession.close()
            options.close()
        }
    }
}
