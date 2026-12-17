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
    fun clamp(x: Float, lo: Float, hi: Float): Float = if (x < lo) lo else if (x > hi) hi else x
    fun midiToFreq(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)
    fun midiToFreq(midi: Int): Double = midiToFreq(midi.toDouble())

    /** tanh drive: amount 0..1. Output stays inside +-1. */
    fun drive(x: Float, amount: Float): Float {
        if (amount <= 0.001f) return x
        val g = 1f + amount * 9f
        return tanh((x * g).toDouble()).toFloat() * (0.68f + 0.32f * amount)
    }

    fun softClip(x: Float): Float = tanh(x.toDouble()).toFloat()

    /** Equal-power pan gains. Returns via out[0]=L, out[1]=R. */
    fun panGains(pan: Float, out: FloatArray) {
        val a = (clamp(pan, -1f, 1f) + 1f) * (PI / 4).toFloat() // 0..pi/2
        out[0] = cos(a.toDouble()).toFloat()
        out[1] = sin(a.toDouble()).toFloat()
    }
}

/** RBJ biquad. Call a setter, then process() per sample. */
class Biquad(private val sampleRate: Int = SAMPLE_RATE) {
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
        val f = freq.coerceIn(10.0, sampleRate * 0.49)
        val w = 2.0 * PI * f / sampleRate
        scratchC = cos(w)
        scratchAlpha = sin(w) / (2.0 * q.coerceAtLeast(0.1))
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
        val a = Math.pow(10.0, gainDb / 40.0)
        set(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
    }

