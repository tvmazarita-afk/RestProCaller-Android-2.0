package com.restpro.caller.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CallDao {

    // --- Calls Queue ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPending(call: PendingCallEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSummary(summary: DeliverySummaryEntity)

    @Query("SELECT * FROM pending_call_queue WHERE serverId = :serverId ORDER BY receivedAtEpochMs ASC")
    suspend fun getAllPendingOrdered(serverId: String): List<PendingCallEntity>

    @Query("SELECT COUNT(*) FROM pending_call_queue")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM delivery_summary_log WHERE status IN ('DELIVERED', 'DUPLICATE_CONFIRMED')")
    fun observeDeliveredCount(): Flow<Int>

    @Query("SELECT * FROM delivery_summary_log ORDER BY receivedAtEpochMs DESC LIMIT 200")
    fun observeRecentSummaries(): Flow<List<DeliverySummaryEntity>>

    @Query(
        """
        UPDATE pending_call_queue
        SET deliveryState = :state,
            attemptCount = attemptCount + 1,
            lastAttemptAtEpochMs = :attemptTime,
            lastError = :error
        WHERE callId = :callId
        """
    )
    suspend fun markAttempt(
        callId: String,
        state: DeliveryState,
        attemptTime: Long,
        error: String?
    )

    @Query("DELETE FROM pending_call_queue WHERE callId = :callId")
    suspend fun deletePendingById(callId: String)

    @Query("SELECT COUNT(*) FROM pending_call_queue WHERE serverId = :serverId")
    suspend fun countPendingNow(serverId: String): Int

    @Query(
        """
        UPDATE delivery_summary_log
        SET status = :status, serverAckId = :ackId, deliveredAtEpochMs = :deliveredAt,
            attemptCount = :attempts, lastError = NULL
        WHERE callId = :callId
        """
    )
    suspend fun markSummaryDelivered(
        callId: String,
        status: String,
        ackId: String?,
        deliveredAt: Long,
        attempts: Int
    )

    @Query(
        """
        UPDATE delivery_summary_log
        SET status = :status, attemptCount = :attempts, lastError = :error
        WHERE callId = :callId
        """
    )
    suspend fun markSummaryError(
        callId: String,
        status: String,
        attempts: Int,
        error: String?
    )

    // --- Transfers Queue (strictly separate from Calls) ---
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPendingTransfer(transfer: PendingTransferEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransferSummary(summary: TransferSummaryEntity)

    @Query("SELECT * FROM pending_transfer_queue WHERE serverId = :serverId ORDER BY occurredAtEpochMs ASC")
    suspend fun getAllPendingTransfersOrdered(serverId: String): List<PendingTransferEntity>

    @Query("SELECT COUNT(*) FROM pending_transfer_queue")
    fun observePendingTransfersCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM transfer_summary_log WHERE status IN ('DELIVERED', 'DUPLICATE_CONFIRMED')")
    fun observeDeliveredTransfersCount(): Flow<Int>

    @Query("SELECT * FROM transfer_summary_log ORDER BY occurredAtEpochMs DESC LIMIT 30")
    fun observeRecentTransferSummaries(): Flow<List<TransferSummaryEntity>>

    @Query("SELECT COUNT(*) FROM pending_transfer_queue WHERE serverId = :serverId")
    suspend fun countPendingTransfersNow(serverId: String): Int

    @Query(
        """
        UPDATE pending_transfer_queue
        SET deliveryState = :state,
            attemptCount = attemptCount + 1,
            lastAttemptAtEpochMs = :attemptTime,
            lastError = :error
        WHERE transferId = :transferId
        """
    )
    suspend fun markTransferAttempt(
        transferId: String,
        state: DeliveryState,
        attemptTime: Long,
        error: String?
    )

    @Query("DELETE FROM pending_transfer_queue WHERE transferId = :transferId")
    suspend fun deletePendingTransferById(transferId: String)

    @Query(
        """
        UPDATE transfer_summary_log
        SET status = :status, serverAckId = :ackId, deliveredAtEpochMs = :deliveredAt,
            attemptCount = :attempts, lastError = NULL
        WHERE transferId = :transferId
        """
    )
    suspend fun markTransferSummaryDelivered(
        transferId: String,
        status: String,
        ackId: String?,
        deliveredAt: Long,
        attempts: Int
    )

    @Query(
        """
        UPDATE transfer_summary_log
        SET status = :status, attemptCount = :attempts, lastError = :error
        WHERE transferId = :transferId
        """
    )
    suspend fun markTransferSummaryError(
        transferId: String,
        status: String,
        attempts: Int,
        error: String?
    )

    // --- Diagnostic Events ---
    @Insert
    suspend fun insertDiagnostic(event: DiagnosticEventEntity)

    @Query("SELECT * FROM diagnostic_events ORDER BY timestampEpochMs DESC LIMIT 50")
    fun observeRecentDiagnostics(): Flow<List<DiagnosticEventEntity>>

    @Query("DELETE FROM diagnostic_events WHERE id NOT IN (SELECT id FROM diagnostic_events ORDER BY timestampEpochMs DESC LIMIT 200)")
    suspend fun trimDiagnostics()
}
