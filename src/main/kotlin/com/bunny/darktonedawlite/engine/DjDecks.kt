package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * DJ decks (Bunny, Dec 20 2026: decks + synth in the free
 * PC/Linux StaticBlack DAW too): two digital turntables she can
 * load with stuff made in the DAW — the current song, saved
 * songs, vocals, exports, samples, clips and recent files —
 * then play both, crossfade, cue, scratch, nudge/bend,
 * tempo/pitch, EQ/filter and sync them. Pure engine (no
 * Swing): the DJ Decks tab draws it, the audio thread mixes
 * it in, and tests render it directly.
 *
 * Honest approximations: tempo is vinyl-style (speed and pitch
 * move together) and the separate Pitch knob is the granular
 * pitch shifter, so it colours the sound; BPM for a plain audio
 * file is estimated from its beat onsets and labelled as an
 * estimate; scratch follows the mouse round the platter.
 * A deck never changes the song, the recording or any file.
 */
enum class DjSourceKind(val label: String) {
    CURRENT_SONG("This song (made in StaticBlack DAW)"),
    SAVED_SONG("Saved song"),
    GRID_TRACK("Grid track / stem (one row on its own)"),
    VOCAL_TRACK("Vocal track (one vocal row on its own)"),
    PATTERN_PART("Pattern part (one pattern looped)"),
    VOCAL("Vocal / recording"),
    EXPORT("Export"),
    SAMPLE("Sample"),
    CLIP("Clip / loop"),
    RECENT("Recent file you loaded")
}

/** One thing she can put on a deck, before it is decoded. */
data class DjLibraryItem(
    val name: String,
    val kind: DjSourceKind,
    val detail: String = "",
    /** File path, content URI, or "" for the current song. */
    val locator: String = "",
    val bpm: Double? = null,
    val modifiedMs: Long = 0L
) {
    val pickerLabel: String
        get() = "${kind.label}: $name" +
            if (detail.isNotBlank()) " — $detail" else ""
}

object DjLibrary {
    /** Picker order: this song, saved songs, vocals, exports,
     *  samples/clips, recent; newest first inside each kind. */
    fun ordered(items: List<DjLibraryItem>): List<DjLibraryItem> {
        val rank = DjSourceKind.values().withIndex()
            .associate { it.value to it.index }
        return items.sortedWith(
            compareBy<DjLibraryItem> { rank[it.kind] ?: 99 }
                .thenByDescending { it.modifiedMs }
                .thenBy { it.name.lowercase() }
        )
    }

    /** Which kind a file in one of her folders is, by folder. */
    fun kindForFolder(folderName: String, fileName: String): DjSourceKind {
        val lower = fileName.lowercase()
        return when {
            folderName == "projects" || folderName == "songs" ||
                lower.endsWith(".json") ->
                DjSourceKind.SAVED_SONG
            folderName == "vocals" -> DjSourceKind.VOCAL
            folderName == "exports" -> DjSourceKind.EXPORT
            folderName == "samples" -> DjSourceKind.SAMPLE
            folderName == "clips" -> DjSourceKind.CLIP
            else -> DjSourceKind.RECENT
        }
    }

    fun isDeckAudio(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return listOf(".wav", ".mp3", ".m4a", ".aac", ".ogg",
            ".flac").any { lower.endsWith(it) }
    }
}

/** Decoded audio ready for a deck. Never mutated by playback. */
class DjTrack(
    val name: String,
    val kind: DjSourceKind,
    /** Interleaved stereo at [SAMPLE_RATE]. */
    val stereo: FloatArray,
    val bpm: Double? = null,
    val bpmEstimated: Boolean = false,
    val sourceLabel: String = kind.label
) {
    val frames: Int get() = stereo.size / 2
    val durationSec: Double get() = frames.toDouble() / SAMPLE_RATE

    /** Waveform overview: peak level per bucket, 0..1. */
    fun peaks(bucketsIn: Int): FloatArray {
        val buckets = bucketsIn.coerceIn(1, 4096)
        val out = FloatArray(buckets)
        if (frames <= 0) return out
        for (b in 0 until buckets) {
            val from = (b.toLong() * frames / buckets).toInt()
            val to = (((b + 1).toLong() * frames) / buckets)
                .toInt().coerceAtLeast(from + 1)
                .coerceAtMost(frames)
            var peak = 0f
            var i = from
            while (i < to) {
                val l = stereo[i * 2]; val r = stereo[i * 2 + 1]
                val a = maxOf(
                    if (l.isFinite()) abs(l) else 0f,
                    if (r.isFinite()) abs(r) else 0f)
                if (a > peak) peak = a
                i++
            }
            out[b] = peak.coerceIn(0f, 1f)
        }
        return out
    }

    fun describe(): String {
        val mins = (durationSec / 60).toInt()
        val secs = (durationSec % 60).toInt()
        val bpmWords = when {
            bpm == null || !bpm.isFinite() || bpm <= 0.0 ->
                "BPM unknown"
            bpmEstimated -> "about ${bpm.toInt()} BPM (estimated)"
            else -> "${bpm.toInt()} BPM"
        }
        return "$name — $sourceLabel, $mins:%02d, $bpmWords"
            .format(secs)
    }
}

object DjTracks {
    /** A deck holds decoded audio in memory; plain bound. */
    const val MAX_MINUTES = 8.0
    val MAX_FRAMES: Int = (SAMPLE_RATE * 60 * MAX_MINUTES).toInt()

    fun tooLongWords(name: String): String =
        "\"$name\" is longer than ${MAX_MINUTES.toInt()} minutes, " +
            "too long to hold on a deck. Nothing changed."

    private fun checked(track: DjTrack): DjTrack {
        require(track.frames >= 1) {
            "\"${track.name}\" has no sound in it, so it cannot " +
                "go on a deck. Nothing changed."
        }
        require(track.frames <= MAX_FRAMES) {
            tooLongWords(track.name)
        }
        var peak = 0f
        for (v in track.stereo) {
            val a = if (v.isFinite()) abs(v) else 0f
            if (a > peak) peak = a
        }
        require(peak > 0.0001f) {
            "\"${track.name}\" is silent, so it cannot go on " +
                "a deck — it would just play nothing. " +
                "Nothing changed."
        }
        return track
    }

