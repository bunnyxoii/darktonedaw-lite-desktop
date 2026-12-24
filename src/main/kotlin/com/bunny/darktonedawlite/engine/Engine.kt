package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val SAMPLE_RATE = 48000
const val STEPS_PER_BAR = 16

enum class PlayMode { PATTERN, SONG }

/** A note injected from outside the sequencer (live keys / one-shot render). */
data class LiveNote(
    val instrument: InstrumentId,
    val midi: Int,
    val startSampleOffset: Int = 0,
    val velocity: Float = 0.9f,
    val held: Boolean = true
)

private class ScheduledNote(
    val offsetSamples: Int,
    val channel: Channel,
    val channelIndex: Int,
    val note: NoteEvent,
    /** Kick onsets scheduled only to drive bass sidechain ducking in a bass stem. */
    val duckOnly: Boolean = false
)

/**
 * A vocal clip playing through the LIVE processor: raw recording in,
 * params read fresh every block, so slider/preset moves are heard
 * mid-playback with no stop or re-render (Bunny, Dec 12). The raw
 * recording is never modified. posSamples may be negative (starts
 * mid-block) and runs past the raw end into the effect tail.
 */
private class VocalPlayback(
    val clip: VocalClip,
    val raw: FloatArray,         // mono original recording, untouched
    var posSamples: Int,
    /** The named vocal track this take sits on (own vol/pan/effects). */
    val track: VocalTrack? = null,
    /** Peak of [raw], cached by the session: scanning a whole
     *  multi-minute take inside the audio block at every clip
     *  start was a chop spike (dense-playback check Dec 20 2026). */
    rawPeak: Float = 0f
) {
    val processor = LiveVocalStackProcessor().apply {
        this.rawPeak = rawPeak
    }
    /** Stop/loop-restart fade (v3.37): >=0 = samples of fade left. */
    var fadeRemaining: Int = -1
    var fadeTotal: Int = 1
    fun startFade(samples: Int) {
        if (fadeRemaining >= 0 && fadeRemaining <= samples) return
        fadeTotal = maxOf(1, samples)
        fadeRemaining = fadeTotal
    }
    /** Gain glide state so volume/pan/mute moves never click. */
    var gainLNow: Float = Float.NaN
    var gainRNow: Float = Float.NaN
    /** Reverse-direction crossfade state (v3.37). */
    var reverseNow: Boolean? = null
    var reverseFadeLeft: Int = 0
    // Legacy single-preset layer, reused so an old song with no
    // stack allocates nothing per block and sounds as before.
    private val legacyLayer = VocalEffectLayer(
        (track?.preset ?: clip.preset).displayName,
        track?.preset ?: clip.preset,
        track?.params ?: clip.params
    )

    /** Index copy: a UI edit mid-block can at worst skip a
     *  layer this block, never throw and chop the audio. */
    private fun safeCopy(
        src: List<VocalEffectLayer>
    ): List<VocalEffectLayer> {
        val n = minOf(src.size, 64)
        val out = ArrayList<VocalEffectLayer>(n)
        for (i in 0 until n) {
            val layer = src.getOrNull(i) ?: break
            out.add(layer)
        }
        return out
    }

    /** The stack as it stands right now (live edits included).
     *  A piece with its own effect (v3.26) sounds through its
     *  own stack; every other piece through its row's, exactly
     *  as before. */
    fun layers(): List<VocalEffectLayer> {
        if (clip.ownEffect) {
            if (clip.effectLayers.isNotEmpty()) return safeCopy(clip.effectLayers)
            legacyLayer.preset = clip.preset
            legacyLayer.params = clip.params
            legacyLayer.name = legacyLayer.preset.displayName
            return listOf(legacyLayer)
        }
        val stack = track?.effectLayers ?: clip.effectLayers
        if (stack.isNotEmpty()) return safeCopy(stack)
        legacyLayer.preset = track?.preset ?: clip.preset
        legacyLayer.params = track?.params ?: clip.params
        legacyLayer.name = legacyLayer.preset.displayName
        return listOf(legacyLayer)
    }
}

private class ClipPlayback(
    val audio: FloatArray,       // processed stereo
    var posSamples: Int,
    val clip: AudioClip
) {
    var fadeRemaining: Int = -1
    var fadeTotal: Int = 1
}

/**
 * A Held Tone (v2.4.4) sounding with one of the 260 synth sounds:
 * pre-rendered at its block (constant sustain, pitch bend shape),
 * mixed with the row's volume/pan/sends read live every block. If
 * the panel changes the spec mid-tone, the buffer re-renders in
 * place (throttled) keeping its position, so changes are heard
 * live without restarting the tone.
 */
private class HeldPlayback(
    val channel: Channel,
    val channelIndex: Int,
    val note: NoteEvent,
    @Volatile var audio: FloatArray,
    var posSamples: Int,
    val gateSec: Double
) {
    var specSeen: HeldToneSpec? = note.heldTone
    var lastRenderPos: Int = 0
    /** Live playback: the tone is still rendering off the audio
     *  thread (long synth held tones must never freeze it). */
    @Volatile var renderPending: Boolean = false
    /** >=0: fading out, this many samples left (Section Loop wrap). */
    var fadeRemaining: Int = -1
}

/**
 * A grid block on a dedicated synth row (Record Keys to Grid):
 * pre-rendered through the row's exact encoded patch, mixed
 * with the row's volume/pan/sends. Ordinary rows never make
 * one of these, so old songs render exactly as before.
 */
private class SynthRowPlayback(
    val channel: Channel,
    val note: NoteEvent,
    val audio: FloatArray,
    var posSamples: Int
) {
    var fadeRemaining: Int = -1
    var fadeTotal: Int = 1
}

/**
 * Stateful renderer: persistent voices, delay/reverb/chorus tails and
 * sidechain envelope across blocks. The realtime player calls renderBlock()
 * from its audio thread; offline export uses the same code path, so what
 * you hear is what you export.
 */
