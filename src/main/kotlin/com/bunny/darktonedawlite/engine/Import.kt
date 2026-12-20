package com.bunny.darktonedawlite.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Loading stuff from other places: audio files, MIDI files from other music
 * makers, our own project files, and stems zips. Pure Kotlin / java.util.zip
 * only, no Android imports, so every path is unit-testable on this box.
 *
 * Only files the user picks are ever loaded. Nothing third-party is bundled.
 * The app tells the user plainly that they are responsible for the rights
 * to whatever they load.
 */
object ImportLimits {
    /** Biggest file we will even try to open (bytes). */
    const val MAX_FILE_BYTES = 120L * 1024 * 1024
    /** Longest audio clip, seconds. Longer files get a plain refusal. */
    const val MAX_CLIP_SECONDS = 180.0
    /** Longest one-shot sample, seconds. */
    const val MAX_SAMPLE_SECONDS = 30.0
    /** Most notes accepted from one MIDI file. */
    const val MAX_MIDI_NOTES = 60000
    /** Most entries / total unzipped bytes accepted from one zip. */
    const val MAX_ZIP_ENTRIES = 200
    const val MAX_ZIP_TOTAL_BYTES = 300L * 1024 * 1024

    fun checkFileSize(bytes: Long, what: String = "That file") {
        require(bytes > 0) { "$what is empty (0 bytes), so there is nothing to load." }
        require(bytes <= MAX_FILE_BYTES) {
            "$what is too big to load here (${bytes / (1024 * 1024)} MB). " +
                "The limit is ${MAX_FILE_BYTES / (1024 * 1024)} MB — try a shorter piece."
        }
    }

    fun checkClipSeconds(seconds: Double, what: String = "That audio") {
        require(seconds > 0.01) { "$what is too short or silent to use." }
        require(seconds <= MAX_CLIP_SECONDS) {
            "$what is ${seconds.roundToInt()} seconds long. Clips here can be up to " +
                "${MAX_CLIP_SECONDS.roundToInt()} seconds (3 minutes) — trim it shorter first, " +
                "or load a piece of it."
        }
    }

    fun checkSampleSeconds(seconds: Double) {
        require(seconds > 0.01) { "That sound is too short or silent to use." }
        require(seconds <= MAX_SAMPLE_SECONDS) {
            "That sound is ${seconds.roundToInt()} seconds long. One-shot sounds here can be " +
                "up to ${MAX_SAMPLE_SECONDS.roundToInt()} seconds — use a shorter hit, " +
                "or load it as an audio clip instead."
        }
    }
}

enum class ImportKind { AUDIO, MIDI, PROJECT_JSON, ZIP, UNKNOWN }

object ImportDetect {
    /** What kind of file is this? Magic bytes first, then the name. */
    fun detect(bytes: ByteArray, fileName: String = ""): ImportKind {
        // Empty bytes: fall through to the name checks below so a
        // picked "song.mp3" is still recognised as audio (the load
        // itself then refuses plainly for being empty).
        fun ascii(o: Int, n: Int): String =
            if (bytes.size >= o + n) String(bytes, o, n, Charsets.US_ASCII) else ""
        val name = fileName.lowercase()
        return when {
            ascii(0, 4) == "MThd" -> ImportKind.MIDI
            ascii(0, 2) == "PK" && bytes.size > 4 -> ImportKind.ZIP
            ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE" -> ImportKind.AUDIO
            ascii(0, 4) == "OggS" -> ImportKind.AUDIO
            ascii(0, 4) == "fLaC" -> ImportKind.AUDIO
            ascii(0, 3) == "ID3" -> ImportKind.AUDIO
            bytes.size > 12 && ascii(4, 4) == "ftyp" -> ImportKind.AUDIO // m4a/mp4 audio
            bytes.size > 2 && (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xE0) == 0xE0 -> ImportKind.AUDIO // MP3 frame sync
            name.endsWith(".mid") || name.endsWith(".midi") -> ImportKind.MIDI
            name.endsWith(".zip") -> ImportKind.ZIP
            name.endsWith(".darktone.json") || name.endsWith(".cryptwave.json") || name.endsWith(".json") -> ImportKind.PROJECT_JSON
            name.endsWith(".wav") || name.endsWith(".mp3") || name.endsWith(".m4a") ||
                name.endsWith(".ogg") || name.endsWith(".oga") || name.endsWith(".opus") ||
                name.endsWith(".flac") || name.endsWith(".aac") -> ImportKind.AUDIO
            else -> {
                val text = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart()
                if (text.startsWith("{") && (text.contains("darktonedaw-project") || text.contains("cryptwave-project"))) {
                    ImportKind.PROJECT_JSON
                } else ImportKind.UNKNOWN
            }
        }
    }

