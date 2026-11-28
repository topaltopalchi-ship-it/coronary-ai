package com.coronaryai.imaging

/**
 * Source abstraction for local files, phone camera and future validated cath-lab video/DICOM adapters.
 * Implementations must preserve source metadata and must not silently alter diagnostic pixels.
 */
enum class ImageSourceKind { CAMERA, LOCAL_FILE, DICOM, VIDEO_INPUT }

data class ImageFrameDescriptor(
    val sourceId: String,
    val frameIndex: Long,
    val timestampMillis: Long?,
    val width: Int,
    val height: Int,
    val sourceKind: ImageSourceKind,
    val pixelDataReference: String
)

interface ImageSource {
    val kind: ImageSourceKind
    suspend fun open(): Boolean
    suspend fun nextFrame(): ImageFrameDescriptor?
    suspend fun close()
}