class RenderSession(
    var project: Project,
    vocalAudio: Map<String, FloatArray> = emptyMap(),
    clipAudio: Map<String, FloatArray> = emptyMap(),
    sampleAudio: Map<String, FloatArray> = emptyMap()
) {
    var mode: PlayMode = PlayMode.PATTERN
    var patternIndex: Int = 0
    /**
     * Play Vocals on the grid (Pattern tab): in PATTERN mode the
     * vocal clips play with the grid music. The earliest vocal starts
     * together with the grid, the grid repeats under longer vocals,
     * and both restart together after a whole number of grids (see
     * [GridLength.vocalLoopSteps]), so the loop is musically even.
     * Off (the normal Pattern Play) the grid plays alone, as before.
     */
    @Volatile var patternVocals: Boolean = false
    /**
     * Play ONE vocal track with the grid (Pattern tab track
     * buttons): when set, only this track's takes play over the
     * cycling grid. Null = every vocal track together.
     */
    @Volatile var patternVocalTrackId: Int? = null

    /**
     * Loop Region (v2.4.3): replay only between the two grid
     * numbers in the project, music+vocals together, wrapping
     * exactly at the end number. Live region changes land on
     * the next block. Offline export/stem sessions turn this
     * off so they always render the whole song.
     */
    @Volatile var loopRegionEnabled: Boolean = true

    private fun loopRegionActive(): Boolean =
        loopRegionEnabled && LoopRegion.active(project)

    /** Jump to the region start, vocals re-placed mid-block style. */
    private fun wrapToLoopStart() {
        playheadStep = project.loopStartStep.toDouble()
        patternFinished = false
        // Fade the outgoing side of the wrap (v3.37) instead
        // of hard-cutting vocals/clips mid-waveform.
        for (vp in vocalPlaybacks) vp.startFade(480)
        for (cp in clipPlaybacks) {
            if (cp.fadeRemaining < 0) {
                cp.fadeTotal = 480; cp.fadeRemaining = 480
            }
        }
        // Held Tones end at the Section Loop boundary: row-sound
        // tones release, synth-sound tones fade fast — the loop
        // restarts clean, nothing rings over or stacks up. A held
        // tone starting inside the region plays again from its block.
        for (v in heldVoices.values) v.noteOff()
        heldVoices.clear()
        for (hp in heldPlaybacks) {
            if (hp.fadeRemaining < 0) hp.fadeRemaining = 256
        }
        if (!includeVocalClips || !vocalsAudible()) return
        if (mode == PlayMode.PATTERN && !patternVocals) return
        for (clip in project.vocalClips) {
            val included = if (mode == PlayMode.PATTERN) {
                patternClipIncluded(clip)
            } else clipAudible(clip)
            if (!included) continue
            val track = TrackMix.trackFor(project, clip)
            val raw = vocalAudioFor(clip, track) ?: continue
            val offsetSteps = playheadStep - clipStartStep(clip, track)
            if (offsetSteps > 0) {
                val offsetSamples = (offsetSteps * samplesPerStep()).roundToInt()
                if (offsetSamples < vocalBlockSamples(clip, raw.size)) {
                    addVocalPlayback(
                        VocalPlayback(clip, raw, offsetSamples, track, vocalPeak(raw)))
                }
            }
        }
    }
    /** When false, song mode stops scheduling at the song end (offline tail). */
    var loopSong: Boolean = true
    /**
     * True only for the realtime player (v2.4.6 resource guard):
     * long synth Held Tones render off the audio thread and the
     * voice cap sheds adaptively when render CPU climbs.
     * Offline export/stems stay exact and synchronous.
     */
    @Volatile var livePlayback: Boolean = false
    /** Kept for compatibility: there is no voice cap that drops
     *  notes any more (v3.36). Every note sounds; under load the
     *  internal quality thins instead (see [qualityLevel]). */
    var voiceCap: Int = MAX_VOICES
        set(value) { field = value.coerceIn(12, MAX_VOICES) }
    private var renderCpuEma: Double = 0.0
    /**
     * Internal quality for the current block (v3.36): 0 = full
     * sound, 1..3 = thinner unison/harmonics/oversampling inside
     * each note. Chosen cost-aware BEFORE the block renders
     * (sounding + dying + onset burst all counted), and raised
     * fast when measured block time runs hot on a weak machine.
     * Notes are never dropped, stolen or faded early.
     */
    @Volatile var qualityLevel: Int = 0
        private set
    // v3.39: quality is DETERMINISTIC (musical cost only).
    // The old measured-CPU floor changed timbre mid-song
    // whenever the machine hiccupped — music+vocal went
    // choppy/distorted, repeats differed, live != export.
    // CPU pressure is handled by the player's adaptive
    // buffer (more cushion), never by changing the sound.
    /** Cost of voices rendered outside this session (Hear
     *  Myself Live on the mic thread), set by the shell so
     *  dense grid + live voice thins before it chops. */
    @Volatile var externalVoiceCost: Int = 0
    /**
     * Live-event queue (v3.36): key presses/releases from the UI
     * and MIDI threads used to take the session lock and wait
     * out the whole audio block, then land in a burst between
     * blocks. They now enqueue lock-free and the audio thread
     * applies them in order at the next block start — same
     * sounding time as before, no lock stall, no burst bunching
     * beyond one block.
     */
    private val liveEvents = java.util.concurrent.ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var synthEventGen: Int = 0
    private val pendingSynthBuffers =
        java.util.concurrent.atomic.AtomicInteger(0)
    private val pendingLiveKeys =
        java.util.concurrent.atomic.AtomicInteger(0)
    private fun drainLiveEvents() {
        while (true) {
            val ev = liveEvents.poll() ?: break
            ev()
        }
    }
    /**
     * One lock for the audio thread vs the UI thread (dense
     * check Dec 20 2026): queueing/stopping synth buffers, live
     * keys and Stop buttons mutate the same lists renderBlock
     * iterates. Unsynchronised, that threw
     * ConcurrentModificationException inside renderBlock, the
     * player substituted a silent block, and dense playback
     * chopped. Every public mutator below takes this lock;
     * renderBlock holds it for the block (re-entrant for the
     * Loop Region split). Offline renders are single-threaded
     * and simply never contend.
     */
    private val sessionLock = Any()
    /** Vocal take peak by array identity (see VocalPlayback). */
    private val vocalPeakCache = java.util.IdentityHashMap<FloatArray, Float>()
    private fun vocalPeak(raw: FloatArray): Float {
        vocalPeakCache[raw]?.let { return it }
        var peak = 0f
        for (v in raw) { val a = abs(v); if (a > peak) peak = a }
        if (vocalPeakCache.size > 32) vocalPeakCache.clear()
        vocalPeakCache[raw] = peak
        return peak
    }
    /**
     * Warm the processed-clip + vocal-peak caches on the UI
     * thread before playback starts, so the first start of
     * each clip inside a song does not render/scan a whole
     * clip inside an audio block and chop. Cache hits after
     * the first play are cheap; sound is unchanged.
     */
    fun prewarm() {
        synchronized(sessionLock) {
            // Dedicated synth rows: render each block's patch
            // buffer now (UI thread), not inside an audio block.
            for (pattern in project.patterns.toList()) {
                for (channel in pattern.channels.toList()) {
                    if (channel.synthPatchData.isBlank()) continue
                    val noteCount = channel.notes.size
            for (noteIndex in 0 until noteCount) {
                val note = channel.notes.getOrNull(noteIndex) ?: continue
                        synthRowBuffer(channel, note)
                    }
                }
            }
            for (clip in project.audioClips) processedClip(clip)
            for (clip in project.vocalClips) {
                val track = TrackMix.trackFor(project, clip)
                vocalAudioFor(clip, track)?.let { vocalPeak(it) }
            }
        }
    }
    /** Sounding sequenced/live voices right now (tests / honesty). */
    fun voiceCount(): Int = voices.size + tailVoices.size
    /** Live synth keys sounding (streamed voices + buffers). */
    fun liveSynthVoiceCount(): Int = liveSynthVoices.size
    fun processedCacheSize(): Int = processedClipCache.size
    fun stretchedCacheSize(): Int = stretchedVocalCache.size
    fun synthPlaybackCount(): Int =
        synthPlaybacks.size + synthTailPlaybacks.size + pendingSynthBuffers.get()
    /** Full whole-song pattern played through to its end (+tail). */
    @Volatile var patternFinished: Boolean = false

    /**
     * Stem rendering: when set, only channels whose instrument is this one
     * sound (sequenced and live). Null = full mix. Note: if the user swapped
     * two channels to the same instrument, both land in that stem.
     */
    var soloChannel: InstrumentId? = null
    /** Stem rendering by channel row (0-based, same row in every pattern). */
    var soloChannelIndex: Int? = null
    /** Bundled sounds we rendered ourselves: instrument -> mono 48 kHz + root. */
    var bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> = emptyMap()
    /** When true, no instrument notes sound (vocal stem). */
    var muteInstruments: Boolean = false
    /** When false, vocal clips are not scheduled (instrument stems). */
    var includeVocalClips: Boolean = true
    /** When false, imported audio clips are not scheduled. */
    var includeAudioClips: Boolean = true
    /** Stem mode: skip master volume + master compressor (limiter stays). */
    var bypassMaster: Boolean = false
    /**
     * Music/Vocals track mute+solo (v2.2). Live playback and the full
     * song render respect it (what you hear is what you export);
     * stem renders turn it off so each stem always contains its part.
     * Live keys are never silenced by it — playing is playing.
     */
    var respectTrackMix: Boolean = true
    /** Stem rendering: only this vocal track sounds (null = all). */
    var onlyVocalTrackId: Int? = null

    /**
     * Session-only playback overrides (v2.3.1, Bunny's law: the
     * pattern/song only changes by hand). Play Both / Just Vocals /
     * Play Vocal Track / Record Over Music used to flip the SAVED
     * music/vocal mute+solo flags and autosave them, so returning
     * to the grid the music was muted, soloed or in Song mode and
     * the pattern sounded changed or gone. These overrides live
     * only in this playback session, are never saved, and clearing
     * them brings back exactly the mute/solo state she chose.
     * Null = respect the saved state.
     */
    @Volatile var musicOverride: Boolean? = null
    @Volatile var vocalsOverride: Boolean? = null
    /** Audition one vocal track: only its takes sound, saved
     *  mute/solo flags on every track stay exactly as chosen. */
    @Volatile var auditionTrackId: Int? = null

    fun clearAuditionOverrides() {
        musicOverride = null
        vocalsOverride = null
        auditionTrackId = null
    }

    /**
     * Hear Original (v2.4.3, DarkFamiliar parity): while on, vocal
     * blocks sound as the raw recording — no preset, no rack — so
     * she can A/B her real voice against the effect, live, mid-
     * play. Session-only: nothing in the project changes, exports
     * and stems never hear the bypass (fresh sessions start off).
     */
    @Volatile var vocalBypass: Boolean = false

    /** Silence sounding vocal takes right now (Stop Vocals).
     *  A ~10 ms fade, not a hard cut mid-waveform (v3.37);
     *  the next Play/seek clears whatever is left. */
    fun stopVocalPlaybacks() {
        synchronized(sessionLock) {
            for (vp in vocalPlaybacks) vp.startFade(480)
            for (sp in vocalPreviewPlaybacks) sp.startFade(480)
        }
    }
    private val stretchedVocalCache = BoundedAudioCache(8, 12_000_000L)

    /**
     * A take's audio as its block plays it: only the trimmed piece of
     * the recording (split/trim on the vocal grid), at its track
     * speed, pitch kept by granular stretch (cached). The original
     * recording is never modified. Speed 110% = 10% shorter, same
     * pitch; far from 100% can sound grainy — the UI says so plainly.
     */
    private fun vocalAudioFor(clip: VocalClip, track: VocalTrack?): FloatArray? {
        val whole = vocalAudio[clip.fileName] ?: return null
        // Corrupt trim/speed values must never crash the
        // audio thread (NaN.roundToInt throws) or stretch
        // the take into static (v3.37).
        fun finD(v: Double, d: Double) = if (v.isFinite()) v else d
        val trimStart = finD(clip.trimStartSec, 0.0).coerceAtLeast(0.0)
        val trimEnd = finD(clip.trimEndSec, -1.0)
        val from = (trimStart.coerceAtMost(86400.0) * SAMPLE_RATE)
            .roundToInt().coerceIn(0, whole.size)
        val to = if (trimEnd > trimStart) {
            (trimEnd.coerceAtMost(86400.0) * SAMPLE_RATE)
                .roundToInt().coerceIn(from, whole.size)
        } else whole.size
        val raw = if (from == 0 && to == whole.size) whole
            else whole.copyOfRange(from, to)
        val speed = finD(track?.speed ?: 1.0, 1.0).coerceIn(0.5, 1.5)
        if (kotlin.math.abs(speed - 1.0) < 0.001) return raw
        val key = clip.fileName + "|" + speed + "|" + from + "|" + to + "|" +
            System.identityHashCode(whole) + "|" + whole.size
        return stretchedVocalCache.getOrPut(key) {
            StudioTools.timeStretch(raw, 1.0 / speed)
        }
    }

    /** Samples a vocal block actually sounds for: its grid length
     *  when it has one, otherwise the whole (trimmed) recording. */
    private fun vocalBlockSamples(clip: VocalClip, rawSize: Int): Int {
        val dur = if (clip.durationSteps.isFinite())
            clip.durationSteps else 0.0
        return if (dur > 0) {
            minOf(rawSize,
                (dur.coerceAtMost(65536.0) * samplesPerStep())
                    .roundToInt().coerceAtLeast(0))
        } else rawSize
    }

    private fun clipStartStep(clip: VocalClip, track: VocalTrack?): Double =
        // The block's own grid step (bar + step inside the bar), plus
        // the track timing nudge. Everywhere vocals are scheduled —
        // pattern, song, export, stems — goes through here, so a
        // block moved on the grid sounds where it sits, everywhere.
        clip.startStep(project.stepsPerBar) +
            TrackMix.offsetSteps(
                (track?.offsetMs ?: 0.0) - project.vocalLatencyMs, project.bpm
            )

    /** A clip Play Vocals on the grid should sound (track filter + mute/solo). */
    private fun patternClipIncluded(clip: VocalClip): Boolean =
        clipAudible(clip) &&
            (patternVocalTrackId == null || clip.trackId == patternVocalTrackId) &&
            (auditionTrackId == null || clip.trackId == auditionTrackId)

    /** Earliest audible vocal's bar: Play Vocals starts there, with the grid. */
    private fun patternVocalFromBar(): Int? =
        project.vocalClips.filter { patternClipIncluded(it) }
            .minOfOrNull {
                kotlin.math.floor(
                    it.startStep(project.stepsPerBar) /
                        project.stepsPerBar.coerceIn(4, 32)
                ).toInt()
            }

    /** Where a vocal starts inside the grid loop, in steps. */
    private fun patternVocalOffsetSteps(
        clip: VocalClip, track: VocalTrack?, fromBar: Int
    ): Double = clipStartStep(clip, track) -
        fromBar * project.stepsPerBar.coerceIn(4, 32).toDouble()

    /**
     * Length of the Play-Vocals grid loop in steps: one whole grid,
     * or a whole number of grids covering the vocals, whichever is
     * longer. Just the grid when there are no audible vocals.
     */
    fun patternVocalLoopSteps(): Int {
        val grid = currentPattern()?.lengthSteps ?: GridLength.DEFAULT_STEPS
        if (!patternVocals || !includeVocalClips || !vocalsAudible()) {
            return GridLength.normalize(grid)
        }
        val fromBar = patternVocalFromBar() ?: return GridLength.normalize(grid)
        var extent = 0.0
        for (clip in project.vocalClips) {
            if (!patternClipIncluded(clip)) continue
            val track = TrackMix.trackFor(project, clip)
            val raw = vocalAudioFor(clip, track) ?: continue
            val end = patternVocalOffsetSteps(clip, track, fromBar) +
                if (clip.durationSteps > 0) clip.durationSteps
                else raw.size / samplesPerStep()
            if (end > extent) extent = end
        }
        return GridLength.vocalLoopSteps(grid, extent)
    }

    private fun musicAudible(): Boolean =
        !respectTrackMix || (musicOverride ?: TrackMix.audible(project).music)

    private fun vocalsAudible(): Boolean =
        !respectTrackMix || (vocalsOverride ?: TrackMix.audible(project).vocals)

    private fun clipAudible(clip: VocalClip): Boolean {
        audibleMemo?.get(clip)?.let { return it }
        val result = clipAudibleInner(clip)
        audibleMemo?.put(clip, result)
        return result
    }

    private fun clipAudibleInner(clip: VocalClip): Boolean {
        if (respectTrackMix && vocalsOverride == false) return false
        if (respectTrackMix && auditionTrackId != null) {
            // Auditioning one track by its Play button: that track
            // sounds even if it (or the vocals side) is muted in the
            // saved state, every other track is silent, and comp
            // mute/solo inside the track still counts. Nothing in
            // the project is changed to make this happen.
            if (clip.trackId != auditionTrackId || clip.mute) return false
            val anySolo = project.vocalClips.any {
                it.trackId == clip.trackId && it.solo
            }
            return !anySolo || clip.solo
        }
        if (onlyVocalTrackId != null) {
            // One track's stem: comp choices (take mute/solo) still
            // count, master/track mute does not silence the stem.
            if (clip.trackId != onlyVocalTrackId || clip.mute) return false
            val anySolo = project.vocalClips.any {
                it.trackId == clip.trackId && it.solo
            }
            return !anySolo || clip.solo
        }
        if (respectTrackMix && vocalsOverride != null) {
            // Override on: the saved master Vocals mute/solo is
            // bypassed for this play only, but each track's own
            // mute/solo and take comp choices still count — those
            // are hers and playing never rewrites them.
            if (vocalsOverride == false) return false
            val track = TrackMix.trackFor(project, clip)
            if (track != null) {
                val anyTrackSolo = project.vocalTracks.any { it.solo }
                if (track.mute || (anyTrackSolo && !track.solo)) return false
            }
            if (clip.mute) return false
            val anyTakeSolo = project.vocalClips.any {
                it.trackId == clip.trackId && it.solo
            }
            return !anyTakeSolo || clip.solo
        }
        return !respectTrackMix || TrackMix.clipAudible(project, clip)
    }

    var vocalAudio: Map<String, FloatArray> = vocalAudio

    /** Imported audio clips: file name -> interleaved stereo 48 kHz. */
    var clipAudio: Map<String, FloatArray> = clipAudio
        set(value) {
            field = value
            processedClipCache.clear()
        }

    /** User-loaded one-shot samples: file name -> mono 48 kHz. */
    var sampleAudio: Map<String, FloatArray> = sampleAudio

    /** Current playhead position in steps (16ths). Song steps in SONG mode,
     *  steps within the pattern in PATTERN mode. */
    var playheadStep: Double = 0.0
        private set

    /** Called on liveNoteOn/Off with the playhead step, for UI recording. */
    var liveNoteCallback: ((instrument: InstrumentId, midi: Int, velocity: Float,
                             step: Double, noteOn: Boolean) -> Unit)? = null

    private val voices = ArrayList<Voice>()
    private val liveVoices = HashMap<Long, Voice>()
    private val vocalPlaybacks = ArrayList<VocalPlayback>()
    private val clipPlaybacks = ArrayList<ClipPlayback>()
    private val processedClipCache = BoundedAudioCache(16, 16_000_000L)
    private var vocalInBuf = FloatArray(0)
    private var vocalOutBuf = FloatArray(0)

    private val chorus = Chorus(SAMPLE_RATE)
    private val delay = TempoDelay(SAMPLE_RATE)
    private val reverb = SchroederReverb(SAMPLE_RATE).apply { roomSize = 0.85f; damping = 0.4f }
    private val masterComp = Compressor(SAMPLE_RATE).apply {
        thresholdDb = -12.0; ratio = 3.0; attackMs = 4.0; releaseMs = 160.0; makeupDb = 1.5
    }
    private val limiter = Limiter(SAMPLE_RATE).apply {
        ceiling = 0.99f; lookaheadFrames = 48
    }
    // DC blocker state (one-pole highpass ~15 Hz, per channel):
    // asymmetric distortion (Crunch/Fuzz/Tube), PWM and some
    // vocal chains put a steady offset in the waveform — it
    // wastes headroom, thumps on start/stop and offsets every
    // export. Removed here so live, stems and exports agree.
    private var dcInL = 0f; private var dcOutL = 0f
    private var dcInR = 0f; private var dcOutR = 0f
    // Polyphony gain (3.32): lots of voices/keys at once each
    // at full volume summed far past full scale, so the master
    // compressor + limiter crushed them into distortion. The
    // mix now eases down smoothly as the sounding count grows
    // (1/sqrt above 10, so normal songs are untouched) and
    // eases back as notes end — clean and still loud.
    private var polyGain = 1f
    // Stolen voices finish their fade here (3.32): the voice
    // cap stays a hard cap (tests + weak-device CPU), but a
    // steal never clicks. Bounded, oldest tail dropped.
    private val tailVoices = ArrayList<Voice>()
    // Polyphony-gain timeline (3.32): target changes land at
    // note-onset sample offsets, so live (1024) and export
    // (4096) blocks render identically. Gain eases down in
    // ~30 ms, back up in ~300 ms so muting/stopping never
    // pumps the effect tail up.
    private var polyEventOffsets = IntArray(256)
    private var polyEventCounts = IntArray(256)
    private var polyEventCount = 0
    private var polyBaseEnds = IntArray(64)
    private var polyBaseWeights = FloatArray(64)
    private var polyBaseCount = 0
    private var polyDensity = 0f
    private var polyFloorWeight = 0f
    private fun polyTargetFor(sounding: Float): Float =
        if (sounding <= 10f) 1f
        else maxOf(0.20f, kotlin.math.sqrt(12f / sounding))
    private fun polyBaseAdd(endOffset: Int, weight: Float) {
        if (endOffset <= 0) return
        if (polyBaseCount >= polyBaseEnds.size) {
            polyBaseEnds = polyBaseEnds.copyOf(polyBaseEnds.size * 2)
            polyBaseWeights = polyBaseWeights.copyOf(
                polyBaseWeights.size * 2)
        }
        polyBaseEnds[polyBaseCount] = endOffset
        polyBaseWeights[polyBaseCount] = weight
        polyBaseCount++
    }
    // Onset-density timeline (3.32): each note onset adds to a
    // density that decays with a ~0.35 s tail, so the estimate
    // of "how much is sounding" depends only on musical time,
    // never on the caller's block size (live 1024 and export
    // 4096 render identically). Long vocal/clip/synth parts
    // count by their exact end offset in the block.
    private fun buildPolyEvents(numSamples: Int) {
        polyEventCount = 0
        polyBaseCount = 0
        fun push(offset: Int, count: Int) {
            if (count <= 0) return
            if (polyEventCount >= polyEventOffsets.size) {
                polyEventOffsets = polyEventOffsets.copyOf(
                    polyEventOffsets.size * 2)
                polyEventCounts = polyEventCounts.copyOf(
                    polyEventCounts.size * 2)
            }
            polyEventOffsets[polyEventCount] = offset
            polyEventCounts[polyEventCount] = count
            polyEventCount++
        }
        var i = 0
        while (i < scheduled.size) {
            val offset = scheduled[i].offsetSamples
                .coerceIn(0, numSamples)
            var added = 0
            while (i < scheduled.size &&
                scheduled[i].offsetSamples.coerceIn(0, numSamples) == offset) {
                if (!scheduled[i].duckOnly) added++
                i++
            }
            push(offset, added)
        }
        for (live in pendingLive) {
            push(live.startSampleOffset
                .coerceIn(0, maxOf(0, numSamples - 1)), 1)
        }
        // Events must be in offset order for the master walk;
        // scheduled already is, live keys are appended after.
        var a = 1
        while (a < polyEventCount) {
            var b = a
            while (b > 0 &&
                polyEventOffsets[b] < polyEventOffsets[b - 1]) {
                val to = polyEventOffsets[b]
                polyEventOffsets[b] = polyEventOffsets[b - 1]
                polyEventOffsets[b - 1] = to
                val tc = polyEventCounts[b]
                polyEventCounts[b] = polyEventCounts[b - 1]
                polyEventCounts[b - 1] = tc
                b--
            }
            a++
        }
        for (vp in vocalPlaybacks) {
            // v3.39: a vocal is not "one quiet voice" in the
            // mix gain. Plain or stacked, it is a full-level
            // part (clip x track volume, layers add level);
            // counting it as 1 let music+voice sum into the
            // master compressor/limiter and distort, while
            // either alone was clean. Weight it honestly so
            // the whole mix eases down together, nothing cut.
            val layers = vp.layers().count { !it.bypass }
            val vol = (Dsp.fin(vp.clip.volume, 0.9f).coerceIn(0f, 2f) *
                Dsp.fin(vp.track?.volume ?: 1f, 1f).coerceIn(0f, 2f))
            val weight = if (vocalBypass || layers == 0)
                2.2f * vol else (2.2f + 0.55f * (layers - 1)) * vol
            polyBaseAdd(
                vocalBlockSamples(vp.clip, vp.raw.size) +
                    vp.processor.tailSamples(vp.layers()) - vp.posSamples,
                weight)
        }
        for (cp in clipPlaybacks) polyBaseAdd(
            cp.audio.size / 2 - cp.posSamples,
            2.0f * Dsp.fin(cp.clip.volume, 0.9f).coerceIn(0f, 2f))
        // Dying/fading sounds count too (v3.36): a released key
        // still sums into the mix until its fade ends, and not
        // counting it let slide tails stack into saturation.
        for (sp in synthPlaybacks) {
            polyBaseAdd(sp.audio.size / 2 - sp.pos,
                if (sp.fadeRemaining < 0) 2f else 1f)
        }
        for (sp in synthTailPlaybacks) {
            polyBaseAdd(sp.audio.size / 2 - sp.pos, 1f)
        }
        for (sr in synthRowPlaybacks) polyBaseAdd(
            sr.audio.size / 2 - sr.posSamples, 2f)
        for (hp in heldPlaybacks) polyBaseAdd(
            hp.audio.size / 2 - hp.posSamples, 2f)
        // Sounding grid voices (incl. dying tails) by level, and
        // live synth keys by level: the onset-density estimate
        // alone undercounts long held stacks.
        var voiceWeight = 0f
        for (v in voices) voiceWeight += minOf(1f, v.envLevelNow() * 1.5f)
        for (v in tailVoices) voiceWeight += minOf(1f, v.envLevelNow())
        var synthWeight = 0f
        for (v in liveSynthVoices) {
            // v3.39: dying slide tails count by their actual
            // level, not a flat half-voice each — 22 tails
            // were dragging the whole mix down and burying
            // the newest pitch under the gain reduction.
            synthWeight += minOf(2f, v.level() * 2f) +
                if (v.dying) 0f else 0.5f
        }
        // Floor, not a sum: onset density already estimates
        // short notes; the actual sounding weight catches long
        // held stacks after the density has decayed. Sparse
        // songs see the same target as before.
        polyFloorWeight = voiceWeight + synthWeight
    }
    private val panTmp = FloatArray(2)

    // Reused work buffers (grown as needed, never shrunk).
    private var mixBuf = FloatArray(0)
    private var delayBus = FloatArray(0)
    private var reverbBus = FloatArray(0)
    private var chorusBus = FloatArray(0)
    private var duckBuf = FloatArray(0)
    private var duckEnv = 0f

    private val scheduled = ArrayList<ScheduledNote>()
    private val pendingLive = ArrayList<LiveNote>()

    /**
     * Pre-rendered synth buffers (live keys / synth songs) mixed
     * in. 3.32: every buffer can fade out smoothly — a live key
     * released, a retriggered key, or a stolen oldest buffer
     * eases down over a few ms instead of ringing on at full
     * volume (stacking into distortion) or cutting with a click.
     */
    private class SynthPlayback(
        val audio: FloatArray, var pos: Int = 0, val loop: Boolean = false,
        val id: Long = 0L, val midi: Int = -1, val liveKey: Boolean = false
    ) {
        var gain: Float = 1f
        var fadeRemaining: Int = -1
        var fadeTotal: Int = 1
        fun startFade(samples: Int) {
            if (fadeRemaining >= 0 && fadeRemaining <= samples) return
            fadeTotal = maxOf(1, samples)
            fadeRemaining = fadeTotal
        }
    }
    private val nextSynthIdAtomic = java.util.concurrent.atomic.AtomicLong(1L)
    private val synthPlaybacks = ArrayList<SynthPlayback>()
    // Stolen synth buffers finish their fade here (3.32) so
    // the playback cap stays a hard cap without clicking.
    private val synthTailPlaybacks = ArrayList<SynthPlayback>()
    private val synthLists = arrayOf(synthPlaybacks, synthTailPlaybacks)
    // v3.36: no make-room stealing anywhere. Every queued
    // sound plays; cost is managed by internal quality + gain
    // staging, and buffers are cheap to mix.

    /** Live synth keys streaming block by block (v3.36). */
    private val liveSynthVoices = ArrayList<LiveSynthVoice>()
    private val liveSynthIds = HashMap<Long, LiveSynthVoice>()
    private var lastSynthMidi: Int? = null
    /** Sounding synth-sound Held Tones + row-sound held voices by row. */
    private val heldPlaybacks = ArrayList<HeldPlayback>()
    private val heldVoices = HashMap<Int, Voice>()
    /** Sounding dedicated-synth-row blocks + their buffer cache. */
    private val synthRowPlaybacks = ArrayList<SynthRowPlayback>()
    private val synthRowCache = HashMap<String, FloatArray>()
    private val synthPatchCache = HashMap<String, SynthPatch>()

    /**
     * Buffer for one synth-row block through the row's exact
     * patch (chord/arp expansion included, like a synth song
     * note). Cached by patch+note+gate+tempo so loops and
     * exports do not re-render; long gates render uncached.
     */
    private fun synthRowBuffer(channel: Channel, note: NoteEvent): FloatArray {
        val bpm = (if (project.bpm.isFinite()) project.bpm else 140.0)
            .coerceIn(30.0, 300.0)
        val secPerStep = 60.0 / bpm / 4.0
        val gateSteps = (note.lengthSteps *
            note.blockLength.coerceIn(0.05, 8.0)).coerceIn(0.05, 8192.0)
        val gateSec = (gateSteps * secPerStep).coerceIn(0.02, 60.0)
        val midi = (note.midi + kotlin.math.round(note.blockPitch).toInt())
            .coerceIn(0, 127)
        val vel = (if (note.velocity.isFinite()) note.velocity else 0.9f)
            .coerceIn(0.05f, 1.5f)
        val key = channel.synthPatchData.hashCode().toString() + "|" + midi +
            "|" + kotlin.math.round(vel * 20) + "|" +
            kotlin.math.round(gateSteps * 20) + "|" + kotlin.math.round(bpm * 2)
        if (gateSec <= 8.0) synthRowCache[key]?.let { return it }
        val patch = synthPatchCache.getOrPut(channel.synthPatchData) {
            SynthIO.decodePatch(channel.synthPatchData)
        }
        val frames = ((gateSec + patch.release.coerceIn(0f, 4f) + 0.5) *
            SAMPLE_RATE).toInt().coerceAtLeast(1)
        val out = FloatArray(frames * 2)
        val synthNote = SynthNote(midi, 0.0, gateSteps, vel)
        for (n in DesktopSynth.expandNote(patch, synthNote)) {
            DesktopSynth.renderNoteInto(
                out, (n.startStep * secPerStep * SAMPLE_RATE).toInt(),
                patch, n.midi, n.velocity,
                (n.lengthSteps * secPerStep).coerceAtLeast(0.02), bpm
            )
        }
        if (gateSec <= 8.0) {
            if (synthRowCache.size >= 256) synthRowCache.clear()
            synthRowCache[key] = out
        }
        return out
    }

    // Resource guard: sounding vocal/clip playbacks are capped;
    // the oldest falls out instead of piling up over a long
    // looping session.
    // v3.36: every block sounds. The old caps dropped the
    // oldest vocal/clip playback outright past 64/32; cost is
    // counted into the quality choice instead.
    private fun addVocalPlayback(vp: VocalPlayback) {
        // The same block restarting (loop wrap / Play again)
        // fades its previous tail out over ~30 ms instead of
        // stacking a fresh full stack processor on top of
        // every old one (v3.37: tails longer than the loop
        // piled up cycle after cycle — louder, washier,
        // then staticky as the CPU ran out and quality
        // thinned). Distinct blocks still overlap freely.
        for (old in vocalPlaybacks) {
            if (old.clip === vp.clip) old.startFade(1440)
        }
        vocalPlaybacks.add(vp)
    }

    private fun addClipPlayback(cp: ClipPlayback) {
        clipPlaybacks.add(cp)
    }

    /**
     * Queue a rendered synth buffer to sound with everything
     * else. 3.32: a buffer that is already clean is used as-is
     * (callers hand over freshly rendered buffers and never
     * mutate them); copying a whole synth song/key per queue
     * fed the GC exactly when playing fast.
     */
    private fun cleanBuffer(audio: FloatArray): FloatArray {
        for (v in audio) {
            if (!v.isFinite() || v > 1.5f || v < -1.5f) {
                return FloatArray(audio.size) {
                    val s = audio[it]
                    if (s.isFinite()) s.coerceIn(-1.5f, 1.5f) else 0f
                }
            }
        }
        return audio
    }

    fun queueSynthBuffer(audio: FloatArray, loop: Boolean = false) {
        if (audio.isEmpty()) return
        val cleaned = cleanBuffer(audio)
        val gen = synthEventGen
        pendingSynthBuffers.incrementAndGet()
        liveEvents.add {
            pendingSynthBuffers.decrementAndGet()
            if (gen == synthEventGen) {
                synthPlaybacks.add(SynthPlayback(cleaned, 0, loop))
            }
        }
    }

    /**
     * Queue one pre-rendered live synth key buffer. Kept for
     * previews/tests; the keys themselves stream through
     * [queueLiveSynthVoice] now. No cap, no retrigger choke
     * (v3.36): every key sounds.
     */
    fun queueLiveSynthBuffer(audio: FloatArray, midi: Int): Long {
        if (audio.isEmpty()) return -1L
        val cleaned = cleanBuffer(audio)
        val id = nextSynthIdAtomic.incrementAndGet()
        val gen = synthEventGen
        pendingLiveKeys.incrementAndGet()
        liveEvents.add {
            pendingLiveKeys.decrementAndGet()
            if (gen == synthEventGen) {
                synthPlaybacks.add(
                    SynthPlayback(cleaned, 0, false, id, midi, true))
            }
        }
        return id
    }

    /**
     * One live synth key, streamed (v3.36): the voice is built
     * now (state only, no audio rendered) and sounds from the
     * next block at its pitch, however fast keys are hammered
     * or slid. Returns an id for [releaseLiveSynthBuffer].
     */
    fun queueLiveSynthVoice(
        patch: SynthPatch, layered: LayeredSynth?,
        midi: Int, velocity: Float, bpm: Double
    ): Long {
        val voice = LiveSynthVoice(patch, layered, midi, velocity,
            bpm, lastSynthMidi)
        lastSynthMidi = midi
        val id = nextSynthIdAtomic.incrementAndGet()
        val gen = synthEventGen
        pendingLiveKeys.incrementAndGet()
        liveEvents.add {
            pendingLiveKeys.decrementAndGet()
            if (gen == synthEventGen) {
                liveSynthVoices.add(voice)
                liveSynthIds[id] = voice
            }
        }
        return id
    }

    /**
     * Live key released (3.32): fade that key out over about
     * 140 ms like a synth release, instead of ringing at full
     * volume for its whole rendered gate however short the tap
     * was — the main pile-up when playing lots of keys fast.
     */
    fun releaseLiveSynthBuffer(id: Long) {
        if (id < 0) return
        liveEvents.add {
            liveSynthIds[id]?.release()
            for (sp in synthPlaybacks) {
                if (sp.id == id && sp.fadeRemaining < 0) {
                    sp.startFade(6720)
                }
            }
        }
    }

    /** Live synth keys held right now (dying tails excluded,
     *  queued-but-not-yet-sounding keys included). */
    fun liveSynthKeyCount(): Int {
        var n = pendingLiveKeys.get()
        for (sp in synthPlaybacks) {
            if (sp.liveKey && sp.fadeRemaining < 0) n++
        }
        for (v in liveSynthVoices) if (!v.released && !v.finished) n++
        return n
    }

    fun stopSynthPlaybacks() {
        synchronized(sessionLock) {
            synthEventGen++
            synthPlaybacks.clear(); synthTailPlaybacks.clear()
            liveSynthVoices.clear(); liveSynthIds.clear()
        }
    }
    fun synthPlaying(): Boolean =
        synthPlaybacks.isNotEmpty() || liveSynthVoices.isNotEmpty()

    /**
     * Loop Preview (v2.4.3, DarkFamiliar parity): a rendered vocal
     * preview buffer, optionally looping, mixed with everything
     * else so panel tweaks can be heard against the music. Stop
     * Vocals stops it too; synth songs are untouched.
     */
    private val vocalPreviewPlaybacks = ArrayList<SynthPlayback>()

    fun queueVocalPreview(audio: FloatArray, loop: Boolean = false) {
        if (audio.isNotEmpty()) {
            val cleaned = cleanBuffer(audio)
            synchronized(sessionLock) {
                for (sp in vocalPreviewPlaybacks) sp.startFade(480)
                vocalPreviewPlaybacks.add(SynthPlayback(cleaned, 0, loop))
            }
        }
    }

    fun stopVocalPreviews() {
        synchronized(sessionLock) {
            for (sp in vocalPreviewPlaybacks) sp.startFade(480)
        }
    }
    fun vocalPreviewPlaying(): Boolean = vocalPreviewPlaybacks.isNotEmpty()

    fun samplesPerStep(): Double {
        val bpm = if (project.bpm.isFinite()) project.bpm else 140.0
        return SAMPLE_RATE * 60.0 / bpm.coerceIn(30.0, 300.0) / 4.0
    }

    fun currentPattern(): Pattern? = project.patterns.getOrNull(patternIndex)

    fun seekStep(step: Double) {
        synchronized(sessionLock) { seekStepLocked(step) }
    }
    private fun seekStepLocked(step: Double) {
        patternFinished = false
        playheadStep = (if (step.isFinite()) step else 0.0)
            .coerceIn(0.0, 65536.0)
        voices.clear()
        tailVoices.clear()
        liveVoices.clear()
        vocalPlaybacks.clear()
        vocalPreviewPlaybacks.clear()
        clipPlaybacks.clear()
        synthPlaybacks.clear()
        synthTailPlaybacks.clear()
        liveSynthVoices.clear(); liveSynthIds.clear()
        synthEventGen++
        heldPlaybacks.clear()
        synthRowPlaybacks.clear()
        heldVoices.clear()
        pendingLive.clear()
        scheduled.clear()
        // Queued live events from before the seek belong to
        // the old play; sounding them now would leak stale
        // keys into the new one.
        while (liveEvents.poll() != null) { }
        duckEnv = 0f
        // Full clean start (v3.37, the repeated-playback
        // bug): master chorus/delay/reverb tails, compressor
        // and limiter state, DC offset, polyphony gain,
        // glide memory and the measured-CPU quality floor
        // all used to leak from the last play into the next
        // — first play clear, second staticky/thinned under
        // the old tail. A seek/Play now starts exactly like
        // a fresh session (and like the export), every time.
        chorus.reset(); delay.reset(); reverb.reset()
        masterComp.reset(); limiter.reset()
        dcInL = 0f; dcOutL = 0f; dcInR = 0f; dcOutR = 0f
        polyGain = 1f; polyDensity = 0f; polyFloorWeight = 0f
        qualityLevel = 0; renderCpuEma = 0.0
        lastPitch.clear()
        // Noise seeds too (v3.37): the voice noise counter
        // only reset for exports, so every live replay got
        // a different noise sequence — hats/noise layers
        // literally sounded staticky-different second time.
        Voice.resetSeeds()
        // If seeking into the middle of a vocal clip, start it mid-clip.
        if (mode == PlayMode.PATTERN && patternVocals &&
            includeVocalClips && vocalsAudible()
        ) {
            val fromBar = patternVocalFromBar()
            if (fromBar != null) for (clip in project.vocalClips) {
                if (!patternClipIncluded(clip)) continue
                val track = TrackMix.trackFor(project, clip)
                val raw = vocalAudioFor(clip, track) ?: continue
                val offsetSteps = playheadStep -
                    patternVocalOffsetSteps(clip, track, fromBar)
                if (offsetSteps > 0) {
                    val offsetSamples = (offsetSteps * samplesPerStep()).roundToInt()
                    if (offsetSamples < vocalBlockSamples(clip, raw.size) +
                        SAMPLE_RATE * 2) {
                        addVocalPlayback(
                            VocalPlayback(clip, raw, offsetSamples, track, vocalPeak(raw))
                        )
                    }
                }
            }
        }
        if (mode == PlayMode.SONG && includeVocalClips && vocalsAudible()) {
            for (clip in project.vocalClips) {
                if (!clipAudible(clip)) continue
                val track = TrackMix.trackFor(project, clip)
                val clipStart = clipStartStep(clip, track)
                val raw = vocalAudioFor(clip, track) ?: continue
                val offsetSteps = playheadStep - clipStart
                if (offsetSteps > 0) {
                    val offsetSamples = (offsetSteps * samplesPerStep()).roundToInt()
                    if (offsetSamples < vocalBlockSamples(clip, raw.size) +
                        SAMPLE_RATE * 2) {
                        addVocalPlayback(
                            VocalPlayback(clip, raw, offsetSamples, track, vocalPeak(raw))
                        )
                    }
                }
            }
            if (includeAudioClips && musicAudible()) for (clip in project.audioClips) {
                val clipStart = clip.startBar * project.stepsPerBar.coerceIn(4, 32) +
                    clip.startStepOffset +
                    TrackMix.offsetSteps(project.musicOffsetMs, project.bpm)
                val audio = processedClip(clip) ?: continue
                val offsetSteps = playheadStep - clipStart
                if (offsetSteps > 0) {
                    val offsetSamples = (offsetSteps * samplesPerStep()).roundToInt()
                    if (offsetSamples < audio.size / 2) {
                        addClipPlayback(ClipPlayback(audio, offsetSamples, clip))
                    }
                }
            }
        }
    }

    fun reset() {
        synchronized(sessionLock) { seekStepLocked(0.0) }
    }

    fun stopAllNotes() {
        synchronized(sessionLock) { stopAllNotesLocked() }
    }
    private fun stopAllNotesLocked() {
        for (v in voices) v.noteOff()
        for (v in tailVoices) v.noteOff()
        liveVoices.clear()
        // Fade, never hard-cut (v3.37): if a monitor/deck
        // lane keeps the output running, Stop lands as a
        // ~10 ms ease instead of a click; the next Play
        // seek clears whatever remains.
        for (vp in vocalPlaybacks) vp.startFade(480)
        for (sp in vocalPreviewPlaybacks) sp.startFade(480)
        for (cp in clipPlaybacks) {
            if (cp.fadeRemaining < 0) {
                cp.fadeTotal = 480; cp.fadeRemaining = 480
            }
        }
        for (sp in synthPlaybacks) sp.startFade(480)
        synthTailPlaybacks.addAll(synthPlaybacks)
        synthPlaybacks.clear()
        for (v in liveSynthVoices) v.release()
        liveSynthIds.clear()
        synthEventGen++
        for (hp in heldPlaybacks) {
            if (hp.fadeRemaining < 0) hp.fadeRemaining = 480
        }
        for (rp in synthRowPlaybacks) {
            if (rp.fadeRemaining < 0) {
                rp.fadeTotal = 480; rp.fadeRemaining = 480
            }
        }
        for (v in heldVoices.values) v.noteOff()
        heldVoices.clear()
        pendingLive.clear()
        while (liveEvents.poll() != null) { }
    }

    /** Held Tones sounding right now (tests / UI honesty). */
    fun heldToneCount(): Int = heldPlaybacks.size +
        heldVoices.values.count { !it.finished }

    fun liveNoteOn(
        instrument: InstrumentId, midi: Int, velocity: Float = 0.9f,
        channelIndex: Int = -1
    ) {
        // Lock-free enqueue (v3.36): applied in order at the
        // next block start, the same block it would have
        // sounded in when it waited out the lock.
        liveEvents.add {
            liveNoteOnLocked(instrument, midi, velocity, channelIndex)
        }
        liveNoteCallback?.invoke(instrument, midi.coerceIn(0, 127),
            (if (velocity.isFinite()) velocity else 0.9f).coerceIn(0.01f, 1f),
            playheadStep, true)
    }
    private fun liveNoteOnLocked(
        instrument: InstrumentId, midiIn: Int, velocityIn: Float,
        channelIndex: Int
    ) {
        val midi = midiIn.coerceIn(0, 127)
        val velocity = (if (velocityIn.isFinite()) velocityIn else 0.9f)
            .coerceIn(0.01f, 1f)
        val key = instrument.ordinal * 1000L + midi
        liveVoices.remove(key)?.noteOff()
        val indexOk = soloChannelIndex == null || channelIndex < 0 ||
            soloChannelIndex == channelIndex
        if (!muteInstruments && indexOk &&
            (soloChannel == null || soloChannel == instrument)) {
            val channel = if (channelIndex >= 0) {
                currentPattern()?.channels?.getOrNull(channelIndex) ?: channelFor(instrument)
            } else channelFor(instrument)
            val glideKey = glideKey(channelIndex, instrument)
            val voice = Voice.fromChannel(
                channel, midi, velocity, Long.MAX_VALUE,
                sampleData = sampleFor(channel),
                sampleRootOverride = sampleRootFor(channel),
                sampleOffsetSec = -1.0,
                note = null,
                glideFromMidi = lastPitch[glideKey]
            )
            // Bundled renders carry their own root note.
            addVoice(voice)
            liveVoices[key] = voice
            lastPitch[glideKey] = midi.toDouble()
        }
        if (instrument.category == InstrumentCategory.DRUMS &&
            instrument.name.contains("KICK")) duckEnv = 1f
    }

    private val lastPitch = HashMap<Long, Double>()
    private fun glideKey(channelIndex: Int, instrument: InstrumentId): Long =
        if (channelIndex >= 0) channelIndex.toLong() else 1000L + instrument.ordinal

    /** User sample wins; otherwise our bundled render for that instrument. */
    private fun sampleFor(channel: Channel): FloatArray? =
        channel.sampleFileName?.let { sampleAudio[it] }
            ?: bundledSamples[channel.instrument]?.first

    private fun sampleRootFor(channel: Channel): Int =
        if (channel.sampleFileName != null) channel.sampleRootMidi
        else bundledSamples[channel.instrument]?.second ?: channel.sampleRootMidi

    fun liveNoteOff(instrument: InstrumentId, midi: Int) {
        liveEvents.add {
            val key = instrument.ordinal * 1000L + midi
            liveVoices.remove(key)?.noteOff()
        }
        liveNoteCallback?.invoke(instrument, midi, 0f, playheadStep, false)
    }

    /** Queue a live note to start [LiveNote.startSampleOffset] into the next block. */
    fun queueLiveNote(note: LiveNote) {
        liveEvents.add { pendingLive.add(note) }
    }

    private fun channelFor(instrument: InstrumentId): Channel {
        val pattern = currentPattern()
        return pattern?.channel(instrument) ?: Channel(instrument)
    }

    private fun addVoice(voice: Voice) {
        // v3.36: every note sounds. No retrigger choke, no
        // quietest-voice stealing, no tail dropping — a dense
        // stack thins its internal quality and eases the mix
        // gain instead of losing notes.
        voice.quality = qualityLevel
        voices.add(voice)
    }

    private fun processedClip(clip: AudioClip): FloatArray? {
        val raw = clipAudio[clip.fileName] ?: return null
        val p = clip.params
        // Full signature (v3.37): the old key missed most
        // knobs and every layer, so a tweaked clip kept
        // sounding like its first render on every replay.
        val key = clip.fileName + "|" + clip.trimStartSec + "|" + clip.trimEndSec + "|" +
            clip.loopCount + "|" + clip.pitchSemitones + "|" + clip.speed + "|" +
            clip.useVocalPreset + "|" + clip.preset.name + "|" +
            VocalStack.signature(VocalStack.effective(clip)) +
            "|" + clip.reversed + "|" + clip.stretch + "|" + clip.fadeInSec +
            "|" + clip.fadeOutSec +
            "|" + project.bpm + "|" + System.identityHashCode(raw) +
            "|" + raw.size
        return processedClipCache.getOrPut(key) {
            AudioTools.renderClip(clip, raw, project.bpm)
        }
    }

    /** Drop cached processed clips after an edit. Vocals are live now. */
    fun invalidateProcessed() {
        synchronized(sessionLock) { processedClipCache.clear() }
    }

    private fun ensureBuffers(numSamples: Int) {
        if (mixBuf.size < numSamples * 2) {
            mixBuf = FloatArray(numSamples * 2)
            delayBus = FloatArray(numSamples * 2)
            reverbBus = FloatArray(numSamples * 2)
            chorusBus = FloatArray(numSamples * 2)
            duckBuf = FloatArray(numSamples)
        }
    }

    /**
     * Collect note onsets whose start falls in [startStep, endStep).
     * Handles pattern looping and song blocks, including wraps inside a block.
     */
    // Per-schedule clipAudible memo: it scans every vocal clip
    // for solo state, and schedule runs every audio block — on a
    // long song with many vocal blocks that was clips-squared
    // work per block. Cleared at the end of schedule().
    private var audibleMemo: HashMap<VocalClip, Boolean>? = null
    private val audibleMemoReuse = HashMap<VocalClip, Boolean>()

    private fun schedule(startStep: Double, endStep: Double, sps: Double) {
        scheduled.clear()
        // Reused memo map (3.32): a fresh HashMap per audio
        // block was steady GC churn on dense songs.
        audibleMemoReuse.clear()
        audibleMemo = audibleMemoReuse
        try {
            scheduleInner(startStep, endStep, sps)
        } finally {
            audibleMemo = null
        }
    }

    private fun scheduleInner(startStep: Double, endStep: Double, sps: Double) {
        if (mode == PlayMode.PATTERN) {
            val pattern = currentPattern() ?: return
            // Even loop length: choices exact, odd lengths round up
            // (the UI normalizes on load; this keeps the engine
            // consistent even before that).
            val len = GridLength.normalize(pattern.lengthSteps).toDouble()
            if (GridLength.isFull(pattern.lengthSteps)) {
                // Full: whole-song grid, plays through ONCE, no loop.
                if (startStep < len) {
                    collectPatternNotes(pattern, 0.0, startStep, endStep, sps)
                    if (patternVocals && includeVocalClips && vocalsAudible()) {
                        val fromBar = patternVocalFromBar()
                        if (fromBar != null) for (clip in project.vocalClips) {
                            if (!patternClipIncluded(clip)) continue
                            val track = TrackMix.trackFor(project, clip)
                            // Loop Region: absolute grid steps so
                            // vocals wrap in sync with the music.
                            val clipStep = if (loopRegionActive()) {
                                clipStartStep(clip, track)
                            } else {
                                patternVocalOffsetSteps(clip, track, fromBar)
                            }
                            if (clipStep >= startStep && clipStep < endStep) {
                                val raw = vocalAudioFor(clip, track) ?: continue
                                val offset = ((clipStep - startStep) * sps).roundToInt()
                                addVocalPlayback(VocalPlayback(clip, raw, -offset, track, vocalPeak(raw)))
                            }
                        }
                    }
                }
            } else if (loopRegionActive()) {
                // Loop Region: music notes at their grid steps,
                // vocal blocks at their grid steps — both wrap
                // together at the end number (renderBlock splits
                // the block there, so nothing past it is scheduled).
                collectPatternNotes(pattern, 0.0, startStep, endStep, sps)
                if (patternVocals && includeVocalClips && vocalsAudible()) {
                    for (clip in project.vocalClips) {
                        if (!patternClipIncluded(clip)) continue
                        val track = TrackMix.trackFor(project, clip)
                        val clipStep = clipStartStep(clip, track)
                        if (clipStep >= startStep && clipStep < endStep) {
                            val raw = vocalAudioFor(clip, track) ?: continue
                            val offset = ((clipStep - startStep) * sps).roundToInt()
                            addVocalPlayback(
                                VocalPlayback(clip, raw, -offset, track, vocalPeak(raw)))
                        }
                    }
                }
            } else if (patternVocals && includeVocalClips && vocalsAudible()) {
                // Vocals + grid together: the grid repeats every
                // [len] steps under the vocals, the vocals start
                // once per even loop, both restart together.
                val loop = patternVocalLoopSteps().toDouble()
                val fromBar = patternVocalFromBar()
                var cycleStart = Math.floor(startStep / loop) * loop
                while (cycleStart < endStep) {
                    var gridStart = cycleStart
                    while (gridStart < cycleStart + loop) {
                        collectPatternNotes(
                            pattern, gridStart, startStep, endStep, sps
                        )
                        gridStart += len
                    }
                    if (fromBar != null) for (clip in project.vocalClips) {
                        if (!patternClipIncluded(clip)) continue
                        val track = TrackMix.trackFor(project, clip)
                        val clipStep = cycleStart +
                            patternVocalOffsetSteps(clip, track, fromBar)
                        if (clipStep >= startStep && clipStep < endStep) {
                            val raw = vocalAudioFor(clip, track) ?: continue
                            val offset = ((clipStep - startStep) * sps).roundToInt()
                            addVocalPlayback(
                                VocalPlayback(clip, raw, -offset, track, vocalPeak(raw))
                            )
                        }
                    }
                    cycleStart += loop
                }
            } else {
                var cycleStart = Math.floor(startStep / len) * len
                while (cycleStart < endStep) {
                    collectPatternNotes(pattern, cycleStart, startStep, endStep, sps)
                    cycleStart += len
                }
            }
        } else {
            val songSteps = project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32).toDouble()
            if (songSteps <= 0) return
            var cycleStart = if (loopSong && !loopRegionActive()) {
                Math.floor(startStep / songSteps) * songSteps
            } else 0.0
            val margin = kotlin.math.abs(
                TrackMix.offsetSteps(project.musicOffsetMs, project.bpm)
            ) + 1.0
            while (cycleStart < endStep) {
                for (block in project.blocks) {
                    val pattern = project.patterns.getOrNull(block.patternIndex) ?: continue
                    val blockStart = cycleStart + block.startBar * project.stepsPerBar.coerceIn(4, 32)
                    // Resource guard (v2.4.6): a complex long song
                    // used to scan every note of every block on
                    // every audio block. Only blocks whose window
                    // overlaps this slice can sound in it.
                    if (blockStart + pattern.lengthSteps + margin <= startStep ||
                        blockStart - margin >= endStep
                    ) continue
                    collectPatternNotes(pattern, blockStart, startStep, endStep, sps)
                }
                // Imported audio clip starts.
                if (includeAudioClips && musicAudible()) for (clip in project.audioClips) {
                    val clipStep = cycleStart + clip.startBar * project.stepsPerBar.coerceIn(4, 32) +
                        clip.startStepOffset +
                        TrackMix.offsetSteps(project.musicOffsetMs, project.bpm)
                    if (clipStep >= startStep && clipStep < endStep) {
                        val audio = processedClip(clip) ?: continue
                        val offset = ((clipStep - startStep) * sps).roundToInt()
                        addClipPlayback(ClipPlayback(audio, -offset, clip))
                    }
                }
                // Vocal clip starts.
                if (includeVocalClips && vocalsAudible()) for (clip in project.vocalClips) {
                    if (!clipAudible(clip)) continue
                    val track = TrackMix.trackFor(project, clip)
                    val clipStep = cycleStart + clipStartStep(clip, track)
                    if (clipStep >= startStep && clipStep < endStep) {
                        val raw = vocalAudioFor(clip, track) ?: continue
                        val offset = ((clipStep - startStep) * sps).roundToInt()
                        addVocalPlayback(
                            VocalPlayback(clip, raw, -offset, track, vocalPeak(raw))
                        )
                    }
                }
                if (!loopSong || loopRegionActive()) break
                cycleStart += songSteps
            }
        }
        scheduled.sortBy { it.offsetSamples }
    }

    private fun collectPatternNotes(
        pattern: Pattern, patternStartStep: Double,
        startStep: Double, endStep: Double, sps: Double
    ) {
        if (muteInstruments) return
        if (!musicAudible()) return
        val anySolo = pattern.channels.any { it.solo }
        val anyLayerSolo = project.beatboxLayers.any { it.solo }
        val layersById = if (project.beatboxLayers.isEmpty()) emptyMap()
            else project.beatboxLayers.associateBy { it.id }
        val musicOffset = TrackMix.offsetSteps(project.musicOffsetMs, project.bpm)
        // In a bass stem the kick still drives the sidechain duck,
        // silently, so the stem pumps exactly like it does in the mix.
        val bassStem = soloChannel?.category == InstrumentCategory.BASS ||
            (soloChannelIndex != null &&
                pattern.channels.getOrNull(soloChannelIndex!!)?.instrument?.category ==
                InstrumentCategory.BASS)
        // Snapshot: the UI may add/remove rows or notes while
        // the song plays; iterating the live lists threw
        // ConcurrentModificationException and chopped a block.
        // Index loops with a size snapshot (3.32): copying every
        // channel + note list on every audio block allocated
        // tens of KB per block on a dense grid and fed GC chops.
        // A UI edit mid-block can at worst skip/shift a note in
        // this one block, exactly as a torn toList copy could.
        val channelCount = pattern.channels.size
        for (channelIndex in 0 until channelCount) {
            val channel = pattern.channels.getOrNull(channelIndex) ?: continue
            val duckSource = bassStem && channel.instrument.name.contains("KICK")
            if (soloChannelIndex != null && channelIndex != soloChannelIndex &&
                !duckSource) continue
            if (soloChannel != null && channel.instrument != soloChannel && !duckSource) continue
            if (channel.mute) continue
            if (anySolo && !channel.solo && !duckSource) continue
            val noteCount = channel.notes.size
            for (noteIndex in 0 until noteCount) {
                val note = channel.notes.getOrNull(noteIndex) ?: continue
                // Notes past the end of a shortened grid are kept in
                // the song but do not play (and never spill into the
                // next loop) until the grid is made longer again.
                if (note.startStep < 0 || note.startStep >= pattern.lengthSteps) {
                    continue
                }
                if (note.layerId != 0) {
                    val layer = layersById[note.layerId]
                    if (layer != null && (layer.mute || (anyLayerSolo && !layer.solo))) continue
                }
                var effectiveStart = note.startStep + musicOffset
                val wholeStep = kotlin.math.floor(note.startStep).toInt()
                if (wholeStep % 2 == 1) effectiveStart += project.swing.coerceIn(0f, 0.6f)
                if (project.humanize > 0.001f) {
                    // Deterministic per-note offset (exports match playback).
                    var h = (channelIndex * 1000003L + note.midi * 9176L +
                        (note.startStep * 100).toLong() * 131L)
                    h = h xor (h ushr 33); h *= -49064778989728563L
                    val rnd = ((h ushr 40) % 10000) / 10000.0
                    effectiveStart += (rnd - 0.5) * 0.24 * project.humanize
                }
                val noteStep = patternStartStep + effectiveStart
                if (noteStep >= startStep && noteStep < endStep) {
                    val offset = ((noteStep - startStep) * sps).roundToInt()
                    scheduled.add(ScheduledNote(offset, channel, channelIndex, note, duckOnly = duckSource))
                }
            }
        }
    }

    /** Channel copy with automation lane + bus level applied at a song step. */
    private fun automatedChannel(channel: Channel, channelIndex: Int, songStep: Double): Channel {
        val busLevel = if (channel.bus.isNotEmpty()) {
            project.busLevels[channel.bus] ?: 1f
        } else 1f
        if (project.automation.isEmpty() && busLevel == 1f) return channel
        val lanes = project.automation.filter { it.channelIndex == channelIndex }
        if (lanes.isEmpty() && busLevel == 1f) return channel
        // Build the automated copy without copying every note
        // on the row first (v3.36 burst cost).
        val copy = Channel(channel.instrument, mutableListOf(),
            channel.volume, channel.pan, channel.mute, channel.solo,
            channel.drive, channel.cutoff, channel.delaySend,
            channel.reverbSend, channel.chorusSend,
            channel.sampleFileName, channel.sampleDisplayName,
            channel.sampleRootMidi, channel.name, channel.shape.copy(),
            channel.eqLow, channel.eqMid, channel.eqHigh,
            channel.compAmount, channel.bus, channel.synthPatchData)
        copy.volume *= busLevel
        for (lane in lanes) {
            val value = lane.valueAt(songStep) ?: continue
            when (lane.param) {
                "volume" -> copy.volume = value.coerceIn(0f, 1.5f)
                "tone" -> copy.shape.tone = value.coerceIn(-1f, 1f)
                "distortion" -> copy.shape.distortion = value.coerceIn(0f, 1f)
                "reverb" -> copy.reverbSend = value.coerceIn(0f, 1f)
                "delay" -> copy.delaySend = value.coerceIn(0f, 1f)
            }
        }
        return copy
    }

    /**
     * Render one block of interleaved stereo and advance the
     * playhead. With a Loop Region on, the block is split
     * exactly at the end number and wraps to the start number —
     * music and vocals together, as many times as needed.
     */
    fun renderBlock(numSamplesIn: Int): FloatArray =
        synchronized(sessionLock) { renderBlockLocked(numSamplesIn) }

    /**
     * Render into a caller-owned buffer (3.32): the realtime
     * player reuses one array instead of allocating a fresh
     * block 47 times a second and feeding the GC mid-song.
     * Returns frames rendered. Loop Region blocks take the
     * allocating path (rare split) and copy into [out].
     */
    fun renderBlockInto(out: FloatArray, numSamplesIn: Int): Int {
        val numSamples = numSamplesIn.coerceIn(0, SAMPLE_RATE * 60)
        if (numSamples <= 0 || out.size < numSamples * 2) return 0
        synchronized(sessionLock) {
            if (loopRegionActive()) {
                val block = renderBlockLocked(numSamples)
                block.copyInto(out, 0, 0, minOf(block.size, numSamples * 2))
                return numSamples
            }
            val view = renderBlockInternal(numSamples, copyResult = false)
            view.copyInto(out, 0, 0, numSamples * 2)
            return numSamples
        }
    }
    private fun renderBlockLocked(numSamplesIn: Int): FloatArray {
        // Cap at 60 s: a huge ask overflowed numSamples*2 and
        // crashed (deep 3.28, CryptWave share). Real playback
        // blocks are milliseconds.
        val numSamples = numSamplesIn.coerceIn(0, SAMPLE_RATE * 60)
        if (numSamples <= 0) return FloatArray(0)
        if (loopRegionActive()) {
            val start = project.loopStartStep.toDouble()
            val end = project.loopEndStep.toDouble()
            if (playheadStep < start || playheadStep >= end) {
                // Turned on / changed live, or Play pressed:
                // jump into the region on this very block.
                wrapToLoopStart()
            }
            val sps = samplesPerStep()
            val samplesToEnd = ((end - playheadStep) * sps).roundToInt()
            if (samplesToEnd in 1..numSamples) {
                val first = renderBlockInternal(samplesToEnd)
                wrapToLoopStart()
                if (samplesToEnd == numSamples) return first
                val rest = renderBlock(numSamples - samplesToEnd)
                return first + rest
            }
            if (samplesToEnd <= 0) {
                wrapToLoopStart()
                return renderBlock(numSamples)
            }
        }
        return renderBlockInternal(numSamples)
    }

    private fun renderBlockInternal(
        numSamples: Int, copyResult: Boolean = true
    ): FloatArray {
        if (numSamples <= 0) return FloatArray(0)
        val renderStartNs = if (livePlayback) System.nanoTime() else 0L
        ensureBuffers(numSamples)
        mixBuf.fill(0f, 0, numSamples * 2)
        delayBus.fill(0f, 0, numSamples * 2)
        reverbBus.fill(0f, 0, numSamples * 2)
        chorusBus.fill(0f, 0, numSamples * 2)

        val sps = samplesPerStep()
        val startStep = playheadStep
        val endStep = startStep + numSamples / sps
        // Live keys/releases queued since the last block land
        // now, in order, before anything renders (v3.36).
        drainLiveEvents()
        schedule(startStep, endStep, sps)
        // Cost-aware quality (v3.36): count everything that
        // will render this block — sounding voices, dying
        // tails, live synth keys, the onset burst itself —
        // and thin internal quality BEFORE the expensive
        // block, not after it chops. Every note still sounds.
        qualityLevel = computeQuality(numSamples)
        for (v in voices) v.quality = qualityLevel
        for (v in tailVoices) v.quality = qualityLevel
        buildPolyEvents(numSamples)

        // Sidechain duck envelope: kick onsets slam it, ~100 ms release.
        // (scheduled is sorted by offset, so a single pointer walk suffices.)
        val duckDecay = exp(-1.0 / (0.100 * SAMPLE_RATE)).toFloat()
        var kickPtr = 0
        for (i in 0 until numSamples) {
            while (kickPtr < scheduled.size && scheduled[kickPtr].offsetSamples <= i) {
                if (scheduled[kickPtr].channel.instrument.name.contains("KICK")) duckEnv = 1f
                kickPtr++
            }
            duckBuf[i] = duckEnv   // voices apply their own sidechain amount
            duckEnv *= duckDecay
        }

        // Existing voices render the whole block.
        val iter = voices.iterator()
        while (iter.hasNext()) {
            val voice = iter.next()
            voice.render(mixBuf, delayBus, reverbBus, chorusBus, 0, numSamples, duckBuf)
            if (voice.finished) iter.remove()
        }
        val tailIter = tailVoices.iterator()
        while (tailIter.hasNext()) {
            val voice = tailIter.next()
            voice.render(mixBuf, delayBus, reverbBus, chorusBus, 0, numSamples, duckBuf)
            if (voice.finished) tailIter.remove()
        }

        // New voices (sequenced + queued live) start at their sample offset.
        for (s in scheduled) {
            if (s.duckOnly) continue
            val gate = (s.note.lengthSteps * s.note.blockLength.coerceIn(0.05, 8.0) * sps)
                .roundToLong().coerceAtLeast(1)
            val heldSpec = s.note.heldTone?.takeIf { it.enabled }
            if (heldSpec != null) {
                // One held tone per row at a time: a new held block
                // releases the row's previous held tone instead of
                // stacking copies when a tone outlasts the loop.
                heldVoices.remove(s.channelIndex)?.noteOff()
                heldPlaybacks.removeAll { it.channelIndex == s.channelIndex }
                if (heldSpec.synthSound.isNotBlank()) {
                    val gateSec = gate.toDouble() / SAMPLE_RATE
                    val hp = HeldPlayback(
                        s.channel, s.channelIndex, s.note, FloatArray(0),
                        -s.offsetSamples.coerceIn(0, numSamples - 1), gateSec
                    )
                    if (livePlayback && gateSec > 1.5) {
                        // Resource guard (v2.4.6): rendering a long
                        // synth held tone whole inside the audio
                        // thread froze playback for seconds (a
                        // 256-block tone is ~25 s of audio). Render
                        // it beside playback; it fades in at the
                        // right position when ready. Short tones
                        // and offline export stay synchronous/exact.
                        hp.renderPending = true
                        val ch = s.channel; val nt = s.note; val bpmNow = project.bpm
                        Thread {
                            try {
                                hp.audio = HeldTone.renderTone(
                                    ch, nt, gateSec, bpmNow,
                                    applyChannelGain = false
                                )
                            } catch (t: Throwable) {
                                hp.audio = FloatArray(0)
                            } finally {
                                hp.renderPending = false
                            }
                        }.apply { isDaemon = true; name = "held-tone-render"; start() }
                    } else {
                        hp.audio = HeldTone.renderTone(
                            s.channel, s.note, gateSec, project.bpm,
                            applyChannelGain = false
                        )
                    }
                    heldPlaybacks.add(hp)
                    lastPitch[glideKey(s.channelIndex, s.channel.instrument)] =
                        s.note.midi.toDouble()
                    continue
                }
            }
            if (s.channel.synthPatchData.isNotBlank() && heldSpec == null) {
                // Dedicated synth row: exact patch, not the row
                // instrument. Row volume/pan/sends (automation
                // included) apply in the mix below.
                val ch = automatedChannel(
                    s.channel, s.channelIndex,
                    startStep + s.offsetSamples / sps)
                synthRowPlaybacks.add(SynthRowPlayback(
                    ch, s.note, synthRowBuffer(s.channel, s.note),
                    -s.offsetSamples.coerceIn(0, numSamples - 1)))
                lastPitch[glideKey(s.channelIndex, s.channel.instrument)] =
                    s.note.midi.toDouble()
                continue
            }
            val glideKey = glideKey(s.channelIndex, s.channel.instrument)
            val voice = Voice.fromChannel(
                automatedChannel(s.channel, s.channelIndex, startStep + s.offsetSamples / sps),
                s.note.midi, s.note.velocity, gate,
                sampleData = sampleFor(s.channel),
                sampleOffsetSec = s.note.sampleOffsetSec,
                note = s.note,
                glideFromMidi = lastPitch[glideKey],
                sampleRootOverride = sampleRootFor(s.channel)
            )
            lastPitch[glideKey] = s.note.midi.toDouble()
            if (heldSpec != null) heldVoices[s.channelIndex] = voice
            voice.quality = qualityLevel
            val offset = s.offsetSamples.coerceIn(0, numSamples - 1)
            voice.render(mixBuf, delayBus, reverbBus, chorusBus, offset, numSamples - offset, duckBuf)
            if (!voice.finished) addVoice(voice)
        }
        for (live in pendingLive) {
            val channel = channelFor(live.instrument)
            val gate = if (live.held) Long.MAX_VALUE else (sps * 2).roundToLong()
            val voice = Voice.fromChannel(
                channel, live.midi, live.velocity, gate,
                sampleData = sampleFor(channel),
                sampleRootOverride = sampleRootFor(channel)
            )
            voice.quality = qualityLevel
            val offset = live.startSampleOffset.coerceIn(0, numSamples - 1)
            voice.render(mixBuf, delayBus, reverbBus, chorusBus, offset, numSamples - offset, duckBuf)
            if (!voice.finished) addVoice(voice)
            if (live.instrument.name.contains("KICK")) duckEnv = 1f
        }
        pendingLive.clear()

        // Vocal clip playback through the live processor: params and
        // preset are read fresh every block, so tweaks are heard while
        // the song plays. posSamples may be negative (starts mid-block)
        // and runs past the raw end into the effect tail.
        if (vocalPlaybacks.isNotEmpty()) {
            if (vocalInBuf.size < numSamples) {
                vocalInBuf = FloatArray(numSamples)
                vocalOutBuf = FloatArray(numSamples * 2)
            }
            val vIter = vocalPlaybacks.iterator()
            while (vIter.hasNext()) {
                val vp = vIter.next()
                val audible = clipAudible(vp.clip)
                // Muted/soloed away mid-play (v3.37): the stack
                // still processes the take (output discarded
                // by the gain glide below) so its reverb/
                // pitch state stays current — unmuting used to
                // burst stale audio from before the mute.
                // The track's own effect stack shapes every take
                // on it, in order, read fresh this block: adding,
                // removing, reordering, bypassing or tweaking a
                // layer is heard right away. Hear Original: raw
                // recording, no layer at all.
                val layers = vp.layers()
                val reverse = !vocalBypass && VocalStack.reverses(layers)
                // Direction flip mid-take (reverse layer or
                // Hear Original toggled): crossfade the input
                // direction over ~5 ms instead of jumping.
                if (vp.reverseNow == null) vp.reverseNow = reverse
                else if (vp.reverseNow != reverse) {
                    vp.reverseNow = reverse
                    vp.reverseFadeLeft = 256
                }
                val raw = vp.raw
                // The block's grid length cuts the sound (the effect
                // tail still rings out after it, like a music block).
                val blockSamples = vocalBlockSamples(vp.clip, raw.size)
                // Per-piece fades (v3.26): overlay/overwrite joins
                // crossfade instead of clicking. Applied to the
                // input so the effect tail still rings out after
                // the piece. A piece with no fades of its own
                // still gets a 32-sample edge fade (v3.37) so a
                // take trimmed mid-waveform never clicks on
                // entry/exit; recorded takes start near zero,
                // so this is inaudible on them.
                fun finD(v: Double) = if (v.isFinite()) v else 0.0
                val fadeInSamples = (finD(vp.clip.fadeInSteps)
                    .coerceIn(0.0, 65536.0) * samplesPerStep()).roundToInt()
                val fadeOutSamples = (finD(vp.clip.fadeOutSteps)
                    .coerceIn(0.0, 65536.0) * samplesPerStep()).roundToInt()
                for (i in 0 until numSamples) {
                    val pos = vp.posSamples + i
                    vocalInBuf[i] = if (pos in raw.indices && pos < blockSamples) {
                        var sample = if (reverse) raw[blockSamples - 1 - pos] else raw[pos]
                        if (vp.reverseFadeLeft > 0) {
                            val other = if (reverse) raw[pos]
                                else raw[blockSamples - 1 - pos]
                            val m = vp.reverseFadeLeft / 256f
                            sample = sample * (1f - m) + other * m
                            vp.reverseFadeLeft--
                        }
                        sample = Dsp.fin(sample, 0f).coerceIn(-1.5f, 1.5f)
                        if (fadeInSamples > 0 || fadeOutSamples > 0) {
                            sample * VocalClipEdit.fadeGain(
                                pos, blockSamples, fadeInSamples, fadeOutSamples
                            )
                        } else {
                            val edge = minOf(pos, blockSamples - 1 - pos)
                            if (edge < 32) sample * (edge.coerceAtLeast(0) / 32f)
                            else sample
                        }
                    } else {
                        if (vp.reverseFadeLeft > 0) vp.reverseFadeLeft--
                        0f
                    }
                }
                vp.processor.processBlock(
                    vocalInBuf, 0, numSamples, layers, project.bpm, vocalOutBuf, 0,
                    bypassAll = vocalBypass
                )
                fun finF(v: Float, d: Float) =
                    if (v.isFinite()) v else d
                val volume = (finF(vp.clip.volume, 0.9f).coerceIn(0f, 2f) *
                    finF(vp.track?.volume ?: 1f, 1f).coerceIn(0f, 2f))
                // Per-piece pan (v3.26) adds to the row pan; 0 = row.
                Dsp.panGains(
                    (finF(vp.track?.pan ?: 0f, 0f) + finF(vp.clip.pan, 0f))
                        .coerceIn(-1f, 1f), panTmp
                )
                val targetL = if (audible) volume * panTmp[0] * 1.4142f else 0f
                val targetR = if (audible) volume * panTmp[1] * 1.4142f else 0f
                if (vp.gainLNow.isNaN()) {
                    vp.gainLNow = targetL; vp.gainRNow = targetR
                }
                // ~5 ms gain glide: volume/pan/mute/solo moves
                // land smoothly, never as a click or jump.
                val glide = 1f - exp(-1.0 / (0.005 * SAMPLE_RATE)).toFloat()
                for (i in 0 until numSamples) {
                    vp.gainLNow += (targetL - vp.gainLNow) * glide
                    vp.gainRNow += (targetR - vp.gainRNow) * glide
                    var fade = 1f
                    if (vp.fadeRemaining > 0) {
                        vp.fadeRemaining--
                        fade = vp.fadeRemaining.toFloat() / vp.fadeTotal
                    } else if (vp.fadeRemaining == 0) fade = 0f
                    mixBuf[i * 2] += Dsp.fin(vocalOutBuf[i * 2], 0f) *
                        vp.gainLNow * fade
                    mixBuf[i * 2 + 1] += Dsp.fin(vocalOutBuf[i * 2 + 1], 0f) *
                        vp.gainRNow * fade
                }
                vp.posSamples += numSamples
                if (vp.fadeRemaining == 0 ||
                    vp.posSamples >= blockSamples +
                        vp.processor.tailSamples(layers)) {
                    vIter.remove()
                }
            }
        }

        // Imported audio clip playback (volume/pan + effect sends).
        val cIter = clipPlaybacks.iterator()
        while (cIter.hasNext()) {
            val cp = cIter.next()
            if (!musicAudible()) {
                cp.posSamples += numSamples
                if (cp.posSamples >= cp.audio.size / 2) cIter.remove()
                continue
            }
            val clip = cp.clip
            val totalSamples = cp.audio.size / 2
            val panTmp = FloatArray(2)
            Dsp.panGains(Dsp.fin(clip.pan, 0f).coerceIn(-1f, 1f), panTmp)
            val clipVol = Dsp.fin(clip.volume, 0.9f).coerceIn(0f, 2f)
            val gainL = clipVol * panTmp[0] * 1.4142f
            val gainR = clipVol * panTmp[1] * 1.4142f
            for (i in 0 until numSamples) {
                var fade = 1f
                if (cp.fadeRemaining > 0) {
                    cp.fadeRemaining--
                    fade = cp.fadeRemaining.toFloat() / cp.fadeTotal
                } else if (cp.fadeRemaining == 0) fade = 0f
                val pos = cp.posSamples + i
                if (pos in 0 until totalSamples && fade > 0f) {
                    val l = Dsp.fin(cp.audio[pos * 2], 0f) * gainL * fade
                    val r = Dsp.fin(cp.audio[pos * 2 + 1], 0f) * gainR * fade
                    mixBuf[i * 2] += l
                    mixBuf[i * 2 + 1] += r
                    if (clip.delaySend > 0f) {
                        delayBus[i * 2] += l * clip.delaySend
                        delayBus[i * 2 + 1] += r * clip.delaySend
                    }
                    if (clip.reverbSend > 0f) {
                        reverbBus[i * 2] += l * clip.reverbSend
                        reverbBus[i * 2 + 1] += r * clip.reverbSend
                    }
                    if (clip.chorusSend > 0f) {
                        chorusBus[i * 2] += l * clip.chorusSend
                        chorusBus[i * 2 + 1] += r * clip.chorusSend
                    }
                }
            }
            cp.posSamples += numSamples
            if (cp.fadeRemaining == 0 || cp.posSamples >= totalSamples) {
                cIter.remove()
            }
        }

        // Synth buffers (live synth keys + synth songs playing
        // together with the grid and vocals).
        for (synthList in synthLists) {
        val sIter = synthList.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            val total = sp.audio.size / 2
            if (sp.fadeRemaining < 0 && sp.gain == 1f) {
                for (i in 0 until numSamples) {
                    var pos = sp.pos + i
                    if (sp.loop && total > 0) pos %= total
                    if (pos in 0 until total) {
                        mixBuf[i * 2] += sp.audio[pos * 2]
                        mixBuf[i * 2 + 1] += sp.audio[pos * 2 + 1]
                    }
                }
            } else {
                // Fading out (released / retriggered / stolen):
                // gain eases to zero across the fade, no click.
                for (i in 0 until numSamples) {
                    if (sp.fadeRemaining > 0) {
                        sp.fadeRemaining--
                        sp.gain = sp.fadeRemaining.toFloat() / sp.fadeTotal
                    } else if (sp.fadeRemaining == 0) {
                        sp.gain = 0f
                    }
                    var pos = sp.pos + i
                    if (sp.loop && total > 0) pos %= total
                    if (pos in 0 until total && sp.gain > 0f) {
                        mixBuf[i * 2] += sp.audio[pos * 2] * sp.gain
                        mixBuf[i * 2 + 1] += sp.audio[pos * 2 + 1] * sp.gain
                    }
                }
            }
            sp.pos += numSamples
            if (sp.fadeRemaining == 0 || (!sp.loop && sp.pos >= total)) {
                sIter.remove()
            }
        }
        }

        // Live synth keys streaming (v3.36): every key renders
        // this block at the chosen internal quality, through
        // the shared send buses. Dying releases render too,
        // cheaper as they fade (inside the voice).
        if (liveSynthVoices.isNotEmpty()) {
            val lvIter = liveSynthVoices.iterator()
            while (lvIter.hasNext()) {
                val v = lvIter.next()
                v.render(mixBuf, delayBus, reverbBus, chorusBus,
                    0, numSamples, qualityLevel)
                if (v.finished) {
                    lvIter.remove()
                    liveSynthIds.entries.removeAll { it.value === v }
                }
            }
        }

        // Held Tones with a synth sound: row volume/pan/sends live,
        // spec changes re-render in place (throttled to ~150 ms).
        if (heldPlaybacks.isNotEmpty()) {
            val hIter = heldPlaybacks.iterator()
            while (hIter.hasNext()) {
                val hp = hIter.next()
                val specNow = hp.note.heldTone
                if (specNow == null || !specNow.enabled) {
                    hIter.remove(); continue
                }
                if (specNow !== hp.specSeen &&
                    hp.posSamples - hp.lastRenderPos >= 7200 &&
                    !hp.renderPending
                ) {
                    hp.specSeen = specNow
                    hp.lastRenderPos = hp.posSamples
                    if (livePlayback && hp.gateSec > 1.5) {
                        // Keep the old sound playing while the new
                        // spec renders beside playback.
                        hp.renderPending = true
                        val bpmNow = project.bpm
                        Thread {
                            try {
                                hp.audio = HeldTone.renderTone(
                                    hp.channel, hp.note, hp.gateSec, bpmNow,
                                    applyChannelGain = false
                                )
                            } catch (t: Throwable) {
                                // keep the previous buffer
                            } finally {
                                hp.renderPending = false
                            }
                        }.apply { isDaemon = true; name = "held-tone-render"; start() }
                    } else {
                        hp.audio = HeldTone.renderTone(
                            hp.channel, hp.note, hp.gateSec, project.bpm,
                            applyChannelGain = false
                        )
                    }
                }
                if (hp.audio.isEmpty()) {
                    // Still rendering (or failed): keep time so the
                    // tone lands at the right position, drop it
                    // once its gate has passed.
                    hp.posSamples += numSamples
                    if (!hp.renderPending ||
                        hp.posSamples > (hp.gateSec + 9.0) * SAMPLE_RATE
                    ) hIter.remove()
                    continue
                }
                val total = hp.audio.size / 2
                Dsp.panGains((Dsp.fin(hp.channel.pan, 0f) +
                    Dsp.fin(hp.note.blockPan, 0f)).coerceIn(-1f, 1f), panTmp)
                val heldVol = Dsp.fin(hp.channel.volume, 0.9f)
                    .coerceIn(0f, 2f)
                val gainL = heldVol * panTmp[0] * 1.4142f
                val gainR = heldVol * panTmp[1] * 1.4142f
                for (i in 0 until numSamples) {
                    val pos = hp.posSamples + i
                    if (pos in 0 until total) {
                        var fade = 1f
                        if (hp.fadeRemaining >= 0) {
                            fade = (hp.fadeRemaining / 256f)
                                .coerceIn(0f, 1f)
                        }
                        val l = hp.audio[pos * 2] * gainL * fade
                        val r = hp.audio[pos * 2 + 1] * gainR * fade
                        mixBuf[i * 2] += l
                        mixBuf[i * 2 + 1] += r
                        if (hp.channel.delaySend > 0f) {
                            delayBus[i * 2] += l * hp.channel.delaySend
                            delayBus[i * 2 + 1] += r * hp.channel.delaySend
                        }
                        if (hp.channel.reverbSend > 0f) {
                            reverbBus[i * 2] += l * hp.channel.reverbSend
                            reverbBus[i * 2 + 1] += r * hp.channel.reverbSend
                        }
                        if (hp.channel.chorusSend > 0f) {
                            chorusBus[i * 2] += l * hp.channel.chorusSend
                            chorusBus[i * 2 + 1] += r * hp.channel.chorusSend
                        }
                    }
                    if (hp.fadeRemaining > 0) hp.fadeRemaining--
                }
                hp.posSamples += numSamples
                if (hp.posSamples >= total || hp.fadeRemaining == 0) {
                    hIter.remove()
                }
            }
        }

        // Dedicated synth-row blocks: exact patch buffers with
        // the row's volume/pan/sends, like synth Held Tones.
        if (synthRowPlaybacks.isNotEmpty()) {
            val rIter = synthRowPlaybacks.iterator()
            while (rIter.hasNext()) {
                val rp = rIter.next()
                val total = rp.audio.size / 2
                Dsp.panGains((Dsp.fin(rp.channel.pan, 0f) +
                    Dsp.fin(rp.note.blockPan, 0f)).coerceIn(-1f, 1f), panTmp)
                val rowVol = Dsp.fin(rp.channel.volume, 0.9f)
                    .coerceIn(0f, 2f)
                val gainL = rowVol * panTmp[0] * 1.4142f
                val gainR = rowVol * panTmp[1] * 1.4142f
                for (i in 0 until numSamples) {
                    var fade = 1f
                    if (rp.fadeRemaining > 0) {
                        rp.fadeRemaining--
                        fade = rp.fadeRemaining.toFloat() / rp.fadeTotal
                    } else if (rp.fadeRemaining == 0) fade = 0f
                    val pos = rp.posSamples + i
                    if (pos in 0 until total && fade > 0f) {
                        val l = Dsp.fin(rp.audio[pos * 2], 0f) * gainL * fade
                        val r = Dsp.fin(rp.audio[pos * 2 + 1], 0f) * gainR * fade
                        mixBuf[i * 2] += l
                        mixBuf[i * 2 + 1] += r
                        if (rp.channel.delaySend > 0f) {
                            delayBus[i * 2] += l * rp.channel.delaySend
                            delayBus[i * 2 + 1] += r * rp.channel.delaySend
                        }
                        if (rp.channel.reverbSend > 0f) {
                            reverbBus[i * 2] += l * rp.channel.reverbSend
                            reverbBus[i * 2 + 1] += r * rp.channel.reverbSend
                        }
                        if (rp.channel.chorusSend > 0f) {
                            chorusBus[i * 2] += l * rp.channel.chorusSend
                            chorusBus[i * 2 + 1] += r * rp.channel.chorusSend
                        }
                    }
                }
                rp.posSamples += numSamples
                if (rp.fadeRemaining == 0 || rp.posSamples >= total) {
                    rIter.remove()
                }
            }
        }

        // Vocal Loop Preview buffers, same mixing as synth buffers.
        val pvIter = vocalPreviewPlaybacks.iterator()
        while (pvIter.hasNext()) {
            val sp = pvIter.next()
            val total = sp.audio.size / 2
            for (i in 0 until numSamples) {
                if (sp.fadeRemaining > 0) {
                    sp.fadeRemaining--
                    sp.gain = sp.fadeRemaining.toFloat() / sp.fadeTotal
                } else if (sp.fadeRemaining == 0) sp.gain = 0f
                var pos = sp.pos + i
                if (sp.loop && total > 0) pos %= total
                if (pos in 0 until total && sp.gain > 0f) {
                    mixBuf[i * 2] += Dsp.fin(sp.audio[pos * 2], 0f) * sp.gain
                    mixBuf[i * 2 + 1] +=
                        Dsp.fin(sp.audio[pos * 2 + 1], 0f) * sp.gain
                }
            }
            sp.pos += numSamples
            if (sp.fadeRemaining == 0 || (!sp.loop && sp.pos >= total)) {
                pvIter.remove()
            }
        }

        // Send effects with persistent state.
        // Global send knobs read fresh every block (v2.4.3):
        // moving them is heard right away, no restart.
        fun finD(v: Double, d: Double) = if (v.isFinite()) v else d
        fun finF(v: Float, d: Float) = if (v.isFinite()) v else d
        chorus.rateHz = finD(project.chorusRateHz, 0.6).coerceIn(0.01, 8.0)
        chorus.depthMs = finD(project.chorusDepthMs, 6.0).coerceIn(0.0, 25.0)
        chorus.baseMs = finD(project.chorusBaseMs, 14.0).coerceIn(1.0, 40.0)
        chorus.processSend(chorusBus, mixBuf, 0, numSamples,
            finF(project.chorusLevel, 0.55f).coerceIn(0f, 1.5f))
        delay.bpm = finD(project.bpm, 140.0).coerceIn(30.0, 300.0)
        delay.beats = finD(project.delayBeats, 0.75).coerceIn(0.05, 2.0)
        delay.feedback = finF(project.delayFeedback, 0.38f).coerceIn(0f, 0.95f)
        delay.processSend(delayBus, mixBuf, 0, numSamples,
            finF(project.delayLevel, 0.6f).coerceIn(0f, 1.5f))
        reverb.roomSize = finF(project.reverbRoom, 0.85f).coerceIn(0f, 1f)
        reverb.damping = finF(project.reverbDamping, 0.4f).coerceIn(0f, 1f)
        reverb.processSend(reverbBus, mixBuf, 0, numSamples,
            finF(project.reverbLevel, 0.9f).coerceIn(0f, 1.5f))

        // Master chain (stems bypass volume+comp so they sum honestly;
        // the limiter always stays as a safety ceiling). Stems
        // also bypass polyphony gain so they sum honestly.
        val master = (if (project.masterVolume.isFinite())
            project.masterVolume else 0.9f).coerceIn(0f, 1.5f)
        val polyDown = 1f - exp(-1.0 / (0.012 * SAMPLE_RATE)).toFloat()
        val polyUp = 1f - exp(-1.0 / (0.30 * SAMPLE_RATE)).toFloat()
        val polyDecay = exp(-1.0 / (0.35 * SAMPLE_RATE)).toFloat()
        var polyEventIdx = 0
        // DC blocker + master + polyphony gain in ONE pass
        // (3.32: three whole-block loops became one).
        for (i in 0 until numSamples) {
            val l = mixBuf[i * 2]; val r = mixBuf[i * 2 + 1]
            // When the song goes silent (volume/mute/stop), let
            // the offset die fast instead of thumping on alone.
            val coeffL = if (kotlin.math.abs(l) < 0.01f) 0.98f else 0.998f
            val coeffR = if (kotlin.math.abs(r) < 0.01f) 0.98f else 0.998f
            dcOutL = l - dcInL + coeffL * dcOutL; dcInL = l
            dcOutR = r - dcInR + coeffR * dcOutR; dcInR = r
            while (polyEventIdx < polyEventCount &&
                polyEventOffsets[polyEventIdx] <= i) {
                polyDensity += polyEventCounts[polyEventIdx]
                polyEventIdx++
            }
            polyDensity *= polyDecay
            var sounding = maxOf(polyDensity, polyFloorWeight)
            for (b in 0 until polyBaseCount) {
                if (polyBaseEnds[b] > i) sounding += polyBaseWeights[b]
            }
            val polyTarget = polyTargetFor(sounding)
            polyGain += (polyTarget - polyGain) *
                if (polyTarget < polyGain) polyDown else polyUp
            val g = master * if (bypassMaster) 1f else polyGain
            mixBuf[i * 2] = dcOutL * g
            mixBuf[i * 2 + 1] = dcOutR * g
        }
        if (!bypassMaster) masterComp.process(mixBuf, 0, numSamples)
        limiter.process(mixBuf, 0, numSamples)
        // Last line of defence: a corrupt value anywhere upstream
        // must never export NaN/Infinity or poison the effect
        // state for the rest of the song (deep 3.28).
        var poisoned = false
        for (i in 0 until numSamples * 2) {
            if (!mixBuf[i].isFinite()) { mixBuf[i] = 0f; poisoned = true }
        }
        if (poisoned) {
            delay.reset(); reverb.reset(); chorus.reset()
            masterComp.reset(); limiter.reset()
            dcInL = 0f; dcInR = 0f; dcOutL = 0f; dcOutR = 0f
            delayBus.fill(0f); reverbBus.fill(0f); chorusBus.fill(0f)
        }

        playheadStep = endStep
        if (loopRegionActive()) {
            // Region wrap is handled by renderBlock's split;
            // never pattern-finish or song-wrap inside it.
            patternFinished = false
            adaptQuality(renderStartNs, numSamples)
            return if (copyResult) mixBuf.copyOf(numSamples * 2) else mixBuf
        }
        // Wrap the playhead for display/looping (scheduling uses absolute steps
        // within a block; wrapping here keeps numbers small over long sessions).
        if (mode == PlayMode.PATTERN) {
            val len = if (patternVocals) {
                patternVocalLoopSteps().toDouble()
            } else {
                GridLength.normalize(
                    currentPattern()?.lengthSteps ?: GridLength.DEFAULT_STEPS
                ).toDouble()
            }
            val pat = currentPattern()
            if (pat != null && GridLength.isFull(pat.lengthSteps)) {
                // No loop: clamp at the end, finish after the tail.
                if (playheadStep >= len + SAMPLE_RATE * 2.0 / sps) {
                    patternFinished = true
                }
                // Playhead runs past the end through the tail;
                // the UI clamps its display column.
            } else if (playheadStep >= len) playheadStep %= len
        } else if (loopSong) {
            val songSteps = project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32).toDouble()
            if (songSteps > 0 && playheadStep >= songSteps) playheadStep %= songSteps
        }

        adaptQuality(renderStartNs, numSamples)
        return if (copyResult) mixBuf.copyOf(numSamples * 2) else mixBuf
    }

    /**
     * Cost-aware internal quality (v3.36). Estimates this
     * block's render cost from everything sounding, dying and
     * starting, and picks how much unison/harmonic/oversampling
     * detail each note renders with. Sparse and normal songs
     * stay at full quality (0) and sound exactly as before;
     * a huge stack thins inside the notes instead of dropping
     * any of them. Deterministic from musical state, so dense
     * exports match dense playback.
     */
    private fun computeQuality(numSamples: Int): Int {
        var cost = 0
        for (v in voices) cost += v.costUnits()
        for (v in tailVoices) cost += v.costUnits()
        for (v in liveSynthVoices) cost += v.costUnits()
        // Onset burst, normalised to a 1024-frame block so
        // live (1024) and export (4096) choose the same
        // quality for the same song (live/export parity).
        cost += scheduled.size * 6 * 1024 / maxOf(256, numSamples)
        cost += pendingLive.size * 6
        cost += synthPlaybacks.size * 2 + synthTailPlaybacks.size
        cost += synthRowPlaybacks.size * 3 + heldPlaybacks.size * 3
        // Every vocal layer is two full live processors
        // (v3.37): counting a 12-layer stack as one voice
        // meant dense grid + voice never thinned until the
        // block had already chopped. Fading tails count
        // half — they still process, briefly.
        for (vp in vocalPlaybacks) {
            val layers = vp.layers().count { !it.bypass }
            cost += if (vp.fadeRemaining >= 0) layers * 8 + 3
                else layers * 16 + 6
        }
        cost += clipPlaybacks.size * 2
        if (livePlayback) cost += externalVoiceCost.coerceIn(0, 400)
        // v3.39 thresholds thinned earlier: quality must
        // settle before a dense stack builds, not step
        // through levels while tails accumulate (that
        // masked pitches and sounded choppy). Deterministic
        // from cost, same live and export.
        val byCost = when {
            cost <= 110 -> 0
            cost <= 220 -> 1
            cost <= 380 -> 2
            else -> 3
        }
        return byCost
    }

    /**
     * Measured-CPU diagnostic (v3.39): records how hot blocks
     * run for honesty readouts, but NEVER changes quality or
     * sound. Wall-clock timbre changes were the music+vocals
     * choppy/distorted bug: one hiccup thinned every note for
     * ~1 s, then it stepped back. The player's adaptive buffer
     * absorbs CPU pressure with cushion instead.
     */
    private fun adaptQuality(renderStartNs: Long, numSamples: Int) {
        if (renderStartNs == 0L) return
        val budgetNs = numSamples.toDouble() / SAMPLE_RATE * 1e9
        if (budgetNs <= 0) return
        val used = (System.nanoTime() - renderStartNs) / budgetNs
        renderCpuEma = if (renderCpuEma == 0.0) used
            else renderCpuEma * 0.7 + used * 0.3
    }

    companion object {
        // v3.36: these are no longer dropping caps. Every note
        // sounds; the numbers mark where internal quality is
        // already at its thinnest and gain staging is doing
        // the work. Kept as named reference points for tests
        // and the UI's honesty readouts.
        const val MAX_VOICES = 512
        const val MAX_SYNTH_PLAYBACKS = 64
        const val MAX_LIVE_SYNTH_KEYS = 64
        const val MAX_VOCAL_PLAYBACKS = 256
        const val MAX_CLIP_PLAYBACKS = 128
    }
}