    fun plainUnsupported(fileName: String): String =
        "DarkToneDAW Lite could not tell what \"$fileName\" is. It can load: " +
            "audio (WAV, MP3, M4A, OGG, FLAC — whatever this phone can decode), " +
            "MIDI files (.mid) from other music makers, DarkToneDAW Lite project files, " +
            "and stems/project ZIP files. Files like WMA, AIFF, or another app's " +
            "own project format cannot be loaded directly — export WAV or MIDI " +
            "from that app first, then load that."
}

/** Sample-rate conversion, trimming, chopping and clip rendering helpers. */
object AudioTools {

    /** Linear-interpolation resample of interleaved audio. */
    fun resample(samples: FloatArray, channels: Int, fromRate: Int, toRate: Int): FloatArray {
        require(channels in 1..2) { "Only mono or stereo audio is supported." }
        require(fromRate in 4000..384000) { "That audio has a strange sample rate ($fromRate)." }
        require(toRate in 4000..384000) { "That audio has a strange sample rate ($toRate)." }
        if (samples.isEmpty()) return FloatArray(0)
        // Non-finite samples never travel further (deep 3.28).
        val clean = FloatArray(samples.size) {
            val s = samples[it]
            if (s.isFinite()) s.coerceIn(-1.5f, 1.5f) else 0f
        }
        if (fromRate == toRate) return clean
        val inFrames = clean.size / channels
        val outFramesDouble = inFrames.toDouble() * toRate / fromRate
        require(outFramesDouble <= 48000.0 * 600) {
            "That audio is too long to load here."
        }
        val outFrames = maxOf(1, outFramesDouble.roundToInt())
        val out = FloatArray(outFrames * channels)
        val step = fromRate.toDouble() / toRate
        for (i in 0 until outFrames) {
            val pos = i * step
            val i0 = pos.toInt().coerceAtMost(inFrames - 1)
            val i1 = minOf(i0 + 1, inFrames - 1)
            val frac = (pos - i0).toFloat()
            for (c in 0 until channels) {
                val a = clean[i0 * channels + c]
                val b = clean[i1 * channels + c]
                out[i * channels + c] = a + (b - a) * frac
            }
        }
        return out
    }

    /** Any channel count (1/2) -> interleaved stereo at 48 kHz. */
    fun toStereo48k(samples: FloatArray, channels: Int, sampleRate: Int): FloatArray {
        val resampled = resample(samples, channels, sampleRate, SAMPLE_RATE)
        if (channels == 2) return resampled
        val stereo = FloatArray(resampled.size * 2)
        for (i in resampled.indices) {
            stereo[i * 2] = resampled[i]
            stereo[i * 2 + 1] = resampled[i]
        }
        return stereo
    }

    /** Any channel count (1/2) -> mono at 48 kHz. */
    fun toMono48k(samples: FloatArray, channels: Int, sampleRate: Int): FloatArray {
        val resampled = resample(samples, channels, sampleRate, SAMPLE_RATE)
        if (channels == 1) return resampled
        val frames = resampled.size / 2
        val mono = FloatArray(frames)
        for (i in 0 until frames) mono[i] = (resampled[i * 2] + resampled[i * 2 + 1]) * 0.5f
        return mono
    }

    /**
     * Decode a WAV file's bytes to interleaved stereo 48 kHz, with plain
     * errors for corrupt/oversized input. Other formats are decoded by
     * Android itself (see the UI layer), then handed here as PCM.
     */
    fun decodeWavToStereo48k(bytes: ByteArray): FloatArray {
        ImportLimits.checkFileSize(bytes.size.toLong(), "That WAV file")
        val data = try {
            WavIO.readFull(bytes)
        } catch (e: Exception) {
            throw IllegalArgumentException(
                "That WAV file could not be read (${e.message}). " +
                    "It may be damaged, or saved in a WAV flavour this app cannot open. " +
                    "Try exporting it again as a normal 16-bit WAV."
            )
        }
        val seconds = data.samples.size.toDouble() / data.channels / data.sampleRate
        ImportLimits.checkClipSeconds(seconds)
        return toStereo48k(data.samples, data.channels, data.sampleRate)
    }

    fun decodeWavToMono48k(bytes: ByteArray): FloatArray {
        val stereo = decodeWavToStereo48k(bytes)
        val mono = FloatArray(stereo.size / 2)
        for (i in mono.indices) mono[i] = (stereo[i * 2] + stereo[i * 2 + 1]) * 0.5f
        return mono
    }

