package com.example.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LockInRepository(
    private val context: Context,
    private val lockInDao: LockInDao
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("lockin_prefs", Context.MODE_PRIVATE)
    
    private val _isPremium = MutableStateFlow(prefs.getBoolean("is_premium", false))
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    fun setPremium(enabled: Boolean) {
        prefs.edit().putBoolean("is_premium", enabled).apply()
        _isPremium.value = enabled
    }

    // Installed apps caching / listing
    private val _installedApps = MutableStateFlow<List<AppInfo>>(emptyList())
    val installedApps: StateFlow<List<AppInfo>> = _installedApps.asStateFlow()

    fun loadInstalledApps() {
        val pm = context.packageManager
        val packages = pm.getInstalledPackages(0)
        val list = packages.mapNotNull { pkg ->
            val appLabel = pkg.applicationInfo?.loadLabel(pm)?.toString() ?: pkg.packageName
            val isSystem = (pkg.applicationInfo?.flags?.and(android.content.pm.ApplicationInfo.FLAG_SYSTEM)) != 0
            
            // Filter out our own app package to prevent blocking ourselves
            if (pkg.packageName == context.packageName) return@mapNotNull null
            
            AppInfo(
                packageName = pkg.packageName,
                appName = appLabel,
                isSystem = isSystem,
                category = getPresetCategoryForPackage(pkg.packageName)
            )
        }.sortedBy { it.appName.lowercase() }
        _installedApps.value = list
    }

    private fun getPresetCategoryForPackage(packageName: String): String {
        return when {
            packageName.contains("facebook") || packageName.contains("instagram") || 
            packageName.contains("twitter") || packageName.contains("tiktok") || 
            packageName.contains("reddit") || packageName.contains("snapchat") ||
            packageName.contains("linkedin") -> "Social Media"
            
            packageName.contains("youtube") || packageName.contains("netflix") || 
            packageName.contains("twitch") || packageName.contains("disney") || 
            packageName.contains("hulu") -> "Short Video"
            
            packageName.contains("game") || packageName.contains("candycrush") || 
            packageName.contains("pubg") || packageName.contains("roblox") ||
            packageName.contains("minecraft") || packageName.contains("clash") -> "Games"
            
            else -> "Other"
        }
    }

    // Blocked Apps
    val blockedApps: Flow<List<BlockedApp>> = lockInDao.getBlockedApps()

    suspend fun addBlockedApp(packageName: String, appName: String, isSystem: Boolean, category: String): Boolean {
        // Enforce Free tier limit: max 1 app unless premium
        if (!_isPremium.value) {
            val currentCount = lockInDao.getBlockedAppsList().size
            if (currentCount >= 1 && !lockInDao.isAppBlocked(packageName)) {
                return false // Triggers Paywall in UI
            }
        }
        lockInDao.insertBlockedApp(BlockedApp(packageName, appName, isSystem, category))
        return true
    }

    suspend fun removeBlockedAppByPackage(packageName: String) {
        lockInDao.deleteBlockedAppByPackage(packageName)
    }

    // Active Sessions
    val activeSessions: Flow<List<BlockSession>> = lockInDao.getActiveSessionsFlow()

    suspend fun startSession(durationMs: Long, mode: String, isStrict: Boolean = true): Long {
        val startTime = System.currentTimeMillis()
        val endTime = startTime + durationMs
        
        lockInDao.deactivateAllSessions() // Clean any remaining active sessions first
        
        val session = BlockSession(
            startTime = startTime,
            endTime = endTime,
            mode = mode,
            isStrict = isStrict,
            isActive = true
        )
        val id = lockInDao.insertSession(session)
        
        // Log the start of session
        lockInDao.insertLog(
            SessionLog(
                sessionName = "$mode Session",
                startTime = startTime,
                durationMs = durationMs,
                completed = true // Default completed to true, can update if cancelled via long hold override
            )
        )
        return id
    }

    suspend fun checkAndExpireSessions(): Boolean {
        var changed = false
        val now = System.currentTimeMillis()
        val active = lockInDao.getActiveSessions()
        for (session in active) {
            if (now >= session.endTime) {
                lockInDao.deactivateSession(session.id)
                changed = true
            }
        }
        return changed
    }

    suspend fun cancelActiveSessions() {
        lockInDao.deactivateAllSessions()
    }

    // Schedules
    val schedules: Flow<List<BlockSchedule>> = lockInDao.getSchedulesFlow()

    suspend fun addSchedule(label: String, startHour: Int, startMinute: Int, endHour: Int, endMinute: Int, daysOfWeek: String): Boolean {
        // Enforce free tier limits if needed (max 1 schedule for example)
        // If the user attempts to add a 2nd schedule, it triggers the paywall
        val schedule = BlockSchedule(
            label = label,
            startHour = startHour,
            startMinute = startMinute,
            endHour = endHour,
            endMinute = endMinute,
            daysOfWeek = daysOfWeek,
            isActive = true
        )
        lockInDao.insertSchedule(schedule)
        return true
    }

    suspend fun toggleSchedule(id: Long, isActive: Boolean) {
        lockInDao.setScheduleActive(id, isActive)
    }

    suspend fun deleteSchedule(schedule: BlockSchedule) {
        lockInDao.deleteSchedule(schedule)
    }

    // Logs & Stats
    val logs: Flow<List<SessionLog>> = lockInDao.getLogsFlow()
}

data class AppInfo(
    val packageName: String,
    val appName: String,
    val isSystem: Boolean,
    val category: String
)
