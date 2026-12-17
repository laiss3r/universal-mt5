package com.universalmt5.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [AccountEntity::class, PositionEntity::class, DealEntity::class, StrategyEntity::class, AnalysisEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun positionDao(): PositionDao
    abstract fun dealDao(): DealDao
    abstract fun strategyDao(): StrategyDao
    abstract fun analysisDao(): AnalysisDao

    companion object {
        fun build(context: Context): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "universal_mt5.db")
            .fallbackToDestructiveMigration()
            .build()
    }
}
