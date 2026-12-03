package com.mariaray.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ProxyNodeDao {
    @Query("SELECT * FROM proxy_nodes ORDER BY isFavorite DESC, isVerified DESC, speedKbps DESC, CASE WHEN pingMs < 0 THEN 999999 ELSE pingMs END ASC")
    fun observeAll(): Flow<List<ProxyNodeEntity>>

    @Query("SELECT * FROM proxy_nodes WHERE isVerified = 1 ORDER BY speedKbps DESC, pingMs ASC")
    fun observeVerified(): Flow<List<ProxyNodeEntity>>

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
}

@Database(
    entities = [ProxyNodeEntity::class, SubscriptionSourceEntity::class],
    version = 1,
    exportSchema = false
)
abstract class MariaDatabase : RoomDatabase() {
    abstract fun proxyDao(): ProxyNodeDao
    abstract fun sourceDao(): SubscriptionSourceDao

    companion object {
        @Volatile private var INSTANCE: MariaDatabase? = null

        fun get(context: Context): MariaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MariaDatabase::class.java,
                    "mariaray.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
