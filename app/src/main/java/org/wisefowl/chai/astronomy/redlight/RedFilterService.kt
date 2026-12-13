package org.wisefowl.chai.astronomy.redlight

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.wisefowl.chai.R

/**
 * System-wide red-light screen overlay to preserve dark adaptation across all apps
 * during stargazing and night photography.
 */
class RedFilterService : Service() {

    companion object {
        const val ACTION_START = "org.wisefowl.chai.RED_FILTER_START"
        const val ACTION_UPDATE = "org.wisefowl.chai.RED_FILTER_UPDATE"
        const val ACTION_STOP = "org.wisefowl.chai.RED_FILTER_STOP"
        const val EXTRA_INTENSITY = "extra_intensity" // 10..90
        const val EXTRA_KEEP_UNLOCKED_DIM = "extra_keep_unlocked_dim"

        private const val PREFS_NAME = "chai_red_filter"
        private const val KEY_INTENSITY = "intensity"
        private const val KEY_KEEP_UNLOCKED_DIM = "keep_unlocked_dim"
        private const val DEFAULT_INTENSITY = 55

        private const val CHANNEL_ID = "chai_red_filter"
        private const val NOTIFICATION_ID = 4202

        private val _isEnabled = MutableStateFlow(false)
        val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

        private val _intensity = MutableStateFlow(DEFAULT_INTENSITY)
        val intensity: StateFlow<Int> = _intensity.asStateFlow()

        private val _keepUnlockedDim = MutableStateFlow(false)
        val keepUnlockedDim: StateFlow<Boolean> = _keepUnlockedDim.asStateFlow()

        fun loadSavedIntensity(context: Context): Int {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getInt(KEY_INTENSITY, DEFAULT_INTENSITY).coerceIn(10, 90)
            val savedKeepDim = prefs.getBoolean(KEY_KEEP_UNLOCKED_DIM, false)
            _intensity.value = saved
            _keepUnlockedDim.value = savedKeepDim
            return saved
        }

        private fun persistIntensity(context: Context, level: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_INTENSITY, level.coerceIn(10, 90))
                .apply()
        }