    fun setLowShelf(freq: Double, gainDb: Double) {
        val a = Math.pow(10.0, gainDb / 40.0)
        val w = 2.0 * PI * freq.coerceIn(10.0, sampleRate * 0.49) / sampleRate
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
        val a = Math.pow(10.0, gainDb / 40.0)
        val w = 2.0 * PI * freq.coerceIn(10.0, sampleRate * 0.49) / sampleRate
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

    fun process(x: Float): Float {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

/** Simple one-pole lowpass, handy inside feedback loops. */
class OnePole(private val sampleRate: Int = SAMPLE_RATE) {
    private var a = 1f
    private var z = 0f
    fun setCutoff(freq: Double) {
        a = (1.0 - exp(-2.0 * PI * freq.coerceIn(10.0, sampleRate * 0.49) / sampleRate)).toFloat()
    }
    fun process(x: Float): Float { z += a * (x - z); return z }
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
        buf[write] = x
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
    private var ratio = 2.0.pow(semitones / 12.0)

    /** Live-adjustable shift; delay state carries over, no click/reset. */
    var semitones: Double = semitones
        set(value) {
            field = value
            ratio = 2.0.pow(value / 12.0)
        }
    private val window = maxOf(64, (windowMs * sampleRate / 1000.0).toInt())
    private val buf = FloatArray(window + 4096)
    private var write = 0
    private var delay = window * 0.5

    fun reset() { buf.fill(0f); write = 0; delay = window * 0.5 }

    private fun readAt(d: Double): Float {
        var pos = write - d
        val size = buf.size
        while (pos < 0) pos += size
        val i0 = pos.toInt()
        val frac = (pos - i0).toFloat()
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        return buf[i0] * (1f - frac) + buf[i1] * frac
    }

    fun process(x: Float): Float {
        buf[write] = x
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
class Chorus(private val sampleRate: Int = SAMPLE_RATE) {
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
        var pos = (write - delaySamples) % size
        if (pos < 0) pos += size
        val i0 = pos.toInt()
        val frac = (pos - i0).toFloat()
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        return buf[i0] * (1f - frac) + buf[i1] * frac
    }

    /** send = interleaved stereo input, mix = interleaved stereo output (wet added). */
    fun processSend(send: FloatArray, mix: FloatArray, offsetSamples: Int, count: Int, wetGain: Float, sendOffset: Int = offsetSamples) {
        val inc = 2.0 * PI * rateHz / sampleRate
        val base = baseMs * sampleRate / 1000.0
        val depth = depthMs * sampleRate / 1000.0
        for (i in 0 until count) {
            val idx = (offsetSamples + i) * 2
            val sidx = (sendOffset + i) * 2
            bufL[write] = send[sidx]
            bufR[write] = send[sidx + 1]
            val lfo = sin(phase)
            val dL = base + depth * lfo
            val dR = base - depth * lfo
            mix[idx] += read(bufL, dL) * wetGain
            mix[idx + 1] += read(bufR, dR) * wetGain
            phase += inc
            if (phase > 2.0 * PI) phase -= 2.0 * PI
            write++
            if (write >= size) write = 0
        }
    }
}

/** Tempo delay (dotted 8th by default) with lowpassed feedback. Send -> wet into mix. */
class TempoDelay(private val sampleRate: Int = SAMPLE_RATE) {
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
        ((60.0 / bpm.coerceIn(30.0, 300.0)) * beats * sampleRate).toInt().coerceIn(1, size - 1)

    fun processSend(send: FloatArray, mix: FloatArray, offsetSamples: Int, count: Int, wetGain: Float, sendOffset: Int = offsetSamples) {
        val d = delaySamples()
        for (i in 0 until count) {
            val idx = (offsetSamples + i) * 2
            var read = write - d
            if (read < 0) read += size
            val wetL = bufL[read]
            val wetR = bufR[read]
            mix[idx] += wetL * wetGain
            mix[idx + 1] += wetR * wetGain
            val sidx = (sendOffset + i) * 2
            bufL[write] = send[sidx] + lpL.process(wetL) * feedback
            bufR[write] = send[sidx + 1] + lpR.process(wetR) * feedback
            write++
            if (write >= size) write = 0
        }
    }
}

/** Schroeder reverb: parallel damped combs into series allpasses, per side. */
class SchroederReverb(private val sampleRate: Int = SAMPLE_RATE) {
    private class Comb(size: Int) {
        val buf = FloatArray(size)
        var idx = 0
        var lp = 0f
        fun process(x: Float, feedback: Float, damp: Float): Float {
            val y = buf[idx]
            lp += (1f - damp) * (y - lp)
            buf[idx] = x + lp * feedback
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
            val buffered = buf[idx]
            val y = -gain * x + buffered
            buf[idx] = x + buffered * gain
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
        val feedback = 0.70f + roomSize * 0.28f
        val damp = damping * 0.7f
        val scale = wetGain * 0.16f
        for (i in 0 until count) {
            val idx = (offsetSamples + i) * 2
            val sidx = (sendOffset + i) * 2
            val inL = send[sidx]
            val inR = send[sidx + 1]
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
class Compressor(private val sampleRate: Int = SAMPLE_RATE) {
    var thresholdDb: Double = -18.0
    var ratio: Double = 4.0
    var attackMs: Double = 5.0
    var releaseMs: Double = 120.0
    var makeupDb: Double = 0.0
    var gainReductionDb: Double = 0.0
        private set

    private var env = 0.0

    fun reset() { env = 0.0; gainReductionDb = 0.0 }

    private fun coeff(ms: Double): Double = exp(-1.0 / (ms * 0.001 * sampleRate))

    fun process(buf: FloatArray, offsetSamples: Int, count: Int) {
        val attack = coeff(attackMs)
        val release = coeff(releaseMs)
        val makeup = exp(makeupDb * 0.1151292546497023) // 10^(db/20)
        for (i in 0 until count) {
            val idx = (offsetSamples + i) * 2
            val level = maxOf(abs(buf[idx]), abs(buf[idx + 1])).toDouble()
            val c = if (level > env) attack else release
            env = c * env + (1.0 - c) * level
            val envDb = 8.685889638065035 * kotlin.math.ln(env + 1e-9) // 20*log10(env)
            val over = envDb - thresholdDb
            val grDb = if (over > 0) -over * (1.0 - 1.0 / ratio) else 0.0
            gainReductionDb = grDb
            val g = (exp(grDb * 0.1151292546497023) * makeup).toFloat()
            buf[idx] *= g
            buf[idx + 1] *= g
        }
    }

    /** Mono version for the vocal chain. Returns processed sample. */
    fun processMono(x: Float): Float {
        val attack = coeff(attackMs)
        val release = coeff(releaseMs)
        val level = abs(x).toDouble()
        val c = if (level > env) attack else release
        env = c * env + (1.0 - c) * level
        val envDb = 8.685889638065035 * kotlin.math.ln(env + 1e-9) // 20*log10(env)
        val over = envDb - thresholdDb
        val grDb = if (over > 0) -over * (1.0 - 1.0 / ratio) else 0.0
        gainReductionDb = grDb
        return (x * exp((grDb + makeupDb) * 0.1151292546497023)).toFloat()
    }
}

/** Fast limiter: envelope gain reduction + hard ceiling, guarantees |x| <= ceiling. */
class Limiter(private val sampleRate: Int = SAMPLE_RATE) {
    var ceiling: Float = 0.99f
    private var gain = 1f
    private val releaseCoeff = exp(-1.0 / (0.03 * sampleRate)).toFloat()

    fun reset() { gain = 1f }

    fun process(buf: FloatArray, offsetSamples: Int, count: Int) {
        for (i in 0 until count) {
            val idx = (offsetSamples + i) * 2
            val peak = maxOf(abs(buf[idx]), abs(buf[idx + 1]))
            val target = if (peak > ceiling) ceiling / peak else 1f
            gain = if (target < gain) target else gain + (1f - releaseCoeff) * (target - gain)
            var l = buf[idx] * gain
            var r = buf[idx + 1] * gain
            if (l > ceiling) l = ceiling else if (l < -ceiling) l = -ceiling
            if (r > ceiling) r = ceiling else if (r < -ceiling) r = -ceiling
            buf[idx] = l
            buf[idx + 1] = r
        }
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
            held = kotlin.math.round(x * levels) / levels
            counter = holdSamples.coerceAtLeast(1)
        }
        counter--
        return held
    }
}

/** Ring modulator: multiply by a carrier sine. */
class RingMod(private val sampleRate: Int = SAMPLE_RATE) {
    var carrierHz: Double = 90.0
    private var phase = 0.0
    fun reset() { phase = 0.0 }
    fun process(x: Float): Float {
        val y = (x * sin(phase)).toFloat()
        phase += 2.0 * PI * carrierHz / sampleRate
        if (phase > 2.0 * PI) phase -= 2.0 * PI
        return y
    }
}
