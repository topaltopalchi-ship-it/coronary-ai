package com.coronaryai.imaging

import android.graphics.Bitmap
import kotlin.math.abs
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class SequenceFrameInput(
    val bitmap: Bitmap,
    val provenance: FrameProvenance
)

data class AnalyzedSequenceFrame(
    val quality: FrameQualityResult,
    val analysis: OfflineSegmentationAnalysis
)

data class ViewIntensitySummary(
    val viewIdentifier: String,
    val frameCount: Int,
    val firstMeanLuminance: Double,
    val lastMeanLuminance: Double,
    val maximumAdjacentMeanDifference: Double
)

data class TemporalSequenceSummary(
    val frameCount: Int,
    val excludedFrameCount: Int,
    val viewCount: Int,
    val meanAdjacentFrameDifference: Double?,
    val perViewIntensity: List<ViewIntensitySummary>,
    /** Research-only brightness observations; not contrast-flow or perfusion measurements. */
    val researchOnly: Boolean = true
)

enum class MultiViewReadinessStatus {
    INSUFFICIENT_DISTINCT_VIEWS,
    MISSING_ANGLE_METADATA,
    INSUFFICIENT_ANGULAR_SEPARATION,
    READY_FOR_SPECIALIST_GEOMETRY_REVIEW
}

data class MultiViewReadiness(
    val status: MultiViewReadinessStatus,
    val distinctViewCount: Int,
    val maximumAngularSeparationDegrees: Double?,
    val minimumRequiredSeparationDegrees: Double,
    /** Passing this gate does not establish geometric calibration or 3D reconstruction validity. */
    val researchOnly: Boolean = true
)

/**
 * Orchestrates frame quality screening, temporally distributed sampling, and local
 * inference on selected frames. It intentionally does not fuse masks across views,
 * estimate stenosis, infer coronary anatomy, calculate QFR/FFR, or calculate SYNTAX.
 */
