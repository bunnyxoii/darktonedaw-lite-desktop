package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Plugin-style tools, lightweight synth-only form (DarkToneDAW Lite v2.3).
 *
 * Every effect here is generic DSP written by us: ring modulation, comb
 * resonance, formant-style band shaping, de-essing, gating, stutter,
 * telephone band-limiting, multiband distortion, and convolution reverb
 * with impulse responses we generate ourselves (decaying shaped noise —
 * no recorded rooms, no third-party samples, presets or code).
 * No trademark product names anywhere; plain generic names only.
 */
object DarkTools {

    // Corrupt audio/knobs never poison a tool (deep 3.28).
    private fun clean(input: FloatArray): FloatArray =
        FloatArray(input.size) { Dsp.fin(input[it], 0f).coerceIn(-1.5f, 1.5f) }
    private fun rate(sampleRate: Int) = sampleRate.coerceIn(4000, 384000)
    private fun amt(v: Float, d: Float) = Dsp.fin(v, d).coerceIn(0f, 1f)

    // ---------- one-tap instrument macros ----------

    /** A named one-tap shaping macro for a channel (more adjustments, fast). */
    class Macro(
        val name: String,
        val blurb: String,
        val apply: (Channel) -> Unit
    )

    val MACROS: List<Macro> = listOf(
        Macro("Monster", "Octave-down weight, fuzz, hard ducking under the kick.") { ch ->
            ch.shape.distortion = 0.85f; ch.shape.distortionType = DistortionType.FUZZ
            ch.shape.pitchSemitones = -12.0; ch.shape.tone = -0.25f
            ch.shape.sidechain = 0.9f; ch.shape.warmth = 0.5f
            ch.drive = 0.85f; ch.cutoff = 0.45f
        },
        Macro("Cathedral", "Long dark space, wide detune, slow bloom.") { ch ->
            ch.shape.lengthScale = 2.2f; ch.shape.detuneWidth = 1.6f
            ch.shape.attackScale = 1.8f; ch.shape.tone = -0.2f
            ch.reverbSend = 0.65f; ch.delaySend = 0.25f; ch.chorusSend = 0.3f
        },
        Macro("Factory", "Crunch, metal resonance feel, tight and aggressive.") { ch ->
            ch.shape.distortion = 0.65f; ch.shape.distortionType = DistortionType.CRUNCH
            ch.shape.resonance = 0.85f; ch.shape.tone = 0.25f
            ch.shape.lengthScale = 0.7f; ch.drive = 0.7f; ch.cutoff = 0.65f
        },
        Macro("Torn Digital", "Bitcrush edges, stutter bite, bright top.") { ch ->
            ch.shape.distortion = 0.8f; ch.shape.distortionType = DistortionType.BITCRUSH
            ch.shape.stutterAmount = 0.35f; ch.shape.tone = 0.3f
            ch.drive = 0.5f; ch.cutoff = 0.8f
        },
        Macro("Wide Terror", "Huge detuned wall with gate pulse.") { ch ->
            ch.shape.detuneWidth = 2.3f; ch.shape.gateAmount = 0.55f
            ch.shape.lfoAmount = 0.3f; ch.shape.distortion = 0.45f
            ch.shape.distortionType = DistortionType.GRIT
            ch.chorusSend = 0.45f; ch.reverbSend = 0.35f
        },
        Macro("Sub Weight", "Clean deep low end, warm, ducked by the kick.") { ch ->
            ch.shape.distortion = 0.1f; ch.shape.tone = -0.45f
            ch.shape.warmth = 0.8f; ch.shape.sidechain = 0.85f
            ch.drive = 0.2f; ch.cutoff = 0.35f
        },
        Macro("Acid Squelch", "Resonant sweep and glide, bright and slippery.") { ch ->
            ch.shape.resonance = 0.98f; ch.shape.glide = 0.4f
            ch.shape.tone = 0.35f; ch.shape.distortion = 0.35f
            ch.shape.distortionType = DistortionType.GRIT; ch.cutoff = 0.9f
        },
        Macro("Ghost", "Soft, dark, far away — long tail, little attack.") { ch ->
            ch.shape.attackScale = 3.0f; ch.shape.lengthScale = 2.8f
            ch.shape.tone = -0.5f; ch.shape.distortion = 0f
            ch.reverbSend = 0.7f; ch.delaySend = 0.35f; ch.cutoff = 0.4f
        },
        Macro("Club Stomp", "Punchy, gated, sidechained — built for the floor.") { ch ->
            ch.shape.gateAmount = 0.4f; ch.shape.sidechain = 0.95f
            ch.shape.distortion = 0.5f; ch.shape.distortionType = DistortionType.HARSH_CLIP
            ch.shape.lengthScale = 0.8f; ch.drive = 0.65f; ch.compAmount = 0.6f
        },
        Macro("Reset Shaping", "Back to the plain original sound.") { ch ->
            ch.shape = SoundShape()
            ch.drive = 0.25f; ch.cutoff = 0.75f
            ch.delaySend = 0f; ch.reverbSend = 0.12f; ch.chorusSend = 0f
            ch.eqLow = 0f; ch.eqMid = 0f; ch.eqHigh = 0f; ch.compAmount = 0f
        }
    )

