package org.wisefowl.chai.music.piano

import android.content.res.AssetManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs

class SampleNote(
    val anchorMidi: Int,
    val sampleRate: Int,
    val pcm: ShortArray
)

class SampleBank(
    val mode: PianoSoundMode,
    private val notes: List<SampleNote>
) {
    fun nearestFor(midiNote: Int): SampleNote? {
        if (notes.isEmpty()) return null
        var best = notes[0]
        var bestDist = abs(midiNote - best.anchorMidi)
        for (i in 1 until notes.size) {
            val candidate = notes[i]
            val dist = abs(midiNote - candidate.anchorMidi)
            if (dist < bestDist) {
                bestDist = dist
                best = candidate
            }
        }
        return best
    }
}

object PianoSampleLoader {

    private val decodePool = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "PianoSampleDecode").apply { isDaemon = true }
    }

    fun loadBank(assets: AssetManager, mode: PianoSoundMode): SampleBank {
        val tasks = PianoLayout.ANCHOR_MIDI_NOTES.map { midi ->
            Callable {
                val path = "piano/${mode.assetFolder}/$midi.ogg"
                decodeOggAsset(assets, path, midi)
            }
        }
        val futures = decodePool.invokeAll(tasks)
        val loaded = ArrayList<SampleNote>(futures.size)
        for (f in futures) {
            try {
                f.get()?.let { loaded.add(it) }
            } catch (_: Throwable) {
            }
        }
        return SampleBank(mode, loaded)
    }

    private fun decodeOggAsset(
        assets: AssetManager,
        assetPath: String,
        anchorMidi: Int
    ): SampleNote? {
        val afd = try {
            assets.openFd(assetPath)
        } catch (_: Throwable) {
            return null
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = fmt
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null

            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val outStream = ByteArrayOutputStream(sampleRate * 4)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inIdx, 0, sampleSize, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val chunk = ByteArray(info.size)
                                outBuf.get(chunk)
                                outStream.write(chunk)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val rawBytes = outStream.toByteArray()
            val totalShorts = rawBytes.size / 2
            if (totalShorts == 0) return null

            val bb = java.nio.ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            val mono = if (channels <= 1) {
                ShortArray(totalShorts) { bb.short }
            } else {
                val frames = totalShorts / channels
                ShortArray(frames) {
                    var sum = 0
                    for (c in 0 until channels) sum += bb.short.toInt()
                    (sum / channels).toShort()
                }
            }

            return SampleNote(anchorMidi, sampleRate, mono)
        } finally {
            try {
                codec?.stop()
            } catch (_: Throwable) {
            }
            try {
                codec?.release()
            } catch (_: Throwable) {
            }
            try {
                extractor.release()
            } catch (_: Throwable) {
            }
            try {
                afd.close()
            } catch (_: Throwable) {
            }
        }
    }
}
