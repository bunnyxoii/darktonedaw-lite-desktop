package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One live synth key, streamed block by block (v3.36).
 *
 * Before, every key was pre-rendered whole (1.8 s + release,
 * layers x chord x unison x per-voice chorus/delay/reverb
 * buffers) on one worker thread before it could sound. Sliding
 * or hammering keys faster than that render finished queued
 * notes up late, and the queue dropped the oldest waiting keys
 * outright — notes simply never sounded, and the ones that did
 * stacked as full-scale buffers into distortion.
 *
 * A live key now costs only the samples it actually sounds:
 * note-on builds the voice state (no audio rendered), each
 * audio block renders that block, note-off starts the patch's
 * own release envelope. Chorus/delay/reverb go to the session's
 * shared send buses instead of per-voice FX buffers. Every key
 * sounds at its pitch and time; when a huge stack is sounding,
 * the session raises [quality] and the voice thins its internal
 * unison/harmonics — the note itself is never dropped, stolen
 * or faded early.
 */
class LiveSynthVoice(
    patchIn: SynthPatch,
    layeredIn: LayeredSynth?,
    val midi: Int,
    velocityIn: Float,
    bpmIn: Double,
    glideFromMidi: Int? = null
) {
    private val bpm = (if (bpmIn.isFinite()) bpmIn else 140.0).coerceIn(30.0, 300.0)
    private val velocity = (if (velocityIn.isFinite()) velocityIn else 0.9f)
        .coerceIn(0.05f, 1f)
    private val glideFrom = glideFromMidi

    var released: Boolean = false
        private set
    var finished: Boolean = false
        private set
    private var age: Long = 0

    private class Sub(
        val patch: SynthPatch,
        val midi: Int,
        val gainScale: Float,
        val startAt: Long,
        val gateSamples: Long,
        val glideFrom: Int?,
        val velGain: Double
    ) {
        val baseMidi = midi.coerceIn(0, 127) + patch.octave * 12 + patch.transpose
        val voices = max(1, min(patch.unisonVoices, 7))
        val phases1 = DoubleArray(voices) { it * 0.17 }
        val phases2 = DoubleArray(voices) { it * 0.23 + 0.1 }
        var subPhase = 0.0
        val detuneFactors = DoubleArray(voices) { v ->
            val detune = if (voices == 1) 0.0 else
                (v - (voices - 1) / 2.0) * patch.unisonDetune * 18.0
            2.0.pow(detune / 1200.0)
        }
        val osc2Factor = 2.0.pow(
            (patch.osc2Semitones * 100.0 + patch.osc2DetuneCents) / 1200.0)
        val panL = cos((patch.pan + 1.0) * PI / 4.0)
        val panR = sin((patch.pan + 1.0) * PI / 4.0)
        var low = 0.0; var band = 0.0
        var age: Long = 0
        var started = false
        var releasedAt: Long = -1
        var releasePending: Boolean = false
        var envAtRelease = 0.0
        var fEnvAtRelease = 0.0
        var finished = false
        var tailFadeRemaining: Int = -1
        var holdMono: Double = 0.0
        var env = 0.0; var fEnv = 0.0; var lfo = 0.0
        var freq = DesktopSynth.midiFreq(baseMidi.toDouble())
        var pw = patch.pulseWidth
        var filtF = 0.1; var filtQ = 1.0 - patch.resonance * 0.92
        var noiseState: Int = run {
            val s = 0x2545F491 xor (midi * 2654435761L).toInt() xor
                (patch.name.hashCode() * 0x9E3779B9.toInt())
            if (s == 0) 0x1234567 else s
        }
        fun noise(): Double {
            var x = noiseState
            x = x xor (x shl 13); x = x xor (x ushr 17); x = x xor (x shl 5)
            noiseState = x
            return (x ushr 8) / 8388608.0 - 1.0
        }
        fun adsrAt(t: Double, a: Float, d: Float, s: Float): Double {
            val atk = max(0.001, a.toDouble())
            return when {
                t < atk -> t / atk
                t < atk + d -> 1.0 - (1.0 - s) * ((t - atk) / max(0.01, d.toDouble()))
                else -> s.toDouble()
            }
        }
        fun envAt(t: Double): Double =
            if (releasedAt >= 0) {
                val rel = (t - releasedAt / 48000.0) / max(0.01, patch.release.toDouble())
                if (rel >= 1.0) 0.0 else envAtRelease * exp(-3.0 * rel)
            } else adsrAt(t, patch.attack, patch.decay, patch.sustain)
        fun fEnvAt(t: Double): Double =
            if (releasedAt >= 0) {
                val rel = (t - releasedAt / 48000.0) /
                    max(0.01, patch.filterRelease.toDouble())
                if (rel >= 1.0) 0.0 else fEnvAtRelease * exp(-3.0 * rel)
            } else adsrAt(t, patch.filterAttack, patch.filterDecay, patch.filterSustain)
        fun release() {
            if (releasedAt >= 0 || finished) return
            // A tap shorter than one block still sounds: hold
            // the release until the attack has spoken (up to
            // 30 ms), then release from the level reached.
            val minGate = min(1440L,
                max(240L, (patch.attack * 48000).toLong()))
            if (!started || age < minGate) {
                releasePending = true
                return
            }
            val t = age / 48000.0
            envAtRelease = envAt(t)
            fEnvAtRelease = fEnvAt(t)
            releasedAt = age
            releasePending = false
        }
        val dying: Boolean get() = releasedAt >= 0
    }

    private class ArpGen(
        val templates: List<Sub>,
        val stepSamples: Long
    ) {
        var nextAt: Long = 0
        var index: Int = 0
    }

    private val subs = ArrayList<Sub>()
    private val arpGens = ArrayList<ArpGen>()

    init {
        val layers = layeredIn?.layers?.filter { it.enabled }
            ?.take(LayeredSynth.MAX_LAYERS)
        // Simultaneous sub-notes decide the gain scale, so a
        // 4-layer chord stack is not four full-scale notes.
        var simultaneous = 0
        val plans = ArrayList<Triple<SynthPatch, Float, Int>>() // patch, gain, octave
        if (layers.isNullOrEmpty()) {
            plans.add(Triple(patchIn.copy().clampAll(), 1f, 0))
        } else {
            for (layer in layers) {
                val gain = layer.gainFor(midi)
                if (gain <= 0.001f) continue
                val safe = layer.copy().clampAll()
                val p = safe.patch.copy().clampAll()
                p.volume = (p.volume * safe.volume * gain).coerceIn(0f, 1.2f)
                p.pan = (p.pan + safe.pan).coerceIn(-1f, 1f)
                plans.add(Triple(p, gain, layer.octave))
            }
            if (plans.isEmpty()) plans.add(Triple(patchIn.copy().clampAll(), 1f, 0))
        }
        for ((p, _, _) in plans) {
            simultaneous += if (p.arpMode == SynthArpMode.OFF)
                p.chord.intervals.size else 1
        }
        val gainScale = (1.0 / sqrt(max(1, simultaneous).toDouble())).toFloat()
        val secPerStep = 60.0 / bpm / 4.0
        for ((p, _, octave) in plans) {
            if (p.arpMode == SynthArpMode.OFF) {
                for (interval in p.chord.intervals) {
                    subs.add(Sub(p, midi + interval + octave * 12,
                        gainScale, 0L, Long.MAX_VALUE, glideFrom,
                        (1.0 - p.touchSensitivity) * 0.9 +
                            p.touchSensitivity * velocity))
                }
            } else {
                // Arp pool, spawned as they come due while held.
                val probe = SynthNote(midi, 0.0, p.arpRateSteps * 8, velocity)
                val expanded = DesktopSynth.expandNote(p, probe)
                val pool = expanded.map { it.midi }
                    .ifEmpty { listOf(midi) }
                val templates = pool.map { m ->
                    Sub(p, m + octave * 12, gainScale, 0L,
                        (p.arpRateSteps * 0.92 * secPerStep * 48000).toLong()
                            .coerceAtLeast(256), glideFrom,
                        (1.0 - p.touchSensitivity) * 0.9 +
                            p.touchSensitivity * velocity)
                }
                arpGens.add(ArpGen(templates,
                    (p.arpRateSteps * secPerStep * 48000).toLong()
                        .coerceAtLeast(256)))
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        for (s in subs) s.release()
        // Arp notes not yet due simply never start: the key is up.
        arpGens.clear()
    }

    /** Sounding sub-notes right now (layers x chord, arp = 1). */
    fun subCount(): Int = subs.count { !it.finished } +
        arpGens.size

    /** Rough per-sample cost at full quality, for the session's
     *  cost-aware quality choice. Dying tails count too: they
     *  still render until their release ends. */
    fun costUnits(): Int {
        var c = 0
        for (s in subs) {
            if (s.finished) continue
            c += 2 + s.voices * waveCost(s.patch.wave1) +
                s.voices * waveCost(s.patch.wave2)
        }
        c += arpGens.size * 6
        return c
    }

    private fun waveCost(w: SynthWave): Int = when (w) {
        SynthWave.SUPERSAW -> 3
        SynthWave.HARMONIC -> 4
        SynthWave.FM -> 2
        else -> 1
    }

    /** How loud this key is right now, for mix gain staging. */
    fun level(): Float {
        var l = 0f
        for (s in subs) if (!s.finished && s.started) {
            l += (s.env * s.patch.volume * s.gainScale).toFloat()
        }
        return l
    }

    val dying: Boolean get() = released

    private fun waveSample(
        wave: SynthWave, phase: Double, pw: Float, fm: Float, quality: Int
    ): Double {
        val ph = phase - floor(phase)
        return when (wave) {
            SynthWave.SAW -> 2.0 * ph - 1.0
            SynthWave.SQUARE -> if (ph < 0.5) 0.85 else -0.85
            SynthWave.PULSE -> if (ph < pw) 0.85 else -0.85
            SynthWave.SINE -> Dsp.sinPhase(ph).toDouble()
            SynthWave.TRIANGLE -> if (ph < 0.5) 4.0 * ph - 1.0 else 3.0 - 4.0 * ph
            SynthWave.SUPERSAW -> {
                if (quality >= 2) 2.0 * ph - 1.0 else {
                    var s = 0.0
                    for (k in -1..1) {
                        val p2 = phase * (1.0 + k * 0.0027) + k * 0.19
                        s += 2.0 * (p2 - floor(p2)) - 1.0
                    }
                    s / 3.0
                }
            }
            SynthWave.FM -> Dsp.sinPhase(
                ph + fm * 3.5 * Dsp.sinPhase(ph * 2.0) / (2.0 * PI)).toDouble()
            SynthWave.HARMONIC -> when {
                quality >= 3 -> Dsp.sinPhase(ph).toDouble()
                quality >= 2 -> (Dsp.sinPhase(ph) +
                    0.5 * Dsp.sinPhase(ph * 2.0)) / 1.5
                else -> (Dsp.sinPhase(ph) + 0.5 * Dsp.sinPhase(ph * 2.0) +
                    0.33 * Dsp.sinPhase(ph * 3.0) +
                    0.2 * Dsp.sinPhase(ph * 4.0)) / 1.6
            }
            SynthWave.NOISE -> 0.0
        }
    }

    private fun distort(x: Double, amount: Float, type: DistortionType): Double {
        if (amount <= 0.001f) return x
        val drive = 1.0 + amount * 9.0
        return when (type) {
            DistortionType.GRIT -> Dsp.fastTanh((x * drive).toFloat()).toDouble() * 0.9
            DistortionType.CRUNCH -> Dsp.fastTanh((x * drive * 1.6).toFloat()).toDouble() * 0.85
            DistortionType.FUZZ -> Dsp.fastTanh((x * drive * 3.0).toFloat()).toDouble() * 0.8
            DistortionType.BITCRUSH -> {
                val steps = max(4.0, 64.0 * (1.0 - amount))
                floor(x * steps) / steps
            }
            DistortionType.WAVEFOLD -> Dsp.sinPhase(x * drive * 1.4 / (2.0 * PI)).toDouble()
            DistortionType.TUBE -> Dsp.fastTanh(
                (x * drive * 0.7 + 0.12 * x * x).toFloat()).toDouble() * 0.95
            DistortionType.HARSH_CLIP -> (x * drive).coerceIn(-0.92, 0.92)
        }
    }

    /**
     * Render [count] frames into the mix + shared send buses.
     * [quality] 0 = full sound; higher thins unison/harmonics
     * inside the note, never the note itself.
     */
    fun render(
        mix: FloatArray, delayBus: FloatArray, reverbBus: FloatArray,
        chorusBus: FloatArray, offsetSamples: Int, count: Int,
        quality: Int
    ) {
        if (finished || count <= 0) return
        // Spawn arp notes due in this block.
        if (!released) {
            for (g in arpGens) {
                while (g.nextAt < age + count) {
                    val t = g.templates[g.index % g.templates.size]
                    val s = Sub(t.patch, t.midi, t.gainScale,
                        g.nextAt, t.gateSamples, glideFrom, t.velGain)
                    subs.add(s)
                    g.index++
                    g.nextAt += g.stepSamples
                }
            }
        }
        val blockStartAge = age
        val iter = subs.iterator()
        while (iter.hasNext()) {
            val s = iter.next()
            if (s.finished) { iter.remove(); continue }
            renderSub(s, mix, delayBus, reverbBus, chorusBus,
                offsetSamples, count, quality, blockStartAge)
            if (s.finished) iter.remove()
        }
        age += count
        if (subs.isEmpty() && arpGens.isEmpty()) finished = true
        if (released && subs.isEmpty()) finished = true
    }

    private fun renderSub(
        s: Sub, mix: FloatArray, delayBus: FloatArray,
        reverbBus: FloatArray, chorusBus: FloatArray,
        offsetSamples: Int, count: Int, qualityIn: Int,
        blockStartAge: Long
    ) {
        val patch = s.patch
        val startInBlock = (s.startAt - blockStartAge).toInt()
        val from = max(0, startInBlock)
        if (from >= count) return
        if (!s.started) s.started = true
        val lfoHz = 0.05 + patch.lfoRate * patch.lfoRate * 14.0
        val glideSec = patch.glide * 0.35
        val controlRate = if (qualityIn >= 3) 32 else 16
        for (i in from until count) {
            val t = s.age / 48000.0
            // Arp gate ends: release envelope, like the buffer did.
            if (s.gateSamples != Long.MAX_VALUE &&
                s.age >= s.gateSamples && s.releasedAt < 0) s.release()
            if (s.releasePending) s.release()
            if (s.age % controlRate == 0L) {
                s.env = s.envAt(t)
                s.fEnv = s.fEnvAt(t)
                s.lfo = Dsp.sinPhase(lfoHz * t).toDouble()
                var midiNow = s.baseMidi.toDouble()
                if (s.glideFrom != null && glideSec > 0.001 && t < glideSec) {
                    val fromMidi = s.glideFrom + patch.octave * 12 + patch.transpose
                    midiNow = fromMidi + (s.baseMidi - fromMidi) * (t / glideSec)
                }
                if (patch.lfoTarget == SynthLfoTarget.PITCH) {
                    midiNow += s.lfo * patch.lfoDepth * 0.6
                }
                s.freq = DesktopSynth.midiFreq(midiNow)
                s.pw = if (patch.lfoTarget == SynthLfoTarget.PULSE) {
                    (patch.pulseWidth + s.lfo * patch.lfoDepth * 0.3)
                        .toFloat().coerceIn(0.05f, 0.95f)
                } else patch.pulseWidth
                var cutoffNorm = patch.cutoff +
                    patch.filterEnvAmount * s.fEnv.toFloat() * 0.45f +
                    (patch.keyTrack * (midiNow - 60.0) / 96.0).toFloat()
                if (patch.lfoTarget == SynthLfoTarget.FILTER) {
                    cutoffNorm += (s.lfo * patch.lfoDepth * 0.35).toFloat()
                }
                cutoffNorm = cutoffNorm.coerceIn(0.02f, 0.99f)
                val cutoffHz = 60.0 * 2.0.pow(cutoffNorm * 7.5)
                s.filtF = min(0.95, 2.0 * Dsp.sinPhase(
                    min(cutoffHz, 48000 * 0.45) / (2.0 * 48000)))
                s.filtQ = 1.0 - patch.resonance * 0.92
            }
            // Release finished (or a zero-sustain patch decayed
            // away): the note has sounded its full envelope.
            if (s.releasedAt >= 0 &&
                s.age - s.releasedAt >
                ((patch.release + 0.05) * 48000).toLong()) {
                s.finished = true; return
            }
            if (s.releasedAt < 0 && patch.sustain < 0.001f &&
                t > patch.attack + patch.decay + 0.05 && s.env < 0.001) {
                s.finished = true; return
            }
            var quality = qualityIn
            if (s.dying && s.env < 0.10) quality = max(quality, 2)
            if (s.dying && s.env < 0.03) quality = 3
            if (quality >= 2 && s.dying && s.env < 0.04 &&
                s.tailFadeRemaining < 0) {
                s.tailFadeRemaining = 256
            }
            // Stride under a huge stack (v3.36): dying tails
            // every 4th sample, thinnest quality every 2nd
            // past the attack. Pitch/timing exact, waveform
            // steps coarser inside a dense mix.
            val stride = when {
                quality >= 2 && s.dying && s.env < 0.10 -> 4
                quality >= 3 && s.age > 1024 -> 2
                else -> 1
            }
            var mono: Double
            if (stride > 1 && s.age % stride != 0L) {
                mono = s.holdMono
            } else {
                val unisonCap = when (quality) {
                    0 -> 7; 1 -> 3; 2 -> 2; else -> 1
                }
                val useVoices = min(s.voices, unisonCap)
                val firstVoice = (s.voices - useVoices) / 2
                val skipOsc2 = quality >= 3 && patch.wave1 != SynthWave.NOISE &&
                    patch.oscMix <= 0.85f
                var sample = 0.0
                for (v in 0 until s.voices) {
                    val f1 = s.freq * s.detuneFactors[v]
                    s.phases1[v] += f1 / 48000.0
                    s.phases2[v] += f1 * s.osc2Factor / 48000.0
                    if (v < firstVoice || v >= firstVoice + useVoices) continue
                    val o1 = waveSample(patch.wave1, s.phases1[v], s.pw,
                        patch.fmAmount, quality)
                    sample += if (skipOsc2) o1 else {
                        val o2 = waveSample(patch.wave2, s.phases2[v], s.pw,
                            patch.fmAmount, quality)
                        o1 * (1.0 - patch.oscMix) + o2 * patch.oscMix
                    }
                }
                sample /= useVoices
                s.subPhase += (s.freq / 2.0) / 48000.0
                if (quality < 3 || patch.subLevel >= 0.2f) {
                    sample += Dsp.sinPhase(s.subPhase) * patch.subLevel * 0.7
                }
                val needsNoise = patch.noiseLevel > 0f ||
                    patch.wave1 == SynthWave.NOISE || patch.wave2 == SynthWave.NOISE
                if (needsNoise && (quality < 3 || patch.wave1 == SynthWave.NOISE ||
                        patch.noiseLevel > 0.3f)) {
                    val nLevel = max(patch.noiseLevel.toDouble(),
                        if (patch.wave1 == SynthWave.NOISE) 0.6 else 0.0)
                    sample += s.noise() * nLevel * 0.7
                }
                val high = sample - s.low - s.filtQ * s.band
                s.band += s.filtF * high
                s.low += s.filtF * s.band
                var filtered = when (patch.filterType) {
                    SynthFilterType.LOWPASS -> s.low
                    SynthFilterType.BANDPASS -> s.band
                    SynthFilterType.HIGHPASS -> high
                }
                filtered = distort(filtered, patch.distortion, patch.distortionType)
                var amp = s.env * s.velGain * patch.volume * s.gainScale
                if (patch.lfoTarget == SynthLfoTarget.VOLUME) {
                    amp *= 1.0 - patch.lfoDepth * 0.5 * (0.5 + 0.5 * s.lfo)
                }
                mono = filtered * amp * 0.55
                if (stride > 1) {
                    // Phases advance the full stride so pitch and
                    // timing stay exact while held samples repeat.
                    for (v in 0 until s.voices) {
                        val f1 = s.freq * s.detuneFactors[v]
                        s.phases1[v] += f1 / 48000.0 * (stride - 1)
                        s.phases2[v] += f1 * s.osc2Factor / 48000.0 *
                            (stride - 1)
                    }
                    s.subPhase += (s.freq / 2.0) / 48000.0 * (stride - 1)
                }
                s.holdMono = mono
            }
            if (s.tailFadeRemaining >= 0) {
                mono *= s.tailFadeRemaining / 256.0
                s.tailFadeRemaining--
                if (s.tailFadeRemaining < 0) s.finished = true
            }
            val idx = (offsetSamples + i) * 2
            if (idx in 0 until mix.size - 1) {
                val l = (mono * s.panL).toFloat()
                val r = (mono * s.panR).toFloat()
                mix[idx] += l
                mix[idx + 1] += r
                // Shared FX sends (v3.36): the patch's chorus /
                // delay / reverb amounts feed the session buses
                // every other sound uses, instead of private
                // per-voice FX buffers.
                if (patch.delay > 0.001f) {
                    delayBus[idx] += l * patch.delay
                    delayBus[idx + 1] += r * patch.delay
                }
                if (patch.reverb > 0.001f) {
                    reverbBus[idx] += l * patch.reverb * 0.8f
                    reverbBus[idx + 1] += r * patch.reverb * 0.8f
                }
                if (patch.chorus > 0.001f) {
                    chorusBus[idx] += l * patch.chorus * 0.6f
                    chorusBus[idx + 1] += r * patch.chorus * 0.6f
                }
            }
            s.age++
        }
    }
}
