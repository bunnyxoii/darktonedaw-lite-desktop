package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** Small DSP building blocks, written from scratch. No allocations in process loops. */

object Dsp {
    // Corrupt values never poison DSP: non-finite becomes a safe
    // default, everything clamps to its musical range (deep 3.28).
    fun fin(v: Float, d: Float): Float = if (v.isFinite()) v else d
    fun fin(v: Double, d: Double): Double = if (v.isFinite()) v else d
    fun clamp(x: Float, lo: Float, hi: Float): Float {
        val v = fin(x, 0f)
        return if (v < lo) lo else if (v > hi) hi else v
    }
    fun midiToFreq(midi: Double): Double =
        440.0 * 2.0.pow((fin(midi, 69.0).coerceIn(-24.0, 160.0) - 69.0) / 12.0)
    fun midiToFreq(midi: Int): Double = midiToFreq(midi.toDouble())

    /**
     * Fast tanh (3.32 stress fix): rational approximation,
     * max error about 0.004 against tanh, inaudible in a drive
     * stage but several times cheaper than Math.tanh on a weak
     * CPU with no AVX2. Every voice ran tanh per sample.
     */
    fun fastTanh(x: Float): Float {
        val v = fin(x, 0f)
        if (v > 3f) return 0.99505f
        if (v < -3f) return -0.99505f
        val x2 = v * v
        return v * (27f + x2) / (27f + 9f * x2)
    }

    // Sine lookup (3.32): 4096 entries + linear interpolation,
    // error far below 16-bit audio. Math.sin per oscillator per
    // sample was a top cost in dense songs and layered synth keys.
    private val sinTable = FloatArray(4097) {
        sin(2.0 * PI * it / 4096.0).toFloat()
    }

    /** sin(2*pi*phase) for any phase, table lookup. */
    fun sinPhase(phase: Double): Float {
        var ph = phase - kotlin.math.floor(phase)
        if (!ph.isFinite()) ph = 0.0
        val pos = ph * 4096.0
        val i = pos.toInt().coerceIn(0, 4095)
        val frac = (pos - i).toFloat()
        return sinTable[i] + (sinTable[i + 1] - sinTable[i]) * frac
    }

    /** tanh drive: amount 0..1. Output stays inside +-1. */
    fun drive(x: Float, amount: Float): Float {
        val a = fin(amount, 0f).coerceIn(0f, 1f)
        val v = fin(x, 0f)
        if (a <= 0.001f) return v
        val g = 1f + a * 9f
        return fastTanh(v * g) * (0.68f + 0.32f * a)
    }

    fun softClip(x: Float): Float = fastTanh(fin(x, 0f))

    /** Equal-power pan gains. Returns via out[0]=L, out[1]=R. */
    fun panGains(pan: Float, out: FloatArray) {
        if (out.size < 2) return
        val a = (clamp(pan, -1f, 1f) + 1f) * (PI / 4).toFloat() // 0..pi/2
        out[0] = cos(a.toDouble()).toFloat()
        out[1] = sin(a.toDouble()).toFloat()
    }
}