        private fun persistKeepUnlockedDim(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_KEEP_UNLOCKED_DIM, enabled)
                .apply()
        }

        fun start(
            context: Context,
            intensity: Int = loadSavedIntensity(context),
            keepUnlockedDim: Boolean = _keepUnlockedDim.value
        ) {
            val clamped = intensity.coerceIn(10, 90)
            persistIntensity(context, clamped)
            persistKeepUnlockedDim(context, keepUnlockedDim)
            _intensity.value = clamped
            _keepUnlockedDim.value = keepUnlockedDim
            val intent = Intent(context, RedFilterService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_INTENSITY, clamped)
                putExtra(EXTRA_KEEP_UNLOCKED_DIM, keepUnlockedDim)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun updateIntensity(context: Context, intensity: Int) {
            val clamped = intensity.coerceIn(10, 90)
            _intensity.value = clamped
            persistIntensity(context, clamped)
            if (!_isEnabled.value) return
            val intent = Intent(context, RedFilterService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_INTENSITY, clamped)
                putExtra(EXTRA_KEEP_UNLOCKED_DIM, _keepUnlockedDim.value)
            }
            context.startService(intent)
        }

        fun setKeepUnlockedDim(context: Context, enabled: Boolean) {
            _keepUnlockedDim.value = enabled
            persistKeepUnlockedDim(context, enabled)
            if (!_isEnabled.value) return
            val intent = Intent(context, RedFilterService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_INTENSITY, _intensity.value)
                putExtra(EXTRA_KEEP_UNLOCKED_DIM, enabled)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, RedFilterService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        private fun requestTileSync(context: Context) {
            try {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, RedFilterTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var screenDimWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        loadSavedIntensity(this)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                removeOverlay()
                releaseScreenDimWakeLock()
                _isEnabled.value = false
                requestTileSync(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val level = intent.getIntExtra(EXTRA_INTENSITY, _intensity.value).coerceIn(10, 90)
                val keepDim = intent.getBooleanExtra(EXTRA_KEEP_UNLOCKED_DIM, _keepUnlockedDim.value)
                _intensity.value = level
                _keepUnlockedDim.value = keepDim
                persistIntensity(this, level)
                persistKeepUnlockedDim(this, keepDim)
                if (_isEnabled.value) {
                    showOrUpdateOverlay(level, keepDim)
                    updateNotification(level, keepDim)
                    requestTileSync(this)
                }
            }
            else -> {
                if (!Settings.canDrawOverlays(this)) {
                    releaseScreenDimWakeLock()
                    _isEnabled.value = false
                    requestTileSync(this)
                    stopSelf()
                    return START_NOT_STICKY
                }
                val savedLevel = loadSavedIntensity(this)
                val level = intent?.getIntExtra(EXTRA_INTENSITY, savedLevel)?.coerceIn(10, 90)
                    ?: savedLevel
                val keepDim = intent?.getBooleanExtra(EXTRA_KEEP_UNLOCKED_DIM, _keepUnlockedDim.value)
                    ?: _keepUnlockedDim.value
                _intensity.value = level
                _keepUnlockedDim.value = keepDim
                persistIntensity(this, level)
                persistKeepUnlockedDim(this, keepDim)
                promoteToForeground(level, keepDim)
                showOrUpdateOverlay(level, keepDim)
                _isEnabled.value = overlayView != null
                requestTileSync(this)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeOverlay()
        releaseScreenDimWakeLock()
        _isEnabled.value = false
        requestTileSync(this)
        super.onDestroy()
    }

    private fun buildOverlayParams(keepAwakeDim: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        if (keepAwakeDim) {
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            screenBrightness = if (keepAwakeDim) {
                0.01f
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                fitInsetsSides = 0
                isFitInsetsIgnoringVisibility = true
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun showOrUpdateOverlay(level: Int, keepAwakeDim: Boolean) {
        val color = computeFilterColor(level)
        val params = buildOverlayParams(keepAwakeDim)

        val existing = overlayView
        if (existing != null) {
            existing.setBackgroundColor(color)
            try {
                windowManager?.updateViewLayout(existing, params)
            } catch (_: Exception) {
            }
            syncScreenDimWakeLock(keepAwakeDim)
            return
        }

        val view = View(this).apply {
            setBackgroundColor(color)
        }

        try {
            windowManager?.addView(view, params)
            overlayView = view
            syncScreenDimWakeLock(keepAwakeDim)
        } catch (_: Exception) {
            overlayView = null
            releaseScreenDimWakeLock()
            _isEnabled.value = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }
        overlayView = null
    }

    @Suppress("DEPRECATION")
    @SuppressLint("WakelockTimeout")
    private fun syncScreenDimWakeLock(enabled: Boolean) {
        if (!enabled) {
            releaseScreenDimWakeLock()
            return
        }
        if (screenDimWakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            screenDimWakeLock = pm.newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK,
                "Chai::RedFilterDimLock"
            ).apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // 6-hour safety ceiling
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseScreenDimWakeLock() {
        try {
            if (screenDimWakeLock?.isHeld == true) {
                screenDimWakeLock?.release()
            }
        } catch (_: Exception) {
        }
        screenDimWakeLock = null
    }

    /**
     * Deep astronomy red filter with progressive dimming as intensity rises.
     */
    private fun computeFilterColor(level: Int): Int {
        // Map 10..90% -> alpha 47..223 (out of 255)
        val alpha = (25 + (level * 2.2f)).toInt().coerceIn(30, 225)
        return Color.argb(alpha, 150, 8, 0)
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Red Light Filter",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "System-wide red night-vision screen filter"
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(level: Int, keepAwakeDim: Boolean): Notification {
        val openIntent = Intent(this, RedLightActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, RedFilterService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle = if (keepAwakeDim) {
            "Night-vision overlay • Display dimmed & kept unlocked"
        } else {
            "Night-vision overlay enabled across all apps"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_module_redlight)
            .setContentTitle("Red Light Filter Active ($level%)")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(0, "Turn Off", stopPi)
            .build()
    }

    private fun promoteToForeground(level: Int, keepAwakeDim: Boolean) {
        val notification = buildNotification(level, keepAwakeDim)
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

    private fun updateNotification(level: Int, keepAwakeDim: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(level, keepAwakeDim))
    }
}