    /** A song made in the DAW, rendered exactly as export hears it. */
    fun fromSong(
        project: Project,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> =
            emptyMap(),
        kind: DjSourceKind = DjSourceKind.CURRENT_SONG
    ): DjTrack {
        val rendered = Engine.renderProject(
            project, vocalAudio, clipAudio, sampleAudio, bundledSamples)
        // An empty/silent song on a deck would just play
        // silence and confuse: plain refusal, nothing changed.
        var peak = 0f
        for (v in rendered) {
            val a = if (v.isFinite()) abs(v) else 0f
            if (a > peak) peak = a
        }
        require(peak > 0.0001f) {
            "\"${project.name.ifBlank { "This song" }}\" has " +
                "no sound in it yet, so it cannot go on a deck. " +
                "Put some blocks or vocals in first. " +
                "Nothing changed."
        }
        return checked(DjTrack(
        name = project.name.ifBlank { "Untitled song" },
        kind = kind,
        stereo = rendered,
        bpm = if (project.bpm.isFinite()) {
            project.bpm.coerceIn(30.0, 300.0)
        } else 120.0,
        sourceLabel = kind.label
        ))
    }

    /**
     * One grid track / stem on its own (Bunny, Dec 20): just
     * that row from every pattern, rendered as its stem.
     * The project is only read, never changed.
     */
    fun fromGridTrack(
        project: Project, channelIndex: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): DjTrack {
        val rows = project.patterns.firstOrNull()?.channels
            ?: emptyList()
        require(channelIndex in rows.indices) {
            "That grid track is not there any more. " +
                "Nothing changed."
        }
        val name = rows[channelIndex].displayName()
        val rendered = Engine.renderStemByIndex(
            project, channelIndex, vocalAudio, clipAudio,
            sampleAudio)
        return checked(DjTrack(
            name = name,
            kind = DjSourceKind.GRID_TRACK,
            stereo = rendered,
            bpm = if (project.bpm.isFinite()) {
                project.bpm.coerceIn(30.0, 300.0)
            } else 120.0,
            sourceLabel = DjSourceKind.GRID_TRACK.label
        ))
    }

    /** One vocal track / row on its own, with its own sound. */
    fun fromVocalTrack(
        project: Project, trackId: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): DjTrack {
        val track = project.vocalTracks.firstOrNull {
            it.id == trackId
        } ?: throw IllegalArgumentException(
            "That vocal track is not there any more. " +
                "Nothing changed.")
        val rendered = Engine.renderVocalTrackStem(
            project, trackId, vocalAudio, clipAudio, sampleAudio)
        return checked(DjTrack(
            name = track.name.ifBlank { "Vocal track" },
            kind = DjSourceKind.VOCAL_TRACK,
            stereo = rendered,
            bpm = if (project.bpm.isFinite()) {
                project.bpm.coerceIn(30.0, 300.0)
            } else 120.0,
            sourceLabel = DjSourceKind.VOCAL_TRACK.label
        ))
    }

    /** One pattern part looped (4 bars) on its own. */
    fun fromPatternPart(
        project: Project, patternIndex: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bars: Int = 4
    ): DjTrack {
        require(patternIndex in project.patterns.indices) {
            "That pattern is not there any more. " +
                "Nothing changed."
        }
        val rendered = Engine.renderPatternLoop(
            project, patternIndex, bars.coerceIn(1, 64),
            vocalAudio, clipAudio, sampleAudio)
        return checked(DjTrack(
            name = project.patterns[patternIndex].name
                .ifBlank { "Pattern ${patternIndex + 1}" },
            kind = DjSourceKind.PATTERN_PART,
            stereo = rendered,
            bpm = if (project.bpm.isFinite()) {
                project.bpm.coerceIn(30.0, 300.0)
            } else 120.0,
            sourceLabel = DjSourceKind.PATTERN_PART.label
        ))
    }

    /** A vocal take / recording (mono in the app) on a deck. */
    fun fromVocal(
        name: String, mono: FloatArray,
        kind: DjSourceKind = DjSourceKind.VOCAL
    ): DjTrack {
        val stereo = FloatArray(mono.size * 2)
        for (i in mono.indices) {
            val v = if (mono[i].isFinite()) mono[i] else 0f
            stereo[i * 2] = v; stereo[i * 2 + 1] = v
        }
        return checked(DjTrack(name, kind, stereo,
            sourceLabel = kind.label))
    }

    /** An export / sample / clip / recent audio file, decoded. */
    fun fromStereo(
        name: String, stereo: FloatArray, kind: DjSourceKind,
        estimateBpm: Boolean = true
    ): DjTrack {
        val clean = FloatArray(stereo.size) {
            if (stereo[it].isFinite()) stereo[it] else 0f
        }
        val estimate = if (estimateBpm) estimateBpm(clean) else null
        return checked(DjTrack(
            name, kind, clean,
            bpm = estimate?.first,
            bpmEstimated = estimate != null,
            sourceLabel = kind.label
        ))
    }

    fun fromWavBytes(
        name: String, bytes: ByteArray, kind: DjSourceKind
    ): DjTrack = fromStereo(
        name, AudioTools.decodeWavToStereo48k(bytes), kind)

