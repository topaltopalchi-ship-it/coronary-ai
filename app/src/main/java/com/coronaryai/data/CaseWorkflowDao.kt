package com.coronaryai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CaseWorkflowDao {
    @Insert suspend fun insertClinicalProfile(profile: ClinicalProfileEntity): Long
    @Insert suspend fun insertFinding(finding: LesionFindingEntity): Long
    @Insert suspend fun insertProcedureAction(action: ProcedureActionEntity): Long

    @Query("SELECT * FROM clinical_profiles WHERE caseId = :caseId ORDER BY id DESC")
    fun observeClinicalProfiles(caseId: Long): Flow<List<ClinicalProfileEntity>>

    @Query("SELECT * FROM lesion_findings WHERE caseId = :caseId ORDER BY id")
    fun observeFindings(caseId: Long): Flow<List<LesionFindingEntity>>

    @Query("SELECT * FROM procedure_actions WHERE caseId = :caseId ORDER BY sequenceNumber")
    fun observeProcedureActions(caseId: Long): Flow<List<ProcedureActionEntity>>

    @Query("UPDATE lesion_findings SET clinicianConfirmed = :confirmed, clinicianNote = :note WHERE id = :findingId")
    suspend fun reviewFinding(findingId: Long, confirmed: Boolean, note: String)
}
