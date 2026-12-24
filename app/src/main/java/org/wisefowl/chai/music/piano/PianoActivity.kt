package org.wisefowl.chai.music.piano

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.wisefowl.chai.R

class PianoActivity : AppCompatActivity() {

    private lateinit var pianoKeyboard: PianoKeyboardView
    private lateinit var miniKeyboard: MiniKeyboardScrollbarView
    private lateinit var rangeText: TextView
    private lateinit var btnSoundMode: TextView
    private lateinit var btnSustain: TextView
    private lateinit var btnLabels: TextView

    private lateinit var audioEngine: PianoAudioEngine
    private var soundMode = PianoSoundMode.GRAND_PIANO
    private var sustainEnabled = false

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC

        audioEngine = PianoAudioEngine(applicationContext)

        setContentView(R.layout.activity_piano)
        hideSystemBars()

        val topBar = findViewById<View>(R.id.pianoTopBar)
        val navStrip = findViewById<View>(R.id.pianoNavStrip)
        pianoKeyboard = findViewById(R.id.pianoKeyboard)
        miniKeyboard = findViewById(R.id.pianoMiniKeyboard)
        rangeText = findViewById(R.id.pianoRangeText)
        btnSoundMode = findViewById(R.id.btnPianoSoundMode)
        btnSustain = findViewById(R.id.btnPianoSustain)
        btnLabels = findViewById(R.id.btnPianoLabels)