    /**
     * Beat estimate from onset energy (autocorrelation over
     * 60..180 BPM). Returns BPM to confidence 0..1, or null when
     * there is no clear beat (a plain vocal, silence) — sync
     * then says so plainly instead of guessing.
     */
    fun estimateBpm(stereo: FloatArray): Pair<Double, Double>? {
        val hop = 1024
        val frames = stereo.size / 2
        val hops = frames / hop
        if (hops < 200) return null
        val onset = DoubleArray(hops)
        var prevEnergy = 0.0
        for (h in 0 until hops) {
            var energy = 0.0
            val base = h * hop * 2
            for (i in 0 until hop step 4) {
                val raw = (stereo[base + i * 2] +
                    stereo[base + i * 2 + 1]) * 0.5
                val v = if (raw.isFinite()) raw else 0.0
                energy += v.toDouble() * v
            }
            onset[h] = maxOf(0.0, energy - prevEnergy)
            prevEnergy = energy
        }
        val mean = onset.average()
        if (mean <= 0.0) return null
        for (h in onset.indices) onset[h] -= mean
        val hopsPerSec = SAMPLE_RATE.toDouble() / hop
        val minLag = (hopsPerSec * 60.0 / 180.0).toInt()
        val maxLag = (hopsPerSec * 60.0 / 60.0).toInt()
        var bestLag = -1
        var bestScore = 0.0
        var zeroScore = 0.0
        for (v in onset) zeroScore += v * v
        if (zeroScore <= 0.0) return null
        for (lag in minLag..maxLag) {
            var score = 0.0
            for (h in 0 until hops - lag) score += onset[h] * onset[h + lag]
            // Normalise by pairs compared, or the double-time
            // lag always wins on count alone (80 read as 160).
            val normalised = score / maxOf(1, hops - lag)
            // Prefer the beat itself over its double/half: a small
            // pull toward 120 BPM breaks octave ties musically.
            val bpm = 60.0 * hopsPerSec / lag
            val tieBreak = 1.0 - abs(bpm - 120.0) / 600.0
            if (normalised * tieBreak > bestScore) {
                bestScore = normalised * tieBreak
                bestLag = lag
            }
        }
        if (bestLag <= 0) return null
        var rawBest = 0.0
        for (h in 0 until hops - bestLag) {
            rawBest += onset[h] * onset[h + bestLag]
        }
        val confidence = (rawBest / zeroScore).coerceIn(0.0, 1.0)
        if (!confidence.isFinite() || confidence < 0.12) return null
        val bpm = 60.0 * hopsPerSec / bestLag
        return if (bpm.isFinite()) bpm to confidence else null
    }
}

