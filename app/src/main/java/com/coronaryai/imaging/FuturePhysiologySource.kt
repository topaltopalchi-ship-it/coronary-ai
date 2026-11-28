package com.coronaryai.imaging

/**
 * Extension point only. No ECG or pressure monitor connection is implemented in this release.
 * Future adapters must use manufacturer-approved interfaces and validated timestamps/units.
 */
enum class PhysiologySignal { ECG, INVASIVE_PRESSURE, NON_INVASIVE_BLOOD_PRESSURE }

data class PhysiologySample(
    val signal: PhysiologySignal,
    val timestampMillis: Long,
    val values: Map<String, Double>,
    val unit: String
)

interface FuturePhysiologySource {
    val supportedSignals: Set<PhysiologySignal>
    suspend fun connect(): Boolean
    suspend fun nextSample(): PhysiologySample?
    suspend fun disconnect()
}
