package org.wisefowl.chai.utilities.insomnia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.wisefowl.chai.R
import kotlin.math.ceil

enum class InsomniaMode {
    IDLE,
    TIMED,
    INSOMNIA
}

data class InsomniaState(
    val mode: InsomniaMode = InsomniaMode.IDLE,
    val remainingSec: Int = 0,
    val targetSec: Int = 60,
    val addedSec: Int = 0,
    val defaultSec: Int = 60,
    val deadlineElapsedMs: Long = 0L
)

/**
 * Idiomatic Android Stay Awake / Insomnia foreground service.
 *
 * Uses a PowerManager screen wake lock rather than mutating Settings.System.SCREEN_OFF_TIMEOUT,
 * so the user's system timeout is never altered and always takes effect automatically when the
 * timer expires, the service stops, or the screen is turned off via the power button.
 */
class InsomniaService : Service() {

    companion object {
        const val ACTION_TAP = "org.wisefowl.chai.INSOMNIA_TAP"
        const val ACTION_EXTEND = "org.wisefowl.chai.INSOMNIA_EXTEND"
        const val ACTION_INSOMNIA = "org.wisefowl.chai.INSOMNIA_UNLIMITED"
        const val ACTION_STOP = "org.wisefowl.chai.INSOMNIA_STOP"
        const val EXTRA_MINUTES = "extra_minutes"

        private const val PREFS_NAME = "chai_insomnia"
        private const val KEY_STEP_MINUTES = "step_minutes"
        private const val DEFAULT_STEP_MINUTES = 5

        private const val CHANNEL_ID = "chai_insomnia"
        private const val NOTIFICATION_ID = 4203

        private val _state = MutableStateFlow(InsomniaState())
        val state: StateFlow<InsomniaState> = _state.asStateFlow()

        private val _stepMinutes = MutableStateFlow(DEFAULT_STEP_MINUTES)
        val stepMinutes: StateFlow<Int> = _stepMinutes.asStateFlow()

        fun loadStepMinutes(context: Context): Int {
            val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_STEP_MINUTES, DEFAULT_STEP_MINUTES)
                .coerceIn(1, 120)
            _stepMinutes.value = saved
            return saved
        }

