package org.wisefowl.chai.music.piano

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Low-latency 32-voice polyphonic multi-sample piano & instrument engine.
 *
 * Plays real multi-sampled studio OGG banks (Grand Piano, Bright Piano, Electric Piano,
 * Harpsichord, Music Box, Church Organ) with pitch-interpolated resampling, velocity-driven
 * low-pass tone shaping, sustain looping (organ), stereo key panning, and room resonance.
 * Falls back cleanly to a lightweight synth during the ~150ms initial bank decode.
 */
class PianoAudioEngine(context: Context) {

    private val appContext = context.applicationContext

    private sealed class Command {
        data class NoteOn(val midiNote: Int, val velocity: Float) : Command()
        data class NoteOff(val midiNote: Int) : Command()
        data class Sustain(val enabled: Boolean) : Command()
        data class SetMode(val mode: PianoSoundMode) : Command()
        data object AllNotesOff : Command()
    }

    private class Voice {
        var active = false
        var held = false
        var sustained = false
        var midiNote = 0
        var ageSamples = 0L

        var velocity = 0f
        var panLeft = 0.707f
        var panRight = 0.707f

        // Sample playback state
        var samplePcm: ShortArray? = null
        var samplePos = 0.0
        var sampleStep = 1.0
        var loopSustain = false
        var loopStart = 0.0
        var loopEnd = 0.0

        // Velocity brightness low-pass filter
        var lpCoeff = 1.0f
        var lpState = 0.0f

        // Release / damper envelope
        var env = 1.0f
        var releaseMult = 0.999f
        var releasing = false
        var hasDamper = true

        // Lightweight fallback sine+harmonic state (only used before first bank decodes)
        var fallbackPhase = 0f
        var fallbackInc = 0f
        var fallbackDecay = 0.9999f
    }

