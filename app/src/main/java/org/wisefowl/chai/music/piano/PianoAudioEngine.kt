package org.wisefowl.chai.music.piano

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Low-latency 32-voice polyphonic grand piano synthesizer backed by Android AudioTrack.
 */
class PianoAudioEngine {

    private sealed class Command {
        data class NoteOn(val midiNote: Int, val velocity: Float) : Command()
        data class NoteOff(val midiNote: Int) : Command()
        data class Sustain(val enabled: Boolean) : Command()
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

        var env = 0f
        var attackRate = 0f
        var decayMult = 0f
        var releaseMult = 0f
        var inAttack = true
        var releasing = false
        var hasDamper = true

        var partialCount = 0
        val phase = FloatArray(MAX_PARTIALS)
        val phaseInc = FloatArray(MAX_PARTIALS)
        val partialAmp = FloatArray(MAX_PARTIALS)
        val partialDecay = FloatArray(MAX_PARTIALS)

        var unisonPhase = 0f
        var unisonInc = 0f
        var unisonAmp = 0f

        var hammerEnv = 0f
        var hammerDecay = 0f
        var hammerGain = 0f
        var hammerFilterState = 0f
    }

    private val commands = ConcurrentLinkedQueue<Command>()
    private val voices = Array(MAX_VOICES) { Voice() }

    @Volatile
    private var running = false
    private var audioThread: Thread? = null
    private var sustainPedal = false

    private val combL1 = FloatArray(1187)
    private val combL2 = FloatArray(1553)
    private val combR1 = FloatArray(1237)
    private val combR2 = FloatArray(1609)
    private var idxL1 = 0
    private var idxL2 = 0
    private var idxR1 = 0
    private var idxR2 = 0

    private var rngState = 0x12345678