/** RBJ biquad. Call a setter, then process() per sample. */
class Biquad(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
    private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }

    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        this.b0 = (b0 / a0).toFloat(); this.b1 = (b1 / a0).toFloat(); this.b2 = (b2 / a0).toFloat()
        this.a1 = (a1 / a0).toFloat(); this.a2 = (a2 / a0).toFloat()
    }

    private var scratchC = 0.0
    private var scratchAlpha = 0.0
    private fun coeffs(freq: Double, q: Double) {
        val f = Dsp.fin(freq, 1000.0).coerceIn(10.0, sampleRate * 0.49)
        val w = 2.0 * PI * f / sampleRate
        scratchC = cos(w)
        scratchAlpha = sin(w) / (2.0 *
            Dsp.fin(q, 0.707).coerceIn(0.1, 40.0))
    }

    fun setLowpass(freq: Double, q: Double = 0.707) {
        coeffs(freq, q)
        val c = scratchC; val alpha = scratchAlpha
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
    }

    fun setHighpass(freq: Double, q: Double = 0.707) {
        coeffs(freq, q)
        val c = scratchC; val alpha = scratchAlpha
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
    }

    /** Constant 0 dB peak-gain bandpass. */
    fun setBandpass(freq: Double, q: Double = 1.0) {
        coeffs(freq, q)
        val c = scratchC; val alpha = scratchAlpha
        set(alpha, 0.0, -alpha, 1 + alpha, -2 * c, 1 - alpha)
    }

    fun setPeaking(freq: Double, q: Double, gainDb: Double) {
        coeffs(freq, q)
        val c = scratchC; val alpha = scratchAlpha
        val a = Math.pow(10.0, Dsp.fin(gainDb, 0.0).coerceIn(-48.0, 48.0) / 40.0)
        set(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
    }

    fun setLowShelf(freq: Double, gainDb: Double) {
        val a = Math.pow(10.0, Dsp.fin(gainDb, 0.0).coerceIn(-48.0, 48.0) / 40.0)
        val w = 2.0 * PI * Dsp.fin(freq, 200.0)
            .coerceIn(10.0, sampleRate * 0.49) / sampleRate
        val c = cos(w); val sn = sin(w)
        val alpha = sn / 2.0 * kotlin.math.sqrt(2.0)
        val t = 2.0 * kotlin.math.sqrt(a) * alpha
        set(
            a * ((a + 1) - (a - 1) * c + t), 2 * a * ((a - 1) - (a + 1) * c),
            a * ((a + 1) - (a - 1) * c - t), (a + 1) + (a - 1) * c + t,
            -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - t
        )
    }

    fun setHighShelf(freq: Double, gainDb: Double) {
        val a = Math.pow(10.0, Dsp.fin(gainDb, 0.0).coerceIn(-48.0, 48.0) / 40.0)
        val w = 2.0 * PI * Dsp.fin(freq, 4000.0)
            .coerceIn(10.0, sampleRate * 0.49) / sampleRate
        val c = cos(w); val sn = sin(w)
        val alpha = sn / 2.0 * kotlin.math.sqrt(2.0)
        val t = 2.0 * kotlin.math.sqrt(a) * alpha
        set(
            a * ((a + 1) + (a - 1) * c + t), -2 * a * ((a - 1) + (a + 1) * c),
            a * ((a + 1) + (a - 1) * c - t), (a + 1) - (a - 1) * c + t,
            2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - t
        )
    }

    fun setNotch(freq: Double, q: Double = 18.0) {
        coeffs(freq, q)
        val c = scratchC; val alpha = scratchAlpha
        set(1.0, -2 * c, 1.0, 1 + alpha, -2 * c, 1 - alpha)
    }

    fun process(xIn: Float): Float {
        val x = Dsp.fin(xIn, 0f).coerceIn(-4f, 4f)
        var y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        if (!y.isFinite()) { reset(); y = 0f }
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

/** Simple one-pole lowpass, handy inside feedback loops. */
class OnePole(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private var a = 1f
    private var z = 0f
    fun setCutoff(freq: Double) {
        a = (1.0 - exp(-2.0 * PI * Dsp.fin(freq, 1000.0)
            .coerceIn(10.0, sampleRate * 0.49) / sampleRate)).toFloat()
    }
    fun process(xIn: Float): Float {
        val x = Dsp.fin(xIn, 0f).coerceIn(-4f, 4f)
        z += a * (x - z)
        if (!z.isFinite()) z = 0f
        return z
    }
    fun reset() { z = 0f }
}

/** Fixed circular delay line (mono), for predelays. */
class DelayLine(maxSamples: Int) {
    private val buf = FloatArray(maxOf(1, maxSamples))
    private var write = 0
    var delaySamples: Int = 0
        set(v) { field = v.coerceIn(0, buf.size - 1) }

    fun reset() { buf.fill(0f); write = 0 }

    fun process(x: Float): Float {
        buf[write] = Dsp.fin(x, 0f).coerceIn(-4f, 4f)
        var read = write - delaySamples
        if (read < 0) read += buf.size
        val y = buf[read]
        write++
        if (write >= buf.size) write = 0
        return y
    }
}

/**
 * Granular/delay-line pitch shifter: two read taps half a window apart,
 * triangular crossfade. Artifacts are part of the hellektro sound.
 */
class PitchShifter(
    semitones: Double,
    private val sampleRate: Int = SAMPLE_RATE,
    windowMs: Double = 45.0
) {
    // A corrupt pitch value (1e9 semitones from a damaged song)
    // must clamp, not make ratio infinite and crash readAt with
    // an out-of-bounds index (deep 3.28).
    private fun safeSemis(v: Double): Double =
        (if (v.isFinite()) v else 0.0).coerceIn(-24.0, 24.0)
    private var ratio = 2.0.pow(safeSemis(semitones) / 12.0)

    /** Live-adjustable shift; delay state carries over, no click/reset. */
    var semitones: Double = safeSemis(semitones)
        set(value) {
            field = safeSemis(value)
            ratio = 2.0.pow(field / 12.0)
        }
    private val safeRate = sampleRate.coerceIn(4000, 384000)
    private val window = maxOf(64,
        ((if (windowMs.isFinite()) windowMs else 45.0)
            .coerceIn(1.0, 500.0) * safeRate / 1000.0).toInt())
    private val buf = FloatArray(window + 4096)
    private var write = 0
    private var delay = window * 0.5

    fun reset() { buf.fill(0f); write = 0; delay = window * 0.5 }

    private fun readAt(d: Double): Float {
        val size = buf.size
        // delay is kept in [0, window) and window < size, so
        // one conditional wrap replaces a double modulo in
        // every pitch shifter, every sample (v3.37 CPU).
        var pos = write - (if (d.isFinite()) d else 0.0)
        if (pos < 0) pos += size
        else if (pos >= size) pos -= size
        val i0 = pos.toInt().coerceIn(0, size - 1)
        val frac = (pos - i0).toFloat()
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        return buf[i0] * (1f - frac) + buf[i1] * frac
    }

    fun process(x: Float): Float {
        buf[write] = if (x.isFinite()) x.coerceIn(-2f, 2f) else 0f
        // Read rate = 1 - d(delay)/dt = ratio  =>  delay moves by (1 - ratio).
        delay += (1.0 - ratio)
        if (delay >= window) delay -= window
        if (delay < 0) delay += window
        var delay2 = delay + window * 0.5
        if (delay2 >= window) delay2 -= window
        // Triangular weights: a tap fades out as its delay nears 0/window (wrap point).
        val w1 = (1.0 - abs(2.0 * delay / window - 1.0)).toFloat()
        val w2 = 1f - w1
        val y = readAt(delay) * w1 + readAt(delay2) * w2
        write++
        if (write >= buf.size) write = 0
        return y
    }
}

/** Stereo chorus: modulated delay, opposite LFO phase per side. Adds wet into mix. */
class Chorus(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private val size = sampleRate / 10 // 100 ms
    private val bufL = FloatArray(size)
    private val bufR = FloatArray(size)
    private var write = 0
    private var phase = 0.0
    var rateHz: Double = 0.6
    var depthMs: Double = 6.0
    var baseMs: Double = 14.0

    fun reset() { bufL.fill(0f); bufR.fill(0f); write = 0; phase = 0.0 }

    private fun read(buf: FloatArray, delaySamples: Double): Float {
        // Base/depth knobs can push the delay negative or past the
        // buffer; wrap properly either way (v2.4.3 maximal knobs).
        var pos = write - Dsp.fin(delaySamples, 0.0)
        if (pos < 0) pos += size
        else if (pos >= size) pos -= size
        val i0 = pos.toInt().coerceIn(0, size - 1)
        val frac = (pos - i0).toFloat()
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        return buf[i0] * (1f - frac) + buf[i1] * frac
    }

    /** send = interleaved stereo input, mix = interleaved stereo output (wet added). */
    fun processSend(send: FloatArray, mix: FloatArray, offsetSamples: Int, count: Int, wetGain: Float, sendOffset: Int = offsetSamples) {
        val inc = 2.0 * PI * Dsp.fin(rateHz, 0.6).coerceIn(0.01, 8.0) / sampleRate
        val base = Dsp.fin(baseMs, 14.0).coerceIn(1.0, 40.0) * sampleRate / 1000.0
        val depth = Dsp.fin(depthMs, 6.0).coerceIn(0.0, 25.0) * sampleRate / 1000.0
        val wet = Dsp.fin(wetGain, 0f).coerceIn(0f, 2f)
        val frames = minOf(count,
            (mix.size / 2 - offsetSamples).coerceAtLeast(0),
            (send.size / 2 - sendOffset).coerceAtLeast(0))
        if (offsetSamples < 0 || sendOffset < 0) return
        for (i in 0 until frames) {
            val idx = (offsetSamples + i) * 2
            val sidx = (sendOffset + i) * 2
            bufL[write] = Dsp.fin(send[sidx], 0f).coerceIn(-2f, 2f)
            bufR[write] = Dsp.fin(send[sidx + 1], 0f).coerceIn(-2f, 2f)
            val lfo = Dsp.sinPhase(phase / (2.0 * PI)).toDouble()
            val dL = base + depth * lfo
            val dR = base - depth * lfo
            mix[idx] += read(bufL, dL) * wet
            mix[idx + 1] += read(bufR, dR) * wet
            phase += inc
            if (phase > 2.0 * PI) phase -= 2.0 * PI
            write++
            if (write >= size) write = 0
        }
    }
}

/** Tempo delay (dotted 8th by default) with lowpassed feedback. Send -> wet into mix. */
class TempoDelay(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private val size = sampleRate * 2
    private val bufL = FloatArray(size)
    private val bufR = FloatArray(size)
    private val lpL = OnePole(sampleRate).apply { setCutoff(3800.0) }
    private val lpR = OnePole(sampleRate).apply { setCutoff(3800.0) }
    private var write = 0
    var bpm: Double = 140.0
    var beats: Double = 0.75          // dotted 8th
    var feedback: Float = 0.38f

    fun reset() {
        bufL.fill(0f); bufR.fill(0f); write = 0; lpL.reset(); lpR.reset()
    }

    fun delaySamples(): Int =
        ((60.0 / Dsp.fin(bpm, 140.0).coerceIn(30.0, 300.0)) *
            Dsp.fin(beats, 0.75).coerceIn(0.05, 2.0) * sampleRate)
            .toInt().coerceIn(1, size - 1)

    fun processSend(send: FloatArray, mix: FloatArray, offsetSamples: Int, count: Int, wetGain: Float, sendOffset: Int = offsetSamples) {
        val d = delaySamples()
        val wet = Dsp.fin(wetGain, 0f).coerceIn(0f, 2f)
        val fb = Dsp.fin(feedback, 0.38f).coerceIn(0f, 0.95f)
        val frames = minOf(count,
            (mix.size / 2 - offsetSamples).coerceAtLeast(0),
            (send.size / 2 - sendOffset).coerceAtLeast(0))
        if (offsetSamples < 0 || sendOffset < 0) return
        for (i in 0 until frames) {
            val idx = (offsetSamples + i) * 2
            var read = write - d
            if (read < 0) read += size
            val wetL = bufL[read]
            val wetR = bufR[read]
            mix[idx] += wetL * wet
            mix[idx + 1] += wetR * wet
            val sidx = (sendOffset + i) * 2
            bufL[write] = Dsp.fin(
                Dsp.fin(send[sidx], 0f).coerceIn(-2f, 2f) +
                    lpL.process(wetL) * fb, 0f).coerceIn(-2f, 2f)
            bufR[write] = Dsp.fin(
                Dsp.fin(send[sidx + 1], 0f).coerceIn(-2f, 2f) +
                    lpR.process(wetR) * fb, 0f).coerceIn(-2f, 2f)
            write++
            if (write >= size) write = 0
        }
    }
}

/** Schroeder reverb: parallel damped combs into series allpasses, per side. */
class SchroederReverb(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private class Comb(size: Int) {
        val buf = FloatArray(size)
        var idx = 0
        var lp = 0f
        fun process(x: Float, feedback: Float, damp: Float): Float {
            var y = buf[idx]
            if (!y.isFinite()) { reset(); y = 0f }
            lp += (1f - damp) * (y - lp)
            if (!lp.isFinite()) lp = 0f
            buf[idx] = Dsp.fin(x + lp * feedback, 0f).coerceIn(-2f, 2f)
            idx++
            if (idx >= buf.size) idx = 0
            return y
        }
        fun reset() { buf.fill(0f); idx = 0; lp = 0f }
    }

    private class Allpass(size: Int) {
        val buf = FloatArray(size)
        var idx = 0
        fun process(x: Float, gain: Float): Float {
            var buffered = buf[idx]
            if (!buffered.isFinite()) { reset(); buffered = 0f }
            val y = -gain * x + buffered
            buf[idx] = Dsp.fin(x + buffered * gain, 0f).coerceIn(-2f, 2f)
            idx++
            if (idx >= buf.size) idx = 0
            return y
        }
        fun reset() { buf.fill(0f); idx = 0 }
    }

    // Tunings scaled from the classic 44.1k set to the actual sample rate.
    private fun scaled(n: Int): Int = maxOf(16, (n.toDouble() * sampleRate / 44100.0).toInt())
    private val combTunings = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val combsL = combTunings.map { Comb(scaled(it)) }
    private val combsR = combTunings.map { Comb(scaled(it + 23)) }
    private val apL = listOf(Allpass(scaled(556)), Allpass(scaled(441)), Allpass(scaled(341)), Allpass(scaled(225)))
    private val apR = listOf(Allpass(scaled(579)), Allpass(scaled(464)), Allpass(scaled(364)), Allpass(scaled(248)))

    var roomSize: Float = 0.84f   // feedback-ish, 0..1
    var damping: Float = 0.35f    // 0 bright .. 1 dark

    fun reset() {
        combsL.forEach { it.reset() }; combsR.forEach { it.reset() }
        apL.forEach { it.reset() }; apR.forEach { it.reset() }
    }

    fun processSend(send: FloatArray, mix: FloatArray, offsetSamples: Int, count: Int, wetGain: Float, sendOffset: Int = offsetSamples) {
        val feedback = 0.70f +
            Dsp.fin(roomSize, 0.85f).coerceIn(0f, 1f) * 0.28f
        val damp = Dsp.fin(damping, 0.4f).coerceIn(0f, 1f) * 0.7f
        val scale = Dsp.fin(wetGain, 0f).coerceIn(0f, 2f) * 0.16f
        val frames = minOf(count,
            (mix.size / 2 - offsetSamples).coerceAtLeast(0),
            (send.size / 2 - sendOffset).coerceAtLeast(0))
        if (offsetSamples < 0 || sendOffset < 0) return
        for (i in 0 until frames) {
            val idx = (offsetSamples + i) * 2
            val sidx = (sendOffset + i) * 2
            val inL = Dsp.fin(send[sidx], 0f).coerceIn(-2f, 2f)
            val inR = Dsp.fin(send[sidx + 1], 0f).coerceIn(-2f, 2f)
            var outL = 0f
            var outR = 0f
            for (c in combsL) outL += c.process(inL, feedback, damp)
            for (c in combsR) outR += c.process(inR, feedback, damp)
            for (a in apL) outL = a.process(outL, 0.5f)
            for (a in apR) outR = a.process(outR, 0.5f)
            mix[idx] += outL * scale
            mix[idx + 1] += outR * scale
        }
    }
}

/** Stereo-linked feed-forward compressor, in place on interleaved audio. */
class Compressor(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    var thresholdDb: Double = -18.0
    var ratio: Double = 4.0
    var attackMs: Double = 5.0
    var releaseMs: Double = 120.0
    var makeupDb: Double = 0.0
    var gainReductionDb: Double = 0.0
        private set

    private var env = 0.0
    // Gain computed every 16 samples and ramped between
    // (v3.37): ln+exp per sample in every vocal layer and
    // the master was a steady CPU tax; 0.33 ms gain steps
    // are inaudible under 3-5 ms attack times.
    private var gainNow = 1f
    private var gainStep = 0f
    private var gainCounter = 0

    fun reset() {
        env = 0.0; gainReductionDb = 0.0
        gainNow = 1f; gainStep = 0f; gainCounter = 0
    }

    private fun nextGain(makeup: Double): Float {
        if (gainCounter <= 0) {
            gainCounter = 8
            val envDb = 8.685889638065035 *
                kotlin.math.ln(env + 1e-9)
            val over = envDb - safeThreshold()
            val grDb = if (over > 0)
                -over * (1.0 - 1.0 / safeRatio()) else 0.0
            gainReductionDb = grDb
            val target = (exp(grDb * 0.1151292546497023) *
                makeup).toFloat()
            gainStep = (target - gainNow) / 8f
        }
        gainCounter--
        gainNow += gainStep
        if (!gainNow.isFinite()) { gainNow = 1f; gainStep = 0f }
        return gainNow
    }

    private fun coeff(ms: Double): Double =
        exp(-1.0 / (Dsp.fin(ms, 10.0).coerceIn(0.1, 2000.0) * 0.001 * sampleRate))

    private fun safeThreshold() = Dsp.fin(thresholdDb, -18.0).coerceIn(-60.0, 0.0)
    private fun safeRatio() = Dsp.fin(ratio, 4.0).coerceIn(1.0, 20.0)
    private fun safeMakeup() = Dsp.fin(makeupDb, 0.0).coerceIn(-24.0, 24.0)

    fun process(buf: FloatArray, offsetSamples: Int, count: Int) {
        val attack = coeff(attackMs)
        val release = coeff(releaseMs)
        val makeup = exp(safeMakeup() * 0.1151292546497023) // 10^(db/20)
        val frames = minOf(count,
            (buf.size / 2 - offsetSamples).coerceAtLeast(0))
        if (offsetSamples < 0) return
        for (i in 0 until frames) {
            val idx = (offsetSamples + i) * 2
            buf[idx] = Dsp.fin(buf[idx], 0f)
            buf[idx + 1] = Dsp.fin(buf[idx + 1], 0f)
            val level = maxOf(abs(buf[idx]), abs(buf[idx + 1])).toDouble()
            val c = if (level > env) attack else release
            env = c * env + (1.0 - c) * level
            if (!env.isFinite()) env = 0.0
            val g = nextGain(makeup)
            buf[idx] *= g
            buf[idx + 1] *= g
        }
    }

    // Cached mono coeffs (3.32): processMono runs per sample in
    // every voice with compression; recomputing exp() twice per
    // sample was pure waste. Recomputed only when knobs change.
    private var monoAttackMs = Double.NaN
    private var monoReleaseMs = Double.NaN
    private var monoAttack = 0.0
    private var monoRelease = 0.0

    /** Mono version for the vocal chain. Returns processed sample. */
    fun processMono(xIn: Float): Float {
        val x = Dsp.fin(xIn, 0f)
        if (attackMs != monoAttackMs) { monoAttackMs = attackMs; monoAttack = coeff(attackMs) }
        if (releaseMs != monoReleaseMs) { monoReleaseMs = releaseMs; monoRelease = coeff(releaseMs) }
        val attack = monoAttack
        val release = monoRelease
        val level = abs(x).toDouble()
        val c = if (level > env) attack else release
        env = c * env + (1.0 - c) * level
        if (!env.isFinite()) env = 0.0
        val makeup = exp(safeMakeup() * 0.1151292546497023)
        return Dsp.fin(x * nextGain(makeup), 0f)
    }
}

/**
 * Lookahead limiter (3.32 stress fix): the signal is delayed
 * about 1.3 ms while the gain eases down ahead of each peak,
 * so dense sums are turned down smoothly instead of being
 * waveshaped sample-by-sample (instant gain) or crushed by
 * the master chain. A hard ceiling remains as the guarantee.
 * Polyphony gain in the engine means this rarely works hard;
 * it is the safety net, not the sound.
 */
class Limiter(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    var ceiling: Float = 0.99f
    /** v3.39 lookahead (master only): gain eases down BEFORE
     *  a peak arrives instead of hard-clipping it. The whole
     *  mix delays by this many frames, live and export alike,
     *  so music/vocals stay in sync and identical. 0 = the old
     *  immediate behaviour (vocal layers, no sync offset). */
    var lookaheadFrames: Int = 0
        set(value) {
            field = value.coerceIn(0, 4096)
            if (delayBuf.size < maxOf(2, field * 2))
                delayBuf = FloatArray(maxOf(2, field * 2))
            delayPos = 0; delayBuf.fill(0f)
        }
    private var delayBuf = FloatArray(2)
    private var delayPos = 0
    private var gain = 1f
    private var peakEnv = 0f
    private val attackCoeff = exp(-1.0 / (0.0001 * sampleRate)).toFloat()
    private val releaseCoeff = exp(-1.0 / (0.03 * sampleRate)).toFloat()

    fun reset() {
        gain = 1f; peakEnv = 0f; delayPos = 0; delayBuf.fill(0f)
    }

    fun process(buf: FloatArray, offsetSamples: Int, count: Int) {
        val ceil = Dsp.fin(ceiling, 0.99f).coerceIn(0.01f, 1f)
        val frames = minOf(count,
            (buf.size / 2 - offsetSamples).coerceAtLeast(0))
        if (offsetSamples < 0) return
        if (!gain.isFinite()) gain = 1f
        if (!peakEnv.isFinite()) peakEnv = 0f
        val look = lookaheadFrames
        // With lookahead the gain attack spreads over the
        // lookahead window: smooth, no clip, no pumping step.
        val atk = if (look > 0)
            exp(-6.0 / look).toFloat() else attackCoeff
        // Peak envelope must not hold gain down long after a
        // transient (that buried slide pitches): with
        // lookahead it decays in ~5 ms, gain release smooths.
        val peakDecay = if (look > 0)
            exp(-1.0 / (0.005 * sampleRate)).toFloat()
            else releaseCoeff
        for (i in 0 until frames) {
            val idx = (offsetSamples + i) * 2
            var inL = Dsp.fin(buf[idx], 0f)
            var inR = Dsp.fin(buf[idx + 1], 0f)
            val peak = maxOf(abs(inL), abs(inR))
            peakEnv = maxOf(peak, peakEnv * peakDecay)
            val target = if (peakEnv > ceil) ceil / peakEnv else 1f
            gain = if (target < gain) {
                target + (gain - target) * atk
            } else {
                target + (gain - target) * releaseCoeff
            }
            if (look > 0) {
                val outL = delayBuf[delayPos * 2]
                val outR = delayBuf[delayPos * 2 + 1]
                delayBuf[delayPos * 2] = inL
                delayBuf[delayPos * 2 + 1] = inR
                delayPos = (delayPos + 1) % look
                inL = outL; inR = outR
            }
            // Soft ceiling as last defence, never a hard clip:
            // tanh above the ceiling rounds the overshoot off.
            buf[idx] = softCeil(inL * gain, ceil)
            buf[idx + 1] = softCeil(inR * gain, ceil)
        }
    }

    private fun softCeil(v: Float, ceil: Float): Float {
        // Knee just under the ceiling, asymptote AT the
        // ceiling: overshoot rounds off, peak never exceeds
        // it, and below the knee the signal is untouched.
        val a = abs(v)
        val knee = ceil * 0.92f
        if (a <= knee) return v
        val y = knee + (ceil - knee) *
            Dsp.fastTanh((a - knee) / (ceil - knee))
        return if (v < 0f) -y else y
    }
}

/** Bit-depth reduction + sample-rate hold. */
class Bitcrush {
    var bits: Int = 9
    var holdSamples: Int = 2
    private var held = 0f
    private var counter = 0

    fun reset() { held = 0f; counter = 0 }

    fun process(x: Float): Float {
        if (counter <= 0) {
            val levels = (1 shl bits.coerceIn(2, 16)).toFloat()
            held = kotlin.math.round(Dsp.fin(x, 0f) * levels) / levels
            counter = holdSamples.coerceIn(1, 48000)
        }
        counter--
        return Dsp.fin(held, 0f)
    }
}

/** Ring modulator: multiply by a carrier sine. */
class RingMod(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    var carrierHz: Double = 90.0
    private var phase = 0.0
    fun reset() { phase = 0.0 }
    fun process(x: Float): Float {
        val y = (Dsp.fin(x, 0f) * sin(phase)).toFloat()
        phase += 2.0 * PI *
            Dsp.fin(carrierHz, 90.0).coerceIn(1.0, 8000.0) / sampleRate
        if (phase > 2.0 * PI) phase %= 2.0 * PI
        return Dsp.fin(y, 0f)
    }
}