class OfflineSequenceAnalysisCoordinator(
    private val frameCoordinator: OfflineFrameAnalysisCoordinator,
    private val qualityAssessor: FrameQualityAssessor = FrameQualityAssessor(),
    private val maxFramesForInference: Int = 12,
    private val disposeFrameCoordinator: () -> Unit = { frameCoordinator.close() }
) : AutoCloseable {
    private val lifecycleLock = Any()
    private val analysisLock = ReentrantLock()
    private var closed = false
    private var activeAnalyses = 0
    private var delegateClosed = false

    private fun beginAnalysis() {
        synchronized(lifecycleLock) {
            check(!closed) { "Sequence analysis coordinator is closed." }
            activeAnalyses += 1
        }
    }

    private fun finishAnalysis() {
        val closeDelegate = synchronized(lifecycleLock) {
            check(activeAnalyses > 0) { "No active analysis to finish." }
            activeAnalyses -= 1
            if (closed && activeAnalyses == 0 && !delegateClosed) {
                delegateClosed = true
                true
            } else false
        }
        if (closeDelegate) disposeFrameCoordinator()
    }

    init {
        require(maxFramesForInference > 0)
    }

    fun updateModelContract(
        inputWidth: Int,
        inputHeight: Int,
        segmentationSpec: CoronarySegmentationSpec
    ) {
        analysisLock.withLock {
            synchronized(lifecycleLock) {
                check(!closed) { "Sequence analysis coordinator is closed." }
            }
            frameCoordinator.updateModelContract(inputWidth, inputHeight, segmentationSpec)
        }
    }

    fun analyze(
        frames: List<SequenceFrameInput>,
        cancellationCheck: () -> Unit = {}
    ): SequenceAnalysisResult {
        beginAnalysis()
        try {
            return analysisLock.withLock {
        cancellationCheck()
        require(frames.isNotEmpty()) { "At least one frame is required" }
        require(frames.all { !it.bitmap.isRecycled }) { "A source frame has been recycled" }
        require(frames.all { it.provenance.sourceId.isNotBlank() }) {
            "Every frame must have a source identifier"
        }
        val identities = frames.map {
            Triple(it.provenance.sourceId, it.provenance.frameIndex, it.provenance.timestampMillis)
        }
        require(identities.distinct().size == identities.size) {
            "Frame provenance must be unique within a sequence"
        }

        val ordered = frames.sortedWith(
            compareBy<SequenceFrameInput> { it.provenance.timestampMillis ?: it.provenance.frameIndex }
                .thenBy { it.provenance.frameIndex }
        )
        val previousByView = mutableMapOf<String, Bitmap>()
        val qualityResults = ordered.map { frame ->
            cancellationCheck()
            val view = frame.provenance.viewIdentifier.ifBlank { "unspecified" }
            val quality = qualityAssessor.assess(
                bitmap = frame.bitmap,
                provenance = frame.provenance,
                previousFrame = previousByView[view]
            )
            previousByView[view] = frame.bitmap
            cancellationCheck()
            quality
        }

        val selected = SequenceFrameSampler.select(qualityResults, maxFramesForInference)
        val inputByIdentity = ordered.associateBy {
            Triple(it.provenance.sourceId, it.provenance.frameIndex, it.provenance.timestampMillis)
        }

        val analyzed = selected.map { quality ->
            cancellationCheck()
            val key = Triple(
                quality.provenance.sourceId,
                quality.provenance.frameIndex,
                quality.provenance.timestampMillis
            )
            val input = checkNotNull(inputByIdentity[key])
            AnalyzedSequenceFrame(
                quality = quality,
                analysis = frameCoordinator.analyze(input.bitmap, input.provenance)
            ).also { cancellationCheck() }
        }

        SequenceAnalysisResult(
            qualityAssessments = qualityResults,
            analyzedFrames = analyzed,
            temporalSummary = summarizeTemporal(qualityResults.filter { it.usableForReview }, qualityResults.size),
            multiViewReadiness = assessMultiViewReadiness(qualityResults.filter { it.usableForReview })
        )
            }
        } finally {
            finishAnalysis()
        }
    }

    private fun summarizeTemporal(
        quality: List<FrameQualityResult>,
        totalFrameCount: Int
    ): TemporalSequenceSummary {
        val perView = quality.groupBy {
            it.provenance.viewIdentifier.ifBlank { "unspecified" }
        }.map { (view, observations) ->
            val ordered = observations.sortedBy {
                it.provenance.timestampMillis ?: it.provenance.frameIndex
            }
            val adjacentDifferences = ordered.zipWithNext { first, second ->
                abs(second.meanLuminance - first.meanLuminance)
            }
            ViewIntensitySummary(
                viewIdentifier = view,
                frameCount = ordered.size,
                firstMeanLuminance = ordered.first().meanLuminance,
                lastMeanLuminance = ordered.last().meanLuminance,
                maximumAdjacentMeanDifference = adjacentDifferences.maxOrNull() ?: 0.0
            )
        }.sortedBy { it.viewIdentifier }

        val adjacent = quality.groupBy {
            it.provenance.viewIdentifier.ifBlank { "unspecified" }
        }.values.flatMap { observations ->
            val ordered = observations.sortedBy {
                it.provenance.timestampMillis ?: it.provenance.frameIndex
            }
            ordered.zipWithNext { first, second ->
                abs(second.meanLuminance - first.meanLuminance)
            }
        }

        return TemporalSequenceSummary(
            frameCount = quality.size,
            excludedFrameCount = totalFrameCount - quality.size,
            viewCount = perView.size,
            meanAdjacentFrameDifference = adjacent.takeIf { it.isNotEmpty() }?.average(),
            perViewIntensity = perView
        )
    }

    private fun assessMultiViewReadiness(
        quality: List<FrameQualityResult>,
        minimumSeparationDegrees: Double = 25.0
    ): MultiViewReadiness {
        val views = quality.mapNotNull { frame ->
            val angle = frame.provenance.acquisitionAngleDegrees
            val id = frame.provenance.viewIdentifier
            if (id.isBlank() || id == "unspecified" || angle == null || !angle.isFinite()) null
            else id to normalizeAngle(angle)
        }.groupBy({ it.first }, { it.second }).mapValues { (_, angles) -> angles.first() }

        if (views.size < 2) {
            val distinctNames = quality.map { it.provenance.viewIdentifier }
                .filter { it.isNotBlank() && it != "unspecified" }.distinct().size
            return MultiViewReadiness(
                status = if (distinctNames >= 2) MultiViewReadinessStatus.MISSING_ANGLE_METADATA
                else MultiViewReadinessStatus.INSUFFICIENT_DISTINCT_VIEWS,
                distinctViewCount = distinctNames,
                maximumAngularSeparationDegrees = null,
                minimumRequiredSeparationDegrees = minimumSeparationDegrees
            )
        }

        val angles = views.values.toList()
        var maximumSeparation = 0.0
        for (i in angles.indices) {
            for (j in i + 1 until angles.size) {
                val difference = abs(angles[i] - angles[j])
                val circularDifference = minOf(difference, 360.0 - difference)
                maximumSeparation = maxOf(maximumSeparation, circularDifference)
            }
        }
        return MultiViewReadiness(
            status = if (maximumSeparation >= minimumSeparationDegrees) {
                MultiViewReadinessStatus.READY_FOR_SPECIALIST_GEOMETRY_REVIEW
            } else {
                MultiViewReadinessStatus.INSUFFICIENT_ANGULAR_SEPARATION
            },
            distinctViewCount = views.size,
            maximumAngularSeparationDegrees = maximumSeparation,
            minimumRequiredSeparationDegrees = minimumSeparationDegrees
        )
    }

    private fun normalizeAngle(angle: Double): Double = ((angle % 360.0) + 360.0) % 360.0

    override fun close() {
        val closeDelegate = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            if (activeAnalyses == 0 && !delegateClosed) {
                delegateClosed = true
                true
            } else false
        }
        if (closeDelegate) disposeFrameCoordinator()
    }
}

enum class SequenceQualityGateStatus {
    NO_USABLE_FRAMES,
    SOME_FRAMES_EXCLUDED,
    ALL_FRAMES_USABLE
}

data class SequenceAnalysisResult(
    val qualityAssessments: List<FrameQualityResult>,
    val analyzedFrames: List<AnalyzedSequenceFrame>,
    val temporalSummary: TemporalSequenceSummary,
    val multiViewReadiness: MultiViewReadiness,
    val researchOnly: Boolean = true,
    val clinicalInterpretationAllowed: Boolean = false
) {
    /** Explicitly reports heuristic frame-screening outcome; never implies diagnostic quality. */
    val qualityGateStatus: SequenceQualityGateStatus
        get() = when {
            qualityAssessments.none { it.usableForReview } ->
                SequenceQualityGateStatus.NO_USABLE_FRAMES
            qualityAssessments.any { !it.usableForReview } ->
                SequenceQualityGateStatus.SOME_FRAMES_EXCLUDED
            else -> SequenceQualityGateStatus.ALL_FRAMES_USABLE
        }

    /** Counts heuristic exclusion reasons to support transparent UI reporting. */
    val exclusionCounts: Map<FrameQualityIssue, Int>
        get() = qualityAssessments
            .flatMap { assessment ->
                if (assessment.usableForReview) emptyList() else assessment.issues.toList()
            }
            .groupingBy { it }
            .eachCount()
}