/** Offline rendering + one-shot range rendering, same code path as live. */
object Engine {

    /** Full song + 2 s effect tail, interleaved stereo at 48 kHz. */
    fun renderProject(
        project: Project,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.bundledSamples = bundledSamples
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        val total = songSamples + SAMPLE_RATE * 2
        val out = renderSession(session, total)
        mixSynthSongs(project, out)
        return out
    }

    /**
     * One instrument's stem: same length and start as [renderProject]
     * (song + 2 s tail), only that channel sounding, no vocal clips,
     * master volume/comp bypassed so stems can be mixed elsewhere.
     */
    fun renderStem(
        project: Project, channel: InstrumentId,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.bundledSamples = bundledSamples
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.soloChannel = channel
        session.includeVocalClips = false
        session.respectTrackMix = false
        session.includeAudioClips = false
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        return renderSession(session, songSamples + SAMPLE_RATE * 2)
    }

    /** One channel row's stem (same row in every pattern), song + 2 s tail. */
    fun renderStemByIndex(
        project: Project, channelIndex: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.bundledSamples = bundledSamples
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.soloChannelIndex = channelIndex
        session.includeVocalClips = false
        session.respectTrackMix = false
        session.includeAudioClips = false
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        return renderSession(session, songSamples + SAMPLE_RATE * 2)
    }

