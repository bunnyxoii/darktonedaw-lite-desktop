package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Finishing tools, all our own DSP: pitch correction (generic name),
 * vocal cleanup, vocoder filterbank, time-stretch keeping pitch,
 * mastering, swing/humanize, fills/rolls, chord stamp, arpeggiator.
 */
object StudioTools {

    // Corrupt audio/knobs never poison a tool (deep 3.28).
    private fun clean(input: FloatArray): FloatArray =
        FloatArray(input.size) { Dsp.fin(input[it], 0f).coerceIn(-1.5f, 1.5f) }
    private fun rate(sampleRate: Int) = sampleRate.coerceIn(4000, 384000)
    private fun amt(v: Float, d: Float) = Dsp.fin(v, d).coerceIn(0f, 1f)

    // ---------- Pitch detection + correction ----------

    /** Autocorrelation pitch estimate in Hz, or 0 if unvoiced. */
    fun estimatePitchHz(frameIn: FloatArray, sampleRateIn: Int): Double {
        val frame = clean(frameIn); val sampleRate = rate(sampleRateIn)
        val minLag = sampleRate / 600
        val maxLag = minOf(frame.size - 1, sampleRate / 60)
        if (maxLag <= minLag) return 0.0
        var energy = 0.0
        for (v in frame) energy += v * v
        if (energy / frame.size < 1e-6) return 0.0
        var bestLag = -1
        var bestCorr = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            var norm = 0.0
            for (i in 0 until frame.size - lag) {
                corr += frame[i] * frame[i + lag]
                norm += frame[i] * frame[i]
            }
            val score = if (norm > 0) corr / norm else 0.0
            if (score > bestCorr) { bestCorr = score; bestLag = lag }
        }
        if (bestLag <= 0 || bestCorr < 0.45) return 0.0
        // Earliest lag nearly as good as the best = fundamental, not subharmonic.
        for (lag in minLag..bestLag) {
            var corr = 0.0; var norm = 0.0
            for (i in 0 until frame.size - lag) {
                corr += frame[i] * frame[i + lag]
                norm += frame[i] * frame[i]
            }
            val score = if (norm > 0) corr / norm else 0.0
            if (score > bestCorr * 0.92) { bestLag = lag; break }
        }
        // Parabolic interpolation for cents accuracy.
        fun corrAt(lag: Int): Double {
            var c = 0.0; var n = 0.0
            for (i in 0 until frame.size - lag) {
                c += frame[i] * frame[i + lag]; n += frame[i] * frame[i]
            }
            return if (n > 0) c / n else 0.0
        }
        val a = corrAt(maxOf(minLag, bestLag - 1))
        val b = corrAt(bestLag)
        val c = corrAt(minOf(maxLag, bestLag + 1))
        val denom = a - 2 * b + c
        val shift = if (abs(denom) > 1e-9) 0.5 * (a - c) / denom else 0.0
        val hz = sampleRate / (bestLag + Dsp.fin(shift, 0.0).coerceIn(-1.0, 1.0))
        return if (hz.isFinite()) hz.coerceIn(30.0, 2000.0) else 0.0
    }

    fun hzToMidi(hz: Double): Double =
        69.0 + 12.0 * (ln(Dsp.fin(hz, 440.0).coerceIn(10.0, 20000.0) / 440.0) / ln(2.0))

    /** Scales pitch correction can snap to (generic names). */
    val CORRECTION_SCALES: List<String> = listOf(
        "Major", "Minor", "Harmonic Minor", "Dorian", "Phrygian",
        "Major Pentatonic", "Minor Pentatonic", "Chromatic"
    )

    fun scaleIntervals(scaleName: String, minor: Boolean): IntArray =
        when (scaleName) {
            "Major" -> intArrayOf(0, 2, 4, 5, 7, 9, 11)
            "Minor" -> intArrayOf(0, 2, 3, 5, 7, 8, 10)
            "Harmonic Minor" -> intArrayOf(0, 2, 3, 5, 7, 8, 11)
            "Dorian" -> intArrayOf(0, 2, 3, 5, 7, 9, 10)
            "Phrygian" -> intArrayOf(0, 1, 3, 5, 7, 8, 10)
            "Major Pentatonic" -> intArrayOf(0, 2, 4, 7, 9)
            "Minor Pentatonic" -> intArrayOf(0, 3, 5, 7, 10)
            "Chromatic" -> intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
            else -> if (minor) intArrayOf(0, 2, 3, 5, 7, 8, 10)
                else intArrayOf(0, 2, 4, 5, 7, 9, 11)
        }

    /** Nearest scale note (midi float) for a pitch, key root + scale. */
    fun nearestScaleMidi(
        midi: Double, rootPc: Int, minor: Boolean, scaleName: String = ""
    ): Double {
        val scale = scaleIntervals(scaleName, minor)
        val safeMidi = Dsp.fin(midi, 69.0).coerceIn(0.0, 127.0)
        var best = safeMidi.roundToInt().toDouble()
        var bestDist = Double.MAX_VALUE
        for (candidate in (safeMidi.roundToInt() - 6)..(safeMidi.roundToInt() + 6)) {
            val pc = ((candidate - rootPc) % 12 + 12) % 12
            if (pc in scale) {
                val dist = abs(candidate - safeMidi)
                if (dist < bestDist) { bestDist = dist; best = candidate.toDouble() }
            }
        }
        return best
    }

    /**
     * Pitch correction: analyse in frames, shift each frame toward the
     * nearest scale note by [strength]; [speed] 0 = smooth/natural
     * (correction eases), 1 = hard/robotic (instant). Formant keep is
     * approximated by granular shifting (formants move less than resample).
     * Returns corrected mono audio, same length.
     */
    @JvmOverloads
    fun pitchCorrect(
        inputIn: FloatArray, sampleRateIn: Int, rootPc: Int, minor: Boolean,
        strength: Float, speed: Float, scaleName: String = ""
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val strength = amt(strength, 0f); val speed = amt(speed, 0.5f)
        if (strength <= 0.001f || input.isEmpty()) return input.copyOf()
        val frameSize = 2048
        val hop = 512
        val out = FloatArray(input.size)
        val windowSum = FloatArray(input.size)
        var smoothedShift = 0.0
        val smoothCoeff = 1.0 - speed * 0.92
        var start = 0
        while (start < input.size) {
            val frame = FloatArray(frameSize)
            val copyLen = minOf(frameSize, input.size - start)
            System.arraycopy(input, start, frame, 0, copyLen)
            val hz = estimatePitchHz(frame, sampleRate)
            var shiftSemis = 0.0
            if (hz > 0) {
                val midi = hzToMidi(hz)
                val target = nearestScaleMidi(midi, rootPc, minor, scaleName)
                shiftSemis = ((target - midi) * strength).coerceIn(-24.0, 24.0)
            }
            smoothedShift += (shiftSemis - smoothedShift) * smoothCoeff
            val shifter = PitchShifter(smoothedShift, sampleRate)
            val shifted = FloatArray(frameSize)
            for (i in 0 until frameSize) shifted[i] = shifter.process(frame[i])
            for (i in 0 until copyLen) {
                val w = 0.5 - 0.5 * cos(2 * PI * i / frameSize)
                out[start + i] += (shifted[i] * w).toFloat()
                windowSum[start + i] += w.toFloat()
            }
            start += hop
        }
        for (i in out.indices) {
            if (windowSum[i] > 0.001f) out[i] /= windowSum[i]
            out[i] = Dsp.fin(out[i], 0f)
        }
        return out
    }

    // ---------- Vocal cleanup ----------

    /**
     * Cleanup rack on mono audio: hum notch (50+60 Hz), high-pass
     * de-plosive, noise gate, de-esser, breath reducer, click reducer.
     * Amounts 0..1; 0 = stage off.
     */
    fun vocalCleanup(
        inputIn: FloatArray, sampleRateIn: Int,
        gate: Float, deEss: Float, breath: Float, hum: Float, click: Float
    ): FloatArray {
        val sampleRate = rate(sampleRateIn)
        val gate = amt(gate, 0f); val deEss = amt(deEss, 0f)
        val breath = amt(breath, 0f); val hum = amt(hum, 0f)
        val click = amt(click, 0f)
        var x = clean(inputIn)
        if (hum > 0.001f) {
            for (freq in doubleArrayOf(50.0, 60.0, 100.0, 120.0)) {
                val notch = Biquad(sampleRate).apply { setNotch(freq, 22.0) }
                val wet = FloatArray(x.size) { notch.process(x[it]) }
                for (i in x.indices) x[i] = x[i] * (1 - hum) + wet[i] * hum
            }
        }
        // De-plosive high-pass always gentle.
        val hp = Biquad(sampleRate).apply { setHighpass(75.0) }
        for (i in x.indices) x[i] = hp.process(x[i])
        if (click > 0.001f) {
            // Mouth clicks: very short spikes far above local level.
            val out = x.copyOf()
            var local = 0f
            for (i in x.indices) {
                local += (abs(x[i]) - local) * 0.002f
                if (abs(x[i]) > local * 6f + 0.25f) {
                    out[i] = x[i] * (1f - click * 0.85f)
                }
            }
            x = out
        }
        if (gate > 0.001f || breath > 0.001f) {
            val threshold = 0.004f + gate * 0.05f
            val floorGain = 1f - maxOf(gate, breath * 0.7f) * 0.9f
            var env = 0f
            val attack = exp(-1.0 / (0.003 * sampleRate)).toFloat()
            val release = exp(-1.0 / (0.09 * sampleRate)).toFloat()
            for (i in x.indices) {
                val level = abs(x[i])
                env = if (level > env) {
                    attack * env + (1 - attack) * level
                } else {
                    release * env + (1 - release) * level
                }
                val gain = if (env >= threshold) 1f
                else floorGain + (1f - floorGain) * (env / threshold)
                x[i] *= gain
            }
        }
        if (deEss > 0.001f) {
            val band = Biquad(sampleRate).apply { setBandpass(6500.0, 1.1) }
            var env = 0f
            val coeff = exp(-1.0 / (0.004 * sampleRate)).toFloat()
            for (i in x.indices) {
                val sibilant = band.process(x[i])
                env = coeff * env + (1 - coeff) * abs(sibilant)
                val reduction = (env * 14f).coerceIn(0f, 1f) * deEss * 0.95f
                x[i] -= sibilant * reduction
            }
        }
        // Gentle ceiling so cleanup never clips.
        for (i in x.indices) {
            val v = Dsp.fin(x[i], 0f)
            x[i] = if (abs(v) > 0.95f) (0.95f * kotlin.math.tanh(v / 0.95f)).toFloat() else v
        }
        return x
    }

    /** EQ preset curves for vocals. Returns processed mono. */
    fun vocalEqPreset(inputIn: FloatArray, sampleRateIn: Int, preset: String): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val stages: List<Biquad> = when (preset) {
            "Bright Pop" -> listOf(
                Biquad(sampleRate).apply { setHighpass(90.0) },
                Biquad(sampleRate).apply { setPeaking(300.0, 0.9, -3.0) },
                Biquad(sampleRate).apply { setHighShelf(6000.0, 4.0) }
            )
            "Warm" -> listOf(
                Biquad(sampleRate).apply { setHighpass(70.0) },
                Biquad(sampleRate).apply { setLowShelf(200.0, 2.5) },
                Biquad(sampleRate).apply { setHighShelf(8000.0, -2.5) }
            )
            "Podcast-ish" -> listOf(
                Biquad(sampleRate).apply { setHighpass(80.0) },
                Biquad(sampleRate).apply { setPeaking(250.0, 1.0, -2.0) },
                Biquad(sampleRate).apply { setPeaking(3500.0, 0.8, 2.5) },
                Biquad(sampleRate).apply { setHighShelf(10000.0, 1.5) }
            )
            else -> listOf( // Clean Vocal
                Biquad(sampleRate).apply { setHighpass(85.0) },
                Biquad(sampleRate).apply { setPeaking(300.0, 0.9, -2.5) },
                Biquad(sampleRate).apply { setPeaking(4500.0, 0.8, 1.5) }
            )
        }
        val out = input.copyOf()
        for (stage in stages) for (i in out.indices) out[i] = stage.process(out[i])
        return out
    }

    fun normalize(inputIn: FloatArray, ceilingIn: Float = 0.95f): FloatArray {
        val input = clean(inputIn)
        val ceiling = Dsp.fin(ceilingIn, 0.95f).coerceIn(0.01f, 1f)
        val peak = input.maxOfOrNull { abs(it) } ?: 0f
        if (peak <= 0.0001f) return input.copyOf()
        val gain = ceiling / peak
        return FloatArray(input.size) { Dsp.fin(input[it] * gain, 0f) }
    }

    // ---------- Vocoder (true filterbank) ----------

    /**
     * 16-band filterbank vocoder: voice (modulator) shapes a saw+noise
     * carrier at [carrierHz]. Sibilance path keeps consonants.
     */
    fun vocoder(
        voiceIn: FloatArray, sampleRateIn: Int, carrierHzIn: Double = 110.0
    ): FloatArray {
        val voice = clean(voiceIn); val sampleRate = rate(sampleRateIn)
        val carrierHz = Dsp.fin(carrierHzIn, 110.0).coerceIn(30.0, 1000.0)
        val bands = 16
        val out = FloatArray(voice.size)
        var phase = 0.0
        var noiseState = 987654321
        fun noise(): Float {
            noiseState = noiseState * 1664525 + 1013904223
            return ((noiseState ushr 9) / 8388608f) - 1f
        }
        val carrier = FloatArray(voice.size)
        for (i in voice.indices) {
            phase += carrierHz / sampleRate
            if (phase >= 1.0) phase -= 1.0
            carrier[i] = ((2.0 * phase - 1.0) * 0.8 + noise() * 0.12).toFloat()
        }
        for (band in 0 until bands) {
            val freq = 180.0 * Math.pow(1.32, band.toDouble())
            if (freq > 9000) break
            val analysis = Biquad(sampleRate).apply { setBandpass(freq, 2.2) }
            val synthesis = Biquad(sampleRate).apply { setBandpass(freq, 2.2) }
            var env = 0f
            val coeff = exp(-1.0 / (0.008 * sampleRate)).toFloat()
            for (i in voice.indices) {
                val a = analysis.process(voice[i])
                env = coeff * env + (1 - coeff) * abs(a)
                out[i] += synthesis.process(carrier[i]) * env * 3.2f
            }
        }
        // Sibilance bypass: high-passed voice at low level.
        val hp = Biquad(sampleRate).apply { setHighpass(6500.0) }
        for (i in voice.indices) out[i] += hp.process(voice[i]) * 0.35f
        for (i in out.indices) out[i] = Dsp.fin(out[i], 0f)
        val peak = out.maxOfOrNull { abs(it) } ?: 1f
        if (peak > 0.95f) for (i in out.indices) out[i] *= 0.95f / peak
        return out
    }

    // ---------- Time-stretch keeping pitch (granular OLA) ----------

    /** Stretch mono audio by [ratio] (2 = twice as long), pitch kept. */
    fun timeStretch(inputIn: FloatArray, ratioIn: Double): FloatArray {
        val input = clean(inputIn)
        val ratio = Dsp.fin(ratioIn, 1.0).coerceIn(0.25, 4.0)
        if (input.isEmpty() || abs(ratio - 1.0) < 0.01) return input.copyOf()
        val grain = 2048
        val hopOut = 512
        val hopIn = hopOut / ratio
        val outLen = (input.size * ratio).toInt() + grain
        val out = FloatArray(outLen)
        val windowSum = FloatArray(outLen)
        var inPos = 0.0
        var outPos = 0
        while (outPos + grain < outLen && inPos.toInt() + grain < input.size + grain) {
            val src = inPos.toInt()
            for (i in 0 until grain) {
                val srcIdx = src + i
                if (srcIdx in input.indices && outPos + i < outLen) {
                    val w = 0.5 - 0.5 * cos(2 * PI * i / grain)
                    out[outPos + i] += (input[srcIdx] * w).toFloat()
                    windowSum[outPos + i] += w.toFloat()
                }
            }
            inPos += hopIn
            outPos += hopOut
            if (src >= input.size) break
        }
        val result = FloatArray(minOf(outLen, (input.size * ratio).toInt() + hopOut))
        for (i in result.indices) {
            result[i] = Dsp.fin(
                if (windowSum[i] > 0.001f) out[i] / windowSum[i] else 0f, 0f)
        }
        return result
    }

    /** Slice points by detected hits (transients), in samples. */
    fun sliceByHits(monoIn: FloatArray, sampleRateIn: Int, maxSlicesIn: Int = 16): List<Int> {
        val mono = clean(monoIn); val sampleRate = rate(sampleRateIn)
        val maxSlices = maxSlicesIn.coerceIn(1, 256)
        val points = mutableListOf(0)
        val hop = maxOf(1, sampleRate / 100)
        var prevEnergy = 0.0
        var lastPoint = -sampleRate / 8
        var i = 0
        while (i + hop < mono.size && points.size < maxSlices) {
            var energy = 0.0
            for (j in i until i + hop) energy += mono[j] * mono[j]
            energy /= hop
            if (energy > prevEnergy * 4.0 + 0.002 && i - lastPoint > sampleRate / 10) {
                points.add(i)
                lastPoint = i
            }
            prevEnergy = prevEnergy * 0.7 + energy * 0.3
            i += hop
        }
        return points
    }

    // ---------- Mastering ----------

    data class MasterResult(val audio: FloatArray, val peakDb: Double, val rmsDb: Double)

    /**
     * Mastering presets on interleaved stereo: EQ tilt + compression +
     * limiter + optional normalize/fade-out. Plain loudness readout.
     */
    fun master(
        stereo: FloatArray, sampleRateIn: Int, preset: String,
        normalize: Boolean, fadeOut: Boolean
    ): MasterResult {
        val sampleRate = rate(sampleRateIn)
        val out = clean(stereo)
        val (compRatio, threshold, makeup, ceiling) = when (preset) {
            "Club Loud" -> listOf(3.0, -14.0, 4.0, 0.97)
            "Raw Demo" -> listOf(2.0, -12.0, 0.0, 0.95)
            else -> listOf(2.5, -13.0, 2.5, 0.95) // Streaming
        }
        val comp = Compressor(sampleRate).apply {
            ratio = compRatio; thresholdDb = threshold; makeupDb = makeup
            attackMs = 1.0; releaseMs = 110.0
        }
        comp.process(out, 0, out.size / 2)
        if (normalize) {
            val peak = out.maxOfOrNull { abs(it) } ?: 0f
            if (peak > 0.001f) {
                val gain = (ceiling / peak).toFloat()
                for (j in out.indices) out[j] *= gain
            }
        }
        val limiter = Limiter(sampleRate).apply { this.ceiling = ceiling.toFloat() }
        limiter.process(out, 0, out.size / 2)
        if (normalize) {
            val peakAfter = out.maxOfOrNull { abs(it) } ?: 0f
            if (peakAfter > 0.001f && peakAfter < ceiling) {
                val gain = (ceiling / peakAfter).toFloat()
                for (j in out.indices) out[j] *= gain
            }
        }
        if (fadeOut && out.size > sampleRate) {
            val fade = sampleRate * 2
            for (j in 0 until minOf(fade, out.size)) {
                val idx = out.size - 1 - j
                out[idx] *= (j.toFloat() / fade)
            }
        }
        for (i in out.indices) out[i] = Dsp.fin(out[i], 0f)
        val peak = out.maxOfOrNull { abs(it) } ?: 0f
        var sum = 0.0
        for (v in out) sum += v * v
        val rms = sqrt(sum / maxOf(1, out.size))
        fun db(x: Double) = if (x > 0 && x.isFinite())
            (20.0 * (ln(x) / ln(10.0))).coerceIn(-90.0, 12.0) else -90.0
        return MasterResult(out, db(peak.toDouble()), db(rms))
    }

    // ---------- Groove / pattern tools ----------

    /**
     * Apply swing + humanize to a pattern's notes in place (deterministic
     * seed so exports match). Swing delays odd 16ths; humanize adds small
     * timing/velocity variation. Returns notes moved.
     */
    fun applyGroove(pattern: Pattern, swingIn: Float, humanizeIn: Float, seed: Int = 42): Int {
        val swing = Dsp.fin(swingIn, 0f).coerceIn(0f, 0.6f)
        val humanize = amt(humanizeIn, 0f)
        var state = seed * 2654435761L
        fun rnd(): Double {
            state = state * 6364136223846793005L + 1442695040888963407L
            return ((state ushr 33) % 10000) / 10000.0
        }
        var moved = 0
        for (channel in pattern.channels) {
            for (note in channel.notes) {
                if (!note.startStep.isFinite()) note.startStep = 0.0
                if (!note.velocity.isFinite()) note.velocity = 0.9f
                val whole = floor(note.startStep).toInt()
                var start = note.startStep
                if (whole % 2 == 1) start += swing
                if (humanize > 0.001f) {
                    start += (rnd() - 0.5) * 0.24 * humanize
                    note.velocity = (note.velocity *
                        (1.0 + (rnd() - 0.5) * 0.5 * humanize)).toFloat()
                        .coerceIn(0.05f, 1.5f)
                }
                if (start != note.startStep) moved++
                note.startStep = Dsp.fin(start, 0.0)
                    .coerceIn(0.0, GridLength.MAX_STEPS.toDouble())
            }
        }
        return moved
    }

    /** Add a drum fill: fast hits on a channel over the last bar. */
    fun addFill(pattern: Pattern, channelIndex: Int, density: Int = 2): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val length = pattern.lengthSteps.coerceIn(1, GridLength.MAX_STEPS)
        val startStep = maxOf(0, length - 16)
        var added = 0
        var step = startStep.toDouble()
        while (step < length) {
            channel.notes.removeAll { floor(it.startStep).toInt() == floor(step).toInt() &&
                it.midi == channel.instrument.defaultMidi }
            channel.notes.add(
                NoteEvent(step, 0.5, channel.instrument.defaultMidi,
                    0.55f + 0.45f * ((step - startStep) / 16.0).toFloat())
            )
            added++
            step += 1.0 / density.coerceIn(1, 4)
        }
        return added
    }

    /** Turn one block into a roll of [hits] fast repeats. */
    fun makeRoll(pattern: Pattern, channelIndex: Int, step: Int, hits: Int): Int {
        if (step !in 0 until GridLength.MAX_STEPS) return 0
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val original = channel.notes.firstOrNull {
            floor(it.startStep).toInt() == step
        } ?: return 0
        channel.notes.remove(original)
        val n = hits.coerceIn(2, 8)
        for (i in 0 until n) {
            val copy = original.copy()
            copy.startStep = step + i.toDouble() / n
            copy.lengthSteps = 1.0 / n
            copy.velocity = Dsp.fin(original.velocity, 0.9f)
                .coerceIn(0f, 1.5f) * (0.7f + 0.3f * i / n)
            channel.notes.add(copy)
        }
        return n
    }

    /** Chord stamp: write a chord (intervals) at a step. */
    fun chordStamp(
        pattern: Pattern, channelIndex: Int, step: Int, rootMidi: Int,
        intervals: List<Int>, velocity: Float = 0.85f
    ): Int {
        if (step !in 0 until GridLength.MAX_STEPS) return 0
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        var written = 0
        for (interval in intervals.take(64)) {
            val midi = (rootMidi.toLong() + interval).coerceIn(0L, 127L).toInt()
            channel.notes.removeAll {
                it.midi == midi && floor(it.startStep).toInt() == step
            }
            channel.notes.add(
                NoteEvent(step.toDouble(), channel.instrument.defaultLengthSteps,
                    midi, Dsp.fin(velocity, 0.85f).coerceIn(0.05f, 1.5f))
            )
            written++
        }
        return written
    }

    val CHORDS: Map<String, List<Int>> = linkedMapOf(
        "Minor (dark)" to listOf(0, 3, 7),
        "Major" to listOf(0, 4, 7),
        "Power chord" to listOf(0, 7, 12),
        "Minor 7" to listOf(0, 3, 7, 10),
        "Diminished (horror)" to listOf(0, 3, 6),
        "Suspended" to listOf(0, 5, 7),
        "Octave stack" to listOf(0, 12, 24)
    )

    /** Arpeggiator: turn held chord notes into a pattern of single notes. */
    fun arpeggiate(
        pattern: Pattern, channelIndex: Int, chordMidis: List<Int>,
        mode: String = "Up", rateSteps: Double = 1.0, octaves: Int = 1
    ): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        if (chordMidis.isEmpty()) return 0
        val rate = Dsp.fin(rateSteps, 1.0).coerceIn(0.25, 16.0)
        val length = pattern.lengthSteps.coerceIn(1, GridLength.MAX_STEPS)
        val notes = mutableListOf<Int>()
        for (oct in 0 until octaves.coerceIn(1, 3)) {
            for (midi in chordMidis.take(64).sorted())
                notes.add((midi.toLong() + oct * 12L).coerceIn(0L, 127L).toInt())
        }
        val sequence = when (mode) {
            "Down" -> notes.reversed()
            "Up-Down" -> notes + notes.reversed().drop(1).dropLast(1)
            "Random" -> notes.shuffled(kotlin.random.Random(7))
            else -> notes
        }
        var written = 0
        var step = 0.0
        var index = 0
        while (step < length && written < 8192) {
            val midi = sequence[index % sequence.size].coerceIn(0, 127)
            channel.notes.add(NoteEvent(step, rate, midi, 0.85f))
            written++
            step += rate
            index++
        }
        return written
    }

    /** Velocity paint: set velocities across a step range (ramp or flat). */
    fun velocityPaint(
        pattern: Pattern, channelIndex: Int, fromStep: Int, toStep: Int,
        fromVel: Float, toVel: Float
    ): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val from = fromStep.coerceIn(0, GridLength.MAX_STEPS)
        val to = toStep.coerceIn(0, GridLength.MAX_STEPS)
        val fv = Dsp.fin(fromVel, 0.9f).coerceIn(0.05f, 1.5f)
        val tv = Dsp.fin(toVel, 0.9f).coerceIn(0.05f, 1.5f)
        var painted = 0
        for (note in channel.notes) {
            if (!note.startStep.isFinite()) continue
            val step = floor(note.startStep).toInt()
            if (step in from..to) {
                val t = if (to > from) {
                    (step - from).toDouble() / (to - from)
                } else 0.0
                note.velocity = (fv + (tv - fv) * t).toFloat()
                    .coerceIn(0.05f, 1.5f)
                painted++
            }
        }
        return painted
    }
}
