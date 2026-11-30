package com.coronaryai.imaging

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Strict UTF-8 manifest reader. Parsing does not authenticate the publisher. */
object LocalModelPackageManifestReader {
    const val MAX_MANIFEST_BYTES = 64 * 1024
    private val REQUIRED_KEYS = setOf(
        "schemaVersion", "taskId", "modelId", "version", "artifactFileName",
        "sha256", "inputWidth", "inputHeight", "inputColorSpace",
        "inputNormalization", "outputShape", "outputLabels", "outputSemantics"
    )

    fun parse(bytes: ByteArray): LocalModelPackageContract {
        require(bytes.isNotEmpty() && bytes.size <= MAX_MANIFEST_BYTES) {
            "Manifest is empty or exceeds the size limit."
        }
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val json = JSONObject(decoder.decode(ByteBuffer.wrap(bytes)).toString())
        require(json.keys().asSequence().toSet() == REQUIRED_KEYS) {
            "Manifest fields do not match schema version 1."
        }
        fun string(key: String): String {
            val value = json.get(key)
            require(value is String) { "Manifest field '$key' must be a string." }
            return value
        }
        fun integer(key: String): Int {
            val value = json.get(key)
            require(value is Int) { "Manifest field '$key' must be an integer." }
            return value
        }
        val shapeJson = json.get("outputShape")
        require(shapeJson is JSONArray) { "Manifest outputShape must be an array." }
        val shape = (0 until shapeJson.length()).map {
            val value = shapeJson.get(it)
            require(value is Int) { "Manifest outputShape values must be integers." }
            value
        }
        val labelsJson = json.get("outputLabels")
        require(labelsJson is JSONArray) { "Manifest outputLabels must be an array." }
        val labels = (0 until labelsJson.length()).map {
            val value = labelsJson.get(it)
            require(value is String) { "Manifest outputLabels values must be strings." }
            value
        }
        return LocalModelPackageContract(
            schemaVersion = integer("schemaVersion"),
            taskId = string("taskId"),
            modelId = string("modelId"),
            version = string("version"),
            artifactFileName = string("artifactFileName"),
            sha256 = string("sha256"),
            inputWidth = integer("inputWidth"),
            inputHeight = integer("inputHeight"),
            inputColorSpace = string("inputColorSpace"),
            inputNormalization = string("inputNormalization"),
            outputShape = shape,
            outputLabels = labels,
            outputSemantics = string("outputSemantics")
        )
    }
}
