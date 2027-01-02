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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.routepulse.driver.data.model.CallHistoryEntity
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.util.DateUtils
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
    @Query("SELECT * FROM customers WHERE workDay = :workDay ORDER BY isUrgent DESC, updatedAt DESC")
    fun observeByWorkDay(workDay: String): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customers WHERE workDay = :workDay AND status NOT IN ('DELIVERED', 'DELETED') ORDER BY isUrgent DESC, lastCallAt ASC, createdAt ASC")
    suspend fun getActiveByWorkDayOldestFirst(workDay: String): List<CustomerEntity>

    @Query("SELECT DISTINCT workDay FROM customers ORDER BY workDay DESC")
    fun observeAvailableWorkDays(): Flow<List<String>>

    @Query("SELECT * FROM customers WHERE normalizedPhone = :normalizedPhone AND workDay = :workDay LIMIT 1")
    suspend fun getByNormalizedPhoneAndDay(normalizedPhone: String, workDay: String): CustomerEntity?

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

    @Query("DELETE FROM customers WHERE workDay = :workDay")
    suspend fun deleteByWorkDay(workDay: String)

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

    @Query("DELETE FROM customers WHERE workDay = :workDay AND status IN ('DELIVERED', 'DELETED')")
    suspend fun clearArchiveForDay(workDay: String)

    @Query("SELECT * FROM customers WHERE normalizedPhone = :normalizedPhone AND status = 'DELETED' ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getDeletedByNormalizedPhone(normalizedPhone: String): CustomerEntity?

    @Query("UPDATE customers SET auditCallCount = 0 WHERE workDay = :workDay")
    suspend fun resetAuditCountsForDay(workDay: String)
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
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun customerDao(): CustomerDao
    abstract fun callHistoryDao(): CallHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val today = DateUtils.currentWorkDayKey()
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `customers_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `phone` TEXT NOT NULL,
                        `normalizedPhone` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `region` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        `answeredCount` INTEGER NOT NULL,
                        `isUrgent` INTEGER NOT NULL,
                        `note` TEXT NOT NULL,
                        `lastCallReason` TEXT NOT NULL,
                        `lastCallAt` INTEGER NOT NULL,
                        `lastCallDurationSec` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `deletedFromStatus` TEXT NOT NULL,
                        `workDay` TEXT NOT NULL,
                        `lastCallDirection` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `customers_new` (
                        `id`, `phone`, `normalizedPhone`, `name`, `region`, `status`,
                        `attempts`, `answeredCount`, `isUrgent`, `note`, `lastCallReason`,
                        `lastCallAt`, `lastCallDurationSec`, `createdAt`, `updatedAt`,
                        `deletedFromStatus`, `workDay`, `lastCallDirection`
                    )
                    SELECT
                        `id`, `phone`, `normalizedPhone`, `name`, `region`, `status`,
                        `attempts`, `answeredCount`, `isUrgent`, `note`, `lastCallReason`,
                        `lastCallAt`, `lastCallDurationSec`, `createdAt`, `updatedAt`,
                        `deletedFromStatus`, '$today', 'OUTGOING'
                    FROM `customers`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `customers`")
                db.execSQL("ALTER TABLE `customers_new` RENAME TO `customers`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_customers_normalizedPhone_workDay` ON `customers` (`normalizedPhone`, `workDay`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_workDay` ON `customers` (`workDay`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_status` ON `customers` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_customers_region` ON `customers` (`region`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `customers` ADD COLUMN `auditCallCount` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "routepulse_driver.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
