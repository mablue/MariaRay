package com.mariaray.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "mutation_scores")
data class MutationScoreEntity(
    @PrimaryKey val mutationKey: String,
    val ispKey: String,
    val skin: String,
    val desyncMode: String,
    val splitBytes: Int,
    val attempts: Int = 0,
    val successes: Int = 0,
    val resets: Int = 0,
    val avgLatencyMs: Int = 999,
    val lastScore: Double = 0.5,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "bridge_profiles")
data class BridgeProfileEntity(
    @PrimaryKey val bridgeId: String,
    val alias: String,
    val endpoint: String,
    val skin: String,
    val secretB64: String,
    val isOwned: Boolean = false,
    val lastLatencyMs: Int = -1,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface PolymorphDao {
    @Query("SELECT * FROM mutation_scores WHERE ispKey = :ispKey ORDER BY lastScore DESC, successes DESC")
    fun observeScoresForIsp(ispKey: String): Flow<List<MutationScoreEntity>>

    @Query("SELECT * FROM mutation_scores ORDER BY updatedAt DESC LIMIT 40")
    fun observeRecentScores(): Flow<List<MutationScoreEntity>>

    @Query("SELECT * FROM mutation_scores WHERE ispKey = :ispKey ORDER BY lastScore DESC, successes DESC")
    suspend fun getScoresForIsp(ispKey: String): List<MutationScoreEntity>

    @Query("SELECT * FROM mutation_scores WHERE mutationKey = :key LIMIT 1")
    suspend fun getScoreByKey(key: String): MutationScoreEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScore(score: MutationScoreEntity)

    @Query("DELETE FROM mutation_scores")
    suspend fun clearScores()

    @Query("SELECT * FROM bridge_profiles ORDER BY isOwned DESC, createdAt DESC")
    fun observeBridges(): Flow<List<BridgeProfileEntity>>

    @Query("SELECT * FROM bridge_profiles WHERE isOwned = 0 ORDER BY lastLatencyMs ASC")
    suspend fun getRemoteBridges(): List<BridgeProfileEntity>

    @Query("SELECT * FROM bridge_profiles WHERE bridgeId = :id LIMIT 1")
    suspend fun getBridgeById(id: String): BridgeProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBridge(bridge: BridgeProfileEntity)

    @Query("DELETE FROM bridge_profiles WHERE bridgeId = :id")
    suspend fun deleteBridge(id: String)
}