    /**
     * Render an [AudioClip] to interleaved stereo 48 kHz: trim, speed
     * (tape-style, pitch follows), pitch shift (length kept), loop repeats,
     * optional vocal-preset chain. Volume/pan/sends are applied by the
     * player, not here, so tweaking them stays instant.
     */
    fun renderClip(clip: AudioClip, stereo48k: FloatArray, bpm: Double): FloatArray {
        if (stereo48k.isEmpty()) return FloatArray(0)
        val totalFrames = stereo48k.size / 2
        fun fin(v: Double, d: Double) = if (v.isFinite()) v else d
        val trimStart = fin(clip.trimStartSec, 0.0).coerceAtLeast(0.0)
        val trimEnd = fin(clip.trimEndSec, -1.0)
        val startFrame = (trimStart.coerceAtMost(86400.0) * SAMPLE_RATE).roundToInt()
            .coerceIn(0, maxOf(0, totalFrames - 1))
        val endFrame = if (trimEnd > trimStart) {
            (trimEnd.coerceAtMost(86400.0) * SAMPLE_RATE).roundToInt()
                .coerceIn(startFrame + 1, totalFrames)
        } else totalFrames
        var piece = FloatArray((endFrame - startFrame) * 2) { i ->
            val s = stereo48k[startFrame * 2 + i]
            if (s.isFinite()) s.coerceIn(-1.5f, 1.5f) else 0f
        }
        if (clip.reversed) {
            val frames = piece.size / 2
            val rev = FloatArray(piece.size)
            for (i in 0 until frames) {
                rev[i * 2] = piece[(frames - 1 - i) * 2]
                rev[i * 2 + 1] = piece[(frames - 1 - i) * 2 + 1]
            }
            piece = rev
        }
        // Time-stretch keeping pitch (granular, per side).
        val stretch = fin(clip.stretch, 1.0).coerceIn(0.25, 4.0)
        if (abs(stretch - 1.0) > 0.01) {
            val frames = piece.size / 2
            val left = FloatArray(frames) { piece[it * 2] }
            val right = FloatArray(frames) { piece[it * 2 + 1] }
            val lOut = StudioTools.timeStretch(left, stretch)
            val rOut = StudioTools.timeStretch(right, stretch)
            val n = minOf(lOut.size, rOut.size)
            piece = FloatArray(n * 2)
            for (i in 0 until n) { piece[i * 2] = lOut[i]; piece[i * 2 + 1] = rOut[i] }
        }

        // Speed: resample (faster = shorter + higher, like tape).
        val speed = fin(clip.speed, 1.0).coerceIn(0.25, 4.0)
        if (abs(speed - 1.0) > 0.001) {
            piece = resample(piece, 2, SAMPLE_RATE, (SAMPLE_RATE / speed).roundToInt())
            // resample() above already changed the frame count; the samples
            // are still played at 48 kHz, which is exactly the speed change.
        }

        // Pitch shift without changing length (granular, per side).
        val semis = fin(clip.pitchSemitones, 0.0).coerceIn(-24.0, 24.0)
        if (abs(semis) > 0.01) {
            val frames = piece.size / 2
            val left = PitchShifter(semis, SAMPLE_RATE)
            val right = PitchShifter(semis, SAMPLE_RATE)
            val out = FloatArray(piece.size)
            for (i in 0 until frames) {
                out[i * 2] = left.process(piece[i * 2])
                out[i * 2 + 1] = right.process(piece[i * 2 + 1])
            }
            piece = out
        }

        // Vocal preset over the whole clip (mono in, stereo out, with tail).
        if (clip.useVocalPreset) {
            val frames = piece.size / 2
            val mono = FloatArray(frames)
            for (i in 0 until frames) mono[i] = (piece[i * 2] + piece[i * 2 + 1]) * 0.5f
            piece = if (clip.effectLayers.isNotEmpty()) {
                bakeVocalStack(mono, VocalStack.effective(clip), bpm, SAMPLE_RATE)
            } else {
                VocalChain.process(mono, SAMPLE_RATE, clip.preset, clip.params, bpm)
            }
        }

        // Loop repeats with a tiny crossfade-free join (2 ms fade each end
        // of every repeat kills clicks without smearing the beat).
        // User fades.
        val fadeInFrames = (fin(clip.fadeInSec, 0.0)
            .coerceIn(0.0, 3600.0) * SAMPLE_RATE).toInt()
        val fadeOutFrames = (fin(clip.fadeOutSec, 0.0)
            .coerceIn(0.0, 3600.0) * SAMPLE_RATE).toInt()
        val pieceFrames = piece.size / 2
        for (i in 0 until minOf(fadeInFrames, pieceFrames)) {
            val g = i.toFloat() / maxOf(1, fadeInFrames)
            piece[i * 2] *= g; piece[i * 2 + 1] *= g
        }
        for (i in 0 until minOf(fadeOutFrames, pieceFrames)) {
            val g = i.toFloat() / maxOf(1, fadeOutFrames)
            val j = pieceFrames - 1 - i
            piece[j * 2] *= g; piece[j * 2 + 1] *= g
        }
        val repeats = clip.loopCount.coerceIn(1, 64)
        if (repeats == 1) {
            applyEdgeFades(piece)
            return piece
        }
        val out = FloatArray(piece.size * repeats)
        for (r in 0 until repeats) piece.copyInto(out, r * piece.size)
        applyEdgeFades(out)
        return out
    }