class DjDeck(val deckName: String) {
    @Volatile var track: DjTrack? = null
        private set
    @Volatile var playing: Boolean = false
        private set
    @Volatile var positionFrames: Double = 0.0
        private set
    @Volatile var cueFrames: Double = 0.0
        private set
    /** Hot cues 1..4 (frames), null = not set yet. */
    private val hotCueFrames = arrayOfNulls<Double>(HOT_CUES)
    @Volatile var loop: Boolean = false
    /** Loop in/out points (frames); out <= in = whole-track loop. */
    @Volatile var loopInFrames: Double = 0.0
        private set
    @Volatile var loopOutFrames: Double = 0.0
        private set
    /** Gain/trim in dB, before the volume fader. */
    @Volatile var trimDb: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(-24f, 12f) }
    /** Preview cue (PFL): hear this deck whatever the
     *  crossfader/master do (same speakers — PC has one output). */
    @Volatile var preview: Boolean = false
    /** FX amounts 0..1: echo, flanger, crush. */
    @Volatile var fxEcho: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(0f, 1f) }
    @Volatile var fxFlanger: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(0f, 1f) }
    @Volatile var fxCrush: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(0f, 1f) }

    @Volatile var volume: Float = 0.9f
        set(value) { field = finite(value, 0.9f).coerceIn(0f, 1.25f) }
    /** Vinyl tempo: speed + pitch together, percent. */
    @Volatile var tempoPercent: Double = 0.0
        set(value) {
            field = if (value.isFinite()) value.coerceIn(-50.0, 50.0)
            else 0.0
        }
    /** Extra pitch shift (granular), semitones, tempo unchanged. */
    @Volatile var pitchSemitones: Double = 0.0
        set(value) {
            field = if (value.isFinite()) value.coerceIn(-12.0, 12.0)
            else 0.0
            pitchL.semitones = field
            pitchR.semitones = field
        }
    @Volatile var eqLowDb: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(-24f, 12f); eqDirty = true }
    @Volatile var eqMidDb: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(-24f, 12f); eqDirty = true }
    @Volatile var eqHighDb: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(-24f, 12f); eqDirty = true }
    /** -1 = lowpass closed, 0 = open, +1 = highpass closed. */
    @Volatile var filter: Float = 0f
        set(value) { field = finite(value, 0f).coerceIn(-1f, 1f); eqDirty = true }

    private fun finite(v: Float, fallback: Float): Float =
        if (v.isFinite()) v else fallback

    val rate: Double get() = 1.0 + tempoPercent / 100.0
    val effectiveBpm: Double?
        get() = track?.bpm?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { it * rate }?.takeIf { it.isFinite() }
    val positionSec: Double get() = positionFrames / SAMPLE_RATE
    val durationSec: Double get() = track?.durationSec ?: 0.0
    val progress: Double
        get() {
            val frames = track?.frames ?: return 0.0
            return if (frames <= 0) 0.0
            else (positionFrames / frames).coerceIn(0.0, 1.0)
        }
    /** Platter angle for the turntable drawing, radians. */
    val platterAngle: Double
        get() = positionFrames / SAMPLE_RATE * 2.0 * PI * (33.333 / 60.0)

    private val pitchL = PitchShifter(0.0)
    private val pitchR = PitchShifter(0.0)
    private val lowL = Biquad(); private val lowR = Biquad()
    private val midL = Biquad(); private val midR = Biquad()
    private val highL = Biquad(); private val highR = Biquad()
    private val filterL = Biquad(); private val filterR = Biquad()
    @Volatile private var eqDirty = true
    private var smoothedGain = 0f
    // Echo: 3/8 s feedback delay. Flanger: swept short delay.
    private val echoBufL = FloatArray(SAMPLE_RATE * 3 / 8)
    private val echoBufR = FloatArray(SAMPLE_RATE * 3 / 8)
    private var echoPos = 0
    private val flBufL = FloatArray(2048)
    private val flBufR = FloatArray(2048)
    private var flPos = 0
    private var flPhase = 0.0

    /** Held bend (nudge buttons): temporary rate multiplier. */
    @Volatile var bendFactor: Double = 1.0
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0.5, 1.5)
            else 1.0
        }
    /** While scratching: frames moved per output frame (signed). */
    @Volatile var scratchVelocity: Double? = null
        set(value) {
            // Scratching an empty platter does nothing: it must
            // not make the deck "playing" or record silence.
            field = if (track == null) null else value?.let {
                if (it.isFinite()) it.coerceIn(-8.0, 8.0) else 0.0
            }
        }
    val scratching: Boolean
        get() = scratchVelocity != null && track != null

    companion object { const val HOT_CUES = 4 }

    fun load(newTrack: DjTrack) {
        track = newTrack
        playing = false
        positionFrames = 0.0
        cueFrames = 0.0
        // A new record does not inherit the last one's loop:
        // it would never end and she did not ask for that.
        loop = false
        loopInFrames = 0.0; loopOutFrames = 0.0
        scratchVelocity = null
        bendFactor = 1.0
        clearHotCues()
        resetDsp()
    }

    fun eject() {
        track = null
        playing = false
        positionFrames = 0.0
        cueFrames = 0.0
        loop = false
        loopInFrames = 0.0; loopOutFrames = 0.0
        scratchVelocity = null
        bendFactor = 1.0
        clearHotCues()
        resetDsp()
    }

    private fun resetDsp() {
        pitchL.reset(); pitchR.reset()
        listOf(lowL, lowR, midL, midR, highL, highR, filterL, filterR)
            .forEach { it.reset() }
        eqDirty = true
        smoothedGain = 0f
        echoBufL.fill(0f); echoBufR.fill(0f); echoPos = 0
        flBufL.fill(0f); flBufR.fill(0f); flPos = 0; flPhase = 0.0
    }

    fun play(): Boolean {
        if (track == null) return false
        if (positionFrames >= (track?.frames ?: 0) - 1) {
            positionFrames = cueFrames
        }
        playing = true
        return true
    }

    fun pause() { playing = false }

    fun togglePlay(): Boolean =
        if (playing) { pause(); true } else play()

    /** Stop = pause and back to the cue point. */
    fun stop() {
        playing = false
        // Exit/stop must end a held scratch or bend too, or the
        // deck keeps sounding/moving after she leaves the tab.
        scratchVelocity = null
        bendFactor = 1.0
        positionFrames = cueFrames
        resetDsp()
    }

    fun setCueHere() {
        val frames = track?.frames ?: 0
        // A cue on the very last frame can never play (and a
        // loop there spins silent forever): cue from the top.
        cueFrames = if (frames > 1 && positionFrames >= frames - 1) 0.0
            else positionFrames.coerceAtLeast(0.0)
    }

    /** Cue button: playing -> back to cue and pause; paused -> play from cue. */
    fun cueButton(): Boolean {
        if (track == null) return false
        return if (playing) {
            positionFrames = cueFrames
            playing = false
            resetDsp()
            true
        } else {
            positionFrames = cueFrames
            play()
        }
    }

    fun hotCue(index: Int): Double? =
        hotCueFrames.getOrNull(index)

    fun clearHotCues() {
        for (i in hotCueFrames.indices) hotCueFrames[i] = null
    }

    /** Long-press a hot cue button: clear just that one. */
    fun clearHotCue(index: Int): String {
        if (index !in hotCueFrames.indices) {
            return "There are $HOT_CUES hot cues. Nothing changed."
        }
        if (hotCueFrames[index] == null) {
            return "$deckName hot cue ${index + 1} is already " +
                "empty. Tap it to set it here."
        }
        hotCueFrames[index] = null
        return "$deckName hot cue ${index + 1} cleared. " +
            "Tap it to set a new one here."
    }

    /** Set hot cue [index] (0-based) where the deck is now. */
    fun setHotCue(index: Int): String {
        if (index !in hotCueFrames.indices) {
            return "There are $HOT_CUES hot cues. Nothing changed."
        }
        if (track == null) {
            return "$deckName is empty. Load a track first, " +
                "then set hot cues. Nothing changed."
        }
        val frames = track?.frames ?: 0
        hotCueFrames[index] =
            if (frames > 1 && positionFrames >= frames - 1) 0.0
            else positionFrames.coerceAtLeast(0.0)
        return "$deckName hot cue ${index + 1} set at " +
            "${(hotCueFrames[index]!! / SAMPLE_RATE).toInt()}s. " +
            "Tap it to jump there and play; hold it to clear it."
    }

    /**
     * Hot cue button: empty -> set it here; set -> jump there
     * and play (the DJ way). Plain words either way.
     */
    fun hotCueButton(index: Int): String {
        if (index !in hotCueFrames.indices) {
            return "There are $HOT_CUES hot cues. Nothing changed."
        }
        val at = hotCueFrames[index]
            ?: return setHotCue(index)
        if (track == null) {
            return "$deckName is empty. Load a track first. " +
                "Nothing changed."
        }
        positionFrames = at
        resetDsp()
        play()
        return "$deckName jumped to hot cue ${index + 1} " +
            "(${(at / SAMPLE_RATE).toInt()}s) and is playing."
    }

    fun seekFraction(fraction: Double) {
        val frames = track?.frames ?: return
        if (!fraction.isFinite()) return
        positionFrames = (fraction.coerceIn(0.0, 1.0) * frames)
            .coerceIn(0.0, maxOf(0.0, frames - 1.0))
    }

    fun seekSeconds(seconds: Double) {
        if (!seconds.isFinite()) return
        seekFraction(
            if (durationSec > 0) seconds / durationSec else 0.0)
    }

    /** Jump by seconds (nudge / skip buttons), clamped. */
    fun nudgeSeconds(seconds: Double) {
        if (!seconds.isFinite()) return
        val frames = track?.frames ?: return
        positionFrames = (positionFrames + seconds * SAMPLE_RATE)
            .coerceIn(0.0, maxOf(0.0, frames - 1.0))
    }

    /** Loop In here. Plain words; nothing moves when empty. */
    fun setLoopInHere(): String {
        if (track == null) return "$deckName is empty. " +
            "Load a track first. Nothing changed."
        loopInFrames = positionFrames.coerceAtLeast(0.0)
        if (loopOutFrames <= loopInFrames) loopOutFrames = 0.0
        return "$deckName loop in set at " +
            "${(loopInFrames / SAMPLE_RATE).toInt()}s. " +
            "Press Loop Out where it should jump back."
    }

    /** Loop Out here and start looping in->out. */
    fun setLoopOutHere(): String {
        if (track == null) return "$deckName is empty. " +
            "Load a track first. Nothing changed."
        if (positionFrames <= loopInFrames + SAMPLE_RATE / 20) {
            return "Loop out must be after loop in. Play a " +
                "little further, then press Loop Out. " +
                "Nothing changed."
        }
        loopOutFrames = positionFrames
        loop = true
        return "$deckName looping " +
            "${(loopInFrames / SAMPLE_RATE).toInt()}s to " +
            "${(loopOutFrames / SAMPLE_RATE).toInt()}s."
    }

    fun clearLoopPoints(): String {
        loopInFrames = 0.0; loopOutFrames = 0.0; loop = false
        return "$deckName loop cleared."
    }

    /** Beat loop: loop the next [beats] beats from here. */
    fun setBeatLoop(beats: Double): String {
        val bpm = track?.bpm
        if (track == null) return "$deckName is empty. " +
            "Load a track first. Nothing changed."
        if (bpm == null || !bpm.isFinite() || bpm <= 0.0) {
            return "Beat loops need a BPM. This track's BPM " +
                "is unknown — use Loop In and Loop Out instead. " +
                "Nothing changed."
        }
        val safeBeats = if (beats.isFinite())
            beats.coerceIn(0.25, 64.0) else 4.0
        val lenFrames = safeBeats * 60.0 / bpm * SAMPLE_RATE
        val frames = track?.frames ?: 0
        if (positionFrames + lenFrames >= frames - 1) {
            return "Not enough track left for a " +
                "${safeBeats.toInt()}-beat loop here. " +
                "Nothing changed."
        }
        loopInFrames = positionFrames.coerceAtLeast(0.0)
        loopOutFrames = loopInFrames + lenFrames
        loop = true
        val est = if (track?.bpmEstimated == true)
            " (BPM estimated, so it may drift a little)" else ""
        return "$deckName ${safeBeats.toInt()}-beat loop on.$est"
    }

    /** Jump forward/back by whole beats (beat jump). */
    fun jumpBeats(beats: Double): String {
        val bpm = track?.bpm
        if (track == null) return "$deckName is empty. " +
            "Load a track first. Nothing changed."
        if (bpm == null || !bpm.isFinite() || bpm <= 0.0) {
            return "Beat jump needs a BPM. This track's BPM " +
                "is unknown — use −5s/+5s instead. " +
                "Nothing changed."
        }
        if (!beats.isFinite()) return "Nothing changed."
        val frames = track?.frames ?: 0
        positionFrames = (positionFrames +
            beats.coerceIn(-64.0, 64.0) * 60.0 / bpm * SAMPLE_RATE)
            .coerceIn(0.0, maxOf(0.0, frames - 1.0))
        val est = if (track?.bpmEstimated == true)
            " (BPM estimated)" else ""
        return "$deckName jumped " +
            "${if (beats >= 0) "+" else ""}${beats.toInt()} " +
            "beats, now ${(positionFrames / SAMPLE_RATE).toInt()}s.$est"
    }

    /**
     * Sync this deck's tempo to the other deck. Plain result
     * words; nothing moves when either BPM is unknown.
     */
    fun syncTo(other: DjDeck): String {
        val mine = track?.bpm
        val theirs = other.effectiveBpm
        if (mine == null || theirs == null ||
            !mine.isFinite() || !theirs.isFinite() ||
            mine <= 0.0 || theirs <= 0.0) {
            return "Sync needs a BPM on both decks. Load a song " +
                "(its BPM is known) or a track with a clear beat. " +
                "Nothing changed."
        }
        val wanted = (theirs / mine - 1.0) * 100.0
        tempoPercent = wanted
        val estimateWords = if (
            track?.bpmEstimated == true ||
            other.track?.bpmEstimated == true
        ) " (a BPM here is estimated, so listen and nudge " +
            "if it drifts)" else ""
        return if (abs(wanted) > 50.0) {
            "$deckName tempo moved as far as it goes " +
                "(${tempoPercent.toInt()}%) toward " +
                "${theirs.toInt()} BPM — the tracks are too far " +
                "apart to match fully.$estimateWords"
        } else {
            "$deckName synced to ${theirs.toInt()} BPM " +
                "(tempo ${"%+.1f".format(tempoPercent)}%)." +
                estimateWords
        }
    }

    private fun refreshEq() {
        if (!eqDirty) return
        eqDirty = false
        lowL.setLowShelf(200.0, eqLowDb.toDouble())
        lowR.setLowShelf(200.0, eqLowDb.toDouble())
        midL.setPeaking(1000.0, 0.8, eqMidDb.toDouble())
        midR.setPeaking(1000.0, 0.8, eqMidDb.toDouble())
        highL.setHighShelf(6000.0, eqHighDb.toDouble())
        highR.setHighShelf(6000.0, eqHighDb.toDouble())
        when {
            filter < -0.01f -> {
                // 18 kHz open -> 180 Hz closed, exponential.
                val freq = 18000.0 * (180.0 / 18000.0).pow(-filter.toDouble())
                filterL.setLowpass(freq, 0.9)
                filterR.setLowpass(freq, 0.9)
            }
            filter > 0.01f -> {
                val freq = 20.0 * (8000.0 / 20.0).pow(filter.toDouble())
                filterL.setHighpass(freq, 0.9)
                filterR.setHighpass(freq, 0.9)
            }
            else -> {
                filterL.setLowpass(19000.0, 0.707)
                filterR.setLowpass(19000.0, 0.707)
            }
        }
    }

    /**
     * Add this deck into interleaved stereo [out] at [gain].
     * Silent (and position held) when paused/empty, unless she
     * is scratching the platter — then her hand moves it.
     */
    fun renderInto(out: FloatArray, framesIn: Int, gain: Float) {
        val current = track ?: return
        val frames = framesIn.coerceIn(0, out.size / 2)
        val scratch = scratchVelocity
        if (!playing && scratch == null) {
            smoothedGain = 0f
            return
        }
        refreshEq()
        val safeGain = if (gain.isFinite()) gain.coerceIn(0f, 2f) else 0f
        val trimGain = Math.pow(10.0, trimDb / 20.0).toFloat()
        val targetGain = volume * trimGain * safeGain
        if (!smoothedGain.isFinite()) smoothedGain = 0f
        val usePitch = abs(pitchSemitones) > 0.01
        for (i in 0 until frames) {
            // Short gain ramp: crossfader/volume moves don't click.
            smoothedGain += (targetGain - smoothedGain) * 0.01f
            if (!smoothedGain.isFinite()) smoothedGain = targetGain
            val pos = positionFrames
            var left = 0f
            var right = 0f
            if (pos >= 0.0 && pos < current.frames - 1) {
                val index = pos.toInt()
                val frac = (pos - index).toFloat()
                val base = index * 2
                left = current.stereo[base] * (1f - frac) +
                    current.stereo[base + 2] * frac
                right = current.stereo[base + 1] * (1f - frac) +
                    current.stereo[base + 3] * frac
                if (!left.isFinite()) left = 0f
                if (!right.isFinite()) right = 0f
            }
            if (usePitch) {
                left = pitchL.process(left)
                right = pitchR.process(right)
            }
            left = highL.process(midL.process(lowL.process(left)))
            right = highR.process(midR.process(lowR.process(right)))
            left = filterL.process(left)
            right = filterR.process(right)
            if (fxCrush > 0.01f) {
                // Bit crush: fewer steps as the knob rises.
                val steps = (256.0 *
                    Math.pow(0.03, fxCrush.toDouble())).toFloat()
                    .coerceAtLeast(2f)
                left = Math.round(left * steps) / steps
                right = Math.round(right * steps) / steps
            }
            if (fxFlanger > 0.01f) {
                flPhase += 2.0 * PI * 0.4 / SAMPLE_RATE
                val delay = 240.0 + 220.0 * sin(flPhase)
                val readPos = flPos - delay.toInt()
                val idx = ((readPos % 2048) + 2048) % 2048
                val wet = fxFlanger * 0.55f
                val dl = flBufL[idx]; val dr = flBufR[idx]
                flBufL[flPos] = left; flBufR[flPos] = right
                left += dl * wet; right += dr * wet
                flPos = (flPos + 1) % 2048
            } else {
                flBufL[flPos] = left; flBufR[flPos] = right
                flPos = (flPos + 1) % 2048
            }
            if (fxEcho > 0.01f) {
                val wet = fxEcho * 0.6f
                val dl = echoBufL[echoPos]; val dr = echoBufR[echoPos]
                echoBufL[echoPos] = left + dl * 0.38f
                echoBufR[echoPos] = right + dr * 0.38f
                left += dl * wet; right += dr * wet
                echoPos = (echoPos + 1) % echoBufL.size
            } else {
                echoBufL[echoPos] = left; echoBufR[echoPos] = right
                echoPos = (echoPos + 1) % echoBufL.size
            }
            if (!left.isFinite()) left = 0f
            if (!right.isFinite()) right = 0f
            out[i * 2] += left * smoothedGain
            out[i * 2 + 1] += right * smoothedGain

            positionFrames += scratch ?: (rate * bendFactor)
            if (loop && scratch == null &&
                loopOutFrames > loopInFrames &&
                positionFrames >= loopOutFrames) {
                positionFrames = loopInFrames +
                    (positionFrames - loopOutFrames)
                        .coerceAtMost(loopOutFrames - loopInFrames)
            } else if (positionFrames >= current.frames - 1) {
                if (loop && scratch == null) {
                    positionFrames =
                        if (cueFrames >= current.frames - 1) 0.0
                        else cueFrames
                } else if (scratch == null) {
                    positionFrames =
                        maxOf(0.0, current.frames - 1.0)
                    playing = false
                } else {
                    positionFrames =
                        maxOf(0.0, current.frames - 1.0)
                }
            }
            if (positionFrames < 0.0) positionFrames = 0.0
        }
    }
}