        fun saveStepMinutes(context: Context, minutes: Int): Int {
            val clamped = minutes.coerceIn(1, 120)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_STEP_MINUTES, clamped)
                .apply()
            _stepMinutes.value = clamped
            requestTileSync(context)
            return clamped
        }

        /**
         * Reads the system screen-off timeout without ever modifying it.
         */
        fun getDefaultTimeoutSeconds(context: Context): Int {
            val ms = try {
                Settings.System.getInt(
                    context.contentResolver,
                    Settings.System.SCREEN_OFF_TIMEOUT,
                    60_000
                )
            } catch (_: Exception) {
                60_000
            }
            if (ms <= 0 || ms > 3_600_000) return 60
            return (ms / 1000).coerceAtLeast(1)
        }

        fun refreshIdleDefault(context: Context) {
            if (_state.value.mode == InsomniaMode.IDLE) {
                val defSec = getDefaultTimeoutSeconds(context)
                _state.value = InsomniaState(
                    mode = InsomniaMode.IDLE,
                    remainingSec = 0,
                    targetSec = defSec,
                    addedSec = 0,
                    defaultSec = defSec,
                    deadlineElapsedMs = 0L
                )
            }
        }

        /**
         * Quick Settings tile tap behavior:
         * - From IDLE or TIMED: add +stepMinutes to screen-awake duration.
         * - From INSOMNIA: turn off and return to system default timeout.
         */
        fun tap(context: Context) {
            if (_state.value.mode == InsomniaMode.INSOMNIA) {
                stop(context)
                return
            }
            startForegroundAction(context, Intent(context, InsomniaService::class.java).apply {
                action = ACTION_TAP
            })
        }

        fun extend(context: Context, minutes: Int = 0) {
            startForegroundAction(context, Intent(context, InsomniaService::class.java).apply {
                action = ACTION_EXTEND
                if (minutes > 0) putExtra(EXTRA_MINUTES, minutes)
            })
        }

        fun startInsomnia(context: Context) {
            startForegroundAction(context, Intent(context, InsomniaService::class.java).apply {
                action = ACTION_INSOMNIA
            })
        }

        fun stop(context: Context) {
            if (_state.value.mode == InsomniaMode.IDLE) {
                refreshIdleDefault(context)
                requestTileSync(context)
                return
            }
            val intent = Intent(context, InsomniaService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                // Service already stopped
                val defSec = getDefaultTimeoutSeconds(context)
                _state.value = InsomniaState(mode = InsomniaMode.IDLE, targetSec = defSec, defaultSec = defSec)
                requestTileSync(context)
            }
        }

        private fun startForegroundAction(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun requestTileSync(context: Context) {
            try {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, InsomniaTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        fun formatDurationShort(sec: Int): String {
            if (sec <= 0) return "Never"
            if (sec < 60) return "${sec}s"
            val m = sec / 60
            val r = sec % 60
            return if (r == 0) {
                if (m >= 60 && m % 60 == 0) "${m / 60}h" else "${m}m"
            } else {
                "${m}m${r}s"
            }
        }

        fun formatCountdown(sec: Int): String {
            val s = sec.coerceAtLeast(0)
            val h = s / 3600
            val m = (s % 3600) / 60
            val rem = s % 60
            return if (h > 0) {
                String.format("%d:%02d:%02d", h, m, rem)
            } else {
                String.format("%d:%02d", m, rem)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var screenOffReceiverRegistered = false
    private var lastSyncedTileMinute = -1

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopAndDispel()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        loadStepMinutes(this)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAndDispel()
                return START_NOT_STICKY
            }
            ACTION_INSOMNIA -> {
                enterInsomniaMode()
            }
            ACTION_EXTEND -> {
                val mins = intent.getIntExtra(EXTRA_MINUTES, 0)
                extendTimedMode(mins)
            }
            ACTION_TAP -> {
                if (_state.value.mode == InsomniaMode.INSOMNIA) {
                    stopAndDispel()
                    return START_NOT_STICKY
                }
                extendTimedMode(0)
            }
            else -> {
                if (_state.value.mode == InsomniaMode.IDLE) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        tickJob?.cancel()
        releaseWakeLock()
        unregisterScreenOffReceiver()
        resetIdleState()
        requestTileSync(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun extendTimedMode(requestedMinutes: Int) {
        val stepMin = if (requestedMinutes > 0) requestedMinutes.coerceIn(1, 120) else loadStepMinutes(this)
        val stepSec = stepMin * 60
        val nowMs = SystemClock.elapsedRealtime()
        val current = _state.value

        val newState = if (current.mode != InsomniaMode.TIMED) {
            val defSec = getDefaultTimeoutSeconds(this)
            val addedSec = stepSec
            val targetSec = defSec + addedSec
            val deadlineMs = nowMs + targetSec * 1000L
            InsomniaState(
                mode = InsomniaMode.TIMED,
                remainingSec = targetSec,
                targetSec = targetSec,
                addedSec = addedSec,
                defaultSec = defSec,
                deadlineElapsedMs = deadlineMs
            )
        } else {
            val addedSec = current.addedSec + stepSec
            val targetSec = current.defaultSec + addedSec
            val deadlineMs = maxOf(nowMs, current.deadlineElapsedMs) + stepSec * 1000L
            val remSec = computeRemainingSec(deadlineMs, nowMs)
            current.copy(
                mode = InsomniaMode.TIMED,
                remainingSec = remSec,
                targetSec = targetSec,
                addedSec = addedSec,
                deadlineElapsedMs = deadlineMs
            )
        }

        _state.value = newState
        lastSyncedTileMinute = newState.remainingSec / 60
        acquireScreenWakeLock(timeoutMs = (newState.deadlineElapsedMs - nowMs).coerceAtLeast(1_000L))
        registerScreenOffReceiver()
        promoteToForeground(newState)
        startCountdownTicker()
        requestTileSync(this)
    }

    private fun enterInsomniaMode() {
        tickJob?.cancel()
        tickJob = null
        val defSec = if (_state.value.mode == InsomniaMode.IDLE) {
            getDefaultTimeoutSeconds(this)
        } else {
            _state.value.defaultSec
        }
        val newState = InsomniaState(
            mode = InsomniaMode.INSOMNIA,
            remainingSec = -1,
            targetSec = 0,
            addedSec = 0,
            defaultSec = defSec,
            deadlineElapsedMs = 0L
        )
        _state.value = newState
        lastSyncedTileMinute = -1
        acquireScreenWakeLock(timeoutMs = null)
        registerScreenOffReceiver()
        promoteToForeground(newState)
        requestTileSync(this)
    }

    private fun stopAndDispel() {
        tickJob?.cancel()
        tickJob = null
        releaseWakeLock()
        unregisterScreenOffReceiver()
        resetIdleState()
        requestTileSync(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun resetIdleState() {
        val defSec = getDefaultTimeoutSeconds(this)
        _state.value = InsomniaState(
            mode = InsomniaMode.IDLE,
            remainingSec = 0,
            targetSec = defSec,
            addedSec = 0,
            defaultSec = defSec,
            deadlineElapsedMs = 0L
        )
        lastSyncedTileMinute = -1
    }

    private fun startCountdownTicker() {
        tickJob?.cancel()
        tickJob = serviceScope.launch {
            while (isActive) {
                delay(1_000L)
                val current = _state.value
                if (current.mode != InsomniaMode.TIMED) break
                val remSec = computeRemainingSec(current.deadlineElapsedMs, SystemClock.elapsedRealtime())
                if (remSec <= 0) {
                    stopAndDispel()
                    break
                }
                if (remSec != current.remainingSec) {
                    _state.value = current.copy(remainingSec = remSec)
                    val minuteBucket = remSec / 60
                    if (minuteBucket != lastSyncedTileMinute) {
                        lastSyncedTileMinute = minuteBucket
                        requestTileSync(this@InsomniaService)
                    }
                }
            }
        }
    }

    private fun computeRemainingSec(deadlineElapsedMs: Long, nowElapsedMs: Long): Int {
        val diffMs = deadlineElapsedMs - nowElapsedMs
        if (diffMs <= 0L) return 0
        return ceil(diffMs / 1000.0).toInt().coerceAtLeast(0)
    }

    @Suppress("DEPRECATION")
    private fun acquireScreenWakeLock(timeoutMs: Long?) {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "chai:insomnia").apply {
            setReferenceCounted(false)
        }
        try {
            if (timeoutMs != null) {
                wl.acquire(timeoutMs)
            } else {
                wl.acquire()
            }
            wakeLock = wl
        } catch (_: Exception) {
            wakeLock = null
        }
    }

    private fun releaseWakeLock() {
        val wl = wakeLock ?: return
        try {
            if (wl.isHeld) {
                wl.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        screenOffReceiverRegistered = true
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: Exception) {
        }
        screenOffReceiverRegistered = false
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Insomnia (Stay Awake)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps screen awake for a timed duration or until locked"
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(current: InsomniaState): Notification {
        val openIntent = Intent(this, InsomniaActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            30,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, InsomniaService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            31,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_insomnia)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)

        if (current.mode == InsomniaMode.TIMED) {
            val stepMin = loadStepMinutes(this)
            val extendIntent = Intent(this, InsomniaService::class.java).apply {
                action = ACTION_EXTEND
            }
            val extendPi = PendingIntent.getService(
                this,
                32,
                extendIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val insomniaIntent = Intent(this, InsomniaService::class.java).apply {
                action = ACTION_INSOMNIA
            }
            val insomniaPi = PendingIntent.getService(
                this,
                33,
                insomniaIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val remainingMs = (current.deadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            val wallClockDeadlineMs = System.currentTimeMillis() + remainingMs

            builder
                .setContentTitle("Staying awake (+${formatDurationShort(current.addedSec)})")
                .setContentText("Default ${formatDurationShort(current.defaultSec)} • Resets on lock")
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(wallClockDeadlineMs)
                .setShowWhen(true)
                .addAction(0, "+${stepMin}m", extendPi)
                .addAction(0, "Insomnia", insomniaPi)
                .addAction(0, "Turn Off", stopPi)
        } else {
            builder
                .setContentTitle("Insomnia active")
                .setContentText("Screen stays awake until locked or turned off")
                .setShowWhen(false)
                .addAction(0, "Turn Off", stopPi)
        }

        return builder.build()
    }

    private fun promoteToForeground(current: InsomniaState) {
        val notification = buildNotification(current)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
