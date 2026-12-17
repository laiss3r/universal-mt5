package com.universalmt5.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAt")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id")
    fun observe(id: String): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<AccountEntity>)

    @Query("DELETE FROM accounts")
    suspend fun clear()

    @Query("DELETE FROM accounts WHERE id NOT IN (:keep)")
    suspend fun deleteNotIn(keep: List<String>)
}

@Dao
interface PositionDao {
    @Query("SELECT * FROM positions WHERE accountId = :accountId ORDER BY openedAt DESC")
    fun observeForAccount(accountId: String): Flow<List<PositionEntity>>

    @Query("SELECT * FROM positions ORDER BY openedAt DESC")
    fun observeAll(): Flow<List<PositionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PositionEntity>)

    @Query("DELETE FROM positions")
    suspend fun clear()
}

@Dao
interface DealDao {
    @Query("SELECT * FROM deals WHERE accountId = :accountId ORDER BY occurredAt DESC LIMIT :limit")
    fun observeForAccount(accountId: String, limit: Int = 200): Flow<List<DealEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<DealEntity>)

    @Query("DELETE FROM deals")
    suspend fun clear()
}

@Dao
interface StrategyDao {
    @Query("SELECT * FROM strategies ORDER BY createdAt")
    fun observeAll(): Flow<List<StrategyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<StrategyEntity>)

    @Query("DELETE FROM strategies")
    suspend fun clear()

    @Query("DELETE FROM strategies WHERE id NOT IN (:keep)")
    suspend fun deleteNotIn(keep: List<String>)
}

@Dao
interface AnalysisDao {
    @Query("SELECT * FROM analyses ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 30): Flow<List<AnalysisEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: AnalysisEntity)

    @Query("DELETE FROM analyses")
    suspend fun clear()
}
