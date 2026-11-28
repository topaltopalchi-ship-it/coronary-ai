package com.coronaryai.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "clinical_profiles")
data class ClinicalProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val caseId: Long,
    val ageYears: Int? = null,
    val diabetes: Boolean? = null,
    val chronicKidneyDisease: Boolean? = null,
    val creatinineMgDl: Double? = null,
    val ejectionFractionPercent: Double? = null,
    val priorPci: Boolean? = null,
    val priorCabg: Boolean? = null,
    val presentation: String? = null,
    val hemodynamicStatus: String? = null,
    val notes: String = ""
)
