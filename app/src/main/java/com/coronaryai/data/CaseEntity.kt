package com.coronaryai.data
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName = "cases")
data class CaseEntity(
 @PrimaryKey(autoGenerate = true) val id: Long = 0,
 val localCaseCode: String,
 val createdAtEpochMillis: Long,
 val catheterFrench: Int = 6,
 val calibrationMmPerPixel: Double? = null,
 val clinicalSummary: String = "",
 val findingsJson: String = "",
 val procedureJson: String = "",
 val reportStatus: String = "DRAFT"
)
