package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [MeasurementSessionEntity::class], version = 3, exportSchema = false)
abstract class PulseLensDatabase : RoomDatabase() {
  abstract fun sessionDao(): MeasurementSessionDao

  companion object {
    @Volatile private var INSTANCE: PulseLensDatabase? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN tag TEXT NOT NULL DEFAULT 'Resting'")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN captureMode TEXT NOT NULL DEFAULT 'FACIAL_RPPG'")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN sdnnMs REAL")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN pnn50Pct REAL")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN readinessScore INTEGER")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN ibiPairsJson TEXT NOT NULL DEFAULT '[]'")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN syncedToHealthConnect INTEGER NOT NULL DEFAULT 0")
        }
      }

    private val MIGRATION_2_3 =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN lfHfRatio REAL")
          db.execSQL("ALTER TABLE measurement_sessions ADD COLUMN perfusionIndexPct REAL")
        }
      }

    fun getInstance(context: Context): PulseLensDatabase {
      return INSTANCE
        ?: synchronized(this) {
          INSTANCE
            ?: Room.databaseBuilder(
                context.applicationContext,
                PulseLensDatabase::class.java,
                "pulselens_biometrics.db",
              )
              .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
              .build()
              .also { INSTANCE = it }
        }
    }
  }
}
