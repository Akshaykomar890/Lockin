package com.example.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.example.data.AppDatabase
import com.example.data.BlockSession
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

class BlockOverlayActivity : ComponentActivity() {

    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        // Show on top of screen lock
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        prefs = getSharedPreferences("lockin_prefs", Context.MODE_PRIVATE)

        val blockedPackage = intent.getStringExtra("BLOCKED_PACKAGE") ?: ""
        val isSystemLock = intent.getBooleanExtra("IS_SYSTEM_LOCK", false)

        setContent {
            MyApplicationTheme {
                BlockOverlayScreen(
                    blockedPackage = blockedPackage,
                    isSystemLock = isSystemLock,
                    onUnlockSuccess = {
                        finish()
                    },
                    onGoToLauncher = {
                        val startMain = Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        startActivity(startMain)
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockOverlayScreen(
    blockedPackage: String,
    isSystemLock: Boolean,
    onUnlockSuccess: () -> Unit,
    onGoToLauncher: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { AppDatabase.getDatabase(context).lockInDao() }
    
    // Check if there is an active manual session and calculate remaining time
    var activeSession by remember { mutableStateOf<BlockSession?>(null) }
    var timeRemainingMs by remember { mutableLongStateOf(0L) }
    
    // Hold to confirm states
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var isHolding by remember { mutableStateOf(false) }
    
    // Delayed unlock states (10 minutes config)
    val prefs = remember { context.getSharedPreferences("lockin_prefs", Context.MODE_PRIVATE) }
    var delayEndTime by remember { mutableLongStateOf(prefs.getLong("unlock_delay_end_time", 0L)) }
    var currentNow by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val delayTimeRemainingSeconds = remember(currentNow, delayEndTime) {
        val rem = (delayEndTime - currentNow) / 1000
        if (rem > 0) rem else 0
    }

    // Intercept Back button so user cannot back out of the overlay
    BackHandler(enabled = true) {
        // Do nothing to absorb back gesture
    }

    // Tick current clock time
    LaunchedEffect(Unit) {
        while (true) {
            currentNow = System.currentTimeMillis()
            delay(1000)
        }
    }

    // Pull Active Session Info
    LaunchedEffect(Unit) {
        val sessions = dao.getActiveSessionsFlow().firstOrNull() ?: emptyList()
        val now = System.currentTimeMillis()
        val currentActive = sessions.firstOrNull { now < it.endTime }
        activeSession = currentActive
        if (currentActive != null) {
            timeRemainingMs = currentActive.endTime - now
        }
    }

    // Count down remaining session time
    LaunchedEffect(activeSession, timeRemainingMs) {
        if (activeSession != null && timeRemainingMs > 0) {
            var temp = timeRemainingMs
            while (temp > 0) {
                delay(1000)
                temp -= 1000
                timeRemainingMs = temp
            }
            // Session expired! Auto unlock
            onUnlockSuccess()
        }
    }

    // Handles the 10-second hold-to-confirm progress logic
    LaunchedEffect(isHolding) {
        if (isHolding) {
            val step = 0.05f // increment every 50ms
            while (holdProgress < 1f && isHolding) {
                delay(50)
                holdProgress += step
            }
            if (holdProgress >= 1f) {
                // Hold is complete! Trigger the 10-minute delayed unlock
                val tenMinutesFromNow = System.currentTimeMillis() + (10 * 60 * 1000) // 10 minutes
                prefs.edit().putLong("unlock_delay_end_time", tenMinutesFromNow).apply()
                delayEndTime = tenMinutesFromNow
                holdProgress = 0f
                isHolding = false
            }
        } else {
            // Decelerate if let go
            while (holdProgress > 0f && !isHolding) {
                delay(30)
                holdProgress = (holdProgress - 0.1f).coerceAtLeast(0f)
            }
        }
    }

    // If 10-min bypass timer finishes, unlock!
    LaunchedEffect(delayTimeRemainingSeconds) {
        if (delayEndTime > 0L && delayTimeRemainingSeconds <= 0L) {
            // Deactivate session
            scope.launch {
                dao.deactivateAllSessions()
                prefs.edit().remove("unlock_delay_end_time").apply()
                delayEndTime = 0L
                onUnlockSuccess()
            }
        }
    }

    // Theme color palettes: Deep obsidian & glowing mint/neon green
    // Theme style: Dynamic gradients and material values
    val systemGradient = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surface
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(systemGradient)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // TOP PART: Header
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 24.dp)
            ) {
                Surface(
                    color = if (isSystemLock) MaterialTheme.colorScheme.error.copy(alpha = 0.15f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    shape = CircleShape,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isSystemLock) Icons.Default.Warning else Icons.Default.Lock,
                            contentDescription = "🔒 App Blocked",
                            tint = if (isSystemLock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                
                Text(
                    text = if (isSystemLock) "STRICT LOCKDOWN ACTIVE" else "STAY LOCKED IN",
                    style = MaterialTheme.typography.titleMedium.copy(
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSystemLock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Text(
                    text = if (isSystemLock) {
                        "Settings and uninstallation are completely locked during active focus sessions to prevent bypass."
                    } else {
                        "Stay locked in. Your focus session is active. You got this."
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 20.sp
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // MIDDLE PART: Focus Stats or Delayed Timer
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                if (delayEndTime > 0L) {
                    // Delayed Unlock is Active
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Timer,
                                contentDescription = "Friction Delay",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Emergency Delay Timer",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "To prevent impulsive bypass, a 10-minute delay has been enforced. Leave your phone alone. Trust the system.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            val minutes = delayTimeRemainingSeconds / 60
                            val seconds = delayTimeRemainingSeconds % 60
                            Text(
                                text = String.format("%02d:%02d", minutes, seconds),
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.error,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                } else if (activeSession != null) {
                    // Standard countdown
                    val totalSeconds = timeRemainingMs / 1000
                    val minutes = totalSeconds / 60
                    val seconds = totalSeconds % 60
                    
                    Text(
                        text = "TIME REMAINING IN SESSION",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = String.format("%02d:%02d", minutes, seconds),
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = (-2).sp
                        )
                    )
                } else {
                    // Scheduled block or default block
                    Text(
                        text = "SCHEDULED LOCK ACTIVE",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "This app is locked by your active recurring schedule.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // BOTTOM PART: Emergency Button & Home escape
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = 24.dp)
            ) {
                if (delayEndTime == 0L) {
                    // Hold to Override Button
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .clip(MaterialTheme.shapes.extraLarge)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        isHolding = true
                                        tryAwaitRelease()
                                        isHolding = false
                                    }
                                )
                            }
                    ) {
                        // Drawing progress bar background
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(holdProgress)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                                .align(Alignment.CenterStart)
                        )
                        
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (isHolding) "HOLD FOR 10 SECONDS..." else "HOLD TO OVERRIDE",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (isHolding) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    letterSpacing = 1.sp
                                )
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Triggers a compulsory 10-minute delayed unlock. No skip.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = { onGoToLauncher() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("GO BACK (HOME SCREEN)")
                }
            }
        }
    }
}
