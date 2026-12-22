package org.wisefowl.chai.utilities.insomnia

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.wisefowl.chai.R
import org.wisefowl.chai.util.QsTileInstaller

class InsomniaActivity : AppCompatActivity() {

    private lateinit var insomniaRoot: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var btnBack: Button
    private lateinit var tvModeLabel: TextView
    private lateinit var tvBigTimer: TextView
    private lateinit var tvTimerCaption: TextView
    private lateinit var btnExtend: Button
    private lateinit var btnInsomnia: Button
    private lateinit var btnTurnOff: Button
    private lateinit var tvTileDesc: TextView
    private lateinit var btnAddTile: Button
    private lateinit var stepPresetGroup: LinearLayout

    private val stepPresetButtons = mutableListOf<Pair<Button, Int>>()
    private var tileConfirmedAdded = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Countdown notification requires POST_NOTIFICATIONS on Android 13+, wake lock works regardless
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_insomnia)

        InsomniaService.loadStepMinutes(this)
        InsomniaService.refreshIdleDefault(this)

        insomniaRoot = findViewById(R.id.insomniaRoot)
        topBar = findViewById(R.id.topBar)
        contentContainer = findViewById(R.id.contentContainer)
        btnBack = findViewById(R.id.btnBack)
        tvModeLabel = findViewById(R.id.tvModeLabel)
        tvBigTimer = findViewById(R.id.tvBigTimer)
        tvTimerCaption = findViewById(R.id.tvTimerCaption)
        btnExtend = findViewById(R.id.btnExtend)
        btnInsomnia = findViewById(R.id.btnInsomnia)
        btnTurnOff = findViewById(R.id.btnTurnOff)
        tvTileDesc = findViewById(R.id.tvTileDesc)
        btnAddTile = findViewById(R.id.btnAddTile)
        stepPresetGroup = findViewById(R.id.stepPresetGroup)

        applySystemBarInsets()
        setupStepPresets()
        setupListeners()
        observeState()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        InsomniaService.refreshIdleDefault(this)
    }

    private fun applySystemBarInsets() {
        val dp = resources.displayMetrics.density
        val padH = (16 * dp).toInt()
        val padV = (14 * dp).toInt()
        val contentH = (20 * dp).toInt()
        val contentTop = (12 * dp).toInt()
        val contentBottom = (28 * dp).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(insomniaRoot) { _, insets ->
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
        ViewCompat.requestApplyInsets(insomniaRoot)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun setupStepPresets() {
        stepPresetGroup.removeAllViews()
        stepPresetButtons.clear()
        val presets = listOf(1, 5, 10, 15, 30)
        val dp = resources.displayMetrics.density
        val marginEndPx = (8 * dp).toInt()
        val heightPx = (40 * dp).toInt()

        presets.forEachIndexed { index, minutes ->
            val btn = Button(this).apply {
                text = "+${minutes}m"
                textSize = 12f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                    if (index < presets.lastIndex) marginEnd = marginEndPx
                }
                setOnClickListener {
                    InsomniaService.saveStepMinutes(this@InsomniaActivity, minutes)
                }
            }
            stepPresetButtons.add(btn to minutes)
            stepPresetGroup.addView(btn)
        }
    }

    private fun setupListeners() {
        btnBack.setOnClickListener { finish() }

        btnExtend.setOnClickListener {
            InsomniaService.extend(this)
        }

        btnInsomnia.setOnClickListener {
            if (InsomniaService.state.value.mode == InsomniaMode.INSOMNIA) {
                InsomniaService.stop(this)
            } else {
                InsomniaService.startInsomnia(this)
            }
        }

        btnTurnOff.setOnClickListener {
            InsomniaService.stop(this)
        }

        btnAddTile.setOnClickListener {
            QsTileInstaller.requestAddTile(
                context = this,
                tileServiceClass = InsomniaTileService::class.java,
                tileLabel = "Insomnia",
                tileIconRes = R.drawable.ic_tile_insomnia
            ) { result ->
                if (result == QsTileInstaller.Result.ADDED ||
                    result == QsTileInstaller.Result.ALREADY_ADDED
                ) {
                    tileConfirmedAdded = true
                    renderTileButton()
                }
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    InsomniaService.state.collect { state ->
                        renderUi(state, InsomniaService.stepMinutes.value)
                    }
                }
                launch {
                    InsomniaService.stepMinutes.collect { stepMin ->
                        renderUi(InsomniaService.state.value, stepMin)
                    }
                }
            }
        }
    }

    private fun renderUi(state: InsomniaState, stepMin: Int) {
        val accent = ContextCompat.getColor(this, R.color.chai_accent)
        val accentBright = ContextCompat.getColor(this, R.color.chai_accent_bright)
        val accentSubtle = ContextCompat.getColor(this, R.color.chai_accent_subtle)
        val surfaceElevated = ContextCompat.getColor(this, R.color.chai_surface_elevated)
        val textPrimary = ContextCompat.getColor(this, R.color.chai_text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.chai_text_secondary)

        val defaultTxt = InsomniaService.formatDurationShort(state.defaultSec)

        when (state.mode) {
            InsomniaMode.IDLE -> {
                tvModeLabel.text = "DEFAULT SYSTEM TIMEOUT"
                tvModeLabel.setTextColor(textSecondary)
                tvBigTimer.text = defaultTxt
                tvBigTimer.setTextColor(textPrimary)
                tvTimerCaption.text = "Tap +${stepMin}m to extend once, or Insomnia to stay awake until lock"

                btnExtend.text = "EXTEND +${stepMin}m"
                btnExtend.setBackgroundColor(accent)
                btnExtend.setTextColor(Color.BLACK)

                btnInsomnia.text = "INSOMNIA (∞)"
                btnInsomnia.setBackgroundColor(accentSubtle)
                btnInsomnia.setTextColor(accentBright)

                btnTurnOff.visibility = View.GONE
            }
            InsomniaMode.TIMED -> {
                val addTxt = InsomniaService.formatDurationShort(state.addedSec)
                tvModeLabel.text = "STAYING AWAKE (+$addTxt)"
                tvModeLabel.setTextColor(accentBright)
                tvBigTimer.text = InsomniaService.formatCountdown(state.remainingSec)
                tvBigTimer.setTextColor(accentBright)
                tvTimerCaption.text = "System default: $defaultTxt • Resets automatically when locked"

                btnExtend.text = "ADD +${stepMin}m"
                btnExtend.setBackgroundColor(accent)
                btnExtend.setTextColor(Color.BLACK)

                btnInsomnia.text = "SWITCH TO ∞"
                btnInsomnia.setBackgroundColor(accentSubtle)
                btnInsomnia.setTextColor(accentBright)

                btnTurnOff.visibility = View.VISIBLE
            }
            InsomniaMode.INSOMNIA -> {
                tvModeLabel.text = "INSOMNIA ACTIVE"
                tvModeLabel.setTextColor(accentBright)
                tvBigTimer.text = "∞"
                tvBigTimer.setTextColor(accentBright)
                tvTimerCaption.text = "Screen stays awake indefinitely • Press power button to lock & reset"

                btnExtend.text = "SWITCH TO +${stepMin}m"
                btnExtend.setBackgroundColor(surfaceElevated)
                btnExtend.setTextColor(textPrimary)

                btnInsomnia.text = "INSOMNIA ON"
                btnInsomnia.setBackgroundColor(accent)
                btnInsomnia.setTextColor(Color.BLACK)

                btnTurnOff.visibility = View.VISIBLE
            }
        }

        tvTileDesc.text =
            "Tap the Quick Settings tile to add +${stepMin}m (or turn off Insomnia). Long-press the tile anytime to open this screen."

        renderTileButton()

        for ((btn, minutes) in stepPresetButtons) {
            val selected = minutes == stepMin
            btn.setBackgroundColor(if (selected) accent else accentSubtle)
            btn.setTextColor(if (selected) Color.BLACK else textPrimary)
        }
    }

    private fun renderTileButton() {
        val accent = ContextCompat.getColor(this, R.color.chai_accent)
        val accentSubtle = ContextCompat.getColor(this, R.color.chai_accent_subtle)
        val accentBright = ContextCompat.getColor(this, R.color.chai_accent_bright)
        if (tileConfirmedAdded) {
            btnAddTile.text = "✓ TILE ADDED TO QUICK SETTINGS"
            btnAddTile.setBackgroundColor(accentSubtle)
            btnAddTile.setTextColor(accentBright)
        } else {
            btnAddTile.text = "+ ADD INSOMNIA TILE TO QUICK SETTINGS"
            btnAddTile.setBackgroundColor(accent)
            btnAddTile.setTextColor(Color.BLACK)
        }
    }
}
