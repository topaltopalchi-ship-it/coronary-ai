package com.coronaryai.data
import androidx.room.Database
import androidx.room.RoomDatabase
@Database(entities = [CaseEntity::class], version = 1, exportSchema = false)
abstract class CoronaryDatabase : RoomDatabase() { abstract fun caseDao(): CaseDao }
