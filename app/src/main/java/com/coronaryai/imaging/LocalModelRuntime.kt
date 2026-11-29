package com.coronaryai.imaging

import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

data class FrameProvenance(
    val sourceId: String, val frameIndex: Long, val timestampMillis: Long?,
    val sourceKind: String, val originalWidth: Int, val originalHeight: Int,
    val rotationDegrees: Int
)
data class ModelTensor(
    val width: Int, val height: Int,
    val rgb: FloatArray,
    val provenance: FrameProvenance
)
data class LocalModelDescriptor(
    val modelId: String, val version: String, val filePath: String, val sha256: String,
    val inputWidth: Int, val inputHeight: Int, val outputLabels: List<String>
) {
    init {
        require(modelId.isNotBlank() && version.isNotBlank() && filePath.isNotBlank())
        require(sha256.matches(Regex("^[a-fA-F0-9]{64}$")))
        require(inputWidth in 16..2048 && inputHeight in 16..2048)
        require(outputLabels.isNotEmpty() && outputLabels.all { it.isNotBlank() })
        require(outputLabels.distinct().size == outputLabels.size)
    }
}
data class VerifiedLocalModel(
    val descriptor: LocalModelDescriptor, val file: File,
    val verifiedSha256: String, val fileSizeBytes: Long
)
sealed class ModelVerificationResult {
    data class Verified(val model: VerifiedLocalModel) : ModelVerificationResult()
    data class Rejected(val reason: String) : ModelVerificationResult()
}
object LocalModelArtifactVerifier {
    const val DEFAULT_MAX_MODEL_BYTES = 512L * 1024L * 1024L
    fun verify(descriptor: LocalModelDescriptor, maxBytes: Long = DEFAULT_MAX_MODEL_BYTES): ModelVerificationResult {
        if (maxBytes <= 0L) return ModelVerificationResult.Rejected("Invalid model size limit")
        val file = try { File(descriptor.filePath).canonicalFile } catch (_: Exception) {
            return ModelVerificationResult.Rejected("Invalid model path")
        }
        if (!file.isFile) return ModelVerificationResult.Rejected("Model file is missing")
        val size = file.length()
        if (size <= 0L || size > maxBytes) return ModelVerificationResult.Rejected("Model file size is invalid")
        val digest = try { sha256(file) } catch (_: Exception) {
            return ModelVerificationResult.Rejected("Model file cannot be read")
        }
        if (!digest.equals(descriptor.sha256, ignoreCase = true))
            return ModelVerificationResult.Rejected("Model SHA-256 mismatch")
        return ModelVerificationResult.Verified(VerifiedLocalModel(descriptor, file, digest, size))
    }
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) { val count = input.read(bytes); if (count < 0) break; digest.update(bytes, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
interface LocalInferenceEngine : AutoCloseable {
    fun load(model: VerifiedLocalModel)
    fun run(input: ModelTensor): FloatArray
    override fun close()
}
enum class LocalRuntimeState { UNLOADED, LOADED, CLOSED }
enum class LocalInferenceStatus { OUTPUT_AVAILABLE, INVALID_OUTPUT, MODEL_NOT_LOADED }
data class LocalInferenceResult(
    val status: LocalInferenceStatus, val modelId: String?, val modelVersion: String?,
    val scores: Map<String, Float>, val provenance: FrameProvenance,
    val error: String? = null, val researchOnly: Boolean = true,
    val clinicalInterpretationAllowed: Boolean = false
)
class LocalModelRuntime(private val engine: LocalInferenceEngine) : AutoCloseable {
    private var state = LocalRuntimeState.UNLOADED
    private var loaded: VerifiedLocalModel? = null
    @Synchronized fun state(): LocalRuntimeState = state
    @Synchronized fun load(descriptor: LocalModelDescriptor): ModelVerificationResult {
        check(state != LocalRuntimeState.CLOSED) { "Runtime is closed" }
        val result = LocalModelArtifactVerifier.verify(descriptor)
        if (result !is ModelVerificationResult.Verified) return result
        try {
            if (state == LocalRuntimeState.LOADED) engine.close()
            engine.load(result.model)
            loaded = result.model
            state = LocalRuntimeState.LOADED
            return result
        } catch (failure: Exception) {
            try { engine.close() } catch (_: Exception) {}
            loaded = null
            state = LocalRuntimeState.UNLOADED
            return ModelVerificationResult.Rejected("Engine load failed: " + (failure.message ?: "unknown"))
        }
    }
    @Synchronized fun infer(input: ModelTensor): LocalInferenceResult {
        val model = loaded
        if (state != LocalRuntimeState.LOADED || model == null)
            return LocalInferenceResult(LocalInferenceStatus.MODEL_NOT_LOADED, null, null, emptyMap(),
                input.provenance, "No local model is loaded")
        val d = model.descriptor
        val expected = d.inputWidth.toLong() * d.inputHeight * 3L
        if (input.width != d.inputWidth || input.height != d.inputHeight ||
            input.rgb.size.toLong() != expected || input.rgb.any { !it.isFinite() || it !in 0f..1f })
            return LocalInferenceResult(LocalInferenceStatus.INVALID_OUTPUT, d.modelId, d.version,
                emptyMap(), input.provenance, "Input tensor does not match model contract")
        return try {
            val values = engine.run(input)
            if (values.size != d.outputLabels.size || values.any { !it.isFinite() || it !in 0f..1f })
                LocalInferenceResult(LocalInferenceStatus.INVALID_OUTPUT, d.modelId, d.version,
                    emptyMap(), input.provenance, "Model output violates score contract")
            else LocalInferenceResult(LocalInferenceStatus.OUTPUT_AVAILABLE, d.modelId, d.version,
                d.outputLabels.zip(values.toList()).toMap(), input.provenance)
        } catch (failure: Exception) {
            LocalInferenceResult(LocalInferenceStatus.INVALID_OUTPUT, d.modelId, d.version,
                emptyMap(), input.provenance, "Inference failed: " + (failure.message ?: "unknown"))
        }
    }
    @Synchronized override fun close() {
        if (state == LocalRuntimeState.CLOSED) return
        try { if (state == LocalRuntimeState.LOADED) engine.close() }
        finally { loaded = null; state = LocalRuntimeState.CLOSED }
    }
}

/** Local TensorFlow Lite adapter. No URL, download, network inference, or telemetry. */
class TensorFlowLiteLocalEngine(private val numThreads: Int = 2) : LocalInferenceEngine {
    private var interpreter: Interpreter? = null
    private var descriptor: LocalModelDescriptor? = null
    init { require(numThreads in 1..8) }
    @Synchronized override fun load(model: VerifiedLocalModel) {
        close()
        require(model.file.isFile && model.file.length() == model.fileSizeBytes) {
            "Verified model changed before load"
        }
        val mapped = FileInputStream(model.file).use { stream ->
            stream.channel.map(FileChannel.MapMode.READ_ONLY, 0, model.fileSizeBytes)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(mapped.asReadOnlyBuffer())
        val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
        require(actualHash.equals(model.verifiedSha256, ignoreCase = true)) {
            "Model bytes changed after verification"
        }
        mapped.order(ByteOrder.nativeOrder())
        val candidate = Interpreter(mapped, Interpreter.Options().setNumThreads(numThreads))
        try {
            require(candidate.inputTensorCount == 1 && candidate.outputTensorCount == 1) {
                "Model must have exactly one input and one output"
            }
            val input = candidate.getInputTensor(0)
            require(input.dataType() == DataType.FLOAT32)
            require(input.shape().contentEquals(intArrayOf(1, model.descriptor.inputHeight,
                model.descriptor.inputWidth, 3))) { "Input must be FLOAT32 NHWC [1,height,width,3]" }
            val output = candidate.getOutputTensor(0)
            require(output.dataType() == DataType.FLOAT32)
            val elements = output.shape().fold(1L) { acc, dim -> acc * dim }
            require(elements == model.descriptor.outputLabels.size.toLong())
            require(output.shape().size in 1..2 && (output.shape().size == 1 || output.shape()[0] == 1))
            interpreter = candidate
            descriptor = model.descriptor
        } catch (failure: Exception) {
            candidate.close()
            throw failure
        }
    }
    @Synchronized override fun run(input: ModelTensor): FloatArray {
        val active = interpreter ?: error("Model is not loaded")
        val d = descriptor ?: error("Model descriptor is unavailable")
        require(input.width == d.inputWidth && input.height == d.inputHeight)
        require(input.rgb.size.toLong() == d.inputWidth.toLong() * d.inputHeight * 3L)
        require(input.rgb.all { it.isFinite() && it in 0f..1f })
        val inputBuffer = ByteBuffer.allocateDirect(input.rgb.size * 4).order(ByteOrder.nativeOrder())
        inputBuffer.asFloatBuffer().put(input.rgb)
        inputBuffer.rewind()
        val outputBuffer = ByteBuffer.allocateDirect(d.outputLabels.size * 4).order(ByteOrder.nativeOrder())
        active.run(inputBuffer, outputBuffer)
        outputBuffer.rewind()
        return FloatArray(d.outputLabels.size) { outputBuffer.float }
    }
    @Synchronized override fun close() {
        try { interpreter?.close() } finally { interpreter = null; descriptor = null }
    }
}