    private fun applyEdgeFades(stereo: FloatArray) {
        val frames = stereo.size / 2
        val fade = minOf(frames / 2, SAMPLE_RATE / 500) // 2 ms
        for (i in 0 until fade) {
            val g = i.toFloat() / fade
            stereo[i * 2] *= g
            stereo[i * 2 + 1] *= g
            val j = frames - 1 - i
            stereo[j * 2] *= g
            stereo[j * 2 + 1] *= g
        }
    }

    /**
     * Chop points for slicing audio into [slices] equal pieces, each point
     * snapped to the nearest zero crossing so slices do not click.
     * Returns slice start times in seconds (size == slices).
     */
    fun chopPoints(mono48k: FloatArray, slices: Int): DoubleArray {
        require(slices in 2..64) { "Chop into 2 to 64 slices." }
        require(mono48k.isNotEmpty()) { "There is no audio to chop." }
        val starts = DoubleArray(slices)
        val sliceFrames = mono48k.size.toDouble() / slices
        for (s in 0 until slices) {
            var pos = (s * sliceFrames).roundToInt().coerceIn(0, mono48k.size - 1)
            if (s > 0) {
                // Snap to a zero crossing within +/- 5 ms.
                val window = SAMPLE_RATE / 200
                var best = pos
                var bestDist = Int.MAX_VALUE
                val from = maxOf(1, pos - window)
                val to = minOf(mono48k.size - 1, pos + window)
                for (i in from..to) {
                    if ((mono48k[i - 1] <= 0f && mono48k[i] > 0f) ||
                        (mono48k[i - 1] >= 0f && mono48k[i] < 0f)
                    ) {
                        val d = abs(i - pos)
                        if (d < bestDist) { bestDist = d; best = i }
                    }
                }
                pos = best
            }
            starts[s] = pos.toDouble() / SAMPLE_RATE
        }
        return starts
    }

    /**
     * Build a pattern that plays chopped slices across the steps: slice i
     * triggers at step i on [instrument]'s channel, starting inside the
     * sample at the slice point. The channel must have the sample loaded.
     */
    fun chopPattern(
        name: String,
        instrument: InstrumentId,
        mono48k: FloatArray,
        slices: Int = 16
    ): Pattern {
        val starts = chopPoints(mono48k, slices)
        val pattern = Pattern(name, if (slices > 32) 64 else if (slices > 16) 32 else 16)
        val channel = pattern.channelOrAdd(instrument)
        for (i in 0 until slices) {
            channel.notes.add(
                NoteEvent(
                    startStep = i.toDouble(),
                    lengthSteps = 1.0,
                    midi = 60,
                    velocity = 0.95f,
                    sampleOffsetSec = starts[i]
                )
            )
        }
        return pattern
    }
}

// ---------------------------------------------------------------------------
// MIDI import: Standard MIDI Files from other music makers.
// ---------------------------------------------------------------------------

class MidiTrackImport(
    val index: Int,
    val name: String,
    val channel: Int,           // 0..15, 9 = drums
    val program: Int,           // -1 = none seen
    val notes: List<NoteEvent>, // start/length in 16th-note steps
    val isDrums: Boolean
) {
    val noteCount: Int get() = notes.size
    val lowestMidi: Int get() = notes.minOfOrNull { it.midi } ?: 0
    val highestMidi: Int get() = notes.maxOfOrNull { it.midi } ?: 0
}

class MidiImportResult(
    val format: Int,
    val bpm: Double,
    val tempoChanges: Int,
    val tracks: List<MidiTrackImport>,
    val durationSteps: Double,
    val warnings: List<String>
) {
    val totalNotes: Int get() = tracks.sumOf { it.noteCount }
}

object MidiImport {

    /** General-MIDI drum note -> our drum instrument (for split drum tracks). */
    fun drumInstrumentFor(midiNote: Int): InstrumentId = when (midiNote) {
        35, 36 -> InstrumentId.KICK
        38, 40 -> InstrumentId.SNARE
        39 -> InstrumentId.CLAP
        42, 44, 46 -> InstrumentId.HAT
        else -> InstrumentId.INDUSTRIAL
    }

    /** A sensible first guess for which of our instruments plays a track. */
    fun suggestInstrument(track: MidiTrackImport): InstrumentId {
        if (track.isDrums) return InstrumentId.KICK
        return when (track.program) {
            in 32..39 -> InstrumentId.BASS          // bass programs
            in 80..87 -> InstrumentId.LEAD          // synth leads
            in 88..95 -> InstrumentId.PAD           // synth pads
            52, 53 -> InstrumentId.CHOIR            // choir/voice
            in 40..47, in 24..31 -> InstrumentId.PLUCK // strings/guitars
            else -> when {
                track.highestMidi <= 55 -> InstrumentId.BASS
                track.lowestMidi >= 72 -> InstrumentId.LEAD
                else -> InstrumentId.PLUCK
            }
        }
    }

