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
    // Legacy single-preset layer, reused so an old song with no
    // stack allocates nothing per block and sounds as before.
    private val legacyLayer = VocalEffectLayer(
        (track?.preset ?: clip.preset).displayName,
        track?.preset ?: clip.preset,
        track?.params ?: clip.params
    )

    /** The stack as it stands right now (live edits included).
     *  A piece with its own effect (v3.26) sounds through its
     *  own stack; every other piece through its row's, exactly
     *  as before. */
    fun layers(): List<VocalEffectLayer> {
        if (clip.ownEffect) {
            if (clip.effectLayers.isNotEmpty()) return clip.effectLayers.toList()
            legacyLayer.preset = clip.preset
            legacyLayer.params = clip.params
            legacyLayer.name = legacyLayer.preset.displayName
            return listOf(legacyLayer)
        }
        val stack = track?.effectLayers ?: clip.effectLayers
        if (stack.isNotEmpty()) return stack.toList()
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
)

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
)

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
        vocalPlaybacks.clear()
        clipPlaybacks.clear()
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
        for (clip in project.vocalClips.toList()) {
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
    /** Voices allowed at once; the live player lowers it under
     *  CPU pressure so a dense chorus sheds old voices instead
     *  of starving the whole app. */
    var voiceCap: Int = MAX_VOICES
        set(value) { field = value.coerceIn(12, MAX_VOICES) }
    private var renderCpuEma: Double = 0.0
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
                    for (note in channel.notes.toList()) {
                        synthRowBuffer(channel, note)
                    }
                }
            }
            for (clip in project.audioClips.toList()) processedClip(clip)
            for (clip in project.vocalClips.toList()) {
                val track = TrackMix.trackFor(project, clip)
                vocalAudioFor(clip, track)?.let { vocalPeak(it) }
            }
        }
    }
    /** Sounding sequenced/live voices right now (tests / honesty). */
    fun voiceCount(): Int = voices.size
    fun processedCacheSize(): Int = processedClipCache.size
    fun stretchedCacheSize(): Int = stretchedVocalCache.size
    fun synthPlaybackCount(): Int = synthPlaybacks.size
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

    /** Silence sounding vocal takes right now (Stop Vocals). */
    fun stopVocalPlaybacks() {
        synchronized(sessionLock) {
            vocalPlaybacks.clear()
            vocalPreviewPlaybacks.clear()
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
        val from = (clip.trimStartSec.coerceAtLeast(0.0) * SAMPLE_RATE)
            .roundToInt().coerceIn(0, whole.size)
        val to = if (clip.trimEndSec > clip.trimStartSec) {
            (clip.trimEndSec * SAMPLE_RATE).roundToInt().coerceIn(from, whole.size)
        } else whole.size
        val raw = if (from == 0 && to == whole.size) whole
            else whole.copyOfRange(from, to)
        val speed = (track?.speed ?: 1.0).coerceIn(0.5, 1.5)
        if (kotlin.math.abs(speed - 1.0) < 0.001) return raw
        val key = clip.fileName + "|" + speed + "|" + from + "|" + to + "|" +
            System.identityHashCode(whole) + "|" + whole.size
        return stretchedVocalCache.getOrPut(key) {
            StudioTools.timeStretch(raw, 1.0 / speed)
        }
    }

    /** Samples a vocal block actually sounds for: its grid length
     *  when it has one, otherwise the whole (trimmed) recording. */
    private fun vocalBlockSamples(clip: VocalClip, rawSize: Int): Int =
        if (clip.durationSteps > 0) {
            minOf(rawSize, (clip.durationSteps * samplesPerStep()).roundToInt())
        } else rawSize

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
        for (clip in project.vocalClips.toList()) {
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
    private val limiter = Limiter(SAMPLE_RATE).apply { ceiling = 0.99f }
    // DC blocker state (one-pole highpass ~15 Hz, per channel):
    // asymmetric distortion (Crunch/Fuzz/Tube), PWM and some
    // vocal chains put a steady offset in the waveform — it
    // wastes headroom, thumps on start/stop and offsets every
    // export. Removed here so live, stems and exports agree.
    private var dcInL = 0f; private var dcOutL = 0f
    private var dcInR = 0f; private var dcOutR = 0f

    // Reused work buffers (grown as needed, never shrunk).
    private var mixBuf = FloatArray(0)
    private var delayBus = FloatArray(0)
    private var reverbBus = FloatArray(0)
    private var chorusBus = FloatArray(0)
    private var duckBuf = FloatArray(0)
    private var duckEnv = 0f

    private val scheduled = ArrayList<ScheduledNote>()
    private val pendingLive = ArrayList<LiveNote>()

    /** Pre-rendered synth buffers (live keys / synth songs) mixed in. */
    private class SynthPlayback(val audio: FloatArray, var pos: Int = 0, val loop: Boolean = false)
    private val synthPlaybacks = ArrayList<SynthPlayback>()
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
    private fun addVocalPlayback(vp: VocalPlayback) {
        while (vocalPlaybacks.size >= MAX_VOCAL_PLAYBACKS) {
            vocalPlaybacks.removeAt(0)
        }
        vocalPlaybacks.add(vp)
    }

    private fun addClipPlayback(cp: ClipPlayback) {
        while (clipPlaybacks.size >= MAX_CLIP_PLAYBACKS) {
            clipPlaybacks.removeAt(0)
        }
        clipPlaybacks.add(cp)
    }

    /** Queue a rendered synth buffer to sound with everything else. */
    private fun cleanBuffer(audio: FloatArray): FloatArray =
        FloatArray(audio.size) {
            val s = audio[it]
            if (s.isFinite()) s.coerceIn(-1.5f, 1.5f) else 0f
        }

    fun queueSynthBuffer(audio: FloatArray, loop: Boolean = false) {
        if (audio.isEmpty()) return
        // Clean/copy BEFORE the lock: a whole synth song buffer
        // copied under the lock would stall the audio block.
        val cleaned = cleanBuffer(audio)
        synchronized(sessionLock) { queueSynthBufferLocked(cleaned, loop) }
    }
    private fun queueSynthBufferLocked(cleaned: FloatArray, loop: Boolean) {
        // Resource guard: repeated preview/play clicks used to
        // stack whole rendered songs forever (looping ones never
        // end). Keep the newest few; the oldest falls out.
        while (synthPlaybacks.size >= MAX_SYNTH_PLAYBACKS) {
            synthPlaybacks.removeAt(0)
        }
        synthPlaybacks.add(SynthPlayback(cleaned, 0, loop))
    }

    fun stopSynthPlaybacks() {
        synchronized(sessionLock) { synthPlaybacks.clear() }
    }
    fun synthPlaying(): Boolean = synthPlaybacks.isNotEmpty()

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
                vocalPreviewPlaybacks.clear()
                vocalPreviewPlaybacks.add(SynthPlayback(cleaned, 0, loop))
            }
        }
    }

    fun stopVocalPreviews() {
        synchronized(sessionLock) { vocalPreviewPlaybacks.clear() }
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
        liveVoices.clear()
        vocalPlaybacks.clear()
        clipPlaybacks.clear()
        synthPlaybacks.clear()
        heldPlaybacks.clear()
        synthRowPlaybacks.clear()
        heldVoices.clear()
        duckEnv = 0f
        // If seeking into the middle of a vocal clip, start it mid-clip.
        if (mode == PlayMode.PATTERN && patternVocals &&
            includeVocalClips && vocalsAudible()
        ) {
            val fromBar = patternVocalFromBar()
            if (fromBar != null) for (clip in project.vocalClips.toList()) {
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
            for (clip in project.vocalClips.toList()) {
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
            if (includeAudioClips && musicAudible()) for (clip in project.audioClips.toList()) {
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
        synchronized(sessionLock) {
            seekStepLocked(0.0)
            chorus.reset(); delay.reset(); reverb.reset()
            masterComp.reset(); limiter.reset()
            dcInL = 0f; dcOutL = 0f; dcInR = 0f; dcOutR = 0f
        }
    }

    fun stopAllNotes() {
        synchronized(sessionLock) { stopAllNotesLocked() }
    }
    private fun stopAllNotesLocked() {
        for (v in voices) v.noteOff()
        liveVoices.clear()
        vocalPlaybacks.clear()
        clipPlaybacks.clear()
        synthPlaybacks.clear()
        heldPlaybacks.clear()
        synthRowPlaybacks.clear()
        heldVoices.clear()
    }

    /** Held Tones sounding right now (tests / UI honesty). */
    fun heldToneCount(): Int = heldPlaybacks.size +
        heldVoices.values.count { !it.finished }

    fun liveNoteOn(
        instrument: InstrumentId, midi: Int, velocity: Float = 0.9f,
        channelIndex: Int = -1
    ) {
        val step = synchronized(sessionLock) {
            liveNoteOnLocked(instrument, midi, velocity, channelIndex)
            playheadStep
        }
        // Callback outside the lock: it may touch the UI.
        liveNoteCallback?.invoke(instrument, midi.coerceIn(0, 127),
            (if (velocity.isFinite()) velocity else 0.9f).coerceIn(0.01f, 1f),
            step, true)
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
        val step = synchronized(sessionLock) {
            val key = instrument.ordinal * 1000L + midi
            liveVoices.remove(key)?.noteOff()
            playheadStep
        }
        liveNoteCallback?.invoke(instrument, midi, 0f, step, false)
    }

    /** Queue a live note to start [LiveNote.startSampleOffset] into the next block. */
    fun queueLiveNote(note: LiveNote) {
        synchronized(sessionLock) { pendingLive.add(note) }
    }

    private fun channelFor(instrument: InstrumentId): Channel {
        val pattern = currentPattern()
        return pattern?.channel(instrument) ?: Channel(instrument)
    }

    private fun addVoice(voice: Voice) {
        // Retrigger choke (v2.4.6): same sound + same note
        // (chugs, 16th bass, drums) fades the previous voice
        // fast instead of stacking processors. Held tones and
        // live keys are untouched.
        if (!voice.isHeldTone && !voice.isLiveHeld) {
            for (v in voices) {
                if (v !== voice && v.instrument == voice.instrument &&
                    v.midi == voice.midi && !v.isLiveHeld && !v.isHeldTone
                ) v.choke()
            }
        }
        while (voices.size >= voiceCap) {
            // Steal the oldest voice that is not a held live
            // note. Choke-fade it (audit Dec 20: instant
            // removal clicked); only force-remove when choked
            // voices pile past a small allowance, so CPU
            // stays bounded on a weak machine.
            var victim: Voice? = null
            for (v in voices) if (!v.isLiveHeld) { victim = v; break }
            val chosen = victim ?: voices[0]
            chosen.choke()
            if (voices.size < voiceCap + 4) break
            voices.remove(chosen)
        }
        voices.add(voice)
    }

    private fun processedClip(clip: AudioClip): FloatArray? {
        val raw = clipAudio[clip.fileName] ?: return null
        val p = clip.params
        val key = clip.fileName + "|" + clip.trimStartSec + "|" + clip.trimEndSec + "|" +
            clip.loopCount + "|" + clip.pitchSemitones + "|" + clip.speed + "|" +
            clip.useVocalPreset + "|" + clip.preset.name + "|" +
            "${p.cluster},${p.grit},${p.metal},${p.space},${p.monster},${p.words}," +
            "${p.pitchShift},${p.correctionStrength},${p.distortionAmount},${p.reverse}" +
            "|" + clip.reversed + "|" + clip.stretch + "|" + clip.fadeInSec +
            "|" + clip.fadeOutSec +
            "|" + project.bpm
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

    private fun schedule(startStep: Double, endStep: Double, sps: Double) {
        scheduled.clear()
        audibleMemo = HashMap()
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
                        if (fromBar != null) for (clip in project.vocalClips.toList()) {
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
                    for (clip in project.vocalClips.toList()) {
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
                    if (fromBar != null) for (clip in project.vocalClips.toList()) {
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
                for (block in project.blocks.toList()) {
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
                if (includeAudioClips && musicAudible()) for (clip in project.audioClips.toList()) {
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
                if (includeVocalClips && vocalsAudible()) for (clip in project.vocalClips.toList()) {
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
        for ((channelIndex, channel) in pattern.channels.toList().withIndex()) {
            val duckSource = bassStem && channel.instrument.name.contains("KICK")
            if (soloChannelIndex != null && channelIndex != soloChannelIndex &&
                !duckSource) continue
            if (soloChannel != null && channel.instrument != soloChannel && !duckSource) continue
            if (channel.mute) continue
            if (anySolo && !channel.solo && !duckSource) continue
            for (note in channel.notes.toList()) {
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
        val lanes = project.automation.filter { it.channelIndex == channelIndex }
        if (lanes.isEmpty() && busLevel == 1f) return channel
        val copy = channel.copy()
        copy.notes.clear()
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

    private fun renderBlockInternal(numSamples: Int): FloatArray {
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
        schedule(startStep, endStep, sps)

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
                if (!clipAudible(vp.clip)) {
                    // Muted/soloed away mid-play: keep time, stay silent,
                    // so unmuting lands back in place.
                    vp.posSamples += numSamples
                    if (vp.posSamples >= vocalBlockSamples(vp.clip, vp.raw.size) +
                        vp.processor.tailSamples(vp.layers())
                    ) vIter.remove()
                    continue
                }
                // The track's own effect stack shapes every take
                // on it, in order, read fresh this block: adding,
                // removing, reordering, bypassing or tweaking a
                // layer is heard right away. Hear Original: raw
                // recording, no layer at all.
                val layers = vp.layers()
                val reverse = !vocalBypass && VocalStack.reverses(layers)
                val raw = vp.raw
                // The block's grid length cuts the sound (the effect
                // tail still rings out after it, like a music block).
                val blockSamples = vocalBlockSamples(vp.clip, raw.size)
                // Per-piece fades (v3.26): overlay/overwrite joins
                // crossfade instead of clicking. Applied to the
                // input so the effect tail still rings out after
                // the piece. No fades = gain 1, old songs exact.
                val fadeInSamples = (vp.clip.fadeInSteps * samplesPerStep()).roundToInt()
                val fadeOutSamples = (vp.clip.fadeOutSteps * samplesPerStep()).roundToInt()
                for (i in 0 until numSamples) {
                    val pos = vp.posSamples + i
                    vocalInBuf[i] = if (pos in raw.indices && pos < blockSamples) {
                        val sample = if (reverse) raw[blockSamples - 1 - pos] else raw[pos]
                        if (fadeInSamples > 0 || fadeOutSamples > 0) {
                            sample * VocalClipEdit.fadeGain(
                                pos, blockSamples, fadeInSamples, fadeOutSamples
                            )
                        } else sample
                    } else 0f
                }
                vp.processor.processBlock(
                    vocalInBuf, 0, numSamples, layers, project.bpm, vocalOutBuf, 0,
                    bypassAll = vocalBypass
                )
                val volume = vp.clip.volume * (vp.track?.volume ?: 1f)
                val panTmp = FloatArray(2)
                // Per-piece pan (v3.26) adds to the row pan; 0 = row.
                Dsp.panGains(
                    ((vp.track?.pan ?: 0f) + vp.clip.pan).coerceIn(-1f, 1f), panTmp
                )
                val gainL = volume * panTmp[0] * 1.4142f
                val gainR = volume * panTmp[1] * 1.4142f
                for (i in 0 until numSamples) {
                    mixBuf[i * 2] += vocalOutBuf[i * 2] * gainL
                    mixBuf[i * 2 + 1] += vocalOutBuf[i * 2 + 1] * gainR
                }
                vp.posSamples += numSamples
                if (vp.posSamples >= blockSamples + vp.processor.tailSamples(layers)) {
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
            Dsp.panGains(clip.pan.coerceIn(-1f, 1f), panTmp)
            val gainL = clip.volume * panTmp[0] * 1.4142f
            val gainR = clip.volume * panTmp[1] * 1.4142f
            for (i in 0 until numSamples) {
                val pos = cp.posSamples + i
                if (pos in 0 until totalSamples) {
                    val l = cp.audio[pos * 2] * gainL
                    val r = cp.audio[pos * 2 + 1] * gainR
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
            if (cp.posSamples >= totalSamples) cIter.remove()
        }

        // Synth buffers (live synth keys + synth songs playing
        // together with the grid and vocals).
        val sIter = synthPlaybacks.iterator()
        while (sIter.hasNext()) {
            val sp = sIter.next()
            val total = sp.audio.size / 2
            for (i in 0 until numSamples) {
                var pos = sp.pos + i
                if (sp.loop && total > 0) pos %= total
                if (pos in 0 until total) {
                    mixBuf[i * 2] += sp.audio[pos * 2]
                    mixBuf[i * 2 + 1] += sp.audio[pos * 2 + 1]
                }
            }
            sp.pos += numSamples
            if (!sp.loop && sp.pos >= total) sIter.remove()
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
                val panTmp = FloatArray(2)
                Dsp.panGains((hp.channel.pan + hp.note.blockPan)
                    .coerceIn(-1f, 1f), panTmp)
                val gainL = hp.channel.volume * panTmp[0] * 1.4142f
                val gainR = hp.channel.volume * panTmp[1] * 1.4142f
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
                val panTmp = FloatArray(2)
                Dsp.panGains((rp.channel.pan + rp.note.blockPan)
                    .coerceIn(-1f, 1f), panTmp)
                val gainL = rp.channel.volume * panTmp[0] * 1.4142f
                val gainR = rp.channel.volume * panTmp[1] * 1.4142f
                for (i in 0 until numSamples) {
                    val pos = rp.posSamples + i
                    if (pos in 0 until total) {
                        val l = rp.audio[pos * 2] * gainL
                        val r = rp.audio[pos * 2 + 1] * gainR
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
                if (rp.posSamples >= total) rIter.remove()
            }
        }

        // Vocal Loop Preview buffers, same mixing as synth buffers.
        val pvIter = vocalPreviewPlaybacks.iterator()
        while (pvIter.hasNext()) {
            val sp = pvIter.next()
            val total = sp.audio.size / 2
            for (i in 0 until numSamples) {
                var pos = sp.pos + i
                if (sp.loop && total > 0) pos %= total
                if (pos in 0 until total) {
                    mixBuf[i * 2] += sp.audio[pos * 2]
                    mixBuf[i * 2 + 1] += sp.audio[pos * 2 + 1]
                }
            }
            sp.pos += numSamples
            if (!sp.loop && sp.pos >= total) pvIter.remove()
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

        // DC blocker before the master chain (see state above).
        for (i in 0 until numSamples) {
            val l = mixBuf[i * 2]; val r = mixBuf[i * 2 + 1]
            // When the song goes silent (volume/mute/stop), let
            // the offset die fast instead of thumping on alone.
            val coeffL = if (kotlin.math.abs(l) < 0.01f) 0.98f else 0.998f
            val coeffR = if (kotlin.math.abs(r) < 0.01f) 0.98f else 0.998f
            dcOutL = l - dcInL + coeffL * dcOutL; dcInL = l
            dcOutR = r - dcInR + coeffR * dcOutR; dcInR = r
            mixBuf[i * 2] = dcOutL; mixBuf[i * 2 + 1] = dcOutR
        }

        // Master chain (stems bypass volume+comp so they sum honestly;
        // the limiter always stays as a safety ceiling).
        val master = (if (project.masterVolume.isFinite())
            project.masterVolume else 0.9f).coerceIn(0f, 1.5f)
        for (i in 0 until numSamples * 2) mixBuf[i] *= master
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
            adaptVoiceCap(renderStartNs, numSamples)
            return mixBuf.copyOf(numSamples * 2)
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

        adaptVoiceCap(renderStartNs, numSamples)
        return mixBuf.copyOf(numSamples * 2)
    }

    /**
     * Live CPU shedding (v2.4.6): if rendering a block is eating
     * most of its realtime budget, lower the voice cap so the
     * next blocks shed old voices instead of starving the UI;
     * recover gradually when there is headroom again. Offline
     * renders never call this (renderStartNs = 0), so exports
     * stay exact.
     */
    private fun adaptVoiceCap(renderStartNs: Long, numSamples: Int) {
        if (renderStartNs == 0L) return
        val budgetNs = numSamples.toDouble() / SAMPLE_RATE * 1e9
        if (budgetNs <= 0) return
        val used = (System.nanoTime() - renderStartNs) / budgetNs
        // React fast to over-budget blocks (a dense chorus
        // chops NOW, not after a slow average catches up) and
        // recover slowly, so the cap does not oscillate
        // drop/climb/drop and chop on every cycle.
        renderCpuEma = if (renderCpuEma == 0.0) used
            else renderCpuEma * 0.7 + used * 0.3
        voiceCap = when {
            used > 1.0 || renderCpuEma > 0.9 -> 14
            renderCpuEma > 0.75 -> 20
            renderCpuEma > 0.55 -> 26
            renderCpuEma > 0.4 -> 32
            renderCpuEma < 0.25 && voiceCap < MAX_VOICES ->
                minOf(MAX_VOICES, voiceCap + 1)
            else -> voiceCap
        }
    }

    companion object {
        const val MAX_VOICES = 40
        const val MAX_SYNTH_PLAYBACKS = 16
        const val MAX_VOCAL_PLAYBACKS = 64
        const val MAX_CLIP_PLAYBACKS = 32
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
