package org.wisefowl.chai.astronomy.redlight

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.wisefowl.chai.R

class RedLightActivity : AppCompatActivity() {

    private lateinit var redLightRoot: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var btnBack: Button
    private lateinit var tvFilterState: TextView
    private lateinit var tvIntensityBig: TextView
    private lateinit var btnToggleRedFilter: Button
    private lateinit var seekIntensity: SeekBar
    private lateinit var presetGroup: LinearLayout
    private lateinit var switchKeepUnlockedDim: SwitchCompat

    private var pendingEnableAfterOverlayPermission = false
    private var isUpdatingSwitch = false
    private val presetButtons = mutableListOf<Pair<Button, Int>>()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Notification is helpful for Turn Off action, but overlay works regardless
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_red_light)

        RedFilterService.loadSavedIntensity(this)

        redLightRoot = findViewById(R.id.redLightRoot)
        topBar = findViewById(R.id.topBar)
        contentContainer = findViewById(R.id.contentContainer)
        btnBack = findViewById(R.id.btnBack)
        tvFilterState = findViewById(R.id.tvFilterState)
        tvIntensityBig = findViewById(R.id.tvIntensityBig)
        btnToggleRedFilter = findViewById(R.id.btnToggleRedFilter)
        seekIntensity = findViewById(R.id.seekIntensity)
        presetGroup = findViewById(R.id.presetGroup)
        switchKeepUnlockedDim = findViewById(R.id.switchKeepUnlockedDim)

        applySystemBarInsets()
        setupPresets()
        setupListeners()
        observeState()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        if (pendingEnableAfterOverlayPermission) {
            pendingEnableAfterOverlayPermission = false
            if (Settings.canDrawOverlays(this)) {
                RedFilterService.start(
                    this,
                    RedFilterService.intensity.value,
                    RedFilterService.keepUnlockedDim.value
                )
            } else {
                Toast.makeText(this, "Overlay permission not granted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applySystemBarInsets() {
        val dp = resources.displayMetrics.density
        val padH = (16 * dp).toInt()
        val padV = (14 * dp).toInt()
        val contentH = (20 * dp).toInt()
        val contentTop = (12 * dp).toInt()
        val contentBottom = (28 * dp).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(redLightRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(padH + bars.left, padV + bars.top, padH + bars.right, padV)
            contentContainer.setPadding(
                contentH + bars.left,
                contentTop,
                contentH + bars.right,
                contentBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(redLightRoot)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun setupPresets() {
        presetGroup.removeAllViews()
        presetButtons.clear()
        val presets = listOf(
            "25%" to 25,
            "55%" to 55,
            "75%" to 75,
            "90%" to 90
        )
        val dp = resources.displayMetrics.density
        val marginEndPx = (8 * dp).toInt()
        val heightPx = (38 * dp).toInt()

        presets.forEachIndexed { index, (label, value) ->
            val btn = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                    if (index < presets.lastIndex) marginEnd = marginEndPx
                }
                setOnClickListener {
                    RedFilterService.updateIntensity(this@RedLightActivity, value)
                }
            }
            presetButtons.add(btn to value)
            presetGroup.addView(btn)
        }
    }

    private fun startFilterOrRequestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            RedFilterService.start(
                this,
                RedFilterService.intensity.value,
                RedFilterService.keepUnlockedDim.value
            )
        } else {
            pendingEnableAfterOverlayPermission = true
            Toast.makeText(
                this,
                "Allow 'Display over other apps' for Chai's Red Light Filter",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }
    }

    private fun setupListeners() {
        btnBack.setOnClickListener {
            finish()
        }

        btnToggleRedFilter.setOnClickListener {
            if (RedFilterService.isEnabled.value) {
                RedFilterService.stop(this)
            } else {
                startFilterOrRequestOverlayPermission()
            }
        }

        seekIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val level = (progress + 10).coerceIn(10, 90)
                RedFilterService.updateIntensity(this@RedLightActivity, level)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        switchKeepUnlockedDim.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingSwitch) return@setOnCheckedChangeListener
            RedFilterService.setKeepUnlockedDim(this, isChecked)
            if (isChecked && !RedFilterService.isEnabled.value) {
                startFilterOrRequestOverlayPermission()
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    RedFilterService.isEnabled.collect { enabled ->
                        renderUi(
                            enabled,
                            RedFilterService.intensity.value,
                            RedFilterService.keepUnlockedDim.value
                        )
                    }
                }
                launch {
                    RedFilterService.intensity.collect { level ->
                        renderUi(
                            RedFilterService.isEnabled.value,
                            level,
                            RedFilterService.keepUnlockedDim.value
                        )
                    }
                }
                launch {
                    RedFilterService.keepUnlockedDim.collect { keepDim ->
                        renderUi(
                            RedFilterService.isEnabled.value,
                            RedFilterService.intensity.value,
                            keepDim
                        )
                    }
                }
            }
        }
    }

    private fun renderUi(enabled: Boolean, level: Int, keepDim: Boolean) {
        val activeBg = ContextCompat.getColor(this, R.color.night_red_primary)
        val activeBright = ContextCompat.getColor(this, R.color.night_red_bright)
        val subtleBg = ContextCompat.getColor(this, R.color.night_red_subtle)
        val textPrimary = ContextCompat.getColor(this, R.color.night_text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.night_text_secondary)

        tvFilterState.text = when {
            enabled && keepDim -> "OVERLAY ACTIVE • DIM & UNLOCKED"
            enabled -> "SYSTEM OVERLAY ACTIVE"
            else -> "FILTER OFF"
        }
        tvFilterState.setTextColor(if (enabled) activeBright else textSecondary)
        tvIntensityBig.text = "$level%"

        if (enabled) {
            btnToggleRedFilter.text = "TURN OFF RED FILTER"
            btnToggleRedFilter.setBackgroundColor(subtleBg)
            btnToggleRedFilter.setTextColor(textPrimary)
        } else {
            btnToggleRedFilter.text = "TURN ON RED FILTER"
            btnToggleRedFilter.setBackgroundColor(activeBg)
            btnToggleRedFilter.setTextColor(Color.BLACK)
        }

        val targetProgress = (level - 10).coerceIn(0, 80)
        if (seekIntensity.progress != targetProgress) {
            seekIntensity.progress = targetProgress
        }

        if (switchKeepUnlockedDim.isChecked != keepDim) {
            isUpdatingSwitch = true
            switchKeepUnlockedDim.isChecked = keepDim
            isUpdatingSwitch = false
        }

        for ((btn, value) in presetButtons) {
            val selected = value == level
            btn.setBackgroundColor(if (selected) activeBg else subtleBg)
            btn.setTextColor(if (selected) Color.BLACK else textPrimary)
        }
    }
}
