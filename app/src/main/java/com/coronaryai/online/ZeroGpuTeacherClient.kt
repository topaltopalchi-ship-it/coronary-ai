package com.coronaryai.online

import android.graphics.Bitmap
import android.util.Base64
import com.coronaryai.BuildConfig
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Research-only remote teacher client.
 *
 * The caller must obtain explicit per-case opt-in and verify de-identification
 * before calling. This client deliberately sends no DICOM metadata, patient
 * identifiers, filenames, or clinical notes.
 */
class ZeroGpuTeacherClient(
    private val endpoint: String = BuildConfig.CORONARY_TEACHER_BASE_URL,
    private val accessToken: String
) {
    data class Consent(
        val userOptIn: Boolean,
        val researchAuthorizationConfirmed: Boolean,
        val deIdentificationReviewed: Boolean
    )

    sealed interface Result {
        data class Proposal(val payload: JSONObject) : Result
        data class Rejected(val code: String, val message: String) : Result
    }

    suspend fun submitFrame(bitmap: Bitmap, consent: Consent): Result = withContext(Dispatchers.IO) {
        require(consent.userOptIn && consent.researchAuthorizationConfirmed && consent.deIdentificationReviewed) {
            "REMOTE_UPLOAD_NOT_AUTHORIZED"
        }
        require(endpoint.startsWith("https://")) { "SECURE_ENDPOINT_NOT_CONFIGURED" }
        require(accessToken.isNotBlank()) { "REMOTE_AUTH_NOT_CONFIGURED" }
        require(!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) { "INVALID_FRAME" }
        require(bitmap.width <= MAX_EDGE && bitmap.height <= MAX_EDGE &&
            bitmap.width.toLong() * bitmap.height.toLong() <= MAX_PIXELS) { "FRAME_LIMIT_EXCEEDED" }

        val imageBytes = ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "IMAGE_ENCODING_FAILED" }
            out.toByteArray()
        }
        require(imageBytes.size <= MAX_IMAGE_BYTES) { "FRAME_PAYLOAD_TOO_LARGE" }
        val digest = sha256(imageBytes)
        val body = JSONObject()
            .put("schema_version", "1.0")
            .put("task", "VESSEL_SEGMENTATION")
            .put("source_sha256", digest)
            .put("width", bitmap.width)
            .put("height", bitmap.height)
            .put("image_mime", "image/png")
            .put("image_base64", Base64.encodeToString(imageBytes, Base64.NO_WRAP))

        val connection = (URL(endpoint.trimEnd('/') + "/api/v1/predict").openConnection() as HttpsURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            connection.setRequestProperty("X-Request-Source", "coronary-ai-android")
            connection.outputStream.use { stream ->
                OutputStreamWriter(stream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val error = runCatching { JSONObject(responseText) }.getOrNull()
                val details = error?.optJSONObject("error")
                return@withContext Result.Rejected(
                    details?.optString("code")?.takeIf { it.isNotBlank() }
                        ?: error?.optString("code")?.takeIf { it.isNotBlank() }
                        ?: "HTTP_$status",
                    details?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: error?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: "Remote service rejected the request."
                )
            }
            val response = JSONObject(responseText)
            if (response.optString("schema_version") != "1.0") {
                return@withContext Result.Rejected("SCHEMA_MISMATCH", "Unsupported response schema.")
            }
            if (response.optString("source_sha256") != digest) {
                return@withContext Result.Rejected("SOURCE_HASH_MISMATCH", "Response does not match the submitted frame.")
            }
            if (response.optInt("width", -1) != bitmap.width ||
                response.optInt("height", -1) != bitmap.height) {
                return@withContext Result.Rejected("DIMENSION_MISMATCH", "Response dimensions do not match the source frame.")
            }
            if (response.optString("status") != "PROPOSAL") {
                return@withContext Result.Rejected(
                    response.optString("code", "NO_PROPOSAL"),
                    response.optString("message", "No model proposal is available.")
                )
            }
            if (!response.has("model_id") || !response.has("model_revision") || !response.has("regions")) {
                return@withContext Result.Rejected("INCOMPLETE_RESPONSE", "Required model provenance is missing.")
            }
            Result.Proposal(response)
        } catch (failure: Exception) {
            Result.Rejected(
                when (failure) {
                    is java.net.SocketTimeoutException -> "REMOTE_TIMEOUT"
                    is java.net.UnknownHostException -> "REMOTE_UNAVAILABLE"
                    else -> "REMOTE_REQUEST_FAILED"
                },
                failure.message ?: "Remote request failed; no diagnostic result is available."
            )
        } finally {
            connection.disconnect()
            imageBytes.fill(0)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_EDGE = 2048
        private const val MAX_PIXELS = 4_194_304L
        private const val MAX_IMAGE_BYTES = 18 * 1024 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
    }
}
