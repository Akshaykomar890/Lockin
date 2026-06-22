package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.example.data.AppDatabase
import com.example.data.BlockSchedule
import com.example.ui.BlockOverlayActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Calendar

class LockInAccessibilityService : AccessibilityService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    private var blockedPackages = setOf<String>()
    private var isManualSessionActive = false
    private var currentSchedules = listOf<BlockSchedule>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d("LockInAccessibility", "Accessibility service connected")
        
        val dao = AppDatabase.getDatabase(this).lockInDao()
        
        serviceScope.launch {
            combine(
                dao.getBlockedApps(),
                dao.getActiveSessionsFlow(),
                dao.getSchedulesFlow()
            ) { apps, sessions, schedules ->
                val nowMs = System.currentTimeMillis()
                val activeBlockNowSessions = sessions.filter { nowMs < it.endTime }
                
                blockedPackages = apps.map { it.packageName }.toSet()
                isManualSessionActive = activeBlockNowSessions.isNotEmpty()
                currentSchedules = schedules.filter { it.isActive }
                
                Log.d("LockInAccessibility", "Cache updated: AppCount=${blockedPackages.size}, isManualActive=$isManualSessionActive, schedulesActive=${currentSchedules.size}")
            }.collect {}
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        
        val targetPackage = event.packageName?.toString() ?: return
        
        // Don't block our own package
        if (targetPackage == packageName) return
        
        val isScheduleActiveNow = isAnyScheduleActiveNow()
        val finalSessionActive = isManualSessionActive || isScheduleActiveNow
        
        if (!finalSessionActive) return

        val isBlockedApp = blockedPackages.contains(targetPackage)
        val isRestrictedSystemApp = isStrictSystemApp(targetPackage)

        if (isBlockedApp || isRestrictedSystemApp) {
            val intent = Intent(this, BlockOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("BLOCKED_PACKAGE", targetPackage)
                putExtra("IS_SYSTEM_LOCK", isRestrictedSystemApp)
            }
            startActivity(intent)
        }
    }

    private fun isStrictSystemApp(packageName: String): Boolean {
        val lower = packageName.lowercase()
        // If they open settings or installer, we intercept and redirect them to overlay, effectively locking settings/uninstall
        return lower.contains("settings") || 
               lower.contains("packageinstaller") || 
               lower.contains("vending") || 
               lower.contains("play.store")
    }

    private fun isAnyScheduleActiveNow(): Boolean {
        if (currentSchedules.isEmpty()) return false
        
        val now = Calendar.getInstance()
        val currentDay = now.get(Calendar.DAY_OF_WEEK) // 1 = Sunday, 2 = Monday, etc.
        val currentHour = now.get(Calendar.HOUR_OF_DAY)
        val currentMinute = now.get(Calendar.MINUTE)
        val currentMinutesSinceMidnight = currentHour * 60 + currentMinute

        for (schedule in currentSchedules) {
            val daysList = schedule.daysOfWeek.split(",").mapNotNull { it.trim().toIntOrNull() }
            if (currentDay in daysList) {
                val startMinutes = schedule.startHour * 60 + schedule.startMinute
                val endMinutes = schedule.endHour * 60 + schedule.endMinute
                
                if (startMinutes <= endMinutes) {
                    if (currentMinutesSinceMidnight in startMinutes..endMinutes) {
                        return true
                    }
                } else {
                    // Over midnight schedules
                    if (currentMinutesSinceMidnight >= startMinutes || currentMinutesSinceMidnight <= endMinutes) {
                        return true
                    }
                }
            }
        }
        return false
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
