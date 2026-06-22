package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

class LockInViewModel(private val repository: LockInRepository) : ViewModel() {

    val isPremium: StateFlow<Boolean> = repository.isPremium
    val blockedApps: StateFlow<List<BlockedApp>> = repository.blockedApps
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val activeSessions = repository.activeSessions
    val schedules: StateFlow<List<BlockSchedule>> = repository.schedules
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val logs = repository.logs
    val installedApps = repository.installedApps

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _selectedCategoryFilter = MutableStateFlow<String?>(null)
    val selectedCategoryFilter = _selectedCategoryFilter.asStateFlow()

    // Filtered installed apps
    val filteredApps: StateFlow<List<AppInfo>> = combine(
        installedApps,
        blockedApps,
        searchQuery,
        selectedCategoryFilter
    ) { installed, blocked, query, category ->
        val blockedPackages = blocked.map { it.packageName }.toSet()
        installed.filter { app ->
            val matchesQuery = app.appName.contains(query, ignoreCase = true) || app.packageName.contains(query, ignoreCase = true)
            val matchesCategory = category == null || app.category == category
            matchesQuery && matchesCategory
        }.sortedWith(compareBy({ !blockedPackages.contains(it.packageName) }, { it.appName.lowercase() }))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Show Paywall state
    private val _showPaywall = MutableStateFlow(false)
    val showPaywall = _showPaywall.asStateFlow()

    fun setShowPaywall(show: Boolean) {
        _showPaywall.value = show
    }

    fun setPremium(enabled: Boolean) {
        repository.setPremium(enabled)
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectCategoryFilter(category: String?) {
        _selectedCategoryFilter.value = category
    }

    fun loadApps() {
        viewModelScope.launch {
            repository.loadInstalledApps()
        }
    }

    // Blocked package logic
    fun toggleAppBlock(packageName: String, appName: String, isSystem: Boolean, category: String) {
        viewModelScope.launch {
            val isCurrentlyBlocked = blockedApps.value.any { it.packageName == packageName }
            if (isCurrentlyBlocked) {
                repository.removeBlockedAppByPackage(packageName)
            } else {
                val success = repository.addBlockedApp(packageName, appName, isSystem, category)
                if (!success) {
                    _showPaywall.value = true // Trigger Paywall
                }
            }
        }
    }

    // Active session logic
    fun startSession(durationMs: Long, isStrict: Boolean = true) {
        viewModelScope.launch {
            // Check if there are active sessions first (can expire or clear them)
            repository.startSession(durationMs, "Focus Block", isStrict)
        }
    }

    fun cancelActiveSessions() {
        viewModelScope.launch {
            repository.cancelActiveSessions()
        }
    }

    // Schedule logic
    fun addSchedule(label: String, startHour: Int, startMinute: Int, endHour: Int, endMinute: Int, daysOfWeek: List<Int>): Boolean {
        // Enforce Premium limit check if needed
        // If creating a 2nd schedule and isPremium is false, trigger paywall
        val currentSchedulesCount = schedules.value.size
        if (currentSchedulesCount >= 1 && !isPremium.value) {
            _showPaywall.value = true
            return false
        }

        viewModelScope.launch {
            val daysStr = daysOfWeek.joinToString(",")
            repository.addSchedule(label, startHour, startMinute, endHour, endMinute, daysStr)
        }
        return true
    }

    fun deleteSchedule(schedule: BlockSchedule) {
        viewModelScope.launch {
            repository.deleteSchedule(schedule)
        }
    }

    fun toggleSchedule(id: Long, isActive: Boolean) {
        viewModelScope.launch {
            repository.toggleSchedule(id, isActive)
        }
    }

    // Check Permissions
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_GENERIC)
        for (service in enabledServices) {
            if (service.resolveInfo.serviceInfo.packageName == context.packageName) {
                return true
            }
        }
        return false
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    fun requestBatteryOptimizationExemption(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        context.startActivity(intent)
    }

    // Stats calculations
    val statsFlow = combine(logs, activeSessions) { logsList, sessions ->
        val completedCount = logsList.filter { it.completed }.size
        val totalTimeProtectedMs = logsList.filter { it.completed }.sumOf { it.durationMs }
        val totalTimeMinutes = totalTimeProtectedMs / (1000 * 60)
        
        // Simple streak calculation (daily)
        val streak = calculateDailyStreak(logsList)

        StatsData(
            sessionsCompleted = completedCount,
            totalMinutesProtected = totalTimeMinutes,
            streakDays = streak
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StatsData(0, 0L, 0))

    private fun calculateDailyStreak(logsList: List<SessionLog>): Int {
        if (logsList.isEmpty()) return 0
        
        // Sorting items by startTime descending
        val sortedLogs = logsList.filter { it.completed }.sortedByDescending { it.startTime }
        if (sortedLogs.isEmpty()) return 0

        var streak = 0
        val cal = Calendar.getInstance()
        val now = cal.timeInMillis

        // Set to start of today
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        var nextExpectedDayStart = cal.timeInMillis

        for (log in sortedLogs) {
            val logTime = log.startTime
            if (logTime >= nextExpectedDayStart) {
                // First log of that day
                streak++
                // Move backward by 1 day
                cal.add(Calendar.DAY_OF_YEAR, -1)
                nextExpectedDayStart = cal.timeInMillis
            } else if (logTime >= nextExpectedDayStart - (24 * 60 * 60 * 1000)) {
                // Log belongs to previous day, matches expectation
                // continue check
            } else {
                // Gap too large, streak broken
                break
            }
        }
        return streak
    }
}

data class StatsData(
    val sessionsCompleted: Int,
    val totalMinutesProtected: Long,
    val streakDays: Int
)

class LockInViewModelFactory(private val repository: LockInRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LockInViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return LockInViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