        val baseTopBarPadL = topBar.paddingLeft
        val baseTopBarPadR = topBar.paddingRight
        val baseNavPadL = navStrip.paddingLeft
        val baseNavPadR = navStrip.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.pianoRoot)) { _, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(
                baseTopBarPadL + safe.left,
                topBar.paddingTop,
                baseTopBarPadR + safe.right,
                topBar.paddingBottom
            )
            navStrip.setPadding(
                baseNavPadL + safe.left,
                navStrip.paddingTop,
                baseNavPadR + safe.right,
                navStrip.paddingBottom
            )
            insets
        }

        pianoKeyboard.visibleWhiteKeys = prefs.getFloat(
            KEY_VISIBLE_KEYS,
            PianoKeyboardView.DEFAULT_VISIBLE_WHITE_KEYS
        )
        pianoKeyboard.scrollWhiteUnits = prefs.getFloat(
            KEY_SCROLL_POS,
            PianoLayout.middleCWhitePosition - (pianoKeyboard.visibleWhiteKeys * 0.35f)
        )
        val savedLabelOrdinal = prefs.getInt(KEY_LABEL_MODE, LabelMode.C_ONLY.ordinal)
        pianoKeyboard.labelMode = LabelMode.entries.getOrElse(savedLabelOrdinal) { LabelMode.C_ONLY }
        soundMode = PianoSoundMode.fromNameOrDefault(prefs.getString(KEY_SOUND_MODE, null))
        sustainEnabled = prefs.getBoolean(KEY_SUSTAIN, false)

        updateSoundModeUi()
        updateSustainUi()
        updateLabelsUi()
        updateRangeText()
        miniKeyboard.updateViewport(pianoKeyboard.scrollWhiteUnits, pianoKeyboard.visibleWhiteKeys)

        audioEngine.setSoundMode(soundMode)

        pianoKeyboard.listener = object : PianoKeyboardView.Listener {
            override fun onNoteOn(midiNote: Int, velocity: Float) {
                audioEngine.noteOn(midiNote, velocity)
            }

            override fun onNoteOff(midiNote: Int) {
                audioEngine.noteOff(midiNote)
            }

            override fun onViewportChanged(scrollWhiteUnits: Float, visibleWhiteKeys: Float) {
                miniKeyboard.updateViewport(scrollWhiteUnits, visibleWhiteKeys)
                updateRangeText()
            }

            override fun onPressedKeysChanged(pressedMidiNotes: Set<Int>) {
                miniKeyboard.updatePressedNotes(pressedMidiNotes)
            }
        }

        miniKeyboard.onScrollRequested = { targetScroll ->
            pianoKeyboard.scrollWhiteUnits = targetScroll
        }

        findViewById<View>(R.id.btnPianoBack).setOnClickListener {
            finish()
        }

        btnSoundMode.setOnClickListener { anchor ->
            showSoundModeMenu(anchor)
        }

        findViewById<View>(R.id.btnPianoCenterC4).setOnClickListener {
            pianoKeyboard.centerOnMiddleC()
        }

        btnLabels.setOnClickListener {
            pianoKeyboard.labelMode = pianoKeyboard.labelMode.next()
            updateLabelsUi()
        }

        btnSustain.setOnClickListener {
            sustainEnabled = !sustainEnabled
            audioEngine.setSustain(sustainEnabled)
            updateSustainUi()
        }

        findViewById<View>(R.id.btnPianoWiderKeys).setOnClickListener {
            pianoKeyboard.visibleWhiteKeys -= 1f
        }

        findViewById<View>(R.id.btnPianoMoreKeys).setOnClickListener {
            pianoKeyboard.visibleWhiteKeys += 1f
        }

        findViewById<View>(R.id.btnPianoScrollLeft).setOnClickListener {
            pianoKeyboard.scrollByOctave(-1)
        }

        findViewById<View>(R.id.btnPianoScrollRight).setOnClickListener {
            pianoKeyboard.scrollByOctave(1)
        }
    }

    private fun showSoundModeMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        PianoSoundMode.entries.forEachIndexed { idx, mode ->
            val label = if (mode == soundMode) "✓ ${mode.displayName}" else mode.displayName
            menu.menu.add(0, idx, idx, label)
        }
        menu.setOnMenuItemClickListener { item ->
            val chosen = PianoSoundMode.entries.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
            if (chosen != soundMode) {
                soundMode = chosen
                updateSoundModeUi()
                audioEngine.setSoundMode(chosen)
            }
            true
        }
        menu.setOnDismissListener { hideSystemBars() }
        menu.show()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        audioEngine.start()
        audioEngine.setSustain(sustainEnabled)
    }

    override fun onPause() {
        pianoKeyboard.releaseAllKeys()
        audioEngine.allNotesOff()
        audioEngine.stop()
        prefs.edit()
            .putFloat(KEY_VISIBLE_KEYS, pianoKeyboard.visibleWhiteKeys)
            .putFloat(KEY_SCROLL_POS, pianoKeyboard.scrollWhiteUnits)
            .putInt(KEY_LABEL_MODE, pianoKeyboard.labelMode.ordinal)
            .putString(KEY_SOUND_MODE, soundMode.name)
            .putBoolean(KEY_SUSTAIN, sustainEnabled)
            .apply()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun updateSoundModeUi() {
        btnSoundMode.text = "${soundMode.shortLabel} ▾"
    }

    private fun updateSustainUi() {
        btnSustain.setBackgroundResource(
            if (sustainEnabled) R.drawable.bg_piano_chip_active else R.drawable.bg_piano_chip
        )
        btnSustain.setTextColor(
            if (sustainEnabled) 0xFF0C0907.toInt() else 0xFFF5EDE4.toInt()
        )
    }

    private fun updateLabelsUi() {
        btnLabels.text = when (pianoKeyboard.labelMode) {
            LabelMode.C_ONLY -> "Keys: C4"
            LabelMode.ALL -> "Keys: All"
            LabelMode.OFF -> "Keys: Off"
        }
    }

    private fun updateRangeText() {
        rangeText.text = pianoKeyboard.visibleNoteRangeLabel()
    }

    companion object {
        private const val PREFS_NAME = "chai_piano_prefs"
        private const val KEY_VISIBLE_KEYS = "visible_white_keys"
        private const val KEY_SCROLL_POS = "scroll_white_units"
        private const val KEY_LABEL_MODE = "label_mode"
        private const val KEY_SOUND_MODE = "sound_mode"
        private const val KEY_SUSTAIN = "sustain_enabled"
    }
}
