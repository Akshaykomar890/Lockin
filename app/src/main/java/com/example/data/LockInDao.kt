package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LockInDao {
    // Blocked Apps
    @Query("SELECT * FROM blocked_apps")
    fun getBlockedApps(): Flow<List<BlockedApp>>

    @Query("SELECT * FROM blocked_apps")
    suspend fun getBlockedAppsList(): List<BlockedApp>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlockedApp(app: BlockedApp)

    @Delete
    suspend fun deleteBlockedApp(app: BlockedApp)

    @Query("DELETE FROM blocked_apps WHERE packageName = :packageName")
    suspend fun deleteBlockedAppByPackage(packageName: String)

    @Query("SELECT EXISTS(SELECT 1 FROM blocked_apps WHERE packageName = :packageName)")
    suspend fun isAppBlocked(packageName: String): Boolean

    // Block Sessions
    @Query("SELECT * FROM block_sessions WHERE isActive = 1")
    fun getActiveSessionsFlow(): Flow<List<BlockSession>>

    @Query("SELECT * FROM block_sessions WHERE isActive = 1")
    suspend fun getActiveSessions(): List<BlockSession>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: BlockSession): Long

    @Query("UPDATE block_sessions SET isActive = 0 WHERE id = :id")
    suspend fun deactivateSession(id: Long)

    @Query("UPDATE block_sessions SET isActive = 0")
    suspend fun deactivateAllSessions()

    // Schedules
    @Query("SELECT * FROM block_schedules")
    fun getSchedulesFlow(): Flow<List<BlockSchedule>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedule(schedule: BlockSchedule): Long

    @Delete
    suspend fun deleteSchedule(schedule: BlockSchedule)

    @Query("UPDATE block_schedules SET isActive = :isActive WHERE id = :id")
    suspend fun setScheduleActive(id: Long, isActive: Boolean)

    // Logs
    @Query("SELECT * FROM session_logs ORDER BY startTime DESC")
    fun getLogsFlow(): Flow<List<SessionLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: SessionLog)
}