    fun parse(bytes: ByteArray): MidiImportResult {
        ImportLimits.checkFileSize(bytes.size.toLong(), "That MIDI file")
        require(bytes.size >= 14) { "That file is too small to be a MIDI file." }
        fun asciiAt(o: Int, n: Int) = String(bytes, o, n, Charsets.US_ASCII)
        fun u16(o: Int) = ((bytes[o].toInt() and 0xFF) shl 8) or (bytes[o + 1].toInt() and 0xFF)
        fun u32(o: Int): Long =
            ((bytes[o].toLong() and 0xFF) shl 24) or ((bytes[o + 1].toLong() and 0xFF) shl 16) or
                ((bytes[o + 2].toLong() and 0xFF) shl 8) or (bytes[o + 3].toLong() and 0xFF)
        require(asciiAt(0, 4) == "MThd") {
            "That is not a MIDI file (no MIDI header). Export a .mid file from the other music maker and load that."
        }
        val headerLen = u32(4).toInt()
        require(headerLen >= 6 && bytes.size >= 8 + headerLen) { "That MIDI file is damaged (short header)." }
        val format = u16(8)
        val trackCount = u16(10)
        val division = u16(12)
        require(format in 0..1) {
            "That MIDI file is format $format, which DarkToneDAW Lite cannot load. " +
                "Export it again as a normal format 0 or 1 MIDI file."
        }
        val smpte = division and 0x8000 != 0
        val ppq = if (smpte) 480 else division
        require(ppq > 0) { "That MIDI file has no timing information, so its notes cannot be placed." }
        val smpteFps = if (smpte) 256 - ((division shr 8) and 0xFF) else 0
        val smpteTicksPerFrame = if (smpte) division and 0xFF else 0

        val warnings = ArrayList<String>()
        var bpm = 120.0
        var tempoSeen = false
        var tempoChanges = 0
        var totalNotes = 0
        var maxEndStep = 0.0

        // Notes grouped by (file track, MIDI channel).
        class Group(val fileTrack: Int, val channel: Int) {
            var name: String = ""
            var program: Int = -1
            val notes = ArrayList<NoteEvent>()
        }
        val groups = LinkedHashMap<Pair<Int, Int>, Group>()
        val trackNames = HashMap<Int, String>()

        var pos = 8 + headerLen
        var fileTrack = 0
        while (pos + 8 <= bytes.size && fileTrack < trackCount) {
            if (asciiAt(pos, 4) != "MTrk") {
                warnings.add("Skipped a damaged part of the MIDI file.")
                break
            }
            val trackLen = u32(pos + 4)
            var p = pos + 8
            val end = minOf(bytes.size.toLong(), p + trackLen).toInt()
            if (p + trackLen > bytes.size) warnings.add("The MIDI file ends early; loaded what was there.")
            var tick = 0L
            var runningStatus = 0
            // Open notes: (channel, pitch) -> queue of (startTick, velocity)
            val open = HashMap<Pair<Int, Int>, ArrayDeque<Pair<Long, Int>>>()

            fun readVlq(): Long {
                var value = 0L
                var guard = 0
                while (p < end && guard < 5) {
                    val b = bytes[p].toInt() and 0xFF
                    p++
                    value = (value shl 7) or (b and 0x7F).toLong()
                    if (b and 0x80 == 0) break
                    guard++
                }
                return value
            }

            fun tickToStep(t: Long): Double =
                if (smpte) {
                    val seconds = t.toDouble() / maxOf(1, smpteFps * smpteTicksPerFrame)
                    seconds * bpm / 60.0 * 4.0
                } else {
                    t.toDouble() / ppq * 4.0
                }

            fun closeNote(channel: Int, pitch: Int, endTick: Long) {
                val queue = open[channel to pitch] ?: return
                if (queue.isEmpty()) return
                val (startTick, velocity) = queue.removeFirst()
                val startStep = tickToStep(startTick)
                val lengthSteps = maxOf(0.1, tickToStep(endTick) - startStep)
                val group = groups.getOrPut(fileTrack to channel) { Group(fileTrack, channel) }
                group.notes.add(
                    NoteEvent(startStep, lengthSteps, pitch, (velocity / 127f).coerceIn(0.05f, 1f))
                )
                totalNotes++
                maxEndStep = maxOf(maxEndStep, startStep + lengthSteps)
            }

            while (p < end) {
                tick += readVlq()
                if (p >= end) break
                var status = bytes[p].toInt() and 0xFF
                if (status < 0x80) {
                    if (runningStatus == 0) break // damaged; stop this track
                    status = runningStatus
                } else {
                    p++
                    if (status < 0xF0) runningStatus = status
                }
                when {
                    status == 0xFF -> {
                        if (p >= end) break
                        val type = bytes[p].toInt() and 0xFF; p++
                        val lenLong = readVlq()
                        val len = minOf(lenLong, (end - p).toLong()).toInt()
                        val dataStart = p
                        val safeLen = len
                        when (type) {
                            0x51 -> if (safeLen >= 3) {
                                val micros = ((bytes[p].toInt() and 0xFF) shl 16) or
                                    ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                                    (bytes[p + 2].toInt() and 0xFF)
                                if (micros > 0) {
                                    if (!tempoSeen) {
                                        bpm = 60_000_000.0 / micros
                                        tempoSeen = true
                                    } else tempoChanges++
                                }
                            }
                            0x03 -> {
                                val name = String(bytes, dataStart, maxOf(0, safeLen), Charsets.UTF_8)
                                    .trim().take(60)
                                if (name.isNotEmpty()) trackNames[fileTrack] = name
                            }
                        }
                        p += len
                        if (lenLong > len) break
                    }
                    status == 0xF0 || status == 0xF7 -> {
                        val lenLong = readVlq()
                        p += minOf(lenLong, (end - p).toLong()).toInt()
                        if (lenLong > end - p) break
                    }
                    else -> {
                        val kind = status and 0xF0
                        val channel = status and 0x0F
                        val dataBytes = if (kind == 0xC0 || kind == 0xD0) 1 else 2
                        if (p + dataBytes > end) break
                        val d1 = bytes[p].toInt() and 0xFF
                        val d2 = if (dataBytes > 1) bytes[p + 1].toInt() and 0xFF else 0
                        p += dataBytes
                        when (kind) {
                            0x90 -> if (d2 > 0) {
                                open.getOrPut(channel to d1) { ArrayDeque() }.addLast(tick to d2)
                            } else closeNote(channel, d1, tick)
                            0x80 -> closeNote(channel, d1, tick)
                            0xC0 -> {
                                val group = groups.getOrPut(fileTrack to channel) {
                                    Group(fileTrack, channel)
                                }
                                group.program = d1
                            }
                        }
                    }
                }
                if (totalNotes > ImportLimits.MAX_MIDI_NOTES) {
                    throw IllegalArgumentException(
                        "That MIDI file has more than ${ImportLimits.MAX_MIDI_NOTES} notes — " +
                            "too many to load here. Export a shorter piece of it."
                    )
                }
            }
            // Notes still open at the end of the track: close them there.
            for ((key, queue) in open) {
                while (queue.isNotEmpty()) closeNote(key.first, key.second, tick)
            }
            fileTrack++
            pos = end
        }

        val tracks = ArrayList<MidiTrackImport>()
        var index = 0
        for ((key, group) in groups) {
            if (group.notes.isEmpty()) continue
            val baseName = trackNames[key.first]?.takeIf { it.isNotBlank() }
                ?: "Track ${key.first + 1}"
            val name = if (groups.keys.count { it.first == key.first } > 1) {
                "$baseName (channel ${key.second + 1})"
            } else baseName
            group.notes.sortBy { it.startStep }
            tracks.add(
                MidiTrackImport(
                    index = index++,
                    name = name,
                    channel = key.second,
                    program = group.program,
                    notes = group.notes,
                    isDrums = key.second == 9
                )
            )
        }
        require(tracks.isNotEmpty()) {
            "That MIDI file has no notes in it, so there is nothing to load."
        }
        if (tempoChanges > 0) {
            warnings.add(
                "The MIDI file changes tempo $tempoChanges time(s). " +
                    "DarkToneDAW Lite uses one tempo, so the first tempo (${bpm.roundToInt()} BPM) was used."
            )
        }
        return MidiImportResult(format, bpm, tempoChanges, tracks, maxEndStep, warnings)
    }

