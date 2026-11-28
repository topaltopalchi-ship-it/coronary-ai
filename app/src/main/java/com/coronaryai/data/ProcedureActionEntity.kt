package com.coronaryai.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "procedure_actions")
data class ProcedureActionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val caseId: Long,
    val sequenceNumber: Int,
    val vessel: String? = null,
    val actionType: String,
    val deviceCategory: String? = null,
    val deviceBrand: String? = null,
    val deviceModel: String? = null,
    val diameterMm: Double? = null,
    val lengthMm: Double? = null,
    val quantity: Int = 1,
    val locationDescription: String = "",
    val operatorConfirmed: Boolean = false,
    val notes: String = ""
)