/** Two decks + crossfader + master. The whole DJ mixer. */
class DjMixer {
    val deckA = DjDeck("Deck A")
    val deckB = DjDeck("Deck B")
    /** -1 = all A, 0 = both, +1 = all B (equal-power). */
    @Volatile var crossfader: Float = 0f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(-1f, 1f)
            else 0f
        }
    @Volatile var masterVolume: Float = 0.9f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1.25f)
            else 0.9f
        }
    /** 0 = smooth equal-power, 1 = sharp cut curve. */
    @Volatile var crossfadeCurve: Float = 0f
        set(value) {
            field = if (value.isFinite()) value.coerceIn(0f, 1f)
            else 0f
        }

    fun crossfadeGains(): Pair<Float, Float> {
        val angle = (crossfader + 1f) * (PI / 4).toFloat()
        val smoothA = cos(angle.toDouble()).toFloat()
        val smoothB = sin(angle.toDouble()).toFloat()
        if (crossfadeCurve <= 0.01f) return smoothA to smoothB
        // Sharp: both full at centre, cut fast past it.
        val x = crossfader
        val sharpA = (1f - 2.5f * maxOf(0f, x)).coerceIn(0f, 1f)
        val sharpB = (1f - 2.5f * maxOf(0f, -x)).coerceIn(0f, 1f)
        val c = crossfadeCurve
        return (smoothA * (1f - c) + sharpA * c) to
            (smoothB * (1f - c) + sharpB * c)
    }

    // ---- Sampler: 4 pads captured from either deck ----
    class SamplerPad {
        var name: String = ""
        var stereo: FloatArray? = null
        @Volatile var playing: Boolean = false
        var positionFrames: Double = 0.0
        val loaded: Boolean get() = stereo != null
    }
    val samplerPads: List<SamplerPad> =
        List(SAMPLER_PADS) { SamplerPad() }

    /** Capture the last [seconds] the deck played (or its
     *  loop region) into a pad. Plain words either way. */
    fun captureSampler(deck: DjDeck, padIndex: Int,
                       seconds: Double = 4.0): String {
        if (padIndex !in samplerPads.indices) {
            return "There are $SAMPLER_PADS sampler pads. " +
                "Nothing changed."
        }
        val track = deck.track ?: return "${deck.deckName} " +
            "is empty. Load and play a track first, then " +
            "capture. Nothing changed."
        val from: Int
        val to: Int
        if (deck.loopOutFrames > deck.loopInFrames) {
            from = deck.loopInFrames.toInt()
                .coerceIn(0, track.frames)
            to = deck.loopOutFrames.toInt()
                .coerceIn(from, track.frames)
        } else {
            val len = ((if (seconds.isFinite()) seconds
                else 4.0).coerceIn(0.25, 16.0) * SAMPLE_RATE)
                .toInt()
            to = deck.positionFrames.toInt()
                .coerceIn(0, track.frames)
            from = maxOf(0, to - len)
        }
        if (to - from < SAMPLE_RATE / 10) {
            return "Play ${deck.deckName} a little first — " +
                "there is not enough sound to capture yet. " +
                "Nothing changed."
        }
        val pad = samplerPads[padIndex]
        pad.stereo = track.stereo.copyOfRange(from * 2, to * 2)
        pad.name = track.name
        pad.playing = false
        pad.positionFrames = 0.0
        return "Pad ${padIndex + 1} captured " +
            "${(to - from) / SAMPLE_RATE}s from " +
            "${deck.deckName} (${track.name}). Tap the pad " +
            "to play it over the decks."
    }

    fun triggerSampler(padIndex: Int): String {
        if (padIndex !in samplerPads.indices) {
            return "There are $SAMPLER_PADS sampler pads. " +
                "Nothing changed."
        }
        val pad = samplerPads[padIndex]
        if (!pad.loaded) return "Pad ${padIndex + 1} is " +
            "empty. Capture from Deck A or Deck B first."
        pad.positionFrames = 0.0
        pad.playing = true
        return "Pad ${padIndex + 1} playing (${pad.name})."
    }

    fun stopSampler(padIndex: Int): String {
        if (padIndex !in samplerPads.indices) {
            return "There are $SAMPLER_PADS sampler pads. " +
                "Nothing changed."
        }
        samplerPads[padIndex].playing = false
        samplerPads[padIndex].positionFrames = 0.0
        return "Pad ${padIndex + 1} stopped."
    }

    fun clearSampler(padIndex: Int): String {
        if (padIndex !in samplerPads.indices) {
            return "There are $SAMPLER_PADS sampler pads. " +
                "Nothing changed."
        }
        val pad = samplerPads[padIndex]
        pad.stereo = null; pad.name = ""
        pad.playing = false; pad.positionFrames = 0.0
        return "Pad ${padIndex + 1} cleared."
    }

    private fun renderSamplerInto(out: FloatArray, frames: Int) {
        for (pad in samplerPads) {
            val audio = pad.stereo ?: continue
            if (!pad.playing) continue
            val total = audio.size / 2
            for (i in 0 until frames) {
                val pos = pad.positionFrames
                if (pos >= total - 1) { pad.playing = false; break }
                val index = pos.toInt()
                val frac = (pos - index).toFloat()
                val base = index * 2
                var l = audio[base] * (1f - frac) +
                    audio[base + 2] * frac
                var r = audio[base + 1] * (1f - frac) +
                    audio[base + 3] * frac
                if (!l.isFinite()) l = 0f
                if (!r.isFinite()) r = 0f
                out[i * 2] += l * 0.9f * masterVolume
                out[i * 2 + 1] += r * 0.9f * masterVolume
                pad.positionFrames += 1.0
            }
        }
    }

    val anyPlaying: Boolean
        get() = (deckA.track != null &&
                (deckA.playing || deckA.scratching)) ||
            (deckB.track != null &&
                (deckB.playing || deckB.scratching)) ||
            samplerPads.any { it.playing && it.loaded }

    /** Add the DJ mix into [out] (AudioPlayer's block). */
    fun renderInto(out: FloatArray, frames: Int) {
        if (!anyPlaying) return
        val (gainA, gainB) = crossfadeGains()
        // Preview cue brings the deck up to a fixed level
        // whatever the crossfader/master are doing — but
        // never doubles a deck that is already fully heard
        // (audit Dec 20: preview + sharp curve + trim/EQ
        // boosts peaked at 73x full scale, hard-clipping).
        val a = maxOf(gainA * masterVolume,
            if (deckA.preview) PREVIEW_LEVEL else 0f)
        val b = maxOf(gainB * masterVolume,
            if (deckB.preview) PREVIEW_LEVEL else 0f)
        deckA.renderInto(out, frames, a)
        deckB.renderInto(out, frames, b)
        renderSamplerInto(out, frames)
    }

    /**
     * Fresh stereo block of ONLY the decks (no song, no synth):
     * AudioPlayer adds this to the output and, for Record DJ
     * Mix, captures exactly this block — so a DJ recording can
     * never leak the project, and the whole-mix recording
     * (captured before the decks are added) never leaks decks.
     * Clean ceiling (audit Dec 20): trim/EQ/FX boosts, both
     * decks, preview and sampler can sum far past full scale;
     * a soft knee above 0.7 rounds it to 0.99 instead of the
     * output stage hard-clipping it into distortion. Normal
     * levels pass through untouched, so gains stay honest.
     */
    fun renderDeckBlock(framesIn: Int): FloatArray {
        val frames = framesIn.coerceIn(0, SAMPLE_RATE * 60)
        if (frames <= 0) return FloatArray(0)
        val out = FloatArray(frames * 2)
        renderInto(out, frames)
        softCeiling(out)
        return out
    }

    private fun softCeiling(out: FloatArray) {
        for (i in out.indices) {
            val v = out[i]
            out[i] = when {
                !v.isFinite() -> 0f
                v > 0.7f -> 0.7f + 0.29f *
                    Dsp.fastTanh((v - 0.7f) / 0.29f)
                v < -0.7f -> -(0.7f + 0.29f *
                    Dsp.fastTanh((-v - 0.7f) / 0.29f))
                else -> v
            }
        }
    }

    /** Fresh stereo block of just the DJ mix (tests / preview). */
    fun renderBlock(framesIn: Int): FloatArray {
        // Bounded: a nonsense count must not allocate gigabytes.
        val frames = framesIn.coerceIn(0, SAMPLE_RATE * 60)
        if (frames <= 0) return FloatArray(0)
        val out = FloatArray(frames * 2)
        renderInto(out, frames)
        softCeiling(out)
        return out
    }

    fun stopBoth() {
        deckA.stop(); deckB.stop()
        for (pad in samplerPads) {
            pad.playing = false; pad.positionFrames = 0.0
        }
    }

    companion object {
        const val SAMPLER_PADS = 4
        const val PREVIEW_LEVEL = 0.8f
        /** Every DJ control, pinned so none quietly drops off. */
        val CONTROLS: List<String> = listOf(
            "exitDj", "loadDeckA", "loadDeckB", "ejectA", "ejectB",
            "playPauseA", "playPauseB", "cueA", "cueB",
            "setCueA", "setCueB", "stopA", "stopB",
            "tempoA", "tempoB", "pitchA", "pitchB",
            "syncA", "syncB", "nudgeBackA", "nudgeForwardA",
            "nudgeBackB", "nudgeForwardB",
            "bendSlowA", "bendFastA", "bendSlowB", "bendFastB",
            "scratchPlatterA", "scratchPlatterB",
            "volumeA", "volumeB",
            "eqLowA", "eqMidA", "eqHighA",
            "eqLowB", "eqMidB", "eqHighB",
            "filterA", "filterB", "loopA", "loopB",
            "seekA", "seekB", "crossfader", "masterVolume",
            "hotCueA1", "hotCueA2", "hotCueA3", "hotCueA4",
            "hotCueB1", "hotCueB2", "hotCueB3", "hotCueB4",
            "stopBoth", "recordDjMix",
            "waveformA", "waveformB", "browseLibrary",
            "loopInA", "loopOutA", "loopInB", "loopOutB",
            "beatLoopA", "beatLoopB",
            "beatJumpA", "beatJumpB",
            "trimA", "trimB", "previewA", "previewB",
            "fxEchoA", "fxFlangerA", "fxCrushA",
            "fxEchoB", "fxFlangerB", "fxCrushB",
            "crossfadeCurve",
            "samplerPad1", "samplerPad2",
            "samplerPad3", "samplerPad4",
            "samplerCaptureA", "samplerCaptureB",
            "saveDeckTrackA", "saveDeckTrackB",
            "deckToGridA", "deckToGridB", "djMixToGrid"
        )

        /** RMS of a rendered block, for meters/tests. */
        fun rms(audio: FloatArray): Double {
            if (audio.isEmpty()) return 0.0
            var sum = 0.0
            for (v in audio) if (v.isFinite()) sum += v.toDouble() * v
            return sqrt(sum / audio.size)
        }
    }
}

