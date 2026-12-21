package com.vpnbox.client.data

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
interface ServerDao {
    @Query("SELECT * FROM servers ORDER BY isFavorite DESC, sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<ServerProfile>>

    @Query("SELECT * FROM servers ORDER BY isFavorite DESC, sortOrder ASC, name ASC")
    suspend fun all(): List<ServerProfile>

    @Query("SELECT * FROM servers WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): ServerProfile?

    @Query("SELECT * FROM servers WHERE subscriptionId = :subId")
    suspend fun bySubscription(subId: String): List<ServerProfile>

    @Query("SELECT * FROM servers WHERE subscriptionId IS NULL ORDER BY sortOrder ASC")
    suspend fun manual(): List<ServerProfile>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: ServerProfile)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(profiles: List<ServerProfile>)

    @Query("DELETE FROM servers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM servers WHERE subscriptionId = :subId")
    suspend fun deleteBySubscription(subId: String)

    @Query("DELETE FROM servers")
    suspend fun deleteAll()

    @Query("UPDATE servers SET pingMs = :ping WHERE id = :id")
    suspend fun updatePing(id: String, ping: Int)

    @Query("UPDATE servers SET isFavorite = :fav WHERE id = :id")
    suspend fun updateFavorite(id: String, fav: Boolean)

    @Query("UPDATE servers SET name = :name WHERE id = :id")
    suspend fun updateName(id: String, name: String)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY name ASC")
    fun observeAll(): Flow<List<Subscription>>

    @Query("SELECT * FROM subscriptions")
    suspend fun all(): List<Subscription>

    @Query("SELECT * FROM subscriptions WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): Subscription?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sub: Subscription)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface RoutingRuleDao {
    @Query("SELECT * FROM routing_rules ORDER BY sortOrder ASC")
    fun observeAll(): Flow<List<RoutingRule>>

    @Query("SELECT * FROM routing_rules WHERE enabled = 1 ORDER BY sortOrder ASC")
    suspend fun enabled(): List<RoutingRule>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: RoutingRule)

    @Query("DELETE FROM routing_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM routing_rules")
    suspend fun deleteAll()
}

@Database(
    entities = [ServerProfile::class, Subscription::class, RoutingRule::class],
    version = 1,
    exportSchema = false,
)
abstract class VpnDatabase : RoomDatabase() {
    abstract fun serverDao(): ServerDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun routingRuleDao(): RoutingRuleDao

    companion object {
        @Volatile private var INSTANCE: VpnDatabase? = null

        fun get(context: Context): VpnDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VpnDatabase::class.java,
                    "vpnbox.db",
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
    }
}
