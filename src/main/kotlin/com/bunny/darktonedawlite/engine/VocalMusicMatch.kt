package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Vocal Music Match (v3.25, Bunny Dec 19 2026): one big button
 * that makes the chosen vocal row fit the music already in the
 * song — sync, tone and pitch together.
 *
 * What it reads from the music (patterns placed on the playlist,
 * or every pattern when nothing is placed yet):
 *  - Key: every non-drum note (with its block/shape pitch) votes
 *    by length, velocity and row volume; bass rows vote extra for
 *    the root. The best-fitting major/minor key wins.
 *  - Tone/space/level: the music rows' tone, EQ, reverb/delay
 *    sends and volumes, weighted the same way.
 *  - Tempo/grid: the song BPM and steps-per-bar.
 *
 * What it changes — all of it ordinary, still-adjustable settings,
 * nothing baked and the recording itself never touched:
 *  - Sync: vocal blocks snap to whole grid steps, block lengths
 *    to whole steps (never shorter — the tail of the voice
 *    is kept), a speed within 3% of 100% becomes exactly
 *    100% (the song tempo), and leading silence in a whole,
 *    unchopped take (when its audio is loaded) is trimmed
 *    non-destructively so the voice starts on its block. A take
 *    she has already cut into pieces is never re-trimmed (that
 *    would shift the first piece against the rest), and a piece
 *    with its own effect (v3.26) is left exactly as she put it.
 *    Timing offset/speed sliders and block positions stay fully
 *    editable afterwards.
 *  - Pitch: pitch correction on the first sounding layer is set
 *    to the music's key/scale (strength at least polished, formant
 *    kept so the voice body stays). Every correction knob stays
 *    on its slider.
 *  - Tone: Tone EQ, Space, reverb/delay amounts blend toward the
 *    music's brightness and space; gentle compression and
 *    normalize come on; row volume blends toward a level that
 *    sits with the music (measured from the take when loaded).
 *
 * Pattern notes are never moved. The caller pushes an undo
 * snapshot first, so one Undo brings everything back.
 */
object VocalMusicMatch {

    const val LABEL = "Vocal Music Match"