    enum class Destination { SONG, NEW_PATTERNS, CURRENT_PATTERN }

    /**
     * Put imported notes into the project.
     * [mapping] track index -> instrument, or null to skip the track.
     * [splitDrums] track indexes whose notes split by drum pitch
     * (kick/snare/hat/clap/pipe) instead of all going to one instrument.
     * Returns a plain summary of what happened.
     */
    fun applyToProject(
        project: Project,
        result: MidiImportResult,
        mapping: Map<Int, InstrumentId?>,
        splitDrums: Set<Int> = emptySet(),
        destination: Destination = Destination.SONG,
        currentPatternIndex: Int = 0,
        useFileTempo: Boolean = true,
        namePrefix: String = "MIDI"
    ): String {
        // A corrupt/huge MIDI must refuse plainly, never allocate
        // forever (deep 3.28). 256 chunks = 1024 bars, the song cap.
        if (!result.durationSteps.isFinite() || result.durationSteps < 0.0 ||
            result.durationSteps > 64.0 * 256) {
            throw IllegalArgumentException(
                "That MIDI file is far too long to load — " +
                    "it goes past the end of the song grid.")
        }
        if (result.tracks.size > 512 ||
            result.tracks.sumOf { it.notes.size } > 200000) {
            throw IllegalArgumentException(
                "That MIDI file has far too many notes to load safely.")
        }
        if (useFileTempo) project.bpm =
            Dsp.fin(result.bpm, 140.0).coerceIn(40.0, 240.0)

        // Flatten to (instrument, note) with absolute steps.
        val placed = ArrayList<Pair<InstrumentId, NoteEvent>>()
        var skippedTracks = 0
        for (track in result.tracks) {
            val target = mapping[track.index]
            if (target == null && track.index !in splitDrums) {
                skippedTracks++
                continue
            }
            for (note in track.notes) {
                val inst = if (track.index in splitDrums) drumInstrumentFor(note.midi)
                    else target!!
                val midi = if (inst.isDrum) {
                    when (inst) {
                        InstrumentId.HAT -> if (note.midi == 46) 46 else 42
                        else -> 36
                    }
                } else note.midi.coerceIn(0, 127)
                if (!note.startStep.isFinite() || note.startStep < 0.0 ||
                    note.startStep > 64.0 * 256) continue
                placed.add(inst to NoteEvent(
                    note.startStep,
                    Dsp.fin(note.lengthSteps, 1.0).coerceIn(0.05, 8192.0),
                    midi,
                    Dsp.fin(note.velocity, 0.9f).coerceIn(0.05f, 1.5f)))
            }
        }
        require(placed.isNotEmpty()) { "No tracks were chosen, so nothing was loaded." }

        return when (destination) {
            Destination.CURRENT_PATTERN -> {
                val pattern = project.patterns.getOrNull(currentPatternIndex)
                    ?: throw IllegalArgumentException("There is no current pattern to load into.")
                var kept = 0
                var dropped = 0
                val rowsBefore = pattern.channels.size
                for ((inst, note) in placed) {
                    if (note.startStep < pattern.lengthSteps) {
                        pattern.channelOrAdd(inst).notes.add(note)
                        kept++
                    } else dropped++
                }
                for (channel in pattern.channels) channel.notes.sortBy { it.startStep }
                // Imported sounds that needed new rows grow every pattern,
                // so row numbers stay in step. No row limit.
                Rows.syncAddedRows(project, pattern, rowsBefore)
                "Loaded $kept notes into pattern \"${pattern.name}\"" +
                    (if (dropped > 0) " ($dropped notes past the end of the pattern were left out — load into the song to keep them all)" else "") +
                    tempoNote(useFileTempo, result) + "."
            }
            Destination.NEW_PATTERNS, Destination.SONG -> {
                // Chunk into 64-step (4-bar) patterns so long files keep
                // every note and stay editable block by block.
                val chunkSteps = 64.0
                val chunks = maxOf(1, ceil(result.durationSteps / chunkSteps)
                    .toInt()).coerceAtMost(256)
                val firstNewIndex = project.patterns.size
                for (chunk in 0 until chunks) {
                    val pattern = Pattern(
                        if (chunks == 1) namePrefix else "$namePrefix ${chunk + 1}",
                        64
                    )
                    val from = chunk * chunkSteps
                    val to = from + chunkSteps
                    for ((inst, note) in placed) {
                        if (note.startStep >= from && note.startStep < to) {
                            pattern.channelOrAdd(inst).notes.add(
                                NoteEvent(
                                    note.startStep - from,
                                    minOf(note.lengthSteps, to - note.startStep),
                                    note.midi, note.velocity
                                )
                            )
                        }
                    }
                    for (channel in pattern.channels) channel.notes.sortBy { it.startStep }
                    project.patterns.add(pattern)
                }
                // Every chunk gets the same rows (sounds an import needed
                // in one chunk exist, empty, in the others), however many
                // rows that takes — there is no row limit.
                val chunkPatterns = project.patterns.subList(
                    firstNewIndex, project.patterns.size)
                val extraInstruments = LinkedHashSet<InstrumentId>()
                for (chunkPattern in chunkPatterns) {
                    for (channel in chunkPattern.channels.drop(DEFAULT_ROW_COUNT)) {
                        extraInstruments.add(channel.instrument)
                    }
                }
                for (chunkPattern in chunkPatterns) {
                    // Rebuild the extra rows in one shared order so the
                    // same row number is the same sound in every chunk.
                    val existing = chunkPattern.channels
                        .drop(DEFAULT_ROW_COUNT)
                        .associateBy { it.instrument }
                    while (chunkPattern.channels.size > DEFAULT_ROW_COUNT) {
                        chunkPattern.channels.removeAt(
                            chunkPattern.channels.size - 1)
                    }
                    for (inst in extraInstruments) {
                        chunkPattern.channels.add(
                            existing[inst] ?: Channel.defaultFor(inst))
                    }
                }
                if (destination == Destination.SONG) {
                    val startBar = project.songLengthBars()
                    for (chunk in 0 until chunks) {
                        project.blocks.add(Block(firstNewIndex + chunk, startBar + chunk * 4))
                    }
                    "Loaded ${placed.size} notes as $chunks pattern(s), placed in the song " +
                        "from bar ${startBar + 1}" + tempoNote(useFileTempo, result) + "."
                } else {
                    "Loaded ${placed.size} notes as $chunks new pattern(s)" +
                        tempoNote(useFileTempo, result) + ". Place them in the Playlist when ready."
                }
            }
        } + if (skippedTracks > 0) " $skippedTracks track(s) skipped." else ""
    }

