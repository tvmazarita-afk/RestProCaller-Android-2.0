package com.restpro.caller.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class DeliveryStateConverter {
    @TypeConverter
    fun fromState(state: DeliveryState): String = state.name

    @TypeConverter
    fun toState(value: String): DeliveryState = DeliveryState.valueOf(value)
}

@Database(
    entities = [
        PendingCallEntity::class,
        DeliverySummaryEntity::class,
        PendingTransferEntity::class,
        TransferSummaryEntity::class,
        DiagnosticEventEntity::class
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(DeliveryStateConverter::class)
abstract class RestProDatabase : RoomDatabase() {
    abstract fun callDao(): CallDao

    companion object {
        @Volatile
        private var INSTANCE: RestProDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_transfer_queue (
                        transferId TEXT NOT NULL PRIMARY KEY,
                        sourceApp TEXT NOT NULL,
                        packageName TEXT NOT NULL,
                        amount REAL,
                        currency TEXT,
                        senderName TEXT,
                        senderPhone TEXT,
                        referenceNumber TEXT,
                        occurredAtEpochMs INTEGER NOT NULL,
                        rawTitle TEXT,
                        rawText TEXT NOT NULL,
                        deviceId TEXT NOT NULL,
                        deliveryState TEXT NOT NULL,
                        attemptCount INTEGER NOT NULL,
                        lastAttemptAtEpochMs INTEGER,
                        lastError TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS transfer_summary_log (
                        transferId TEXT NOT NULL PRIMARY KEY,
                        sourceApp TEXT NOT NULL,
                        amount REAL,
                        currency TEXT,
                        occurredAtEpochMs INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        attemptCount INTEGER NOT NULL,
                        serverAckId TEXT,
                        deliveredAtEpochMs INTEGER,
                        lastError TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS diagnostic_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestampEpochMs INTEGER NOT NULL,
                        category TEXT NOT NULL,
                        level TEXT NOT NULL,
                        message TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // السجلات القديمة تُحفظ بمعرّف خادم فارغ وتظل معزولة؛ لا تُرسل تلقائيًا
                // إلى أي كمبيوتر بعد إعادة الاقتران. السجلات الجديدة تحمل serverId صريحًا.
                db.execSQL("ALTER TABLE pending_call_queue ADD COLUMN serverId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_transfer_queue ADD COLUMN serverId TEXT NOT NULL DEFAULT ''")
            }
        }

        fun getInstance(context: Context): RestProDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RestProDatabase::class.java,
                    "restpro_caller.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .enableMultiInstanceInvalidation()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