    val NOTE_NAMES = listOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )

    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)

    /** What the music says, before anything is changed. */
    class Analysis(
        val hasMusic: Boolean,
        val musicNotes: Int,
        val keyRoot: Int,          // pitch class 0=C
        val minor: Boolean,
        val keyFit: Double,        // 0..1 of note weight inside the key
        val toneTarget: Float,     // -1 dark .. +1 bright
        val spaceTarget: Float,    // 0..1 echo+reverb send
        val reverbTarget: Float,   // 0..2 reverb amount knob
        val delayTarget: Float,    // 0..2 delay amount knob
        val musicLevel: Float      // 0..1 rough music loudness
    ) {
        val keyName: String
            get() = NOTE_NAMES[keyRoot.coerceIn(0, 11)] +
                if (minor) " minor" else " major"
    }

    /** What one press did, in plain words for the status line. */
    class Result(
        val analysis: Analysis,
        val clipsAligned: Int,
        val clipsMoved: Int,
        val silenceTrimmed: Int,
        val speedSnapped: Boolean,
        val volumeBefore: Float,
        val volumeAfter: Float,
        val message: String
    )

    fun analyze(project: Project): Analysis {
        val placed = project.blocks.map { it.patternIndex }
            .filter { it in project.patterns.indices }.distinct()
        val patterns = if (placed.isNotEmpty())
            placed.map { project.patterns[it] } else project.patterns

        // Soloed music rows are what is heard; muted rows are not.
        val anySolo = patterns.any { p ->
            p.channels.any { it.solo && !it.instrument.isDrum }
        }
        val pitchWeight = DoubleArray(12)
        var totalWeight = 0.0
        var notes = 0
        var toneSum = 0.0; var reverbSum = 0.0; var delaySum = 0.0
        var levelSum = 0.0
        for (pattern in patterns) {
            for (channel in pattern.channels) {
                if (channel.instrument.isDrum || channel.mute) continue
                if (anySolo && !channel.solo) continue
                for (note in channel.notes) {
                    val w = min(16.0, max(0.25,
                        Dsp.fin(note.lengthSteps, 1.0))) *
                        max(0.05f, Dsp.fin(note.velocity, 0.9f)) *
                        max(0.05f, Dsp.fin(channel.volume, 0.85f))
                    val midi = round(
                        note.midi.coerceIn(0, 127) +
                            Dsp.fin(note.blockPitch, 0.0).coerceIn(-24.0, 24.0) +
                            channel.shape.pitchOffset()
                    ).toInt()
                    val pc = ((midi % 12) + 12) % 12
                    pitchWeight[pc] += w
                    if (channel.instrument.isBassLike) pitchWeight[pc] += w
                    totalWeight += w
                    notes++
                    toneSum += w * (Dsp.fin(channel.shape.tone, 0f) +
                        (Dsp.fin(channel.eqHigh, 0f) -
                            Dsp.fin(channel.eqLow, 0f)) * 0.5f +
                        Dsp.fin(note.blockTone, 0f) * 0.5f)
                    reverbSum += w * Dsp.fin(channel.reverbSend, 0f)
                    delaySum += w * Dsp.fin(channel.delaySend, 0f)
                    levelSum += w * Dsp.fin(channel.volume, 0.85f)
                }
            }
        }
        if (notes == 0 || !totalWeight.isFinite() || totalWeight <= 0.0) {
            return Analysis(false, 0, 0, true, 0.0, 0f, 0.45f, 1f, 1f, 0.7f)
        }
        // Bass votes counted double above; normalise by the plain
        // total plus the extra bass weight actually added.
        val voteTotal = pitchWeight.sum()
        var bestRoot = 0; var bestMinor = true
        var bestScore = -1.0; var bestFit = 0.0
        for (root in 0..11) {
            for (minor in booleanArrayOf(true, false)) {
                val scale = if (minor) MINOR else MAJOR
                var inside = 0.0
                for (iv in scale) inside += pitchWeight[(root + iv) % 12]
                val fit = inside / voteTotal
                val tonic = pitchWeight[root] / voteTotal
                val fifth = pitchWeight[(root + 7) % 12] / voteTotal
                // Dark genres live in minor: a whisper of bias so
                // relative major/minor ties land on the minor.
                val score = fit + 0.18 * tonic + 0.08 * fifth +
                    if (minor) 0.02 else 0.0
                if (score > bestScore) {
                    bestScore = score; bestRoot = root
                    bestMinor = minor; bestFit = fit
                }
            }
        }
        val avgReverb = (reverbSum / totalWeight).toFloat()
        val avgDelay = (delaySum / totalWeight).toFloat()
        return Analysis(
            hasMusic = true,
            musicNotes = notes,
            keyRoot = bestRoot,
            minor = bestMinor,
            keyFit = Dsp.fin(bestFit, 0.0).coerceIn(0.0, 1.0),
            toneTarget = Dsp.fin((toneSum / totalWeight).toFloat(), 0f)
                .coerceIn(-0.6f, 0.6f),
            spaceTarget = Dsp.fin(max(avgReverb, avgDelay * 1.4f), 0.45f)
                .coerceIn(0.15f, 0.85f),
            reverbTarget = Dsp.fin(avgReverb * 2.2f, 1f).coerceIn(0.4f, 1.8f),
            delayTarget = Dsp.fin(avgDelay * 2.6f, 1f).coerceIn(0.3f, 1.8f),
            musicLevel = Dsp.fin((levelSum / totalWeight).toFloat(), 0.7f)
                .coerceIn(0f, 1f)
        )
    }

    /**
     * First real voice in a take, seconds in, or 0 when it starts
     * right away / is silent. 48 kHz mono, as vocals are stored.
     */
    fun leadingSilenceSec(audio: FloatArray, sampleRateIn: Int = 48000): Double {
        val sampleRate = sampleRateIn.coerceIn(4000, 384000)
        if (audio.isEmpty()) return 0.0
        var peak = 0f
        for (s in audio) peak = max(peak, abs(Dsp.fin(s, 0f)))
        if (peak < 0.01f) return 0.0
        val threshold = max(0.015f, peak * 0.08f)
        val window = max(1, sampleRate / 200) // 5 ms
        var i = 0
        while (i + window <= audio.size) {
            var sum = 0.0
            for (j in i until i + window) {
                val v = Dsp.fin(audio[j], 0f).toDouble(); sum += v * v
            }
            if (sqrt(sum / window) >= threshold) {
                return max(0.0, i.toDouble() / sampleRate - 0.02)
            }
            i += window
        }
        return 0.0
    }

    /** RMS of the sounding part of a take (0 when unknown/silent). */
    fun activeRms(audio: FloatArray): Double {
        if (audio.isEmpty()) return 0.0
        var peak = 0f
        for (s in audio) peak = max(peak, abs(Dsp.fin(s, 0f)))
        if (peak < 0.01f) return 0.0
        val gate = peak * 0.05f
        var sum = 0.0; var n = 0
        for (s in audio) {
            val v = Dsp.fin(s, 0f)
            if (abs(v) >= gate) { sum += v.toDouble() * v; n++ }
        }
        val rms = if (n == 0) 0.0 else sqrt(sum / n)
        return if (rms.isFinite()) rms else 0.0
    }

    private fun blend(current: Float, target: Float, amount: Float): Float =
        Dsp.fin(current, target) +
            (Dsp.fin(target, 0f) - Dsp.fin(current, target)) *
            Dsp.fin(amount, 0f).coerceIn(0f, 1f)

    /**
     * Match [track] to the music. [vocalAudio] is the loaded takes
     * by file name (may be empty — then sync is grid-only and the
     * level comes from the music rows). Caller pushes undo first.
     */
    @JvmOverloads
    fun apply(
        project: Project,
        track: VocalTrack,
        vocalAudio: Map<String, FloatArray> = emptyMap()
    ): Result {
        val a = analyze(project)
        val spb = project.stepsPerBar.coerceIn(4, 32)
        val clips = project.vocalClips.filter { it.trackId == track.id }

        // ---- Sync: blocks onto whole grid steps at song tempo.
        // A piece with its OWN effect (v3.26) is left exactly
        // where and how she put it — Match shapes the row, that
        // piece is hers alone.
        var moved = 0
        var trimmed = 0
        var aligned = 0
        for (clip in clips) {
            if (clip.ownEffect) continue
            aligned++
            val start = Dsp.fin(clip.startStep(spb), 0.0)
                .coerceIn(0.0, GridLength.MAX_STEPS.toDouble())
            val snapped = max(0.0, round(start))
            if (abs(snapped - start) > 0.001) moved++
            clip.startBar = (snapped / spb).toInt()
            clip.startStepOffset = snapped - clip.startBar * spb
            if (!clip.durationSteps.isFinite()) clip.durationSteps = 0.0
            if (clip.durationSteps > 0) {
                // Whole steps, but NEVER shorter: a take whose
                // length is not whole steps (32.4) rounded down
                // to 32 would cut the last bit of voice, because
                // the block length caps the sound. Rounding up
                // only extends the block; the trim window still
                // limits what plays, so no extra voice appears.
                clip.durationSteps = max(1.0,
                    ceil(clip.durationSteps.coerceAtMost(
                        GridLength.MAX_STEPS.toDouble()) - 1e-6))
            }
            // Leading silence: trim it (non-destructive — the trim
            // fields stay editable and the file is untouched) so
            // the voice itself starts on the block, not after it.
            // Only for a whole, unchopped take: once she has cut a
            // take into pieces, re-trimming the first piece would
            // shift its voice against every other piece and play
            // part of the next piece twice.
            val wholeTake = clips.count { it.fileName == clip.fileName } == 1
            val audio = vocalAudio[clip.fileName]
            if (wholeTake && audio != null && clip.trimStartSec <= 0.001) {
                val silence = leadingSilenceSec(audio)
                if (silence in 0.10..2.0) {
                    clip.trimStartSec = silence
                    trimmed++
                }
            }
        }
        if (!track.speed.isFinite()) track.speed = 1.0
        if (!track.volume.isFinite()) track.volume = 0.9f
        var speedSnapped = false
        if (abs(track.speed - 1.0) in 0.0001..0.03) {
            track.speed = 1.0
            speedSnapped = true
        }

        // ---- Pitch + tone on the first sounding layer.
        VocalStack.ensure(track)
        val layer = track.effectLayers.firstOrNull { !it.bypass }
            ?: track.effectLayers.first()
        val p = layer.params
        if (a.hasMusic) {
            p.correctionKey = a.keyRoot
            p.correctionMinor = a.minor
            p.correctionScale = if (a.minor) "Minor" else "Major"
            if (p.correctionStrength < 0.65f) p.correctionStrength = 0.65f
            p.correctionSpeed = blend(p.correctionSpeed, 0.55f, 0.6f)
            p.formantKeep = true
            p.toneEq = blend(p.toneEq, a.toneTarget, 0.6f)
            p.space = blend(p.space, a.spaceTarget, 0.6f)
            p.reverbAmount = blend(p.reverbAmount, a.reverbTarget, 0.6f)
            p.delayAmount = blend(p.delayAmount, a.delayTarget, 0.6f)
            if (p.words < 0.4f) p.words = blend(p.words, 0.5f, 0.3f)
        }
        if (p.compressionAmount < 0.3f) p.compressionAmount = 0.3f
        p.normalize = true
        VocalStack.syncToClips(project, track)

        // ---- Level: sit with the music, measured when we can.
        val volumeBefore = track.volume
        var rms = 0.0
        for (clip in clips) {
            val audio = vocalAudio[clip.fileName] ?: continue
            rms = max(rms, activeRms(audio))
        }
        val desired = if (rms > 0.001) {
            // Aim the voice's active RMS near 0.16 at volume 0.9,
            // scaled a little by how loud the music rows are.
            (0.9 * (0.16 / rms) * (0.8 + 0.4 * a.musicLevel))
                .coerceIn(0.35, 1.4).toFloat()
        } else {
            (0.55f + 0.5f * a.musicLevel).coerceIn(0.5f, 1.1f)
        }
        track.volume = blend(track.volume, desired, 0.7f).coerceIn(0.1f, 1.5f)

        val bpm = Dsp.fin(project.bpm, 140.0).coerceIn(30.0, 300.0)
        val message = buildString {
            append("$LABEL: ${track.name} matched to the music")
            if (a.hasMusic) {
                append(" — key ${a.keyName}")
                append(" (${(a.keyFit * 100).toInt()}% of the music notes fit),")
                append(" pitch correction on that key,")
                append(" tone/space blended to the music rows")
            } else {
                append(" — no music notes found yet, so pitch/tone were")
                append(" left as they were")
            }
            append(", $aligned vocal block(s) on the grid")
            append(" at ${bpm.toInt()} BPM")
            if (moved > 0) append(" ($moved moved onto a step)")
            if (trimmed > 0) append(", silence trimmed off $trimmed take(s)")
            if (speedSnapped) append(", speed set to exactly 100%")
            append(", volume ${"%.2f".format(volumeBefore)} →")
            append(" ${"%.2f".format(track.volume)}.")
            append(" Nothing is baked — every vocal setting is still")
            append(" adjustable, and Undo brings it all back.")
        }
        return Result(
            a, aligned, moved, trimmed, speedSnapped,
            volumeBefore, track.volume, message
        )
    }
}
