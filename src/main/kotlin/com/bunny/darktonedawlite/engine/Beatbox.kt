package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Beatbox-to-pattern: make the beat with your mouth, the app fills in the
 * sequencer blocks. Own DSP, no outside libraries.
 *
 * How it works:
 *  - Onset detection: short-time energy + spectral flux (a small FFT we
 *    wrote here), adaptive threshold, minimum gap between hits.
 *  - Classification by where the hit's energy lives:
 *      kick  = low thump (energy mostly under ~200 Hz, fast decay)
 *      snare/clap = noise burst in the mids
 *      hat   = high, very short tick (energy mostly above ~5 kHz)
 *      other perc = everything else (clicks, toms, weird mouth sounds)
 *    Every hit carries a confidence so the app can say plainly how sure
 *    it is. The user can swap any row's sound afterwards, as usual.
 *  - Quantize to 16th steps with a strength slider (0 = as played,
 *    100% = snapped to the grid) and optional swing on odd 16ths.
 *
 * Honest limits: a quiet room and close mic work best. Very fast rolls,
 * humming, and talking will confuse it — the app says so plainly and the
 * blocks are editable either way.
 */

enum class BeatboxKind(val displayName: String, val instrument: InstrumentId) {
    KICK("Kick (low thump)", InstrumentId.KICK),
    SNARE("Snare / clap (noise burst)", InstrumentId.SNARE),
    HAT("Hat (high tick)", InstrumentId.HAT),
    PERC("Other perc (click / tom)", InstrumentId.INDUSTRIAL)
}

class BeatboxHit(
    /** Seconds from the start of the recording. */
    val timeSec: Double,
    val kind: BeatboxKind,
    /** 0..1 — how sure the classifier is. */
    val confidence: Float,
    /** 0..1 loudness of the hit, becomes note velocity. */
    val velocity: Float,
    /** Spectral features, kept for honest reporting/tests. */
    val lowRatio: Float,
    val midRatio: Float,
    val highRatio: Float,
    val decaySec: Double
)

class BeatboxResult(
    val hits: List<BeatboxHit>,
    /** Plain-words guidance ("too quiet", "very noisy"...) or null. */
    val guidance: String?,
    val peakLevel: Float,
    val noiseFloorDb: Double
) {
    fun countOf(kind: BeatboxKind): Int = hits.count { it.kind == kind }
    val averageConfidence: Float
        get() = if (hits.isEmpty()) 0f else hits.sumOf { it.confidence.toDouble() }.toFloat() / hits.size
}

object Beatbox {

    private const val FRAME = 512          // ~10.7 ms at 48 kHz
    private const val HOP = 256            // ~5.3 ms
    private const val MIN_GAP_SEC = 0.07   // fastest hits we try to separate