    fun start() {
        if (running) return
        running = true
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
        for (v in voices) {
            if (v.active && v.midiNote == midiNote) {
                v.held = false
                v.sustained = false
                v.releasing = true
            }
        }

        val voice = allocateVoice()
        val freq = 440.0 * 2.0.pow((midiNote - 69) / 12.0)
        val reg = ((midiNote - PianoLayout.FIRST_MIDI).toFloat() / (PianoLayout.TOTAL_KEYS - 1))
            .coerceIn(0f, 1f)

        voice.active = true
        voice.held = true
        voice.sustained = false
        voice.midiNote = midiNote
        voice.ageSamples = 0L
        voice.velocity = velocity
        voice.inAttack = true
        voice.releasing = false
        voice.env = 0f
        voice.hasDamper = midiNote < 90

        val pan = ((reg - 0.5f) * 0.72f).coerceIn(-0.45f, 0.45f)
        val angle = (pan + 1f) * (PI.toFloat() * 0.25f)
        voice.panLeft = cos(angle)
        voice.panRight = sin(angle)

        val attackSamples = (SAMPLE_RATE * (0.0022f + (1f - reg) * 0.0018f))
        voice.attackRate = 1f / attackSamples

        val decaySeconds = 5.2f * (1f - reg).pow(1.35f) + 0.85f
        voice.decayMult = exp(-1.0 / (SAMPLE_RATE * decaySeconds)).toFloat()

        val releaseSeconds = 0.075f + (1f - reg) * 0.085f
        voice.releaseMult = exp(-6.0 / (SAMPLE_RATE * releaseSeconds)).toFloat()

        val inharmonicityB = 0.00004 + 0.00055 * reg.toDouble().pow(2.4)

        val nyquist = SAMPLE_RATE * 0.46
        var count = 0
        var ampSum = 0f
        for (h in 1..MAX_PARTIALS) {
            val stretchedFreq = h * freq * sqrt(1.0 + inharmonicityB * h * h)
            if (stretchedFreq >= nyquist) break

            val rolloff = 1.05 + reg * 1.15
            var amp = (1.0 / h.toDouble().pow(rolloff)).toFloat()
            if (h == 2) amp *= (1.18f - 0.25f * reg)
            if (h == 3) amp *= (0.95f - 0.2f * reg)
            if (h > 1) amp *= (0.72f + 0.35f * velocity)

            voice.phase[count] = 0f
            voice.phaseInc[count] = (stretchedFreq * TABLE_SIZE / SAMPLE_RATE).toFloat()
            voice.partialAmp[count] = amp
            val partialDecaySec = decaySeconds / (1.0 + (h - 1) * (0.65 + reg * 0.45))
            voice.partialDecay[count] = exp(-1.0 / (SAMPLE_RATE * partialDecaySec)).toFloat()
            ampSum += amp
            count++
        }
        val norm = if (ampSum > 0f) (0.75f / ampSum) else 0.75f
        for (i in 0 until count) {
            voice.partialAmp[i] *= norm
        }
        voice.partialCount = count

        val unisonFreq = freq * 1.00075
        voice.unisonPhase = 0.17f * TABLE_SIZE
        voice.unisonInc = (unisonFreq * TABLE_SIZE / SAMPLE_RATE).toFloat()
        voice.unisonAmp = if (count > 0) voice.partialAmp[0] * 0.38f else 0f

        voice.hammerEnv = 1f
        voice.hammerDecay = exp(-1.0 / (SAMPLE_RATE * (0.006 + (1f - reg) * 0.008))).toFloat()
        voice.hammerGain = 0.14f * velocity * (0.6f + 0.5f * reg)
        voice.hammerFilterState = 0f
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

    private fun nextNoise(): Float {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return (x.toFloat() / Int.MAX_VALUE.toFloat())
    }

    private fun renderBlock(mixLeft: FloatArray, mixRight: FloatArray, outPcm: ShortArray) {
        mixLeft.fill(0f)
        mixRight.fill(0f)

        val table = SINE_TABLE
        val mask = TABLE_MASK

        for (v in voices) {
            if (!v.active) continue

            val pCount = v.partialCount
            val phases = v.phase
            val incs = v.phaseInc
            val amps = v.partialAmp
            val pDecays = v.partialDecay

            var env = v.env
            var inAttack = v.inAttack
            val releasing = v.releasing
            val attackRate = v.attackRate
            val decayMult = v.decayMult
            val releaseMult = v.releaseMult
            val vel = v.velocity
            val panL = v.panLeft
            val panR = v.panRight

            var uPhase = v.unisonPhase
            val uInc = v.unisonInc
            var uAmp = v.unisonAmp
            val uDecay = if (pCount > 0) pDecays[0] else decayMult

            var hEnv = v.hammerEnv
            val hDecay = v.hammerDecay
            val hGain = v.hammerGain
            var hFilter = v.hammerFilterState

            for (s in 0 until FRAMES_PER_BLOCK) {
                if (inAttack) {
                    env += attackRate
                    if (env >= 1f) {
                        env = 1f
                        inAttack = false
                    }
                } else if (releasing) {
                    env *= releaseMult
                } else {
                    env *= decayMult
                }

                if (env < SILENCE_THRESHOLD && !inAttack) {
                    v.active = false
                    break
                }

                var sample = 0f
                for (p in 0 until pCount) {
                    val ph = phases[p]
                    val idx = ph.toInt()
                    val frac = ph - idx
                    val s0 = table[idx and mask]
                    val s1 = table[(idx + 1) and mask]
                    sample += (s0 + frac * (s1 - s0)) * amps[p]

                    var nextPh = ph + incs[p]
                    if (nextPh >= TABLE_SIZE_F) nextPh -= TABLE_SIZE_F
                    phases[p] = nextPh
                    amps[p] *= pDecays[p]
                }

                run {
                    val idx = uPhase.toInt()
                    val frac = uPhase - idx
                    val s0 = table[idx and mask]
                    val s1 = table[(idx + 1) and mask]
                    sample += (s0 + frac * (s1 - s0)) * uAmp
                    uPhase += uInc
                    if (uPhase >= TABLE_SIZE_F) uPhase -= TABLE_SIZE_F
                    uAmp *= uDecay
                }

                if (hEnv > 0.002f) {
                    val rawNoise = nextNoise()
                    hFilter += 0.28f * (rawNoise - hFilter)
                    sample += hFilter * hEnv * hGain
                    hEnv *= hDecay
                }

                val scaled = sample * env * vel
                mixLeft[s] += scaled * panL
                mixRight[s] += scaled * panR
            }

            v.env = env
            v.inAttack = inAttack
            v.unisonPhase = uPhase
            v.unisonAmp = uAmp
            v.hammerEnv = hEnv
            v.hammerFilterState = hFilter
            v.ageSamples += FRAMES_PER_BLOCK
        }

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

            val wetL = dryL + 0.10f * (rL1 + rL2)
            val wetR = dryR + 0.10f * (rR1 + rR2)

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
        private const val MAX_PARTIALS = 6
        private const val SILENCE_THRESHOLD = 0.0004f
        private const val MASTER_GAIN = 0.88f

        private const val TABLE_SIZE = 4096
        private const val TABLE_SIZE_F = TABLE_SIZE.toFloat()
        private const val TABLE_MASK = TABLE_SIZE - 1

        private val SINE_TABLE = FloatArray(TABLE_SIZE) { i ->
            sin(2.0 * PI * i / TABLE_SIZE).toFloat()
        }
    }
}
