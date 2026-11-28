package com.coronaryai.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        CaseEntity::class,
        ClinicalProfileEntity::class,
        LesionFindingEntity::class,
        ProcedureActionEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class CoronaryDatabase : RoomDatabase() {
    abstract fun caseDao(): CaseDao
    abstract fun caseWorkflowDao(): CaseWorkflowDao
}
