package com.routepulse.driver.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import com.routepulse.driver.data.model.CallHistoryEntity
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter
    fun fromStatus(value: CustomerStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): CustomerStatus =
        runCatching { CustomerStatus.valueOf(value) }.getOrDefault(CustomerStatus.NEW)
}

@Dao
interface CustomerDao {
    @Query("SELECT * FROM customers ORDER BY isUrgent DESC, updatedAt DESC")
    fun observeAll(): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customers WHERE normalizedPhone = :normalizedPhone LIMIT 1")
    suspend fun getByNormalizedPhone(normalizedPhone: String): CustomerEntity?

    @Query("SELECT * FROM customers WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CustomerEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(customer: CustomerEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(customer: CustomerEntity): Long

    @Update
    suspend fun update(customer: CustomerEntity)

    @Query("DELETE FROM customers WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM customers")
    suspend fun deleteAll()

    @Query("UPDATE customers SET note = '', updatedAt = :now WHERE id = :id")
    suspend fun clearNote(id: Long, now: Long = System.currentTimeMillis())

    @Query(
        "UPDATE customers SET status = :targetStatus, deletedFromStatus = :previousStatus, updatedAt = :now WHERE id = :id"
    )
    suspend fun moveToArchive(
        id: Long,
        targetStatus: CustomerStatus,
        previousStatus: String,
        now: Long = System.currentTimeMillis()
    )

    @Query(
        "UPDATE customers SET status = :restoreStatus, deletedFromStatus = '', updatedAt = :now WHERE id = :id"
    )
    suspend fun restoreFromArchive(
        id: Long,
        restoreStatus: CustomerStatus,
        now: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM customers WHERE status IN ('DELIVERED', 'DELETED')")
    suspend fun clearArchive()
}

@Dao
interface CallHistoryDao {
    @Insert
    suspend fun insert(entry: CallHistoryEntity): Long

    @Query(
        "SELECT COUNT(*) FROM call_history WHERE normalizedPhone = :normalizedPhone AND ABS(timestamp - :timestamp) <= :windowMs"
    )
    suspend fun countNearTimestamp(
        normalizedPhone: String,
        timestamp: Long,
        windowMs: Long = 10_000L
    ): Int

    @Query("SELECT * FROM call_history ORDER BY timestamp DESC LIMIT 200")
    fun observeRecent(): Flow<List<CallHistoryEntity>>

    @Query("DELETE FROM call_history")
    suspend fun deleteAll()
}

@Database(
    entities = [CustomerEntity::class, CallHistoryEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customerDao(): CustomerDao
    abstract fun callHistoryDao(): CallHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "routepulse_driver.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
