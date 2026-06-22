package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "blocked_apps")
data class BlockedApp(
    @PrimaryKey val packageName: String,
    val appName: String,
    val isSystem: Boolean = false,
    val category: String = "Social Media" // Presets: "Social Media", "Games", "Short Video", "Other"
)

@Entity(tableName = "block_sessions")
data class BlockSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val mode: String, // "Block Now" or "Schedule"
    val isStrict: Boolean = true,
    val isActive: Boolean = true
)

@Entity(tableName = "block_schedules")
data class BlockSchedule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val daysOfWeek: String, // Comma-separated integers: "1,2,3,4,5" (1 = Sunday, 2 = Monday, etc.)
    val isActive: Boolean = true
)

@Entity(tableName = "session_logs")
data class SessionLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionName: String,
    val startTime: Long,
    val durationMs: Long,
    val completed: Boolean = true
)