/**
 * Put a deck track / DJ mix into the grid as a whole-song
 * sample track row (Bunny, Dec 20): a new row under the music
 * like a vocal row, with one long block from step 1. It plays
 * with the grid and the song, and the block can be moved,
 * trimmed, copied and split, with the row's volume, pan and
 * voice effects — all the vocal-row tools. The grid pattern
 * itself is never changed; only this new row is added, and
 * Undo takes it back out. Old songs are untouched: no new
 * file format, the row is an ordinary vocal track + clip.
 * Grid rows play mono like vocal rows; the saved WAV file
 * keeps the full stereo.
 */
object DjGridSample {
    class Result(
        val track: VocalTrack,
        val clip: VocalClip,
        val message: String
    )

    fun putIntoGrid(
        project: Project, fileName: String,
        displayName: String, monoSamples: Int
    ): Result {
        require(monoSamples > 0) {
            "There is no sound to put into the grid. " +
                "Nothing changed."
        }
        VocalGridRows.ensure(project)
        val id = (project.vocalTracks.maxOfOrNull { it.id }
            ?: 0) + 1
        var name = "Sample: " +
            displayName.ifBlank { "Deck track" }.take(60)
        if (project.vocalTracks.any { it.name == name }) {
            var n = 2
            while (project.vocalTracks.any {
                    it.name == "$name $n"
                }) n++
            name = "$name $n"
        }
        val track = VocalTrack(
            id = id, name = name, volume = 0.9f, pan = 0f,
            mute = false, solo = false,
            preset = VocalPreset.CLEAN,
            params = VocalChain.paramsFor(VocalPreset.CLEAN)
        )
        project.vocalTracks.add(track)
        val clip = VocalClip(
            fileName, 0, VocalPreset.CLEAN, 0.9f,
            VocalChain.paramsFor(VocalPreset.CLEAN), id,
            false, false
        )
        clip.durationSteps = VocalGridRows.durationStepsFor(
            monoSamples, project.bpm)
        project.vocalClips.add(clip)
        VocalGridRows.moveBlock(
            project, clip, project.vocalTracks.size - 1, 0.0)
        return Result(track, clip,
            "\"$name\" is in the grid as a sample track row " +
                "from step 1, playing with the song. Move, " +
                "trim, copy or split its block, and use the " +
                "row volume and effects like a vocal row. " +
                "Your pattern did not change; Undo removes " +
                "the row.")
    }
}
