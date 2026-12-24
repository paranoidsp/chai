package org.wisefowl.chai.music.piano

import kotlin.math.pow

enum class LabelMode {
    C_ONLY,
    ALL,
    OFF;

    fun next(): LabelMode = when (this) {
        C_ONLY -> ALL
        ALL -> OFF
        OFF -> C_ONLY
    }
}

enum class PianoSoundMode(
    val assetFolder: String,
    val displayName: String,
    val shortLabel: String,
    val releaseSeconds: Float,
    val loopSustain: Boolean,
    val hasTopTrebleUndamped: Boolean,
    val roomMix: Float
) {
    GRAND_PIANO(
        assetFolder = "grand",
        displayName = "Grand Piano",
        shortLabel = "Grand",
        releaseSeconds = 0.16f,
        loopSustain = false,
        hasTopTrebleUndamped = true,
        roomMix = 0.11f
    ),
    BRIGHT_PIANO(
        assetFolder = "bright",
        displayName = "Bright Piano",
        shortLabel = "Bright",
        releaseSeconds = 0.14f,
        loopSustain = false,
        hasTopTrebleUndamped = true,
        roomMix = 0.09f
    ),
    ELECTRIC_PIANO(
        assetFolder = "epiano",
        displayName = "Electric Piano",
        shortLabel = "E-Piano",
        releaseSeconds = 0.15f,
        loopSustain = false,
        hasTopTrebleUndamped = false,
        roomMix = 0.10f
    ),
    HARPSICHORD(
        assetFolder = "harpsichord",
        displayName = "Harpsichord",
        shortLabel = "Harpsi",
        releaseSeconds = 0.08f,
        loopSustain = false,
        hasTopTrebleUndamped = false,
        roomMix = 0.07f
    ),
    MUSIC_BOX(
        assetFolder = "musicbox",
        displayName = "Music Box",
        shortLabel = "Music Box",
        releaseSeconds = 0.28f,
        loopSustain = false,
        hasTopTrebleUndamped = true,
        roomMix = 0.14f
    ),
    CHURCH_ORGAN(
        assetFolder = "organ",
        displayName = "Church Organ",
        shortLabel = "Organ",
        releaseSeconds = 0.20f,
        loopSustain = true,
        hasTopTrebleUndamped = false,
        roomMix = 0.18f
    );

    companion object {
        fun fromNameOrDefault(name: String?): PianoSoundMode =
            entries.firstOrNull { it.name == name } ?: GRAND_PIANO
    }
}

data class PianoKey(
    val midiNote: Int,
    val noteName: String,
    val octave: Int,
    val isBlack: Boolean,
    val isC: Boolean,
    val frequencyHz: Double,
    val positionUnits: Float,
    val widthUnits: Float
) {
    val fullLabel: String get() = "$noteName$octave"
}

object PianoLayout {
    const val FIRST_MIDI = 21 // A0
    const val LAST_MIDI = 108 // C8
    const val TOTAL_KEYS = 88
    const val TOTAL_WHITE_KEYS = 52
    const val BLACK_KEY_WIDTH_RATIO = 0.60f
    const val BLACK_KEY_HEIGHT_RATIO = 0.61f

    val ANCHOR_MIDI_NOTES = intArrayOf(
        21, 25, 29, 33, 37, 41, 45, 49, 53, 57, 61, 65,
        69, 73, 77, 81, 85, 89, 93, 97, 101, 105, 108
    )

    private val NOTE_NAMES = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )

    private val IS_BLACK = booleanArrayOf(
        false, true, false, true, false, false, true, false, true, false, true, false
    )

    private fun blackKeyCenterOffset(pitchClass: Int): Float = when (pitchClass) {
        1 -> -0.05f
        3 -> +0.05f
        6 -> -0.06f
        8 -> 0.00f
        10 -> +0.06f
        else -> 0f
    }

    val allKeys: List<PianoKey>
    val whiteKeys: List<PianoKey>
    val blackKeys: List<PianoKey>
    val keyByMidi: Map<Int, PianoKey>

    init {
        val all = ArrayList<PianoKey>(TOTAL_KEYS)
        val whites = ArrayList<PianoKey>(TOTAL_WHITE_KEYS)
        val blacks = ArrayList<PianoKey>(TOTAL_KEYS - TOTAL_WHITE_KEYS)
        var whiteIndex = 0

        for (midi in FIRST_MIDI..LAST_MIDI) {
            val pitchClass = midi % 12
            val octave = (midi / 12) - 1
            val isBlack = IS_BLACK[pitchClass]
            val freq = 440.0 * 2.0.pow((midi - 69) / 12.0)

            val key = if (!isBlack) {
                val pos = whiteIndex.toFloat()
                whiteIndex++
                PianoKey(
                    midiNote = midi,
                    noteName = NOTE_NAMES[pitchClass],
                    octave = octave,
                    isBlack = false,
                    isC = pitchClass == 0,
                    frequencyHz = freq,
                    positionUnits = pos,
                    widthUnits = 1.0f
                )
            } else {
                val center = whiteIndex.toFloat() + blackKeyCenterOffset(pitchClass)
                PianoKey(
                    midiNote = midi,
                    noteName = NOTE_NAMES[pitchClass],
                    octave = octave,
                    isBlack = true,
                    isC = false,
                    frequencyHz = freq,
                    positionUnits = center - BLACK_KEY_WIDTH_RATIO / 2f,
                    widthUnits = BLACK_KEY_WIDTH_RATIO
                )
            }

            all.add(key)
            if (isBlack) blacks.add(key) else whites.add(key)
        }

        allKeys = all
        whiteKeys = whites
        blackKeys = blacks
        keyByMidi = all.associateBy { it.midiNote }
    }

    val middleCWhitePosition: Float = keyByMidi.getValue(60).positionUnits
}
