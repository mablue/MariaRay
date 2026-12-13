package com.mariaray.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "mesh_channels")
data class MeshChannelEntity(
    @PrimaryKey val channelId: String,
    val name: String,
    val description: String,
    val isPrivate: Boolean,
    val secretKeyB64: String,
    val createdAt: Long,
    val lastActivityAt: Long
)

@Entity(tableName = "mesh_events")
data class MeshEventEntity(
    @PrimaryKey val eventId: String,
    val channelId: String,
    val authorId: String,
    val authorName: String,
    val kind: Int,
    val plaintext: String,
    val rawJson: String,
    val createdAt: Long,
    val hopCount: Int,
    val attachedProxyUri: String
)

@Entity(tableName = "mesh_peers")
data class MeshPeerEntity(
    @PrimaryKey val endpoint: String,
    val label: String,
    val discoverySource: String,
    val isOnline: Boolean,
    val lastSeenAt: Long,
    val lastSyncAt: Long,
    val syncedCount: Int
)

@Dao
interface MeshDao {
    @Query("SELECT * FROM mesh_channels ORDER BY lastActivityAt DESC, createdAt ASC")
    fun observeChannels(): Flow<List<MeshChannelEntity>>

    @Query("SELECT * FROM mesh_channels")
    suspend fun getAllChannels(): List<MeshChannelEntity>

    @Query("SELECT * FROM mesh_channels WHERE channelId = :id LIMIT 1")
    suspend fun getChannel(id: String): MeshChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChannel(channel: MeshChannelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertChannelsIfMissing(channels: List<MeshChannelEntity>)

    @Query("UPDATE mesh_channels SET lastActivityAt = :ts WHERE channelId = :channelId")
    suspend fun touchChannel(channelId: String, ts: Long)

    @Query("SELECT * FROM mesh_events WHERE channelId = :channelId ORDER BY createdAt ASC")
    fun observeEventsForChannel(channelId: String): Flow<List<MeshEventEntity>>

    @Query("SELECT * FROM mesh_events WHERE createdAt >= :sinceSec ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getEventsSince(sinceSec: Long, limit: Int = 200): List<MeshEventEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM mesh_events WHERE eventId = :eventId)")
    suspend fun hasEvent(eventId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: MeshEventEntity): Long

    @Query("SELECT COUNT(*) FROM mesh_events")
    fun observeTotalEventCount(): Flow<Int>

    @Query("SELECT * FROM mesh_peers ORDER BY isOnline DESC, lastSeenAt DESC")
    fun observePeers(): Flow<List<MeshPeerEntity>>

    @Query("SELECT * FROM mesh_peers")
    suspend fun getAllPeers(): List<MeshPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: MeshPeerEntity)

    @Query("DELETE FROM mesh_peers WHERE endpoint = :endpoint")
    suspend fun deletePeer(endpoint: String)

    @Query("DELETE FROM mesh_peers WHERE endpoint LIKE '0.0.0.0:%' OR endpoint LIKE '127.%' OR endpoint LIKE '[::]%' OR endpoint LIKE '::1:%'")
    suspend fun purgeInvalidLocalPeers()
}