    /** Processed vocal clips alone, same length/start as [renderProject]. */
    fun renderVocalStem(
        project: Project,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.muteInstruments = true
        session.includeVocalClips = true
        session.respectTrackMix = false
        session.includeAudioClips = false
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        return renderSession(session, songSamples + SAMPLE_RATE * 2)
    }

    /** All the music together (patterns + loaded audio), no vocals. */
    fun renderMusicStem(
        project: Project,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap(),
        bundledSamples: Map<InstrumentId, Pair<FloatArray, Int>> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.bundledSamples = bundledSamples
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.includeVocalClips = false
        session.respectTrackMix = false
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        val out = renderSession(session, songSamples + SAMPLE_RATE * 2)
        mixSynthSongs(project, out)
        return out
    }

    /** One named vocal track alone, with its volume/pan/effects/timing. */
    fun renderVocalTrackStem(
        project: Project,
        trackId: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.muteInstruments = true
        session.includeVocalClips = true
        session.includeAudioClips = false
        session.onlyVocalTrackId = trackId
        session.respectTrackMix = false
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        return renderSession(session, songSamples + SAMPLE_RATE * 2)
    }

    /** Imported audio clips alone, same length/start as [renderProject]. */
    fun renderClipStem(
        project: Project,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.loopRegionEnabled = false // export/stems: whole song always
        session.muteInstruments = true
        session.includeVocalClips = false
        session.respectTrackMix = false
        session.includeAudioClips = true
        session.bypassMaster = true
        session.seekStep(0.0)
        val songSamples = (project.songLengthBars() * project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        return renderSession(session, songSamples + SAMPLE_RATE * 2)
    }

    /** One pattern looped for [bars] bars, exactly that long (no tail). */
    fun renderPatternLoop(
        project: Project, patternIndex: Int, bars: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        clipAudio: Map<String, FloatArray> = emptyMap(),
        sampleAudio: Map<String, FloatArray> = emptyMap()
    ): FloatArray {
        val session = RenderSession(project, vocalAudio, clipAudio, sampleAudio)
        session.mode = PlayMode.PATTERN
        session.patternIndex = patternIndex
        session.respectTrackMix = false
        session.seekStep(0.0)
        // Zero/negative/huge bars: empty or capped, never a
        // negative-array crash or a giant allocation (deep 3.28).
        val safeBars = bars.coerceIn(0, 1024)
        val total = (safeBars.toLong() * STEPS_PER_BAR *
            session.samplesPerStep()).roundToInt().coerceAtLeast(0)
        val out = renderSession(session, total)
        mixSynthSongs(project, out)
        return out
    }

    /** Mix Together synth songs into an offline render, looped to fit. */
    fun mixSynthSongs(project: Project, out: FloatArray) {
        val songs = SynthIO.decodeSongs(project.synthData).filter { it.together }
        if (songs.isEmpty()) return
        for (song in songs) {
            val audio = DesktopSynth.renderSong(song, project.bpm)
            val frames = audio.size / 2
            if (frames <= 0) continue
            val outFrames = out.size / 2
            for (i in 0 until outFrames) {
                val pos = if (song.loop) i % frames else i
                if (pos >= frames) break
                out[i * 2] += audio[pos * 2]
                out[i * 2 + 1] += audio[pos * 2 + 1]
            }
        }
        var peak = 0f
        for (i in out.indices) {
            if (!out[i].isFinite()) out[i] = 0f
            peak = maxOf(peak, kotlin.math.abs(out[i]))
        }
        if (peak > 0.99f) {
            val g = 0.99f / peak
            for (i in out.indices) out[i] *= g
        }
    }

    /** Synth songs alone (Together ones), song length + tail. */
    fun renderSynthStem(project: Project): FloatArray {
        val session = RenderSession(project)
        val songSamples = (project.songLengthBars() *
            project.stepsPerBar.coerceIn(4, 32) * session.samplesPerStep()).roundToInt()
        val out = FloatArray((songSamples + SAMPLE_RATE * 2) * 2)
        mixSynthSongs(project, out)
        return out
    }

    private fun renderSession(session: RenderSession, totalSamples: Int): FloatArray {
        Voice.resetSeeds()
        val safeTotal = totalSamples.coerceIn(0, SAMPLE_RATE * 3600)
        val out = FloatArray(safeTotal * 2)
        var done = 0
        val block = 4096
        while (done < safeTotal) {
            val n = minOf(block, safeTotal - done)
            val chunk = session.renderBlock(n)
            chunk.copyInto(out, done * 2)
            done += n
        }
        return out
    }
}

/** Stateless convenience wrapper kept for simple callers/tests. */
object Renderer {
    fun renderRange(
        project: Project,
        startStep: Double,
        numSamples: Int,
        vocalAudio: Map<String, FloatArray> = emptyMap(),
        liveNotes: List<LiveNote> = emptyList(),
        mode: PlayMode = PlayMode.SONG,
        patternIndex: Int = 0,
        soloChannel: InstrumentId? = null
    ): FloatArray {
        val session = RenderSession(project, vocalAudio)
        session.mode = mode
        session.patternIndex = patternIndex
        session.soloChannel = soloChannel
        if (soloChannel != null) session.includeVocalClips = false
        session.seekStep(startStep)
        for (note in liveNotes) session.queueLiveNote(note)
        return session.renderBlock(numSamples)
    }
}

/** Peak absolute value of interleaved audio. */
fun peakOf(audio: FloatArray): Float {
    var peak = 0f
    for (s in audio) {
        val a = abs(s)
        if (a > peak) peak = a
    }
    return peak
}

/** RMS level of interleaved audio. */
fun rmsOf(audio: FloatArray): Double {
    if (audio.isEmpty()) return 0.0
    var sum = 0.0
    for (s in audio) sum += s.toDouble() * s
    return kotlin.math.sqrt(sum / audio.size)
}
