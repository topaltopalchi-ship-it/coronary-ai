package com.coronaryai.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "lesion_findings")
data class LesionFindingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val caseId: Long,
    val vessel: String,
    val segment: String? = null,
    val findingType: String,
    val locationDescription: String = "",
    val suspectedDissection: Boolean = false,
    val suspectedScad: Boolean = false,
    val suspectedThrombus: Boolean = false,
    val imageFrameReference: String? = null,
    val confidenceNote: String = "Unreviewed",
    val clinicianConfirmed: Boolean = false,
    val clinicianNote: String = ""
)