    // ---------- voice / instrument DSP tools (mono in, mono out) ----------

    /** Ring modulation: multiply by a carrier — metallic robot clang. */
    fun ringMod(inputIn: FloatArray, sampleRateIn: Int, carrierHz: Double, mix: Float): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val hz = Dsp.fin(carrierHz, 90.0).coerceIn(1.0, 8000.0)
        val out = FloatArray(input.size)
        val m = amt(mix, 0.5f)
        for (i in input.indices) {
            val carrier = sin(2.0 * PI * hz * i / sampleRate).toFloat()
            out[i] = input[i] * (1f - m) + input[i] * carrier * m * 1.4f
        }
        return out
    }

    /** Comb-filter resonance: metallic ringing tuned to a note. */
    fun combResonance(
        inputIn: FloatArray, sampleRateIn: Int, freqHz: Double,
        feedback: Float, mix: Float
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val delay = (sampleRate / Dsp.fin(freqHz, 220.0)
            .coerceIn(30.0, 4000.0)).toInt().coerceAtLeast(2)
        val buf = FloatArray(delay)
        var idx = 0
        // Map 0..1 onto a ringing range; a raw 0.85 dies in a few repeats.
        val fb = (0.82f + amt(feedback, 0.5f) * 0.17f).coerceAtMost(0.99f)
        val m = amt(mix, 0.5f)
        val out = FloatArray(input.size)
        for (i in input.indices) {
            val wet = buf[idx]
            buf[idx] = input[i] + wet * fb
            out[i] = input[i] * (1f - m * 0.5f) + wet * m * 0.7f
            idx = (idx + 1) % delay
        }
        return out
    }

    /**
     * Formant-style shaping: a small bank of bandpass filters whose centre
     * frequencies slide together. [shiftSemitones] negative = bigger/darker
     * throat, positive = smaller/brighter. Honest approximation, ours.
     */
    fun formantShape(
        inputIn: FloatArray, sampleRateIn: Int, shiftSemitones: Double, mix: Float
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val ratio = Math.pow(2.0, Dsp.fin(shiftSemitones, 0.0)
            .coerceIn(-12.0, 12.0) / 12.0)
        val centres = doubleArrayOf(500.0, 1000.0, 2500.0, 3500.0)
        val filters = centres.map { c ->
            Biquad(sampleRate).apply { setBandpass((c * ratio).coerceIn(80.0, 9000.0), 1.1) }
        }
        val m = amt(mix, 0.5f)
        val out = FloatArray(input.size)
        for (i in input.indices) {
            var wet = 0f
            for (f in filters) wet += f.process(input[i])
            wet *= 0.55f
            out[i] = input[i] * (1f - m) + wet * m
        }
        return out
    }

    /** De-esser: turns down harsh sibilance bursts above ~5 kHz. */
    fun deEss(inputIn: FloatArray, sampleRateIn: Int, amount: Float): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val hp = Biquad(sampleRate).apply { setHighpass(5200.0, 0.707) }
        val a = amt(amount, 0.5f)
        val out = FloatArray(input.size)
        var env = 0.0
        val attack = exp(-1.0 / (0.001 * sampleRate))
        val release = exp(-1.0 / (0.05 * sampleRate))
        for (i in input.indices) {
            val s = abs(hp.process(input[i]).toDouble())
            env = if (s > env) attack * env + (1 - attack) * s
            else release * env + (1 - release) * s
            val over = ((env - 0.04) / 0.25).coerceIn(0.0, 1.0)
            val gain = 1.0 - a * over * 0.75
            out[i] = (input[i] * gain).toFloat()
        }
        return out
    }

    /** Noise gate: quiet parts drop away, loud parts pass. */
    fun gate(
        inputIn: FloatArray, sampleRateIn: Int, thresholdDb: Double, floorIn: Float
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val floor = amt(floorIn, 0.1f)
        val threshold = Math.pow(10.0,
            Dsp.fin(thresholdDb, -40.0).coerceIn(-80.0, 0.0) / 20.0)
        val out = FloatArray(input.size)
        var env = 0.0
        var gain = floor.toDouble()
        val attack = exp(-1.0 / (0.002 * sampleRate))
        val release = exp(-1.0 / (0.08 * sampleRate))
        for (i in input.indices) {
            val s = abs(input[i].toDouble())
            env = if (s > env) attack * env + (1 - attack) * s
            else release * env + (1 - release) * s
            val target = if (env > threshold) 1.0 else floor.toDouble()
            gain += (target - gain) * 0.02
            out[i] = (input[i] * gain).toFloat()
        }
        return out
    }

    /** Stutter: repeats a short slice in time with the tempo. */
    fun stutter(
        inputIn: FloatArray, sampleRateIn: Int, bpm: Double,
        divisionsPerBeat: Int, amount: Float
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        if (input.isEmpty()) return input
        val slice = (sampleRate * 60.0 /
            Dsp.fin(bpm, 140.0).coerceIn(40.0, 300.0) /
            divisionsPerBeat.coerceIn(1, 16)).toInt().coerceAtLeast(64)
        val a = amt(amount, 0.5f)
        val out = FloatArray(input.size)
        for (i in input.indices) {
            // Last partial slice: held index must stay inside.
            val heldIdx = ((i / slice) * slice +
                (i % (slice / 2).coerceAtLeast(1)))
                .coerceAtMost(input.size - 1)
            out[i] = input[i] * (1f - a) + input[heldIdx] * a
        }
        return out
    }

    /** Telephone / megaphone band-limit with a little grit. */
    fun telephone(inputIn: FloatArray, sampleRateIn: Int, grit: Float): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val hp = Biquad(sampleRate).apply { setHighpass(420.0, 0.9) }
        val lp = Biquad(sampleRate).apply { setLowpass(3100.0, 0.9) }
        val g = 1f + amt(grit, 0.5f) * 5f
        return FloatArray(input.size) { i ->
            tanh((lp.process(hp.process(input[i])) * g).toDouble()).toFloat() * 0.8f
        }
    }

    /** Multiband distortion: lows stay solid, mids tear, highs fizz. */
    fun multibandDistortion(inputIn: FloatArray, sampleRateIn: Int, amount: Float): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val lpLow = Biquad(sampleRate).apply { setLowpass(220.0, 0.707) }
        val bpMid = Biquad(sampleRate).apply { setBandpass(1100.0, 0.6) }
        val hpHigh = Biquad(sampleRate).apply { setHighpass(4200.0, 0.707) }
        val a = amt(amount, 0.5f)
        val out = FloatArray(input.size)
        for (i in input.indices) {
            val low = lpLow.process(input[i])
            val mid = bpMid.process(input[i]) * 1.6f
            val high = hpHigh.process(input[i])
            val tornMid = tanh((mid * (1f + a * 7f)).toDouble()).toFloat()
            val fizzHigh = tanh((high * (1f + a * 4f)).toDouble()).toFloat()
            out[i] = low * 1.05f + tornMid * (0.35f + a * 0.65f) +
                fizzHigh * (0.2f + a * 0.5f) + input[i] * (1f - a) * 0.4f
        }
        return out
    }

    // ---------- convolution reverb with our own generated rooms ----------

    enum class Room(val displayName: String, val seconds: Double, val decay: Double,
                    val brightness: Double, val predelayMs: Double) {
        DARK_PLATE("Dark Plate", 1.8, 3.2, 0.45, 12.0),
        CATHEDRAL("Cathedral", 4.5, 2.1, 0.30, 45.0),
        METAL_ROOM("Metal Room", 1.1, 4.0, 0.85, 4.0),
        STAIRWELL("Stairwell", 2.6, 2.8, 0.55, 28.0),
        SPRING("Spring Tank", 1.4, 3.6, 0.65, 2.0),
        GATED_ROOM("Gated Room", 0.45, 9.0, 0.70, 8.0)
    }

    /**
     * Our own impulse response: shaped decaying noise with a lowpass that
     * darkens over time. Deterministic (fixed seed) so renders repeat.
     * Generated in code only — no bundled WAV/IR files, keeping Lite tiny.
     */
    fun impulseResponse(room: Room, sampleRateIn: Int): FloatArray {
        val sampleRate = rate(sampleRateIn)
        val len = (room.seconds * sampleRate).toInt().coerceIn(256, sampleRate * 6)
        val ir = FloatArray(len)
        var state = 0x2545F491 xor (room.ordinal * 0x9E3779B9.toInt())
        var lp = 0.0
        val predelay = (room.predelayMs * sampleRate / 1000.0).toInt()
        for (i in 0 until len) {
            state = state xor (state shl 13); state = state xor (state ushr 17)
            state = state xor (state shl 5)
            val noise = state.toFloat() / Int.MAX_VALUE.toFloat()
            val t = i.toDouble() / len
            val env = exp(-room.decay * t * 3.0)
            // Darken over time: one-pole coefficient falls as the tail decays.
            val coeff = (0.08 + room.brightness * 0.75 * (1.0 - t)).coerceIn(0.02, 0.95)
            lp += coeff * (noise - lp)
            ir[i] = if (i < predelay) 0f else (lp * env).toFloat()
        }
        // Normalise energy so rooms sit at comparable loudness.
        var energy = 0.0
        for (v in ir) energy += v.toDouble() * v
        val scale = if (energy > 0) (0.55 / kotlin.math.sqrt(energy)).toFloat() else 1f
        for (i in ir.indices) ir[i] *= scale
        return ir
    }

    /** FFT convolution (radix-2), mono. Output is input length + tail. */
    fun convolve(inputIn: FloatArray, irIn: FloatArray): FloatArray {
        if (inputIn.isEmpty() || irIn.isEmpty()) return FloatArray(0)
        // Corrupt/huge buffers: cap the work, clean the samples.
        val input = clean(inputIn.copyOf(minOf(inputIn.size, SAMPLE_RATE * 60)))
        val ir = clean(irIn.copyOf(minOf(irIn.size, SAMPLE_RATE * 8)))
        var size = 1
        while (size < input.size + ir.size - 1) size = size shl 1
        val reA = DoubleArray(size); val imA = DoubleArray(size)
        val reB = DoubleArray(size); val imB = DoubleArray(size)
        for (i in input.indices) reA[i] = input[i].toDouble()
        for (i in ir.indices) reB[i] = ir[i].toDouble()
        fft(reA, imA, false); fft(reB, imB, false)
        for (i in 0 until size) {
            val r = reA[i] * reB[i] - imA[i] * imB[i]
            val im = reA[i] * imB[i] + imA[i] * reB[i]
            reA[i] = r; imA[i] = im
        }
        fft(reA, imA, true)
        val outLen = input.size + ir.size - 1
        return FloatArray(outLen) { Dsp.fin(reA[it].toFloat(), 0f) }
    }

    /** Dry + convolution room, trimmed back to the input length. */
    fun convolutionReverb(
        inputIn: FloatArray, sampleRateIn: Int, room: Room, mix: Float
    ): FloatArray {
        val input = clean(inputIn); val sampleRate = rate(sampleRateIn)
        val wet = convolve(input, impulseResponse(room, sampleRate))
        val m = amt(mix, 0.5f)
        return FloatArray(input.size) { i ->
            input[i] * (1f - m * 0.6f) + wet[i] * m
        }
    }

    private fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2.0 * PI / len * if (inverse) 1 else -1
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1.0; var cwi = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr; cwr = nwr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] = re[i] / n; im[i] = im[i] / n }
    }
}