    private val commands = ConcurrentLinkedQueue<Command>()
    private val voices = Array(MAX_VOICES) { Voice() }
    private val bankCache = ConcurrentHashMap<PianoSoundMode, SampleBank>()
    private val bankLoaderExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Chai-Piano-BankLoader").apply { isDaemon = true }
    }

    @Volatile
    private var currentMode: PianoSoundMode = PianoSoundMode.GRAND_PIANO

    @Volatile
    private var activeBank: SampleBank? = null

    @Volatile
    private var running = false
    private var audioThread: Thread? = null
    private var sustainPedal = false

    // Subtle stereo room resonance
    private val combL1 = FloatArray(1187)
    private val combL2 = FloatArray(1553)
    private val combR1 = FloatArray(1237)
    private val combR2 = FloatArray(1609)
    private var idxL1 = 0
    private var idxL2 = 0
    private var idxR1 = 0
    private var idxR2 = 0

    fun setSoundMode(mode: PianoSoundMode, onReady: (() -> Unit)? = null) {
        currentMode = mode
        commands.offer(Command.SetMode(mode))

        val cached = bankCache[mode]
        if (cached != null) {
            activeBank = cached
            onReady?.invoke()
            return
        }

        bankLoaderExec.execute {
            val loaded = bankCache[mode] ?: PianoSampleLoader.loadBank(appContext.assets, mode).also {
                bankCache[mode] = it
            }
            if (currentMode == mode) {
                activeBank = loaded
            }
            onReady?.invoke()
        }
    }

    fun start() {
        if (running) return
        running = true
        if (activeBank == null) {
            setSoundMode(currentMode)
        }
        audioThread = Thread(::renderLoop, "Chai-Piano-Audio").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        running = false
        commands.clear()
        audioThread?.let { thread ->
            try {
                thread.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        audioThread = null
    }

    fun noteOn(midiNote: Int, velocity: Float = 0.85f) {
        commands.offer(Command.NoteOn(midiNote, velocity.coerceIn(0.15f, 1.0f)))
    }

    fun noteOff(midiNote: Int) {
        commands.offer(Command.NoteOff(midiNote))
    }

    fun setSustain(enabled: Boolean) {
        commands.offer(Command.Sustain(enabled))
    }

    fun allNotesOff() {
        commands.offer(Command.AllNotesOff)
    }

    private fun renderLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (_: Throwable) {
        }

        val channelConfig = AudioFormat.CHANNEL_OUT_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBufBytes = AudioTrack.getMinBufferSize(SAMPLE_RATE, channelConfig, encoding)
        val bufferBytes = maxOf(minBufBytes, FRAMES_PER_BLOCK * 4 * 2)

        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(channelConfig)
                    .setEncoding(encoding)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        val mixLeft = FloatArray(FRAMES_PER_BLOCK)
        val mixRight = FloatArray(FRAMES_PER_BLOCK)
        val pcmBuffer = ShortArray(FRAMES_PER_BLOCK * 2)

        try {
            audioTrack.play()
            while (running) {
                drainCommands()
                renderBlock(mixLeft, mixRight, pcmBuffer)
                audioTrack.write(pcmBuffer, 0, pcmBuffer.size, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            try {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.stop()
            } catch (_: Throwable) {
            }
            audioTrack.release()
            resetState()
        }
    }

    private fun resetState() {
        for (v in voices) {
            v.active = false
            v.held = false
            v.sustained = false
            v.samplePcm = null
        }
        combL1.fill(0f)
        combL2.fill(0f)
        combR1.fill(0f)
        combR2.fill(0f)
    }

    private fun drainCommands() {
        while (true) {
            val cmd = commands.poll() ?: break
            when (cmd) {
                is Command.NoteOn -> triggerNoteOn(cmd.midiNote, cmd.velocity)
                is Command.NoteOff -> triggerNoteOff(cmd.midiNote)
                is Command.Sustain -> handleSustain(cmd.enabled)
                is Command.SetMode -> {
                    // Gently release sounding voices when switching instrument
                    for (v in voices) {
                        if (v.active) {
                            v.held = false
                            v.sustained = false
                            v.releasing = true
                        }
                    }
                }
                is Command.AllNotesOff -> {
                    sustainPedal = false
                    for (v in voices) {
                        if (v.active) {
                            v.held = false
                            v.sustained = false
                            v.releasing = true
                        }
                    }
                }
            }
        }
    }

    private fun triggerNoteOn(midiNote: Int, velocity: Float) {
        // Release any already-sounding voice on the same key for clean re-articulation
        for (v in voices) {
            if (v.active && v.midiNote == midiNote) {
                v.held = false
                v.sustained = false
                v.releasing = true
            }
        }

        val voice = allocateVoice()
        val mode = currentMode
        val bank = activeBank?.takeIf { it.mode == mode }
        val sampleNote = bank?.nearestFor(midiNote)

        val reg = ((midiNote - PianoLayout.FIRST_MIDI).toFloat() / (PianoLayout.TOTAL_KEYS - 1))
            .coerceIn(0f, 1f)

        voice.active = true
        voice.held = true
        voice.sustained = false
        voice.midiNote = midiNote
        voice.ageSamples = 0L
        voice.velocity = velocity
        voice.env = 1.0f
        voice.releasing = false
        voice.hasDamper = !(mode.hasTopTrebleUndamped && midiNote >= 90)

        // Stereo panning from slightly left (bass) to slightly right (treble)
        val pan = ((reg - 0.5f) * 0.72f).coerceIn(-0.45f, 0.45f)
        val angle = (pan + 1f) * (PI.toFloat() * 0.25f)
        voice.panLeft = cos(angle)
        voice.panRight = sin(angle)

        // Damper release time scales gently with register
        val releaseSec = mode.releaseSeconds * (0.75f + (1f - reg) * 0.50f)
        voice.releaseMult = exp(-6.0 / (SAMPLE_RATE * releaseSec)).toFloat()

        // Velocity-sensitive tone warmth (softer strikes slightly mellower)
        voice.lpCoeff = (0.38f + 0.62f * velocity).coerceIn(0.35f, 1.0f)
        voice.lpState = 0f

        if (sampleNote != null && sampleNote.pcm.size > 64) {
            voice.samplePcm = sampleNote.pcm
            voice.samplePos = 0.0
            val pitchRatio = 2.0.pow((midiNote - sampleNote.anchorMidi) / 12.0)
            voice.sampleStep = pitchRatio * (sampleNote.sampleRate.toDouble() / SAMPLE_RATE)
            voice.loopSustain = mode.loopSustain
            if (mode.loopSustain) {
                voice.loopStart = sampleNote.pcm.size * 0.28
                voice.loopEnd = sampleNote.pcm.size * 0.72
            }
        } else {
            // Brief fallback synth only if tapped before first bank finishes decoding
            voice.samplePcm = null
            val freq = 440.0 * 2.0.pow((midiNote - 69) / 12.0)
            voice.fallbackPhase = 0f
            voice.fallbackInc = (freq * TABLE_SIZE / SAMPLE_RATE).toFloat()
            voice.fallbackDecay = exp(-1.0 / (SAMPLE_RATE * (2.5 * (1.0 - reg * 0.65)))).toFloat()
        }
    }

    private fun triggerNoteOff(midiNote: Int) {
        for (v in voices) {
            if (v.active && v.midiNote == midiNote && v.held) {
                v.held = false
                if (!v.hasDamper) {
                    v.sustained = false
                } else if (sustainPedal) {
                    v.sustained = true
                } else {
                    v.releasing = true
                }
            }
        }
    }

    private fun handleSustain(enabled: Boolean) {
        sustainPedal = enabled
        if (!enabled) {
            for (v in voices) {
                if (v.active && v.sustained && !v.held) {
                    v.sustained = false
                    v.releasing = true
                }
            }
        }
    }

    private fun allocateVoice(): Voice {
        for (v in voices) {
            if (!v.active) return v
        }
        var best: Voice? = null
        var lowestEnv = Float.MAX_VALUE
        for (v in voices) {
            if (v.releasing && v.env < lowestEnv) {
                lowestEnv = v.env
                best = v
            }
        }
        if (best != null) return best

        var oldest = voices[0]
        for (i in 1 until voices.size) {
            if (voices[i].ageSamples > oldest.ageSamples) {
                oldest = voices[i]
            }
        }
        return oldest
    }

    private fun renderBlock(mixLeft: FloatArray, mixRight: FloatArray, outPcm: ShortArray) {
        mixLeft.fill(0f)
        mixRight.fill(0f)

        val table = SINE_TABLE
        val mask = TABLE_MASK

        for (v in voices) {
            if (!v.active) continue

            var env = v.env
            val releasing = v.releasing
            val releaseMult = v.releaseMult
            val vel = v.velocity
            val panL = v.panLeft
            val panR = v.panRight
            val pcm = v.samplePcm

            if (pcm != null) {
                var pos = v.samplePos
                val step = v.sampleStep
                val lastIdx = pcm.size - 2
                val loopSustain = v.loopSustain
                val loopStart = v.loopStart
                val loopEnd = v.loopEnd
                val loopLen = (loopEnd - loopStart).coerceAtLeast(1.0)
                val xfadeLen = minOf(1200.0, loopLen * 0.15)
                val lpCoeff = v.lpCoeff
                var lpState = v.lpState

                for (s in 0 until FRAMES_PER_BLOCK) {
                    if (releasing) {
                        env *= releaseMult
                        if (env < SILENCE_THRESHOLD) {
                            v.active = false
                            break
                        }
                    }

                    if (loopSustain && !releasing && pos >= loopEnd) {
                        pos -= loopLen
                    }

                    val idx = pos.toInt()
                    if (idx >= lastIdx) {
                        v.active = false
                        break
                    }

                    val frac = (pos - idx).toFloat()
                    var sample = (pcm[idx] + frac * (pcm[idx + 1] - pcm[idx])) * INV_SHORT_MAX

                    // Smooth crossfade near loop wrap for seamless organ sustain
                    if (loopSustain && !releasing && pos > loopEnd - xfadeLen) {
                        val fade = ((pos - (loopEnd - xfadeLen)) / xfadeLen).toFloat().coerceIn(0f, 1f)
                        val wrapPos = pos - loopLen
                        val wIdx = wrapPos.toInt().coerceIn(0, lastIdx)
                        val wFrac = (wrapPos - wIdx).toFloat()
                        val wrapSample = (pcm[wIdx] + wFrac * (pcm[wIdx + 1] - pcm[wIdx])) * INV_SHORT_MAX
                        sample = sample * (1f - fade) + wrapSample * fade
                    }

                    lpState += lpCoeff * (sample - lpState)
                    val out = lpState * env * vel * SAMPLE_VOICE_GAIN
                    mixLeft[s] += out * panL
                    mixRight[s] += out * panR

                    pos += step
                }

                v.samplePos = pos
                v.lpState = lpState
                v.env = env
            } else {
                // Brief fallback while initial bank decodes
                var ph = v.fallbackPhase
                val inc = v.fallbackInc
                val decay = v.fallbackDecay
                for (s in 0 until FRAMES_PER_BLOCK) {
                    env *= if (releasing) releaseMult else decay
                    if (env < SILENCE_THRESHOLD) {
                        v.active = false
                        break
                    }
                    val idx = ph.toInt()
                    val frac = ph - idx
                    val s0 = table[idx and mask]
                    val s1 = table[(idx + 1) and mask]
                    val sample = (s0 + frac * (s1 - s0)) * 0.45f * env * vel
                    mixLeft[s] += sample * panL
                    mixRight[s] += sample * panR
                    ph += inc
                    if (ph >= TABLE_SIZE_F) ph -= TABLE_SIZE_F
                }
                v.fallbackPhase = ph
                v.env = env
            }

            v.ageSamples += FRAMES_PER_BLOCK
        }

        val roomMix = currentMode.roomMix
        for (s in 0 until FRAMES_PER_BLOCK) {
            val dryL = mixLeft[s]
            val dryR = mixRight[s]

            val rL1 = combL1[idxL1]
            val rL2 = combL2[idxL2]
            combL1[idxL1] = dryL + rL1 * 0.34f
            combL2[idxL2] = dryL + rL2 * 0.28f
            idxL1 = (idxL1 + 1) % combL1.size
            idxL2 = (idxL2 + 1) % combL2.size

            val rR1 = combR1[idxR1]
            val rR2 = combR2[idxR2]
            combR1[idxR1] = dryR + rR1 * 0.34f
            combR2[idxR2] = dryR + rR2 * 0.28f
            idxR1 = (idxR1 + 1) % combR1.size
            idxR2 = (idxR2 + 1) % combR2.size

            val wetL = dryL + roomMix * (rL1 + rL2)
            val wetR = dryR + roomMix * (rR1 + rR2)

            val outL = tanh((wetL * MASTER_GAIN).toDouble()).toFloat()
            val outR = tanh((wetR * MASTER_GAIN).toDouble()).toFloat()

            outPcm[s * 2] = (outL * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            outPcm[s * 2 + 1] = (outR * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val FRAMES_PER_BLOCK = 192
        private const val MAX_VOICES = 32
        private const val SILENCE_THRESHOLD = 0.0005f
        private const val SAMPLE_VOICE_GAIN = 0.82f
        private const val MASTER_GAIN = 0.92f
        private const val INV_SHORT_MAX = 1.0f / 32768.0f

        private const val TABLE_SIZE = 4096
        private const val TABLE_SIZE_F = TABLE_SIZE.toFloat()
        private const val TABLE_MASK = TABLE_SIZE - 1

        private val SINE_TABLE = FloatArray(TABLE_SIZE) { i ->
            sin(2.0 * PI * i / TABLE_SIZE).toFloat()
        }
    }
}