    /**
     * Analyse a mono 48 kHz mouth recording. Never throws on quiet/noisy
     * input — it returns guidance in plain words instead.
     */
    fun analyse(monoIn: FloatArray): BeatboxResult {
        // Corrupt samples are silence, never NaN poison (deep 3.28).
        val mono48k = FloatArray(monoIn.size) {
            Dsp.fin(monoIn[it], 0f).coerceIn(-1.5f, 1.5f)
        }
        if (mono48k.size < SAMPLE_RATE / 4) {
            return BeatboxResult(
                emptyList(),
                "That recording was too short. Record at least a bar of beatboxing.",
                peakOf(mono48k), -90.0
            )
        }
        val peak = peakOf(mono48k)
        if (peak < 0.02f) {
            return BeatboxResult(
                emptyList(),
                "That was too quiet to hear the hits. Hold the phone closer to your " +
                    "mouth and beatbox louder — big \"boom\", \"tss\" and \"ka\" sounds work best.",
                peak, -90.0
            )
        }

        // Remove DC / rumble, gentle high-pass at ~60 Hz.
        val hp = Biquad(SAMPLE_RATE).apply { setHighpass(60.0) }
        val x = FloatArray(mono48k.size) { hp.process(mono48k[it]) }

        val frameCount = maxOf(1, (x.size - FRAME) / HOP)
        val energy = DoubleArray(frameCount)
        val flux = DoubleArray(frameCount)
        val bandLow = DoubleArray(frameCount)    // < 200 Hz share
        val bandMid = DoubleArray(frameCount)    // 200 Hz .. 4 kHz share
        val bandHigh = DoubleArray(frameCount)   // > 5 kHz share
        var prevMag: DoubleArray? = null
        val window = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2.0 * PI * it / (FRAME - 1)) }

        for (f in 0 until frameCount) {
            val start = f * HOP
            var e = 0.0
            val re = DoubleArray(FRAME)
            val im = DoubleArray(FRAME)
            for (i in 0 until FRAME) {
                val v = x[start + i].toDouble()
                e += v * v
                re[i] = v * window[i]
            }
            energy[f] = sqrt(e / FRAME)
            fft(re, im)
            val bins = FRAME / 2
            val mag = DoubleArray(bins)
            var low = 0.0; var mid = 0.0; var high = 0.0; var total = 0.0
            for (b in 0 until bins) {
                val m = sqrt(re[b] * re[b] + im[b] * im[b])
                mag[b] = m
                val hz = b.toDouble() * SAMPLE_RATE / FRAME
                val power = m * m
                total += power
                when {
                    hz < 200.0 -> low += power
                    hz > 5000.0 -> high += power
                    hz in 200.0..4000.0 -> mid += power
                }
            }
            if (total > 1e-12) {
                bandLow[f] = low / total
                bandMid[f] = mid / total
                bandHigh[f] = high / total
            }
            val prev = prevMag
            if (prev != null) {
                var fl = 0.0
                for (b in 0 until bins) {
                    val d = mag[b] - prev[b]
                    if (d > 0) fl += d
                }
                flux[f] = fl
            }
            prevMag = mag
        }

        // Noise floor: 20th percentile of frame energy.
        val sortedEnergy = energy.sortedArray()
        val floor = sortedEnergy[(frameCount * 0.2).toInt().coerceIn(0, frameCount - 1)]
        val floorDb = 20.0 * log10(max(floor, 1e-9))
        val peakEnergy = energy.maxOrNull() ?: 0.0

        // Onset strength: normalised flux + energy jump.
        val maxFlux = flux.maxOrNull() ?: 0.0
        if (maxFlux <= 0.0 || peakEnergy <= 0.0) {
            return BeatboxResult(
                emptyList(),
                "No clear hits were heard. Try again closer to the mic, with " +
                    "separate \"boom / tss / ka\" sounds and little gaps between them.",
                peak, floorDb
            )
        }
        val strength = DoubleArray(frameCount) { f ->
            val fluxPart = flux[f] / maxFlux
            // Frame 0 counts as a jump from silence, so a hit right on
            // beat 1 (the common case) is not missed.
            val jump = if (f > 0) max(0.0, energy[f] - energy[f - 1]) / peakEnergy
                else energy[f] / peakEnergy
            fluxPart * 0.75 + jump * 0.9
        }

        // Adaptive threshold: median + a share of the spread, with a floor
        // so quiet rooms do not invent hits out of hiss.
        val sortedStrength = strength.sortedArray()
        val median = sortedStrength[frameCount / 2]
        val p90 = sortedStrength[(frameCount * 0.9).toInt().coerceIn(0, frameCount - 1)]
        val threshold = maxOf(0.16, median + 0.35 * (p90 - median))

        val minGapFrames = maxOf(2, (MIN_GAP_SEC * SAMPLE_RATE / HOP).roundToInt())
        val onsetFrames = ArrayList<Int>()
        var f = 0
        while (f < frameCount - 1) {
            if (strength[f] > threshold &&
                (f == 0 || strength[f] >= strength[f - 1]) &&
                strength[f] >= strength[f + 1] &&
                energy[f] > floor * 2.2
            ) {
                // Refine: the hit starts where energy first rises in the
                // few frames before the strength peak.
                var onset = f
                var g = f
                while (g > maxOf(0, f - 4) && energy[g - 1] < energy[g]) {
                    g--
                    if (energy[g] > floor * 2.2) onset = g
                }
                if (onsetFrames.isEmpty() || onset - onsetFrames.last() >= minGapFrames) {
                    onsetFrames.add(onset)
                } else if (strength[f] > strength[onsetFrames.last()]) {
                    onsetFrames[onsetFrames.lastIndex] = onset
                }
                f += minGapFrames
            } else {
                f++
            }
        }

        if (onsetFrames.isEmpty()) {
            val guidance = if (floorDb > -38.0) {
                "The room sounded noisy, so the hits were hard to pick out. " +
                    "Try a quieter spot, phone close to your mouth, headphones on."
            } else {
                "No clear hits were heard. Beatbox louder, close to the mic, " +
                    "with separate \"boom / tss / ka\" sounds."
            }
            return BeatboxResult(emptyList(), guidance, peak, floorDb)
        }

        val hits = onsetFrames.map { onset ->
            classify(onset, energy, bandLow, bandMid, bandHigh, peakEnergy)
        }
        val guidance = when {
            floorDb > -34.0 ->
                "Heads up: the room was noisy, so some hits may be wrong or extra. " +
                    "The blocks are editable — tap any wrong one to fix it."
            hits.isNotEmpty() &&
                hits.sumOf { it.confidence.toDouble() } / hits.size < 0.45 ->
                "Some hits were hard to tell apart. Check the blocks and swap any " +
                    "sound that landed in the wrong row."
            else -> null
        }
        return BeatboxResult(hits, guidance, peak, floorDb)
    }

    private fun classify(
        onset: Int,
        energy: DoubleArray,
        bandLow: DoubleArray,
        bandMid: DoubleArray,
        bandHigh: DoubleArray,
        peakEnergy: Double
    ): BeatboxHit {
        // Average band shares over the first ~35 ms of the hit, weighted
        // by energy so the loudest part decides.
        var low = 0.0; var mid = 0.0; var high = 0.0; var weight = 0.0
        var hitPeak = 0.0
        for (f in onset until minOf(energy.size, onset + 7)) {
            val w = energy[f] * energy[f]
            low += bandLow[f] * w
            mid += bandMid[f] * w
            high += bandHigh[f] * w
            weight += w
            hitPeak = max(hitPeak, energy[f])
        }
        if (weight > 0) { low /= weight; mid /= weight; high /= weight }

        // Decay: time for energy to fall to 25% of the hit peak.
        var decayFrames = 0
        var f = onset
        while (f < energy.size && decayFrames < 60) {
            if (energy[f] < hitPeak * 0.25 && f > onset + 1) break
            decayFrames++
            f++
        }
        val decaySec = decayFrames * HOP.toDouble() / SAMPLE_RATE

        // Scores per kind, from plain spectral rules.
        val kickScore = low * 1.6 + (if (high < 0.08) 0.25 else 0.0) +
            (if (decaySec in 0.05..0.45) 0.15 else 0.0)
        // Hat: almost all energy up high, almost none in the mids, gone fast.
        val hatScore = high * 1.35 + (if (mid < 0.08) 0.3 else 0.0) +
            (if (low < 0.05) 0.15 else 0.0) +
            (if (decaySec < 0.05) 0.25 else if (decaySec >= 0.06) -0.2 else 0.0)
        // Snare/clap: noise burst with real mid energy AND some top.
        // A tonal mid blip with no top is a tom/perc, not a snare.
        val snareScore = mid * 1.5 + high * 0.5 +
            (if (decaySec in 0.05..0.35) 0.2 else 0.0) +
            (if (high < 0.12) -0.5 else 0.0)
        // Other perc: tonal mid click/tom, or anything that fits nowhere.
        val percScore = 0.42 + mid * 0.9 + (if (high < 0.1) 0.45 else 0.0)

        val scores = listOf(
            BeatboxKind.KICK to kickScore,
            BeatboxKind.HAT to hatScore,
            BeatboxKind.SNARE to snareScore,
            BeatboxKind.PERC to percScore
        ).sortedByDescending { it.second }
        val best = scores[0]
        val second = scores[1]
        val confidence = ((best.second - second.second) /
            max(0.001, best.second + second.second)).toFloat()
            .coerceIn(0.05f, 0.98f)
        // A clear spectral winner should read as confident in plain words.
        val shownConfidence = (0.45f + confidence * 0.55f).coerceIn(0.05f, 0.98f)

        return BeatboxHit(
            timeSec = onset * HOP.toDouble() / SAMPLE_RATE,
            kind = best.first,
            confidence = shownConfidence,
            velocity = (hitPeak / max(peakEnergy, 1e-9)).toFloat().coerceIn(0.25f, 1f),
            lowRatio = low.toFloat(),
            midRatio = mid.toFloat(),
            highRatio = high.toFloat(),
            decaySec = decaySec
        )
    }

    /**
     * Turn hits into sequencer notes.
     * [bars] length of the take, [bpm] tempo it was recorded at,
     * [strength] 0 = as played, 1 = snapped to the 16th grid,
     * [swing] 0..0.6 delays odd 16ths, [layerId] tags the notes,
     * [rowInstruments] lets the user swap which instrument each kind
     * lands on (defaults: kick/snare/hat/pipe).
     * Returns instrument -> notes (steps inside the pattern).
     */
    fun toNotes(
        hits: List<BeatboxHit>,
        bpm: Double,
        bars: Int,
        strength: Float = 1f,
        swing: Float = 0f,
        layerId: Int = 0,
        rowInstruments: Map<BeatboxKind, InstrumentId> = emptyMap()
    ): Map<InstrumentId, List<NoteEvent>> {
        val stepsPerSecond = Dsp.fin(bpm, 140.0).coerceIn(30.0, 300.0) / 60.0 * 4.0
        val totalSteps = bars.coerceIn(1, 4) * STEPS_PER_BAR
        val safeStrength = Dsp.fin(strength, 1f).coerceIn(0f, 1f)
        val safeSwing = Dsp.fin(swing, 0f).coerceIn(0f, 0.6f)
        val out = LinkedHashMap<InstrumentId, MutableList<NoteEvent>>()
        for (hit in hits.take(4096)) {
            val rawStep = Dsp.fin(hit.timeSec, -1.0) * stepsPerSecond
            if (!rawStep.isFinite() || rawStep < -0.5 ||
                rawStep >= totalSteps) continue
            var step = rawStep + (rawStep.roundToInt() - rawStep) * safeStrength
            // Swing: odd 16ths sit late.
            val nearest = step.roundToInt()
            if (nearest % 2 == 1) step += safeSwing.toDouble()
            if (step < -0.5 || step >= totalSteps - 0.5 + 0.5) {
                if (step >= totalSteps) continue
            }
            step = step.coerceIn(0.0, totalSteps - 0.01)
            // Two hits of the same kind on the same snapped step: keep louder.
            val instrument = rowInstruments[hit.kind] ?: hit.kind.instrument
            val list = out.getOrPut(instrument) { mutableListOf() }
            val midi = when (instrument) {
                InstrumentId.HAT -> 42
                InstrumentId.BASS -> 38
                InstrumentId.LEAD -> 62
                InstrumentId.PAD, InstrumentId.CHOIR -> 57
                InstrumentId.PLUCK -> 64
                else -> 36
            }
            val velocity = Dsp.fin(hit.velocity, 0.9f).coerceIn(0.05f, 1.5f)
            val existing = list.firstOrNull {
                abs(it.startStep - step) < 0.26 && safeStrength > 0.5f
            }
            if (existing != null) {
                if (velocity > existing.velocity) existing.velocity = velocity
                continue
            }
            list.add(
                NoteEvent(
                    startStep = step,
                    lengthSteps = 1.0,
                    midi = midi,
                    velocity = velocity,
                    layerId = layerId
                )
            )
        }
        for (list in out.values) list.sortBy { it.startStep }
        return out
    }

    /**
     * Add a beatbox take into a pattern as a new layer, without erasing
     * what is already there. Returns the layer that was created.
     */
    fun applyToPattern(
        project: Project,
        pattern: Pattern,
        hits: List<BeatboxHit>,
        bars: Int,
        strength: Float = 1f,
        swing: Float = 0f,
        rowInstruments: Map<BeatboxKind, InstrumentId> = emptyMap(),
        layerName: String? = null
    ): BeatboxLayer {
        val nextId = (project.beatboxLayers.maxOfOrNull { it.id } ?: 0) + 1
        val layer = BeatboxLayer(
            nextId,
            layerName ?: "Beatbox take ${project.beatboxLayers.size + 1}"
        )
        val notes = toNotes(hits, project.bpm, bars, strength, swing, nextId, rowInstruments)
        // Pattern must be long enough for the take.
        val neededSteps = bars.coerceIn(1, 4) * STEPS_PER_BAR
        if (pattern.lengthSteps < neededSteps) pattern.lengthSteps = neededSteps
        val rowsBefore = pattern.channels.size
        for ((instrument, list) in notes) {
            pattern.channelOrAdd(instrument).notes.addAll(list)
            pattern.channelOrAdd(instrument).notes.sortBy { it.startStep }
        }
        Rows.syncAddedRows(project, pattern, rowsBefore)
        project.beatboxLayers.add(layer)
        return layer
    }

    /** Remove every note a layer added (one-tap undo for a take). */
    fun removeLayer(project: Project, layerId: Int) {
        for (pattern in project.patterns) {
            for (channel in pattern.channels) {
                channel.notes.removeAll { it.layerId == layerId }
            }
        }
        project.beatboxLayers.removeAll { it.id == layerId }
    }

    /** Small iterative FFT (power-of-two sizes), written here. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1.0
                var cwi = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nextWr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = nextWr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