    private fun tempoNote(useFileTempo: Boolean, result: MidiImportResult): String =
        if (useFileTempo) " at the file's tempo, " +
            "${Dsp.fin(result.bpm, 140.0).coerceIn(40.0, 240.0).roundToInt()} BPM"
        else ""
}

// ---------------------------------------------------------------------------
// ZIP import: our project bundles and stems zips (ours or anyone's WAVs).
// ---------------------------------------------------------------------------

class ZipEntryData(val name: String, val bytes: ByteArray)

class ZipImportResult(
    /** Project JSON found in the zip, if this is a project bundle. */
    val projectJson: String?,
    /** Media files by plain file name (vocals/clips/samples/stems). */
    val media: List<ZipEntryData>,
    val warnings: List<String>
)

object ZipImport {

    fun read(bytes: ByteArray): ZipImportResult {
        ImportLimits.checkFileSize(bytes.size.toLong(), "That ZIP file")
        val entries = ArrayList<ZipEntryData>()
        var total = 0L
        var projectJson: String? = null
        val warnings = ArrayList<String>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (entries.size >= ImportLimits.MAX_ZIP_ENTRIES) {
                        warnings.add("The ZIP has a lot of files; only the first ${ImportLimits.MAX_ZIP_ENTRIES} were looked at.")
                        break
                    }
                    val plainName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                    if (!entry.isDirectory && plainName.isNotEmpty() && !plainName.startsWith(".")) {
                        // Stream with the cap checked as we go: a
                        // zip bomb must not be read fully into
                        // memory before the limit is noticed.
                        val sink = ByteArrayOutputStream()
                        val buf = ByteArray(65536)
                        while (true) {
                            val got = zip.read(buf)
                            if (got < 0) break
                            total += got
                            if (total > ImportLimits.MAX_ZIP_TOTAL_BYTES) {
                                throw IllegalArgumentException(
                                    "That ZIP unpacks to more than " +
                                        "${ImportLimits.MAX_ZIP_TOTAL_BYTES / (1024 * 1024)} MB — too big to load here."
                                )
                            }
                            sink.write(buf, 0, got)
                        }
                        val data = sink.toByteArray()
                        val lower = plainName.lowercase()
                        when {
                            lower == "project.json" || (lower.endsWith(".darktone.json") || lower.endsWith(".cryptwave.json")) -> {
                                if (projectJson == null) {
                                    projectJson = String(data, Charsets.UTF_8)
                                }
                            }
                            lower.endsWith(".json") -> {
                                // A project saved under any name (song.json)
                                // still loads: accept it only if it really
                                // parses as a project, so a stray info.json
                                // in a stems zip is just skipped.
                                val text = String(data, Charsets.UTF_8)
                                val parses = try { ProjectIO.load(text); true }
                                    catch (e: Exception) { false }
                                if (parses && projectJson == null) projectJson = text
                                else if (!parses) warnings.add(
                                    "Skipped \"$plainName\" (not audio, MIDI, or a project file).")
                            }
                            lower.endsWith(".wav") || lower.endsWith(".mp3") ||
                                lower.endsWith(".m4a") || lower.endsWith(".ogg") ||
                                lower.endsWith(".flac") || lower.endsWith(".mid") ||
                                lower.endsWith(".midi") ->
                                entries.add(ZipEntryData(plainName, data))
                            else -> warnings.add("Skipped \"$plainName\" (not audio, MIDI, or a project file).")
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException(
                "That ZIP file could not be opened (${e.message}). It may be damaged."
            )
        }
        require(projectJson != null || entries.isNotEmpty()) {
            "That ZIP has no project file or audio in it, so there is nothing to load. " +
                "Stems zips and DarkToneDAW Lite project zips work."
        }
        return ZipImportResult(projectJson, entries, warnings)
    }

    /**
     * Build a project bundle zip: project.json plus every media file the
     * project references, so the song re-opens exactly somewhere else.
     * [media] plain file name -> WAV bytes.
     */
    fun writeProjectBundle(project: Project, media: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(ProjectIO.save(project).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for ((name, data) in media) {
                val plain = name.substringAfterLast('/').substringAfterLast('\\')
                if (plain.isEmpty()) continue
                zip.putNextEntry(ZipEntry("media/$plain"))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

/** Every media file name a project references (vocals, clips, samples). */
fun Project.referencedMedia(): Set<String> {
    val names = LinkedHashSet<String>()
    for (clip in vocalClips) if (clip.fileName.isNotBlank()) names.add(clip.fileName)
    for (clip in audioClips) if (clip.fileName.isNotBlank()) names.add(clip.fileName)
    for (pattern in patterns) for (channel in pattern.channels) {
        channel.sampleFileName?.takeIf { it.isNotBlank() }?.let { names.add(it) }
    }
    return names
}
