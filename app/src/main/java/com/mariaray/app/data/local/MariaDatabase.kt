package com.mariaray.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ProxyNodeDao {
    @Query("SELECT * FROM proxy_nodes ORDER BY isFavorite DESC, isVerified DESC, CASE WHEN pingMs <= 0 THEN 1 ELSE 0 END ASC, CASE WHEN pingMs <= 0 THEN 999999 ELSE pingMs END ASC, speedKbps DESC")
    fun observeAll(): Flow<List<ProxyNodeEntity>>

    @Query("SELECT * FROM proxy_nodes WHERE isVerified = 1 ORDER BY speedKbps DESC, pingMs ASC")
    fun observeVerified(): Flow<List<ProxyNodeEntity>>

    @Query("SELECT * FROM proxy_nodes WHERE isVerified = 1 OR pingMs > 0 ORDER BY isFavorite DESC, isVerified DESC, CASE WHEN pingMs <= 0 THEN 999999 ELSE pingMs END ASC LIMIT :limit")
    suspend fun getCachedNodesForRerank(limit: Int = 24): List<ProxyNodeEntity>

    @Query("SELECT * FROM proxy_nodes WHERE servicesJson = '{}' OR servicesJson = '' ORDER BY isFavorite DESC, isVerified DESC, speedKbps DESC, CASE WHEN pingMs < 0 THEN 999999 ELSE pingMs END ASC LIMIT :limit")
    suspend fun getUnprobedNodes(limit: Int = 80): List<ProxyNodeEntity>

    @Query("SELECT * FROM proxy_nodes WHERE fingerprint = :fp LIMIT 1")
    suspend fun getById(fp: String): ProxyNodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(nodes: List<ProxyNodeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(node: ProxyNodeEntity)

    @Query("UPDATE proxy_nodes SET isFavorite = :fav WHERE fingerprint = :fp")
    suspend fun setFavorite(fp: String, fav: Boolean)

    @Query("DELETE FROM proxy_nodes WHERE isFavorite = 0 AND isVerified = 0")
    suspend fun clearUnverified()

    @Query("DELETE FROM proxy_nodes")
    suspend fun deleteAll()
}

@Dao
interface SubscriptionSourceDao {
    @Query("SELECT * FROM subscription_sources ORDER BY enabled DESC, lastUpdatedAt DESC")
    fun observeAll(): Flow<List<SubscriptionSourceEntity>>

    @Query("SELECT * FROM subscription_sources WHERE enabled = 1")
    suspend fun getEnabled(): List<SubscriptionSourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sources: List<SubscriptionSourceEntity>)

    @Query("UPDATE subscription_sources SET enabled = :enabled WHERE url = :url")
    suspend fun setEnabled(url: String, enabled: Boolean)

    @Query("DELETE FROM subscription_sources WHERE url = :url")
    suspend fun delete(url: String)

    @Query("DELETE FROM subscription_sources")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ProxyNodeEntity::class,
        SubscriptionSourceEntity::class,
        MeshChannelEntity::class,
        MeshEventEntity::class,
        MeshPeerEntity::class,
        MutationScoreEntity::class,
        BridgeProfileEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class MariaDatabase : RoomDatabase() {
    abstract fun proxyDao(): ProxyNodeDao
    abstract fun sourceDao(): SubscriptionSourceDao
    abstract fun meshDao(): MeshDao
    abstract fun polymorphDao(): PolymorphDao

    companion object {
        @Volatile private var INSTANCE: MariaDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mesh_channels` (
                        `channelId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `isPrivate` INTEGER NOT NULL,
                        `secretKeyB64` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastActivityAt` INTEGER NOT NULL,
                        PRIMARY KEY(`channelId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mesh_events` (
                        `eventId` TEXT NOT NULL,
                        `channelId` TEXT NOT NULL,
                        `authorId` TEXT NOT NULL,
                        `authorName` TEXT NOT NULL,
                        `kind` INTEGER NOT NULL,
                        `plaintext` TEXT NOT NULL,
                        `rawJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `hopCount` INTEGER NOT NULL,
                        `attachedProxyUri` TEXT NOT NULL,
                        PRIMARY KEY(`eventId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mesh_peers` (
                        `endpoint` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `discoverySource` TEXT NOT NULL,
                        `isOnline` INTEGER NOT NULL,
                        `lastSeenAt` INTEGER NOT NULL,
                        `lastSyncAt` INTEGER NOT NULL,
                        `syncedCount` INTEGER NOT NULL,
                        PRIMARY KEY(`endpoint`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `mutation_scores` (
                        `mutationKey` TEXT NOT NULL,
                        `ispKey` TEXT NOT NULL,
                        `skin` TEXT NOT NULL,
                        `desyncMode` TEXT NOT NULL,
                        `splitBytes` INTEGER NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        `successes` INTEGER NOT NULL,
                        `resets` INTEGER NOT NULL,
                        `avgLatencyMs` INTEGER NOT NULL,
                        `lastScore` REAL NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mutationKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bridge_profiles` (
                        `bridgeId` TEXT NOT NULL,
                        `alias` TEXT NOT NULL,
                        `endpoint` TEXT NOT NULL,
                        `skin` TEXT NOT NULL,
                        `secretB64` TEXT NOT NULL,
                        `isOwned` INTEGER NOT NULL,
                        `lastLatencyMs` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`bridgeId`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun get(context: Context): MariaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MariaDatabase::class.java,
                    "mariaray.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
