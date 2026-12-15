package com.coronaryai.imaging

/**
 * A class-index mask decoded from a spatial NHWC model output.
 *
 * Class indices are intentionally not mapped to anatomy or disease labels here.
 * That mapping belongs to a separately validated model-specific specification.
 */
data class SpatialSegmentationMask(
    val width: Int,
    val height: Int,
    val classCount: Int,
    val classIndexByPixel: IntArray,
    val provenance: FrameProvenance
) {
    init {
        require(width > 0 && height > 0 && classCount > 0)
        require(classIndexByPixel.size.toLong() == width.toLong() * height.toLong())
        require(classIndexByPixel.all { it in 0 until classCount })
    }

    fun classAt(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height)
        return classIndexByPixel[y * width + x]
    }

    /**
     * Reprojects the model mask onto original source-frame pixel coordinates using the
     * exact letterbox transform retained during preprocessing. Padding is never treated
     * as anatomy. Returns null if geometry is absent, inconsistent, or too large.
     */
    fun projectToSourceFrame(): SpatialSegmentationMask? {
        val transform = provenance.preprocessingTransform
        if (transform == null) {
            return if (width == provenance.originalWidth &&
                height == provenance.originalHeight
            ) this else null
        }
        if (transform.sourceWidth != provenance.originalWidth ||
            transform.sourceHeight != provenance.originalHeight
        ) return null
        val pixelCount = transform.sourceWidth.toLong() * transform.sourceHeight.toLong()
        if (pixelCount > MAX_SOURCE_FRAME_PIXELS) return null

        val projected = IntArray(pixelCount.toInt())
        for (sourceY in 0 until transform.sourceHeight) {
            for (sourceX in 0 until transform.sourceWidth) {
                val outputPixel = transform.sourceToOutputPixel(
                    sourceX, sourceY, width, height
                ) ?: return null
                projected[sourceY * transform.sourceWidth + sourceX] =
                    classAt(outputPixel.first, outputPixel.second)
            }
        }
        return SpatialSegmentationMask(
            width = transform.sourceWidth,
            height = transform.sourceHeight,
            classCount = classCount,
            classIndexByPixel = projected,
            provenance = provenance.copy(preprocessingTransform = null)
        )
    }

    /**
     * Projects the model mask through both preprocessing and source-image resize geometry.
     * Returns null when either transform is missing, inconsistent, or exceeds safety limits.
     */
    fun projectToOriginalImage(): SpatialSegmentationMask? {
        val frameMask = projectToSourceFrame() ?: return null
        val transform = frameMask.provenance.sourceImageTransform ?: return null
        if (transform.decodedFrameWidth != frameMask.width ||
            transform.decodedFrameHeight != frameMask.height ||
            !transform.preservesAspectRatio
        ) return null
        val pixelCount = transform.sourceImageWidth.toLong() * transform.sourceImageHeight.toLong()
        if (pixelCount > MAX_SOURCE_FRAME_PIXELS) return null
        val projected = IntArray(pixelCount.toInt())
        for (sourceY in 0 until transform.sourceImageHeight) {
            for (sourceX in 0 until transform.sourceImageWidth) {
                val framePixel = transform.sourceToFramePixel(sourceX, sourceY) ?: return null
                projected[sourceY * transform.sourceImageWidth + sourceX] =
                    frameMask.classAt(framePixel.first, framePixel.second)
            }
        }
        return SpatialSegmentationMask(
            width = transform.sourceImageWidth,
            height = transform.sourceImageHeight,
            classCount = frameMask.classCount,
            classIndexByPixel = projected,
            provenance = frameMask.provenance.copy(sourceImageTransform = null)
        )
    }

    companion object {
        const val MAX_SOURCE_FRAME_PIXELS = 4_194_304L
    }
}

sealed class SegmentationDecodeResult {
    data class Decoded(val mask: SpatialSegmentationMask) : SegmentationDecodeResult()
    data class Rejected(val reason: String) : SegmentationDecodeResult()
}

/**
 * Decodes only the generic argmax class map from [1, height, width, classes] FLOAT32 output.
 * It does not assign coronary anatomy labels, estimate stenosis, or make clinical claims.
 */
object SpatialSegmentationDecoder {
    fun decode(result: LocalInferenceResult): SegmentationDecodeResult {
        if (result.status != LocalInferenceStatus.OUTPUT_AVAILABLE) {
            return SegmentationDecodeResult.Rejected("No valid model output is available")
        }
        val shape = result.outputShape
        if (shape.size != 4 || shape[0] != 1) {
            return SegmentationDecodeResult.Rejected(
                "Expected a single-batch NHWC spatial output"
            )
        }
        val height = shape[1]
        val width = shape[2]
        val classes = shape[3]
        if (height <= 0 || width <= 0 || classes <= 0) {
            return SegmentationDecodeResult.Rejected("Output dimensions must be positive")
        }
        val expected = height.toLong() * width.toLong() * classes.toLong()
        if (expected > LocalModelDescriptor.MAX_OUTPUT_ELEMENTS ||
            expected != result.outputTensor.size.toLong()
        ) {
            return SegmentationDecodeResult.Rejected("Output tensor size does not match shape")
        }
        if (result.outputTensor.any { !it.isFinite() }) {
            return SegmentationDecodeResult.Rejected("Output contains non-finite values")
        }

        val pixelCount = height.toLong() * width.toLong()
        if (pixelCount > Int.MAX_VALUE) {
            return SegmentationDecodeResult.Rejected("Segmentation mask is too large")
        }
        val classMap = IntArray(pixelCount.toInt())
        var sourceIndex = 0
        for (pixel in classMap.indices) {
            var bestClass = 0
            var bestValue = Float.NEGATIVE_INFINITY
            for (classIndex in 0 until classes) {
                val value = result.outputTensor[sourceIndex++]
                if (value > bestValue) {
                    bestValue = value
                    bestClass = classIndex
                }
            }
            classMap[pixel] = bestClass
        }

        return SegmentationDecodeResult.Decoded(
            SpatialSegmentationMask(
                width = width,
                height = height,
                classCount = classes,
                classIndexByPixel = classMap,
                provenance = result.provenance
            )
        )
    }
}
