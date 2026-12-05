package com.coronaryai.media

import kotlin.math.roundToInt

/** Bounded modality/VOI mapping for technical preview; not diagnostic display. */
internal object DicomGrayscaleTransform {
    fun toGray(sample: Int, minimumStored: Int, maximumStored: Int, metadata: DicomCineMetadata, monochrome1: Boolean): Int {
        require(!metadata.modalityLutSequencePresent) { "Modality LUT Sequence is not yet supported." }
        require(!metadata.voiLutSequencePresent) { "VOI LUT Sequence is not yet supported." }
        val value = sample.toDouble() * metadata.rescaleSlope + metadata.rescaleIntercept
        require(value.isFinite()) { "Modality transform is not finite." }
        val c = metadata.windowCenters.firstOrNull()
        val w = metadata.windowWidths.firstOrNull()
        val gray = if (c != null && w != null) {
            require(c.isFinite() && w.isFinite() && w > 0.0)
            when (metadata.voiLutFunction) {
                "LINEAR" -> {
                    require(w >= 1.0)
                    if (w == 1.0) { if (value <= c - 0.5) 0 else 255 }
                    else {
                        val low = c - 0.5 - (w - 1.0) / 2.0
                        val high = c - 0.5 + (w - 1.0) / 2.0
                        when { value <= low -> 0; value > high -> 255
                            else -> ((((value - (c - 0.5)) / (w - 1.0)) + 0.5) * 255.0).roundToInt().coerceIn(0,255) }
                    }
                }
                "LINEAR_EXACT" -> {
                    val low=c-w/2.0; val high=c+w/2.0
                    when { value <= low -> 0; value >= high -> 255
                        else -> (((value-c)/w+0.5)*255.0).roundToInt().coerceIn(0,255) }
                }
                "SIGMOID" -> (255.0/(1.0+kotlin.math.exp((-4.0*(value-c)/w).coerceIn(-700.0,700.0)))).roundToInt().coerceIn(0,255)
                else -> throw IllegalArgumentException("Unsupported VOI LUT Function.")
            }
        } else {
            require(metadata.windowCenters.isEmpty() && metadata.windowWidths.isEmpty()) { "Window Center/Width pair is incomplete." }
            val endpointA=minimumStored*metadata.rescaleSlope+metadata.rescaleIntercept
            val endpointB=maximumStored*metadata.rescaleSlope+metadata.rescaleIntercept
            val lo=minOf(endpointA, endpointB)
            val hi=maxOf(endpointA, endpointB)
            if (hi==lo) 0 else (((value-lo)/(hi-lo)*255.0).coerceIn(0.0,255.0)).roundToInt()
        }
        return if (monochrome1) 255-gray else gray
    }
}
