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
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Desktop Synth Studio (v2.4.0): a real, playable synthesizer coded
 * natively for the PC/Linux app — free, like everything else here.
 * Original recipes only (260 sounds), generic names, no third-party
 * code, samples or presets.
 *
 *  - 2 oscillators (saw / square / pulse / sine / triangle /
 *    supersaw / FM / harmonic / noise) + sub + noise
 *  - state-variable filter (low / band / high) with envelope
 *  - amp ADSR + filter ADSR, LFO (filter/pitch/volume/pulse), glide
 *  - unison, chord mode, arpeggiator, transpose, octave
 *  - distortion (generic kinds), chorus, tempo delay, reverb
 *  - layered/split setups: up to 4 sounds on one key, key zones
 *  - record synth songs (notes + sound), play them with the grid
 *    and vocals, save them inside the project, export includes them
 *
 * Pure Kotlin, no UI imports: unit-testable, renders offline to
 * interleaved stereo FloatArray at 48 kHz, same as the rest of the
 * desktop engine, so what you hear is what you export.
 */

enum class SynthWave(val displayName: String) {
    SAW("Saw"), SQUARE("Square"), PULSE("Pulse"), SINE("Sine"),
    TRIANGLE("Triangle"), SUPERSAW("Supersaw"), FM("FM Bell"),
    HARMONIC("Harmonic"), NOISE("Noise")
}

enum class SynthFilterType(val displayName: String) {
    LOWPASS("Low-pass (dark)"), BANDPASS("Band-pass (thin)"),
    HIGHPASS("High-pass (bright)")
}

enum class SynthLfoTarget(val displayName: String) {
    FILTER("Filter wobble"), PITCH("Pitch vibrato"),
    VOLUME("Volume tremolo"), PULSE("Pulse width")
}

enum class SynthChord(val displayName: String, val intervals: List<Int>) {
    OFF("Off (single notes)", listOf(0)),
    POWER("Power chord", listOf(0, 7, 12)),
    MINOR("Minor chord", listOf(0, 3, 7)),
    MAJOR("Major chord", listOf(0, 4, 7)),
    MINOR7("Minor 7 chord", listOf(0, 3, 7, 10)),
    OCTAVES("Octaves", listOf(0, 12, 24))
}

enum class SynthArpMode(val displayName: String) {
    OFF("Off"), UP("Up"), DOWN("Down"), UPDOWN("Up-down"),
    RANDOM("Random"), OCTAVE("Octave bounce")
}

/** One synth sound: every knob, plain names, safe ranges. */
class SynthPatch(
    var name: String = "Init Synth",
    var category: String = "Lead",
    var wave1: SynthWave = SynthWave.SAW,
    var wave2: SynthWave = SynthWave.SQUARE,
    var osc2Semitones: Int = 0,
    var osc2DetuneCents: Double = 7.0,
    var oscMix: Float = 0.35f,
    var pulseWidth: Float = 0.5f,
    var subLevel: Float = 0.25f,
    var noiseLevel: Float = 0f,
    var fmAmount: Float = 0.4f,
    var unisonVoices: Int = 1,
    var unisonDetune: Float = 0.35f,
    var octave: Int = 0,
    var glide: Float = 0f,
    var filterType: SynthFilterType = SynthFilterType.LOWPASS,
    var cutoff: Float = 0.72f,
    var resonance: Float = 0.3f,
    var filterEnvAmount: Float = 0.35f,
    var keyTrack: Float = 0.5f,
    var attack: Float = 0.01f,
    var decay: Float = 0.25f,
    var sustain: Float = 0.7f,
    var release: Float = 0.3f,
    var filterAttack: Float = 0.01f,
    var filterDecay: Float = 0.3f,
    var filterSustain: Float = 0.4f,
    var filterRelease: Float = 0.3f,
    var lfoRate: Float = 0.35f,
    var lfoDepth: Float = 0f,
    var lfoTarget: SynthLfoTarget = SynthLfoTarget.FILTER,
    var distortion: Float = 0f,
    var distortionType: DistortionType = DistortionType.GRIT,
    var chorus: Float = 0.15f,
    var delay: Float = 0.12f,
    var reverb: Float = 0.2f,
    var volume: Float = 0.8f,
    var pan: Float = 0f,
    var chord: SynthChord = SynthChord.OFF,
    var arpMode: SynthArpMode = SynthArpMode.OFF,
    var arpRateSteps: Double = 0.5,
    var transpose: Int = 0,
    var touchSensitivity: Float = 0.7f
) {
    fun copy(): SynthPatch = SynthPatch(
        name, category, wave1, wave2, osc2Semitones, osc2DetuneCents,
        oscMix, pulseWidth, subLevel, noiseLevel, fmAmount,
        unisonVoices, unisonDetune, octave, glide, filterType, cutoff,
        resonance, filterEnvAmount, keyTrack, attack, decay, sustain,
        release, filterAttack, filterDecay, filterSustain, filterRelease,
        lfoRate, lfoDepth, lfoTarget, distortion, distortionType,
        chorus, delay, reverb, volume, pan, chord, arpMode,
        arpRateSteps, transpose, touchSensitivity
    )

    fun clampAll(): SynthPatch {
        osc2Semitones = osc2Semitones.coerceIn(-24, 24)
        osc2DetuneCents = (if (osc2DetuneCents.isFinite()) osc2DetuneCents else 0.0).coerceIn(-100.0, 100.0)
        oscMix = (if (oscMix.isFinite()) oscMix else 0.35f).coerceIn(0f, 1f)
        pulseWidth = (if (pulseWidth.isFinite()) pulseWidth else 0.5f).coerceIn(0.05f, 0.95f)
        subLevel = (if (subLevel.isFinite()) subLevel else 0.25f).coerceIn(0f, 1f)
        noiseLevel = (if (noiseLevel.isFinite()) noiseLevel else 0f).coerceIn(0f, 1f)
        fmAmount = (if (fmAmount.isFinite()) fmAmount else 0.4f).coerceIn(0f, 1f)
        unisonVoices = unisonVoices.coerceIn(1, 7)
        unisonDetune = (if (unisonDetune.isFinite()) unisonDetune else 0.35f).coerceIn(0f, 1f)
        octave = octave.coerceIn(-2, 2)
        glide = (if (glide.isFinite()) glide else 0f).coerceIn(0f, 1f)
        cutoff = (if (cutoff.isFinite()) cutoff else 0.72f).coerceIn(0f, 1f)
        resonance = (if (resonance.isFinite()) resonance else 0.3f).coerceIn(0f, 0.98f)
        filterEnvAmount = (if (filterEnvAmount.isFinite()) filterEnvAmount else 0.35f).coerceIn(-1f, 1f)
        keyTrack = (if (keyTrack.isFinite()) keyTrack else 0.5f).coerceIn(0f, 1f)
        attack = (if (attack.isFinite()) attack else 0.01f).coerceIn(0.001f, 2f)
        decay = (if (decay.isFinite()) decay else 0.25f).coerceIn(0.01f, 3f)
        sustain = (if (sustain.isFinite()) sustain else 0.7f).coerceIn(0f, 1f)
        release = (if (release.isFinite()) release else 0.3f).coerceIn(0.01f, 4f)
        filterAttack = (if (filterAttack.isFinite()) filterAttack else 0.01f).coerceIn(0.001f, 2f)
        filterDecay = (if (filterDecay.isFinite()) filterDecay else 0.3f).coerceIn(0.01f, 3f)
        filterSustain = (if (filterSustain.isFinite()) filterSustain else 0.4f).coerceIn(0f, 1f)
        filterRelease = (if (filterRelease.isFinite()) filterRelease else 0.3f).coerceIn(0.01f, 4f)
        lfoRate = (if (lfoRate.isFinite()) lfoRate else 0.35f).coerceIn(0f, 1f)
        lfoDepth = (if (lfoDepth.isFinite()) lfoDepth else 0f).coerceIn(0f, 1f)
        distortion = (if (distortion.isFinite()) distortion else 0f).coerceIn(0f, 1f)
        chorus = (if (chorus.isFinite()) chorus else 0.15f).coerceIn(0f, 1f)
        delay = (if (delay.isFinite()) delay else 0.12f).coerceIn(0f, 1f)
        reverb = (if (reverb.isFinite()) reverb else 0.2f).coerceIn(0f, 1f)
        volume = (if (volume.isFinite()) volume else 0.8f).coerceIn(0f, 1.2f)
        pan = (if (pan.isFinite()) pan else 0f).coerceIn(-1f, 1f)
        arpRateSteps = (if (arpRateSteps.isFinite()) arpRateSteps else 0.5).coerceIn(0.25, 4.0)
        transpose = transpose.coerceIn(-12, 12)
        touchSensitivity = (if (touchSensitivity.isFinite()) touchSensitivity else 0.7f).coerceIn(0f, 1f)
        return this
    }
}

object SynthPresets {
    private fun p(
        name: String, category: String,
        block: SynthPatch.() -> Unit
    ): SynthPatch = SynthPatch(name, category).apply(block).clampAll()

    val ALL: List<SynthPatch> = listOf(
        p("Factory Reese Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2DetuneCents = 18.0
            oscMix = 0.5f; subLevel = 0.5f; cutoff = 0.45f
            resonance = 0.45f; distortion = 0.35f; sustain = 0.85f
            octave = -1
        },
        p("Sub Pulse Bass", "Bass") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; subLevel = 0.8f
            cutoff = 0.5f; sustain = 0.9f; octave = -1
            attack = 0.005f; decay = 0.4f
        },
        p("Acid Squelch Bass", "Bass") {
            wave1 = SynthWave.SAW; oscMix = 0f; subLevel = 0.2f
            cutoff = 0.35f; resonance = 0.85f; filterEnvAmount = 0.8f
            filterDecay = 0.18f; glide = 0.45f; distortion = 0.25f
            distortionType = DistortionType.CRUNCH; octave = -1
        },
        p("Dark Club Bass", "Bass") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SINE; osc2Semitones = -12
            oscMix = 0.4f; subLevel = 0.6f; cutoff = 0.55f
            sustain = 0.8f; octave = -1; chorus = 0.05f
        },
        p("Growl Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            oscMix = 0.45f; lfoTarget = SynthLfoTarget.FILTER; lfoDepth = 0.65f
            lfoRate = 0.55f; cutoff = 0.6f; resonance = 0.6f
            distortion = 0.5f; distortionType = DistortionType.FUZZ; octave = -1
        },
        p("Hollow Square Bass", "Bass") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.25f; oscMix = 0.15f
            wave2 = SynthWave.SINE; subLevel = 0.45f; cutoff = 0.65f
            sustain = 0.75f; octave = -1
        },
        p("Terror Sub Drop", "Bass") {
            wave1 = SynthWave.SINE; subLevel = 1f; oscMix = 0f
            cutoff = 0.4f; sustain = 1f; release = 1.2f
            octave = -2; distortion = 0.15f
        },
        p("Rust Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; oscMix = 0.18f
            noiseLevel = 0.12f; cutoff = 0.5f; distortion = 0.65f
            distortionType = DistortionType.BITCRUSH; sustain = 0.8f; octave = -1
        },
        p("Cathedral Scream Lead", "Lead") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.5f; oscMix = 0.5f; cutoff = 0.85f
            reverb = 0.55f; delay = 0.3f; sustain = 0.9f
            release = 0.8f; glide = 0.2f
        },
        p("Supersaw Anthem", "Lead") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SUPERSAW; unisonVoices = 7
            unisonDetune = 0.7f; oscMix = 0.5f; cutoff = 0.9f
            chorus = 0.35f; reverb = 0.4f; sustain = 0.9f
            chord = SynthChord.POWER
        },
        p("Glass Lead", "Lead") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; fmAmount = 0.55f
            oscMix = 0.3f; cutoff = 0.9f; delay = 0.35f
            reverb = 0.45f; sustain = 0.65f; release = 0.9f
        },
        p("Riot Lead", "Lead") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 12
            oscMix = 0.4f; cutoff = 0.8f; distortion = 0.45f
            distortionType = DistortionType.HARSH_CLIP; sustain = 0.85f
        },
        p("Widow Lead", "Lead") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 12
            oscMix = 0.35f; glide = 0.55f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.25f; lfoRate = 0.45f; reverb = 0.5f
            delay = 0.25f; sustain = 0.9f
        },
        p("Neon Square Lead", "Lead") {
            wave1 = SynthWave.SQUARE; oscMix = 0.2f; wave2 = SynthWave.SQUARE
            osc2DetuneCents = 9.0; cutoff = 0.85f; chorus = 0.3f
            sustain = 0.8f
        },
        p("Siren Lead", "Lead") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; oscMix = 0.4f
            lfoTarget = SynthLfoTarget.PITCH; lfoDepth = 0.8f; lfoRate = 0.3f
            glide = 0.7f; sustain = 1f; reverb = 0.3f
        },
        p("Bitcrush Lead", "Lead") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.35f; oscMix = 0.25f
            distortion = 0.7f; distortionType = DistortionType.BITCRUSH; cutoff = 0.75f
            sustain = 0.8f
        },
        p("Dark Pad", "Pad") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.45f; oscMix = 0.5f; attack = 0.7f
            decay = 1.2f; sustain = 0.8f; release = 1.8f
            cutoff = 0.45f; chorus = 0.5f; reverb = 0.65f
            chord = SynthChord.MINOR
        },
        p("Funeral Pad", "Pad") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 12
            oscMix = 0.4f; attack = 0.9f; sustain = 0.85f
            release = 2.2f; cutoff = 0.5f; reverb = 0.7f
            chord = SynthChord.MINOR7
        },
        p("Terror Choir Pad", "Pad") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.35f; oscMix = 0.45f; attack = 0.5f
            sustain = 0.85f; release = 1.6f; filterType = SynthFilterType.BANDPASS
            cutoff = 0.55f; resonance = 0.55f; reverb = 0.6f
            chord = SynthChord.MINOR
        },
        p("Moonlight Pad", "Pad") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; fmAmount = 0.3f
            oscMix = 0.4f; attack = 0.6f; sustain = 0.8f
            release = 2f; chorus = 0.45f; reverb = 0.65f
            delay = 0.25f
        },
        p("Dark Strings", "Pad") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; unisonVoices = 7
            unisonDetune = 0.55f; oscMix = 0.5f; attack = 0.35f
            sustain = 0.85f; release = 1.2f; cutoff = 0.55f
            chorus = 0.4f; reverb = 0.5f
        },
        p("Ghost Pad", "Pad") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.SINE; osc2DetuneCents = 14.0
            oscMix = 0.5f; attack = 1.1f; sustain = 0.9f
            release = 2.5f; noiseLevel = 0.05f; reverb = 0.75f
            lfoTarget = SynthLfoTarget.VOLUME; lfoDepth = 0.3f; lfoRate = 0.2f
        },
        p("Dark Pluck", "Pluck") {
            wave1 = SynthWave.SAW; oscMix = 0.25f; wave2 = SynthWave.SQUARE
            cutoff = 0.4f; filterEnvAmount = 0.85f; filterDecay = 0.22f
            decay = 0.35f; sustain = 0.15f; release = 0.4f
            delay = 0.3f; reverb = 0.35f
        },
        p("Glass Pluck", "Pluck") {
            wave1 = SynthWave.FM; fmAmount = 0.6f; oscMix = 0.2f
            decay = 0.5f; sustain = 0.1f; release = 0.7f
            delay = 0.4f; reverb = 0.5f
        },
        p("Factory Arp", "Arp") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; oscMix = 0.4f
            cutoff = 0.65f; resonance = 0.5f; decay = 0.25f
            sustain = 0.3f; arpMode = SynthArpMode.UP; arpRateSteps = 0.5
            chord = SynthChord.MINOR; delay = 0.25f
        },
        p("Midnight Arp", "Arp") {
            wave1 = SynthWave.SAW; unisonVoices = 3; unisonDetune = 0.4f
            cutoff = 0.55f; filterEnvAmount = 0.6f; filterDecay = 0.2f
            decay = 0.3f; sustain = 0.25f; arpMode = SynthArpMode.UPDOWN
            arpRateSteps = 0.5; chord = SynthChord.MINOR7; delay = 0.35f
            reverb = 0.4f
        },
        p("Siren Arp", "Arp") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.3f; oscMix = 0.3f
            cutoff = 0.8f; decay = 0.2f; sustain = 0.35f
            arpMode = SynthArpMode.OCTAVE; arpRateSteps = 0.25; delay = 0.2f
        },
        p("Random Machine Arp", "Arp") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; oscMix = 0.4f
            cutoff = 0.6f; decay = 0.22f; sustain = 0.3f
            arpMode = SynthArpMode.RANDOM; arpRateSteps = 0.5; chord = SynthChord.MINOR
            distortion = 0.25f
        },
        p("Moonlit Piano Keys", "Keys") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 12
            oscMix = 0.25f; attack = 0.004f; decay = 0.9f
            sustain = 0.35f; release = 0.8f; cutoff = 0.7f
            reverb = 0.4f
        },
        p("Dark Bell Keys", "Keys") {
            wave1 = SynthWave.FM; fmAmount = 0.75f; oscMix = 0.15f
            decay = 1.4f; sustain = 0.08f; release = 1.6f
            delay = 0.3f; reverb = 0.6f
        },
        p("Funeral Organ", "Keys") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -12
            oscMix = 0.45f; subLevel = 0.4f; attack = 0.03f
            sustain = 0.95f; release = 0.5f; cutoff = 0.6f
            reverb = 0.55f; chord = SynthChord.MINOR
        },
        p("Tape Keys", "Keys") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; oscMix = 0.35f
            decay = 0.8f; sustain = 0.4f; release = 0.7f
            lfoTarget = SynthLfoTarget.PITCH; lfoDepth = 0.12f; lfoRate = 0.25f
            chorus = 0.35f; cutoff = 0.55f
        },
        p("Harpsichord Dark", "Keys") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.18f; oscMix = 0.3f
            wave2 = SynthWave.SAW; osc2Semitones = 12; decay = 0.55f
            sustain = 0.12f; release = 0.35f; cutoff = 0.8f
            reverb = 0.35f
        },
        p("Factory Drone", "Industrial") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            oscMix = 0.5f; subLevel = 0.5f; attack = 0.8f
            sustain = 1f; release = 2f; cutoff = 0.4f
            distortion = 0.55f; distortionType = DistortionType.FUZZ; noiseLevel = 0.08f
            octave = -1; reverb = 0.5f
        },
        p("Steam Hiss Synth", "Industrial") {
            wave1 = SynthWave.NOISE; wave2 = SynthWave.SINE; oscMix = 0.25f
            noiseLevel = 0.7f; filterType = SynthFilterType.BANDPASS; cutoff = 0.7f
            resonance = 0.6f; attack = 0.25f; sustain = 0.8f
            release = 1f; lfoTarget = SynthLfoTarget.FILTER; lfoDepth = 0.5f
            lfoRate = 0.4f
        },
        p("Metal Clang Synth", "Industrial") {
            wave1 = SynthWave.FM; fmAmount = 0.95f; wave2 = SynthWave.NOISE
            oscMix = 0.2f; noiseLevel = 0.25f; decay = 0.7f
            sustain = 0.05f; release = 0.9f; distortion = 0.35f
            distortionType = DistortionType.CRUNCH; reverb = 0.45f
        },
        p("Alarm Synth", "Industrial") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SQUARE; osc2Semitones = 12
            oscMix = 0.45f; sustain = 0.9f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.45f; lfoRate = 0.65f; cutoff = 0.85f
            distortion = 0.3f
        },
        p("Breakdown Chug Synth", "Industrial") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            oscMix = 0.45f; subLevel = 0.55f; cutoff = 0.5f
            distortion = 0.7f; distortionType = DistortionType.HARSH_CLIP; decay = 0.3f
            sustain = 0.55f; octave = -1
        },
        p("Comb Terror", "FX") {
            wave1 = SynthWave.SAW; unisonVoices = 3; unisonDetune = 0.25f
            filterType = SynthFilterType.BANDPASS; cutoff = 0.5f; resonance = 0.9f
            sustain = 0.85f; release = 1.1f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.7f; lfoRate = 0.5f; reverb = 0.5f
        },
        p("Space Drone", "FX") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2DetuneCents = 11.0
            oscMix = 0.45f; attack = 1.4f; sustain = 1f
            release = 3f; chorus = 0.55f; delay = 0.45f
            reverb = 0.8f
        },
        p("Wobble Machine", "FX") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; oscMix = 0.45f
            cutoff = 0.65f; resonance = 0.65f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.9f; lfoRate = 0.6f; sustain = 0.9f
            distortion = 0.35f; octave = -1
        },
        p("Pulse Ghost", "FX") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.5f; oscMix = 0.2f
            lfoTarget = SynthLfoTarget.PULSE; lfoDepth = 0.8f; lfoRate = 0.35f
            attack = 0.4f; sustain = 0.85f; release = 1.4f
            chorus = 0.4f; reverb = 0.6f
        },
        p("Grand Hall Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; oscMix = 0.35f
            attack = 0.003f; decay = 1.1f; sustain = 0.3f
            release = 0.9f; cutoff = 0.75f; reverb = 0.45f
        },
        p("Dark Pop Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 12
            oscMix = 0.3f; decay = 0.8f; sustain = 0.35f
            release = 0.6f; cutoff = 0.65f; chorus = 0.15f
            reverb = 0.3f
        },
        p("Electric Piano Glow", "Piano") {
            wave1 = SynthWave.FM; fmAmount = 0.35f; wave2 = SynthWave.SINE
            oscMix = 0.4f; decay = 1f; sustain = 0.35f
            release = 0.8f; chorus = 0.4f; reverb = 0.35f
        },
        p("Piano and Pad", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.4f; oscMix = 0.45f; attack = 0.02f
            decay = 1.2f; sustain = 0.55f; release = 1.6f
            cutoff = 0.55f; chorus = 0.4f; reverb = 0.55f
            chord = SynthChord.MINOR
        },
        p("Chapel Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -12
            oscMix = 0.4f; subLevel = 0.35f; attack = 0.04f
            sustain = 0.95f; release = 0.7f; cutoff = 0.6f
            reverb = 0.65f
        },
        p("Rock Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; oscMix = 0.35f
            attack = 0.01f; sustain = 0.92f; release = 0.25f
            cutoff = 0.75f; distortion = 0.3f; distortionType = DistortionType.TUBE
            chorus = 0.3f
        },
        p("Percussive Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; oscMix = 0.2f; attack = 0.003f
            decay = 0.35f; sustain = 0.65f; release = 0.3f
            cutoff = 0.8f; reverb = 0.3f
        },
        p("String Ensemble", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; unisonVoices = 7
            unisonDetune = 0.6f; oscMix = 0.5f; attack = 0.25f
            sustain = 0.88f; release = 1.1f; cutoff = 0.6f
            chorus = 0.45f; reverb = 0.5f
        },
        p("Staccato Strings", "Strings") {
            wave1 = SynthWave.SAW; unisonVoices = 5; unisonDetune = 0.45f
            attack = 0.01f; decay = 0.3f; sustain = 0.2f
            release = 0.35f; cutoff = 0.7f; reverb = 0.4f
        },
        p("Pizzicato Strings", "Strings") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; oscMix = 0.3f
            attack = 0.003f; decay = 0.28f; sustain = 0.05f
            release = 0.3f; cutoff = 0.65f
        },
        p("Synth Strings 80s", "Strings") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.5f; oscMix = 0.45f; attack = 0.3f
            sustain = 0.9f; release = 1.3f; cutoff = 0.5f
            chorus = 0.55f; reverb = 0.45f
        },
        p("Dark Brass", "Brass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2DetuneCents = 8.0
            oscMix = 0.45f; attack = 0.06f; sustain = 0.85f
            release = 0.4f; cutoff = 0.45f; filterEnvAmount = 0.65f
            filterAttack = 0.05f; filterDecay = 0.4f; reverb = 0.35f
            chord = SynthChord.POWER
        },
        p("Synth Brass Stab", "Brass") {
            wave1 = SynthWave.SAW; unisonVoices = 3; unisonDetune = 0.3f
            attack = 0.01f; decay = 0.35f; sustain = 0.45f
            release = 0.3f; cutoff = 0.55f; filterEnvAmount = 0.8f
            filterDecay = 0.25f; chorus = 0.25f; chord = SynthChord.MINOR
        },
        p("Soft Horn", "Brass") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SAW; oscMix = 0.4f
            attack = 0.12f; sustain = 0.85f; release = 0.6f
            cutoff = 0.45f; reverb = 0.5f
        },
        p("Clean Guitar-ish", "Guitar") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.3f; wave2 = SynthWave.TRIANGLE
            oscMix = 0.35f; attack = 0.004f; decay = 0.7f
            sustain = 0.25f; release = 0.5f; cutoff = 0.7f
            chorus = 0.25f; reverb = 0.3f
        },
        p("Distortion Guitar-ish", "Guitar") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            oscMix = 0.4f; subLevel = 0.3f; cutoff = 0.55f
            distortion = 0.75f; distortionType = DistortionType.CRUNCH; sustain = 0.7f
            chord = SynthChord.POWER; octave = -1
        },
        p("Muted Chug Guitar-ish", "Guitar") {
            wave1 = SynthWave.SAW; oscMix = 0.3f; wave2 = SynthWave.SQUARE
            cutoff = 0.4f; filterEnvAmount = 0.5f; filterDecay = 0.12f
            decay = 0.18f; sustain = 0.25f; release = 0.15f
            distortion = 0.65f; octave = -1
        },
        p("Choir Aahs", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; unisonVoices = 5
            unisonDetune = 0.3f; oscMix = 0.4f; attack = 0.45f
            sustain = 0.9f; release = 1.5f; filterType = SynthFilterType.BANDPASS
            cutoff = 0.5f; resonance = 0.45f; chorus = 0.4f
            reverb = 0.65f; chord = SynthChord.MINOR
        },
        p("Dark Choir Oohs", "Choir") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.HARMONIC; oscMix = 0.45f
            attack = 0.6f; sustain = 0.9f; release = 1.8f
            cutoff = 0.45f; reverb = 0.7f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.25f; lfoRate = 0.22f
        },
        p("Flute-ish Lead", "Lead") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; oscMix = 0.35f
            noiseLevel = 0.06f; attack = 0.05f; sustain = 0.9f
            release = 0.4f; cutoff = 0.7f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.18f; lfoRate = 0.5f; reverb = 0.4f
        },
        p("Clarinet-ish", "Lead") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SINE; oscMix = 0.35f
            attack = 0.04f; sustain = 0.88f; release = 0.3f
            cutoff = 0.45f; reverb = 0.35f
        },
        p("Music Box", "Keys") {
            wave1 = SynthWave.FM; fmAmount = 0.5f; oscMix = 0.1f
            decay = 1.2f; sustain = 0.03f; release = 1.4f
            delay = 0.35f; reverb = 0.55f; octave = 1
        },
        p("Vibraphone Glow", "Keys") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; fmAmount = 0.25f
            oscMix = 0.35f; decay = 1.3f; sustain = 0.15f
            release = 1.5f; chorus = 0.35f; reverb = 0.5f
            lfoTarget = SynthLfoTarget.VOLUME; lfoDepth = 0.35f; lfoRate = 0.45f
        },
        p("Harpsichord Bright", "Keys") {
            wave1 = SynthWave.PULSE; pulseWidth = 0.15f; wave2 = SynthWave.SAW
            osc2Semitones = 12; oscMix = 0.35f; decay = 0.5f
            sustain = 0.1f; release = 0.3f; cutoff = 0.85f
        },
        p("Dance Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SQUARE; oscMix = 0.3f
            decay = 0.45f; sustain = 0.3f; release = 0.35f
            cutoff = 0.8f; chorus = 0.2f; delay = 0.2f
            chord = SynthChord.MINOR
        },
        p("Trance Gate Synth", "Arp") {
            wave1 = SynthWave.SUPERSAW; unisonVoices = 5; unisonDetune = 0.5f
            cutoff = 0.75f; sustain = 0.9f; arpMode = SynthArpMode.UP
            arpRateSteps = 0.25; chord = SynthChord.MINOR; delay = 0.3f
            reverb = 0.4f
        },
        p("House Organ Bass", "Bass") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -12
            oscMix = 0.4f; subLevel = 0.5f; decay = 0.4f
            sustain = 0.6f; release = 0.25f; cutoff = 0.6f
            octave = -1
        },
        p("Finger Bass-ish", "Bass") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; oscMix = 0.35f
            subLevel = 0.45f; attack = 0.004f; decay = 0.5f
            sustain = 0.55f; release = 0.3f; cutoff = 0.6f
            octave = -1
        },
        p("Coffin Sub Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.35f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.32f
            resonance = 0.3f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.25f; sustain = 0.55f
            release = 0.2f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.GRIT; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("EBM Stomp Bass", "Bass") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.475f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = -1
            glide = 0.271f; filterType = SynthFilterType.LOWPASS; cutoff = 0.47f
            resonance = 0.592f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.01f; decay = 0.512f; sustain = 0.917f
            release = 0.325f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; distortion = 0.748f
            distortionType = DistortionType.CRUNCH; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Aggro Growl Bass", "Bass") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.6f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = -1
            glide = 0.542f; filterType = SynthFilterType.LOWPASS; cutoff = 0.62f
            resonance = 0.342f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.017f; decay = 0.287f; sustain = 0.85f
            release = 0.45f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; distortion = 0.645f
            distortionType = DistortionType.FUZZ; chorus = 0.096f; delay = 0.417f
            reverb = 0.638f; volume = 0.8f; pan = -0.292f
        },
        p("Velvet Sub Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.725f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = -1
            glide = 0.108f; filterType = SynthFilterType.LOWPASS; cutoff = 0.38f
            resonance = 0.633f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.006f; decay = 0.55f; sustain = 0.783f
            release = 0.575f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Iron Pulse Bass", "Bass") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.85f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = -1
            glide = 0.379f; filterType = SynthFilterType.LOWPASS; cutoff = 0.53f
            resonance = 0.383f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.013f; decay = 0.325f; sustain = 0.717f
            release = 0.7f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Night Drive Bass", "Bass") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.433f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = -1
            glide = 0.65f; filterType = SynthFilterType.LOWPASS; cutoff = 0.68f
            resonance = 0.675f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.02f; decay = 0.587f; sustain = 0.65f
            release = 0.283f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; distortion = 0.335f
            distortionType = DistortionType.TUBE; chorus = 0.462f; delay = 0.5f
            reverb = 0.312f; volume = 0.7f; pan = 0.175f
        },
        p("Squelch Machine Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.558f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 1; unisonDetune = 0.338f; octave = -1
            glide = 0.217f; filterType = SynthFilterType.LOWPASS; cutoff = 0.44f
            resonance = 0.425f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.009f; decay = 0.362f; sustain = 0.583f
            release = 0.408f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; distortion = 0.232f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.188f; delay = 0.167f
            reverb = 0.204f; volume = 0.775f; pan = -0.175f
        },
        p("Hollow Tomb Bass", "Bass") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.683f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 3; unisonDetune = 0.658f; octave = -1
            glide = 0.488f; filterType = SynthFilterType.LOWPASS; cutoff = 0.59f
            resonance = 0.717f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.016f; decay = 0.625f; sustain = 0.95f
            release = 0.533f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Rubber Dark Bass", "Bass") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.808f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = -1
            glide = 0.054f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.467f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.004f; decay = 0.4f; sustain = 0.883f
            release = 0.658f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; distortion = 0.697f
            distortionType = DistortionType.CRUNCH; chorus = 0.233f; delay = 0.042f
            reverb = 0.692f; volume = 0.925f; pan = -0.117f
        },
        p("Sawtooth Menace Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.392f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = -1
            glide = 0.325f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.758f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.011f; decay = 0.662f; sustain = 0.817f
            release = 0.242f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Deep Pressure Bass", "Bass") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.517f; noiseLevel = 0.06f; fmAmount = 0.467f
            unisonVoices = 1; unisonDetune = 0.429f; octave = -1
            glide = 0.596f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.508f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.019f; decay = 0.438f; sustain = 0.75f
            release = 0.367f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; distortion = 0.49f
            distortionType = DistortionType.BITCRUSH; chorus = 0.279f; delay = 0.458f
            reverb = 0.475f; volume = 0.75f; pan = -0.058f
        },
        p("Gravel Bass", "Bass") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.642f; noiseLevel = 0.04f; fmAmount = 0.2f
            unisonVoices = 3; unisonDetune = 0.75f; octave = -1
            glide = 0.163f; filterType = SynthFilterType.LOWPASS; cutoff = 0.41f
            resonance = 0.8f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.007f; decay = 0.7f; sustain = 0.683f
            release = 0.492f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Mono Club Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.767f; noiseLevel = 0.02f; fmAmount = 0.367f
            unisonVoices = 1; unisonDetune = 0.475f; octave = -1
            glide = 0.433f; filterType = SynthFilterType.LOWPASS; cutoff = 0.56f
            resonance = 0.55f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.014f; decay = 0.475f; sustain = 0.617f
            release = 0.617f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; distortion = 0.283f
            distortionType = DistortionType.TUBE; chorus = 0.325f; delay = 0.333f
            reverb = 0.258f; volume = 0.9f; pan = 0.0f
        },
        p("Wobble Tomb Bass", "Bass") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.35f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.32f
            resonance = 0.3f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.25f; sustain = 0.55f
            release = 0.2f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Analog Dread Bass", "Bass") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -11.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.475f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 1; unisonDetune = 0.521f; octave = -1
            glide = 0.271f; filterType = SynthFilterType.LOWPASS; cutoff = 0.47f
            resonance = 0.592f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.01f; decay = 0.512f; sustain = 0.917f
            release = 0.325f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; distortion = 0.748f
            distortionType = DistortionType.GRIT; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Pulse Hammer Bass", "Bass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            osc2DetuneCents = 7.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.6f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 3; unisonDetune = 0.246f; octave = -1
            glide = 0.542f; filterType = SynthFilterType.LOWPASS; cutoff = 0.62f
            resonance = 0.342f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.017f; decay = 0.287f; sustain = 0.85f
            release = 0.45f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.204f; lfoRate = 0.645f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Sub Cathedral Bass", "Bass") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -14.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.725f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 1; unisonDetune = 0.567f; octave = -1
            glide = 0.108f; filterType = SynthFilterType.LOWPASS; cutoff = 0.38f
            resonance = 0.633f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.006f; decay = 0.55f; sustain = 0.783f
            release = 0.575f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.583f; lfoRate = 0.225f; distortion = 0.542f
            distortionType = DistortionType.FUZZ; chorus = 0.417f; delay = 0.083f
            reverb = 0.529f; volume = 0.875f; pan = 0.117f
        },
        p("Fifth Shadow Bass", "Bass") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = -7.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.85f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 3; unisonDetune = 0.292f; octave = -1
            glide = 0.379f; filterType = SynthFilterType.LOWPASS; cutoff = 0.53f
            resonance = 0.383f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.013f; decay = 0.325f; sustain = 0.717f
            release = 0.7f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; distortion = 0.438f
            distortionType = DistortionType.BITCRUSH; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Banshee Lead", "Lead") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.2f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.004f; decay = 0.3f; sustain = 0.65f
            release = 0.35f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.GRIT; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Laser Funeral Lead", "Lead") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.271f; filterType = SynthFilterType.LOWPASS; cutoff = 0.746f
            resonance = 0.433f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.036f; decay = 0.65f; sustain = 0.925f
            release = 0.537f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; distortion = 0.748f
            distortionType = DistortionType.CRUNCH; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Velvet Knife Lead", "Lead") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 5; unisonDetune = 0.246f; octave = 0
            glide = 0.542f; filterType = SynthFilterType.LOWPASS; cutoff = 0.892f
            resonance = 0.233f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.067f; decay = 0.35f; sustain = 0.875f
            release = 0.725f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; distortion = 0.645f
            distortionType = DistortionType.FUZZ; chorus = 0.096f; delay = 0.417f
            reverb = 0.638f; volume = 0.8f; pan = -0.292f
        },
        p("Ghost Siren Lead", "Lead") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.533f
            unisonVoices = 7; unisonDetune = 0.567f; octave = 0
            glide = 0.108f; filterType = SynthFilterType.LOWPASS; cutoff = 0.658f
            resonance = 0.467f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.017f; decay = 0.7f; sustain = 0.825f
            release = 0.913f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Chrome Widow Lead", "Lead") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 1
            glide = 0.379f; filterType = SynthFilterType.LOWPASS; cutoff = 0.804f
            resonance = 0.267f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.048f; decay = 0.4f; sustain = 0.775f
            release = 1.1f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Analog Scream Lead", "Lead") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.TRIANGLE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 0
            glide = 0.65f; filterType = SynthFilterType.LOWPASS; cutoff = 0.95f
            resonance = 0.5f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.08f; decay = 0.75f; sustain = 0.725f
            release = 0.475f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; distortion = 0.335f
            distortionType = DistortionType.TUBE; chorus = 0.462f; delay = 0.5f
            reverb = 0.312f; volume = 0.7f; pan = 0.175f
        },
        p("Frozen Star Lead", "Lead") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 5; unisonDetune = 0.338f; octave = 0
            glide = 0.217f; filterType = SynthFilterType.LOWPASS; cutoff = 0.717f
            resonance = 0.3f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.029f; decay = 0.45f; sustain = 0.675f
            release = 0.663f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; distortion = 0.232f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.188f; delay = 0.167f
            reverb = 0.204f; volume = 0.775f; pan = -0.175f
        },
        p("Razor Choir Lead", "Lead") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 7; unisonDetune = 0.658f; octave = 0
            glide = 0.488f; filterType = SynthFilterType.LOWPASS; cutoff = 0.862f
            resonance = 0.533f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.061f; decay = 0.8f; sustain = 0.95f
            release = 0.85f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Midnight Razor Lead", "Lead") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = 0
            glide = 0.054f; filterType = SynthFilterType.LOWPASS; cutoff = 0.629f
            resonance = 0.333f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.01f; decay = 0.5f; sustain = 0.9f
            release = 1.038f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; distortion = 0.697f
            distortionType = DistortionType.CRUNCH; chorus = 0.233f; delay = 0.042f
            reverb = 0.692f; volume = 0.925f; pan = -0.117f
        },
        p("Pulse Phantom Lead", "Lead") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.7f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 1
            glide = 0.325f; filterType = SynthFilterType.LOWPASS; cutoff = 0.775f
            resonance = 0.567f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.042f; decay = 0.85f; sustain = 0.85f
            release = 0.412f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Distant Alarm Lead", "Lead") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.133f; noiseLevel = 0.06f; fmAmount = 0.467f
            unisonVoices = 5; unisonDetune = 0.429f; octave = 0
            glide = 0.596f; filterType = SynthFilterType.LOWPASS; cutoff = 0.921f
            resonance = 0.367f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.074f; decay = 0.55f; sustain = 0.8f
            release = 0.6f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; distortion = 0.49f
            distortionType = DistortionType.BITCRUSH; chorus = 0.279f; delay = 0.458f
            reverb = 0.475f; volume = 0.75f; pan = -0.058f
        },
        p("Velour Lead", "Lead") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.TRIANGLE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.233f; noiseLevel = 0.04f; fmAmount = 0.2f
            unisonVoices = 7; unisonDetune = 0.75f; octave = 0
            glide = 0.163f; filterType = SynthFilterType.LOWPASS; cutoff = 0.688f
            resonance = 0.6f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.023f; decay = 0.9f; sustain = 0.75f
            release = 0.788f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Iron Butterfly Lead", "Lead") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.333f; noiseLevel = 0.02f; fmAmount = 0.367f
            unisonVoices = 1; unisonDetune = 0.475f; octave = 0
            glide = 0.433f; filterType = SynthFilterType.LOWPASS; cutoff = 0.833f
            resonance = 0.4f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.055f; decay = 0.6f; sustain = 0.7f
            release = 0.975f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; distortion = 0.283f
            distortionType = DistortionType.TUBE; chorus = 0.325f; delay = 0.333f
            reverb = 0.258f; volume = 0.9f; pan = 0.0f
        },
        p("Hollow Crown Lead", "Lead") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.2f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.004f; decay = 0.3f; sustain = 0.65f
            release = 0.35f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Static Angel Lead", "Lead") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 5; unisonDetune = 0.521f; octave = 1
            glide = 0.271f; filterType = SynthFilterType.LOWPASS; cutoff = 0.746f
            resonance = 0.433f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.036f; decay = 0.65f; sustain = 0.925f
            release = 0.537f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; distortion = 0.748f
            distortionType = DistortionType.GRIT; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Dagger Lead", "Lead") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.867f
            unisonVoices = 7; unisonDetune = 0.246f; octave = 0
            glide = 0.542f; filterType = SynthFilterType.LOWPASS; cutoff = 0.892f
            resonance = 0.233f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.067f; decay = 0.35f; sustain = 0.875f
            release = 0.725f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.204f; lfoRate = 0.645f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Moon Razor Lead", "Lead") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 1; unisonDetune = 0.567f; octave = 0
            glide = 0.108f; filterType = SynthFilterType.LOWPASS; cutoff = 0.658f
            resonance = 0.467f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.017f; decay = 0.7f; sustain = 0.825f
            release = 0.913f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.583f; lfoRate = 0.225f; distortion = 0.542f
            distortionType = DistortionType.FUZZ; chorus = 0.417f; delay = 0.083f
            reverb = 0.529f; volume = 0.875f; pan = 0.117f
        },
        p("Cathedral Laser Lead", "Lead") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 3; unisonDetune = 0.292f; octave = 0
            glide = 0.379f; filterType = SynthFilterType.LOWPASS; cutoff = 0.804f
            resonance = 0.267f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.048f; decay = 0.4f; sustain = 0.775f
            release = 1.1f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; distortion = 0.438f
            distortionType = DistortionType.BITCRUSH; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Emo Heart Lead", "Lead") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 5; unisonDetune = 0.613f; octave = 0
            glide = 0.65f; filterType = SynthFilterType.LOWPASS; cutoff = 0.95f
            resonance = 0.5f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.08f; decay = 0.75f; sustain = 0.725f
            release = 0.475f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.638f; lfoRate = 0.75f; distortion = 0.335f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.462f; delay = 0.5f
            reverb = 0.312f; volume = 0.7f; pan = 0.175f
        },
        p("Black Velvet Pad", "Pad") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.2f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.35f; decay = 0.8f; sustain = 0.7f
            release = 1.2f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f; chord = SynthChord.MINOR
        },
        p("Ashes Pad", "Pad") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 5; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.475f
            resonance = 0.433f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.787f; decay = 1.383f; sustain = 0.929f
            release = 1.65f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f; chord = SynthChord.MINOR7
        },
        p("Frozen Cathedral Pad", "Pad") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 7; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.233f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 1.225f; decay = 0.883f; sustain = 0.887f
            release = 2.1f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Slow Drowning Pad", "Pad") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.533f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.4f
            resonance = 0.467f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.525f; decay = 1.467f; sustain = 0.846f
            release = 2.55f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f; chord = SynthChord.OCTAVES
        },
        p("Velvet Fog Pad", "Pad") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 5; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.525f
            resonance = 0.267f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.962f; decay = 0.967f; sustain = 0.804f
            release = 3.0f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
            chord = SynthChord.MINOR
        },
        p("Iron Mist Pad", "Pad") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 7; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.5f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 1.4f; decay = 1.55f; sustain = 0.762f
            release = 1.5f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Dusk Prayer Pad", "Pad") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 3; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.3f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.7f; decay = 1.05f; sustain = 0.721f
            release = 1.95f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f; chord = SynthChord.MINOR
        },
        p("Hollow Heaven Pad", "Pad") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 5; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.575f
            resonance = 0.533f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 1.137f; decay = 1.633f; sustain = 0.95f
            release = 2.4f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f; chord = SynthChord.OCTAVES
        },
        p("Static Snow Pad", "Pad") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 7; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.375f
            resonance = 0.333f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.437f; decay = 1.133f; sustain = 0.908f
            release = 2.85f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Deep Water Pad", "Pad") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.7f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.567f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.875f; decay = 1.717f; sustain = 0.867f
            release = 1.35f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
            chord = SynthChord.MINOR7
        },
        p("Candle Smoke Pad", "Pad") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.133f; noiseLevel = 0.06f; fmAmount = 0.467f
            unisonVoices = 5; unisonDetune = 0.429f; octave = 0
            glide = 0.183f; filterType = SynthFilterType.LOWPASS; cutoff = 0.625f
            resonance = 0.367f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 1.312f; decay = 1.217f; sustain = 0.825f
            release = 1.8f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; chorus = 0.279f
            delay = 0.458f; reverb = 0.475f; volume = 0.75f
            pan = -0.058f; chord = SynthChord.MINOR
        },
        p("Night Garden Pad", "Pad") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.233f; noiseLevel = 0.04f; fmAmount = 0.2f
            unisonVoices = 7; unisonDetune = 0.75f; octave = 0
            glide = 0.05f; filterType = SynthFilterType.LOWPASS; cutoff = 0.425f
            resonance = 0.6f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.612f; decay = 1.8f; sustain = 0.783f
            release = 2.25f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Glass Tomb Pad", "Pad") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.333f; noiseLevel = 0.02f; fmAmount = 0.367f
            unisonVoices = 3; unisonDetune = 0.475f; octave = 0
            glide = 0.133f; filterType = SynthFilterType.LOWPASS; cutoff = 0.55f
            resonance = 0.4f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 1.05f; decay = 1.3f; sustain = 0.742f
            release = 2.7f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; chorus = 0.325f
            delay = 0.333f; reverb = 0.258f; volume = 0.9f
            pan = 0.0f; chord = SynthChord.MINOR
        },
        p("Slow Machine Pad", "Pad") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 5; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.2f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.35f; decay = 0.8f; sustain = 0.7f
            release = 1.2f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f; chord = SynthChord.MINOR7
        },
        p("Winter Veil Pad", "Pad") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 7; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.475f
            resonance = 0.433f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.787f; decay = 1.383f; sustain = 0.929f
            release = 1.65f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; distortion = 0.748f
            distortionType = DistortionType.GRIT; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Dread Bloom Pad", "Pad") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.867f
            unisonVoices = 3; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.233f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 1.225f; decay = 0.883f; sustain = 0.887f
            release = 2.1f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.204f; lfoRate = 0.645f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f; chord = SynthChord.OCTAVES
        },
        p("Widow Ensemble Strings", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 5; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.15f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.08f; decay = 0.5f; sustain = 0.7f
            release = 0.7f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Frozen Strings", "Strings") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 7; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.575f
            resonance = 0.325f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.255f; decay = 0.908f; sustain = 0.902f
            release = 0.975f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Candlelit Strings", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 5; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.7f
            resonance = 0.175f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.43f; decay = 0.558f; sustain = 0.865f
            release = 1.25f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Iron Curtain Strings", "Strings") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 7; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.35f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.15f; decay = 0.967f; sustain = 0.828f
            release = 1.525f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Slow Funeral Strings", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 5; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.625f
            resonance = 0.2f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.325f; decay = 0.617f; sustain = 0.792f
            release = 1.8f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Glass Strings", "Strings") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 7; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.75f
            resonance = 0.375f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.5f; decay = 1.025f; sustain = 0.755f
            release = 0.883f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Night Strings", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 5; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.55f
            resonance = 0.225f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.22f; decay = 0.675f; sustain = 0.718f
            release = 1.158f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Velvet Strings", "Strings") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 7; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.675f
            resonance = 0.4f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.395f; decay = 1.083f; sustain = 0.92f
            release = 1.433f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Trembling Strings", "Strings") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 5; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.475f
            resonance = 0.25f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.115f; decay = 0.733f; sustain = 0.883f
            release = 1.708f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Cathedral Strings", "Strings") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 7; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.425f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.29f; decay = 1.142f; sustain = 0.847f
            release = 0.792f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Ash Choir", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.38f
            resonance = 0.35f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.3f; decay = 0.8f; sustain = 0.75f
            release = 1.2f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f; chord = SynthChord.MINOR
        },
        p("Frozen Choir", "Choir") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 5; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.472f
            resonance = 0.525f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.55f; decay = 1.267f; sustain = 0.933f
            release = 1.55f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f; chord = SynthChord.MINOR7
        },
        p("Distant Chapel Choir", "Choir") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 7; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.BANDPASS; cutoff = 0.563f
            resonance = 0.375f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.8f; decay = 0.867f; sustain = 0.9f
            release = 1.9f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Iron Choir", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.417f
            resonance = 0.55f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.4f; decay = 1.333f; sustain = 0.867f
            release = 2.25f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f; chord = SynthChord.MAJOR
        },
        p("Whisper Choir", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 5; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.508f
            resonance = 0.4f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.65f; decay = 0.933f; sustain = 0.833f
            release = 2.6f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
            chord = SynthChord.OCTAVES
        },
        p("Night Mass Choir", "Choir") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.HARMONIC; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 7; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.575f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.9f; decay = 1.4f; sustain = 0.8f
            release = 1.433f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Glass Choir", "Choir") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 3; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.453f
            resonance = 0.425f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.5f; decay = 1.0f; sustain = 0.767f
            release = 1.783f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f; chord = SynthChord.MINOR7
        },
        p("Slow Dread Choir", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 5; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.BANDPASS; cutoff = 0.545f
            resonance = 0.6f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.75f; decay = 1.467f; sustain = 0.95f
            release = 2.133f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f; chord = SynthChord.POWER
        },
        p("Velvet Choir", "Choir") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 7; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.398f
            resonance = 0.45f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.35f; decay = 1.067f; sustain = 0.917f
            release = 2.483f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Stone Angel Choir", "Choir") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.49f
            resonance = 0.625f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.6f; decay = 1.533f; sustain = 0.883f
            release = 1.317f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
            chord = SynthChord.OCTAVES
        },
        p("Funeral Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.45f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.1f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.002f; decay = 0.7f; sustain = 0.02f
            release = 0.9f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Glass Coffin Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.658f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 1
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.775f
            resonance = 0.275f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.005f; decay = 1.575f; sustain = 0.139f
            release = 1.375f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Frozen Bell", "Bells") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.867f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 1
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.9f
            resonance = 0.125f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.009f; decay = 0.825f; sustain = 0.118f
            release = 1.85f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Iron Chapel Bell", "Bells") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.FM; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.533f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 1
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.7f
            resonance = 0.3f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.003f; decay = 1.7f; sustain = 0.096f
            release = 2.325f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Distant Tower Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.742f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 2
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.825f
            resonance = 0.15f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.007f; decay = 0.95f; sustain = 0.074f
            release = 2.8f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Crystal Tomb Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.TRIANGLE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.95f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 1
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.95f
            resonance = 0.325f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.01f; decay = 1.825f; sustain = 0.053f
            release = 1.217f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Night Bell", "Bells") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.617f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 1
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.75f
            resonance = 0.175f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.005f; decay = 1.075f; sustain = 0.031f
            release = 1.692f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Hollow Bell", "Bells") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.FM; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.825f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 1
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.875f
            resonance = 0.35f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.008f; decay = 1.95f; sustain = 0.15f
            release = 2.167f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Silver Dread Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.492f
            unisonVoices = 1; unisonDetune = 0.383f; octave = 1
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.675f
            resonance = 0.2f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.003f; decay = 1.2f; sustain = 0.128f
            release = 2.642f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Moon Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.7f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 2
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.8f
            resonance = 0.375f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.006f; decay = 2.075f; sustain = 0.107f
            release = 1.058f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Ash Bell", "Bells") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.FM; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.133f; noiseLevel = 0.06f; fmAmount = 0.908f
            unisonVoices = 1; unisonDetune = 0.429f; octave = 1
            glide = 0.183f; filterType = SynthFilterType.LOWPASS; cutoff = 0.925f
            resonance = 0.225f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.009f; decay = 1.325f; sustain = 0.085f
            release = 1.533f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; chorus = 0.279f
            delay = 0.458f; reverb = 0.475f; volume = 0.75f
            pan = -0.058f
        },
        p("Velvet Bell", "Bells") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.FM; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.233f; noiseLevel = 0.04f; fmAmount = 0.575f
            unisonVoices = 3; unisonDetune = 0.75f; octave = 1
            glide = 0.05f; filterType = SynthFilterType.LOWPASS; cutoff = 0.725f
            resonance = 0.4f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.004f; decay = 2.2f; sustain = 0.063f
            release = 2.008f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Stone Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.333f; noiseLevel = 0.02f; fmAmount = 0.783f
            unisonVoices = 1; unisonDetune = 0.475f; octave = 1
            glide = 0.133f; filterType = SynthFilterType.LOWPASS; cutoff = 0.85f
            resonance = 0.25f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.007f; decay = 1.45f; sustain = 0.042f
            release = 2.483f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; chorus = 0.325f
            delay = 0.333f; reverb = 0.258f; volume = 0.9f
            pan = 0.0f
        },
        p("Winter Bell", "Bells") {
            wave1 = SynthWave.FM; wave2 = SynthWave.TRIANGLE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.45f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.1f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.002f; decay = 0.7f; sustain = 0.02f
            release = 0.9f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Coffin Arp", "Arp") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.35f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.15f; sustain = 0.15f
            release = 0.25f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f; chord = SynthChord.MINOR; arpMode = SynthArpMode.UP
            arpRateSteps = 0.25
        },
        p("Laser Rain Arp", "Arp") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.PULSE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.646f
            resonance = 0.583f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.01f; decay = 0.325f; sustain = 0.425f
            release = 0.362f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f; chord = SynthChord.MINOR7; arpMode = SynthArpMode.DOWN
            arpRateSteps = 0.5
        },
        p("Iron Steps Arp", "Arp") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.792f
            resonance = 0.383f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.017f; decay = 0.175f; sustain = 0.375f
            release = 0.475f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f; arpMode = SynthArpMode.UPDOWN; arpRateSteps = 0.5
            chord = SynthChord.POWER
        },
        p("Frozen Arp", "Arp") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.558f
            resonance = 0.617f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.006f; decay = 0.35f; sustain = 0.325f
            release = 0.587f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f; chord = SynthChord.MAJOR; arpMode = SynthArpMode.RANDOM
            arpRateSteps = 1.0
        },
        p("Night Machine Arp", "Arp") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.742f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.704f
            resonance = 0.417f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.013f; decay = 0.2f; sustain = 0.275f
            release = 0.7f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
            chord = SynthChord.OCTAVES; arpMode = SynthArpMode.OCTAVE; arpRateSteps = 0.25
        },
        p("Glass Stairs Arp", "Arp") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.85f
            resonance = 0.65f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.02f; decay = 0.375f; sustain = 0.225f
            release = 0.325f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f; arpMode = SynthArpMode.UP; arpRateSteps = 0.25
            chord = SynthChord.POWER
        },
        p("Dread Arp", "Arp") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.617f
            resonance = 0.45f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.009f; decay = 0.225f; sustain = 0.175f
            release = 0.438f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f; chord = SynthChord.MINOR7; arpMode = SynthArpMode.DOWN
            arpRateSteps = 0.5
        },
        p("Pulse Garden Arp", "Arp") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.PULSE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.762f
            resonance = 0.683f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.016f; decay = 0.4f; sustain = 0.45f
            release = 0.55f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f; chord = SynthChord.POWER; arpMode = SynthArpMode.UPDOWN
            arpRateSteps = 0.5
        },
        p("Static Arp", "Arp") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.529f
            resonance = 0.483f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.004f; decay = 0.25f; sustain = 0.4f
            release = 0.662f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f; arpMode = SynthArpMode.RANDOM; arpRateSteps = 1.0
            chord = SynthChord.POWER
        },
        p("Cathedral Arp", "Arp") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.675f
            resonance = 0.717f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.011f; decay = 0.425f; sustain = 0.35f
            release = 0.287f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
            chord = SynthChord.OCTAVES; arpMode = SynthArpMode.OCTAVE; arpRateSteps = 0.25
        },
        p("Velvet Arp", "Arp") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.133f; noiseLevel = 0.06f; fmAmount = 0.908f
            unisonVoices = 1; unisonDetune = 0.429f; octave = 0
            glide = 0.183f; filterType = SynthFilterType.LOWPASS; cutoff = 0.821f
            resonance = 0.517f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.019f; decay = 0.275f; sustain = 0.3f
            release = 0.4f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; chorus = 0.279f
            delay = 0.458f; reverb = 0.475f; volume = 0.75f
            pan = -0.058f; chord = SynthChord.MINOR; arpMode = SynthArpMode.UP
            arpRateSteps = 0.25
        },
        p("Razor Arp", "Arp") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.233f; noiseLevel = 0.04f; fmAmount = 0.2f
            unisonVoices = 3; unisonDetune = 0.75f; octave = 0
            glide = 0.05f; filterType = SynthFilterType.LOWPASS; cutoff = 0.588f
            resonance = 0.75f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.007f; decay = 0.45f; sustain = 0.25f
            release = 0.512f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f; arpMode = SynthArpMode.DOWN; arpRateSteps = 0.5
            chord = SynthChord.POWER
        },
        p("Moon Steps Arp", "Arp") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.333f; noiseLevel = 0.02f; fmAmount = 0.367f
            unisonVoices = 1; unisonDetune = 0.475f; octave = 0
            glide = 0.133f; filterType = SynthFilterType.LOWPASS; cutoff = 0.733f
            resonance = 0.55f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.014f; decay = 0.3f; sustain = 0.2f
            release = 0.625f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; chorus = 0.325f
            delay = 0.333f; reverb = 0.258f; volume = 0.9f
            pan = 0.0f; chord = SynthChord.POWER; arpMode = SynthArpMode.UPDOWN
            arpRateSteps = 0.5
        },
        p("Black Earth Drone", "Drone") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.35f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.28f
            resonance = 0.3f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.8f; decay = 1.0f; sustain = 0.85f
            release = 1.8f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Iron Lung Drone", "Drone") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.475f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 5; unisonDetune = 0.521f; octave = -1
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.393f
            resonance = 0.533f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 1.217f; decay = 1.583f; sustain = 0.988f
            release = 2.25f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Frozen Sea Drone", "Drone") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.6f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 3; unisonDetune = 0.246f; octave = -1
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.505f
            resonance = 0.333f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 1.633f; decay = 1.083f; sustain = 0.963f
            release = 2.7f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Cathedral Floor Drone", "Drone") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.725f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 5; unisonDetune = 0.567f; octave = -2
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.325f
            resonance = 0.567f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.967f; decay = 1.667f; sustain = 0.938f
            release = 3.15f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Static Field Drone", "Drone") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.85f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 3; unisonDetune = 0.292f; octave = -1
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.438f
            resonance = 0.367f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 1.383f; decay = 1.167f; sustain = 0.912f
            release = 3.6f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Deep Machine Drone", "Drone") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.433f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 5; unisonDetune = 0.613f; octave = -1
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.55f
            resonance = 0.6f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 1.8f; decay = 1.75f; sustain = 0.887f
            release = 2.1f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Night Air Drone", "Drone") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.558f; noiseLevel = 0.01f; fmAmount = 0.233f
            unisonVoices = 3; unisonDetune = 0.338f; octave = -1
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.37f
            resonance = 0.4f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 1.133f; decay = 1.25f; sustain = 0.862f
            release = 2.55f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Stone Hum Drone", "Drone") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.SAW; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.683f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 5; unisonDetune = 0.658f; octave = -2
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.483f
            resonance = 0.633f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 1.55f; decay = 1.833f; sustain = 1.0f
            release = 3.0f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Velvet Void Drone", "Drone") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.808f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 3; unisonDetune = 0.383f; octave = -1
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.303f
            resonance = 0.433f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.883f; decay = 1.333f; sustain = 0.975f
            release = 3.45f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Ash Cloud Drone", "Drone") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.392f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 5; unisonDetune = 0.704f; octave = -1
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.415f
            resonance = 0.667f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 1.3f; decay = 1.917f; sustain = 0.95f
            release = 1.95f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Slow Reactor Drone", "Drone") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.517f; noiseLevel = 0.06f; fmAmount = 0.467f
            unisonVoices = 3; unisonDetune = 0.429f; octave = -1
            glide = 0.183f; filterType = SynthFilterType.LOWPASS; cutoff = 0.528f
            resonance = 0.467f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 1.717f; decay = 1.417f; sustain = 0.925f
            release = 2.4f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; chorus = 0.279f
            delay = 0.458f; reverb = 0.475f; volume = 0.75f
            pan = -0.058f
        },
        p("Hollow Earth Drone", "Drone") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.642f; noiseLevel = 0.04f; fmAmount = 0.2f
            unisonVoices = 5; unisonDetune = 0.75f; octave = -2
            glide = 0.05f; filterType = SynthFilterType.LOWPASS; cutoff = 0.348f
            resonance = 0.7f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 1.05f; decay = 2.0f; sustain = 0.9f
            release = 2.85f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Creaking Door Horror", "Horror") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.08f; fmAmount = 0.45f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.3f
            resonance = 0.5f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.02f; decay = 0.6f; sustain = 0.3f
            release = 1.0f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.GRIT; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
            transpose = -12
        },
        p("Distant Scream Horror", "Horror") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.511f; fmAmount = 0.658f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.271f; filterType = SynthFilterType.LOWPASS; cutoff = 0.467f
            resonance = 0.733f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.387f; decay = 1.417f; sustain = 0.85f
            release = 1.55f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; distortion = 0.748f
            distortionType = DistortionType.CRUNCH; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Breathing Wall Horror", "Horror") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.433f; fmAmount = 0.867f
            unisonVoices = 5; unisonDetune = 0.246f; octave = 0
            glide = 0.542f; filterType = SynthFilterType.BANDPASS; cutoff = 0.633f
            resonance = 0.533f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.753f; decay = 0.717f; sustain = 0.75f
            release = 2.1f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; distortion = 0.645f
            distortionType = DistortionType.FUZZ; chorus = 0.096f; delay = 0.417f
            reverb = 0.638f; volume = 0.8f; pan = -0.292f
        },
        p("Broken Music Box Horror", "Horror") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.HARMONIC; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.354f; fmAmount = 0.533f
            unisonVoices = 1; unisonDetune = 0.567f; octave = 0
            glide = 0.108f; filterType = SynthFilterType.LOWPASS; cutoff = 0.367f
            resonance = 0.767f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.167f; decay = 1.533f; sustain = 0.65f
            release = 2.65f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f; transpose = -5
        },
        p("Whispering Dark Horror", "Horror") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.FM; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.276f; fmAmount = 0.742f
            unisonVoices = 3; unisonDetune = 0.292f; octave = 0
            glide = 0.379f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.533f
            resonance = 0.567f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.533f; decay = 0.833f; sustain = 0.55f
            release = 3.2f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Iron Teeth Horror", "Horror") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.198f; fmAmount = 0.95f
            unisonVoices = 5; unisonDetune = 0.613f; octave = 0
            glide = 0.65f; filterType = SynthFilterType.LOWPASS; cutoff = 0.7f
            resonance = 0.8f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.9f; decay = 1.65f; sustain = 0.45f
            release = 1.367f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; distortion = 0.335f
            distortionType = DistortionType.TUBE; chorus = 0.462f; delay = 0.5f
            reverb = 0.312f; volume = 0.7f; pan = 0.175f
        },
        p("Slow Heartbeat Horror", "Horror") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.119f; fmAmount = 0.617f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 0
            glide = 0.217f; filterType = SynthFilterType.LOWPASS; cutoff = 0.433f
            resonance = 0.6f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.313f; decay = 0.95f; sustain = 0.35f
            release = 1.917f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; distortion = 0.232f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.188f; delay = 0.167f
            reverb = 0.204f; volume = 0.775f; pan = -0.175f
            transpose = 6
        },
        p("Frozen Child Horror", "Horror") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.55f; fmAmount = 0.825f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 0
            glide = 0.488f; filterType = SynthFilterType.BANDPASS; cutoff = 0.6f
            resonance = 0.833f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.68f; decay = 1.767f; sustain = 0.9f
            release = 2.467f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Static Face Horror", "Horror") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.NOISE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.472f; fmAmount = 0.492f
            unisonVoices = 5; unisonDetune = 0.383f; octave = 0
            glide = 0.054f; filterType = SynthFilterType.LOWPASS; cutoff = 0.333f
            resonance = 0.633f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.093f; decay = 1.067f; sustain = 0.8f
            release = 3.017f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; distortion = 0.697f
            distortionType = DistortionType.CRUNCH; chorus = 0.233f; delay = 0.042f
            reverb = 0.692f; volume = 0.925f; pan = -0.117f
        },
        p("Dripping Cave Horror", "Horror") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.393f; fmAmount = 0.7f
            unisonVoices = 1; unisonDetune = 0.704f; octave = 0
            glide = 0.325f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.5f
            resonance = 0.867f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.46f; decay = 1.883f; sustain = 0.7f
            release = 1.183f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
            transpose = -7
        },
        p("Bent Piano Horror", "Horror") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.FM; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.133f; noiseLevel = 0.315f; fmAmount = 0.908f
            unisonVoices = 3; unisonDetune = 0.429f; octave = 0
            glide = 0.596f; filterType = SynthFilterType.LOWPASS; cutoff = 0.667f
            resonance = 0.667f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.827f; decay = 1.183f; sustain = 0.6f
            release = 1.733f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; distortion = 0.49f
            distortionType = DistortionType.BITCRUSH; chorus = 0.279f; delay = 0.458f
            reverb = 0.475f; volume = 0.75f; pan = -0.058f
        },
        p("Reverse Choir Horror", "Horror") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.233f; noiseLevel = 0.237f; fmAmount = 0.575f
            unisonVoices = 5; unisonDetune = 0.75f; octave = 0
            glide = 0.163f; filterType = SynthFilterType.LOWPASS; cutoff = 0.4f
            resonance = 0.9f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.24f; decay = 2.0f; sustain = 0.5f
            release = 2.283f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Scraping Metal Horror", "Horror") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.333f; noiseLevel = 0.158f; fmAmount = 0.783f
            unisonVoices = 1; unisonDetune = 0.475f; octave = 0
            glide = 0.433f; filterType = SynthFilterType.BANDPASS; cutoff = 0.567f
            resonance = 0.7f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.607f; decay = 1.3f; sustain = 0.4f
            release = 2.833f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; distortion = 0.283f
            distortionType = DistortionType.TUBE; chorus = 0.325f; delay = 0.333f
            reverb = 0.258f; volume = 0.9f; pan = 0.0f
            transpose = -12
        },
        p("Empty Hall Horror", "Horror") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SAW; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.08f; fmAmount = 0.45f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.3f
            resonance = 0.5f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.02f; decay = 0.6f; sustain = 0.3f
            release = 1.0f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Coffin Pluck", "Pluck") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.3f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.002f; decay = 0.2f; sustain = 0.05f
            release = 0.3f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Glass Thorn Pluck", "Pluck") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.658f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.617f
            resonance = 0.533f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.005f; decay = 0.433f; sustain = 0.233f
            release = 0.425f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Iron Harp Pluck", "Pluck") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.783f
            resonance = 0.333f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.009f; decay = 0.233f; sustain = 0.2f
            release = 0.55f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Night Pluck", "Pluck") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.517f
            resonance = 0.567f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.003f; decay = 0.467f; sustain = 0.167f
            release = 0.675f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Velvet Pluck", "Pluck") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.PULSE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.683f
            resonance = 0.367f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.007f; decay = 0.267f; sustain = 0.133f
            release = 0.8f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Frozen Pluck", "Pluck") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.85f
            resonance = 0.6f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.01f; decay = 0.5f; sustain = 0.1f
            release = 0.383f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Dagger Pluck", "Pluck") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.617f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.583f
            resonance = 0.4f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.005f; decay = 0.3f; sustain = 0.067f
            release = 0.508f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Moon Pluck", "Pluck") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.75f
            resonance = 0.633f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.008f; decay = 0.533f; sustain = 0.25f
            release = 0.633f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Static Pluck", "Pluck") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.483f
            resonance = 0.433f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.003f; decay = 0.333f; sustain = 0.217f
            release = 0.758f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Stone Pluck", "Pluck") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.PULSE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.667f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.006f; decay = 0.567f; sustain = 0.183f
            release = 0.342f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Broken Toy Keys", "Keys") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.1f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.5f; sustain = 0.15f
            release = 0.5f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Velvet Electric Keys", "Keys") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.658f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.646f
            resonance = 0.275f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.018f; decay = 0.967f; sustain = 0.517f
            release = 0.725f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Frozen Keys", "Keys") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.792f
            resonance = 0.125f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.034f; decay = 0.567f; sustain = 0.45f
            release = 0.95f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Night Drive Keys", "Keys") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.558f
            resonance = 0.3f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.009f; decay = 1.033f; sustain = 0.383f
            release = 1.175f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Glass Organ Keys", "Keys") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.704f
            resonance = 0.15f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.025f; decay = 0.633f; sustain = 0.317f
            release = 1.4f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Dusty Chapel Keys", "Keys") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.85f
            resonance = 0.325f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.04f; decay = 1.1f; sustain = 0.25f
            release = 0.65f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Iron Music Keys", "Keys") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.01f; fmAmount = 0.617f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.617f
            resonance = 0.175f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.015f; decay = 0.7f; sustain = 0.183f
            release = 0.875f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Slow Waltz Keys", "Keys") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.12f; fmAmount = 0.4f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.LOWPASS; cutoff = 0.762f
            resonance = 0.35f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.031f; decay = 1.167f; sustain = 0.55f
            release = 1.1f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Crystal Keys", "Keys") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.367f; noiseLevel = 0.1f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = 0
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.529f
            resonance = 0.2f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.006f; decay = 0.767f; sustain = 0.483f
            release = 1.325f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; chorus = 0.233f
            delay = 0.042f; reverb = 0.692f; volume = 0.925f
            pan = -0.117f
        },
        p("Hollow Keys", "Keys") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.033f; noiseLevel = 0.08f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = 0
            glide = 0.1f; filterType = SynthFilterType.LOWPASS; cutoff = 0.675f
            resonance = 0.375f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.021f; decay = 1.233f; sustain = 0.417f
            release = 0.575f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Assembly Line Synth", "Industrial") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.35f; noiseLevel = 0.08f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.4f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.25f; sustain = 0.4f
            release = 0.4f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.GRIT; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Hydraulic Synth", "Industrial") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.475f; noiseLevel = 0.511f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = -1
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.537f
            resonance = 0.663f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.168f; decay = 0.688f; sustain = 0.904f
            release = 0.7f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; distortion = 0.748f
            distortionType = DistortionType.CRUNCH; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Welding Spark Synth", "Industrial") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.6f; noiseLevel = 0.433f; fmAmount = 0.867f
            unisonVoices = 1; unisonDetune = 0.246f; octave = -1
            glide = 0.167f; filterType = SynthFilterType.BANDPASS; cutoff = 0.725f
            resonance = 0.438f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.334f; decay = 0.312f; sustain = 0.812f
            release = 1.0f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; distortion = 0.645f
            distortionType = DistortionType.FUZZ; chorus = 0.096f; delay = 0.417f
            reverb = 0.638f; volume = 0.8f; pan = -0.292f
        },
        p("Conveyor Synth", "Industrial") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.725f; noiseLevel = 0.354f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = -1
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.425f
            resonance = 0.7f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.069f; decay = 0.75f; sustain = 0.721f
            release = 1.3f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Rivet Gun Synth", "Industrial") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.NOISE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.85f; noiseLevel = 0.276f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = -1
            glide = 0.117f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.613f
            resonance = 0.475f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.235f; decay = 0.375f; sustain = 0.629f
            release = 1.6f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Steam Hammer Synth", "Industrial") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.433f; noiseLevel = 0.198f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = -1
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.8f
            resonance = 0.738f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.4f; decay = 0.812f; sustain = 0.537f
            release = 0.6f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; distortion = 0.335f
            distortionType = DistortionType.TUBE; chorus = 0.462f; delay = 0.5f
            reverb = 0.312f; volume = 0.7f; pan = 0.175f
        },
        p("Grinder Synth", "Industrial") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.558f; noiseLevel = 0.119f; fmAmount = 0.233f
            unisonVoices = 1; unisonDetune = 0.338f; octave = -1
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.512f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.135f; decay = 0.438f; sustain = 0.446f
            release = 0.9f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; distortion = 0.232f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.188f; delay = 0.167f
            reverb = 0.204f; volume = 0.775f; pan = -0.175f
        },
        p("Alarm Factory Synth", "Industrial") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.683f; noiseLevel = 0.55f; fmAmount = 0.825f
            unisonVoices = 3; unisonDetune = 0.658f; octave = -1
            glide = 0.15f; filterType = SynthFilterType.BANDPASS; cutoff = 0.688f
            resonance = 0.775f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.301f; decay = 0.875f; sustain = 0.95f
            release = 1.2f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Metal Press Synth", "Industrial") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.188f; pulseWidth = 0.363f
            subLevel = 0.808f; noiseLevel = 0.472f; fmAmount = 0.133f
            unisonVoices = 1; unisonDetune = 0.383f; octave = -1
            glide = 0.017f; filterType = SynthFilterType.LOWPASS; cutoff = 0.387f
            resonance = 0.55f; filterEnvAmount = 0.675f; keyTrack = 0.75f
            attack = 0.036f; decay = 0.5f; sustain = 0.858f
            release = 1.5f; filterAttack = 0.135f; filterDecay = 0.185f
            filterSustain = 0.608f; filterRelease = 1.117f; distortion = 0.697f
            distortionType = DistortionType.CRUNCH; chorus = 0.233f; delay = 0.042f
            reverb = 0.692f; volume = 0.925f; pan = -0.117f
        },
        p("Chain Drag Synth", "Industrial") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.375f; pulseWidth = 0.789f
            subLevel = 0.392f; noiseLevel = 0.393f; fmAmount = 0.3f
            unisonVoices = 3; unisonDetune = 0.704f; octave = -1
            glide = 0.1f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.575f
            resonance = 0.812f; filterEnvAmount = 0.5f; keyTrack = 0.25f
            attack = 0.202f; decay = 0.938f; sustain = 0.767f
            release = 0.5f; filterAttack = 0.367f; filterDecay = 0.51f
            filterSustain = 0.517f; filterRelease = 0.283f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.746f; lfoRate = 0.435f; distortion = 0.593f
            distortionType = DistortionType.FUZZ; chorus = 0.554f; delay = 0.25f
            reverb = 0.583f; volume = 0.675f; pan = 0.292f
        },
        p("Furnace Synth", "Industrial") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.562f; pulseWidth = 0.424f
            subLevel = 0.517f; noiseLevel = 0.315f; fmAmount = 0.467f
            unisonVoices = 1; unisonDetune = 0.429f; octave = -1
            glide = 0.183f; filterType = SynthFilterType.LOWPASS; cutoff = 0.762f
            resonance = 0.588f; filterEnvAmount = 0.325f; keyTrack = 0.4f
            attack = 0.367f; decay = 0.562f; sustain = 0.675f
            release = 0.8f; filterAttack = 0.168f; filterDecay = 0.835f
            filterSustain = 0.425f; filterRelease = 0.533f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.421f; lfoRate = 0.698f; distortion = 0.49f
            distortionType = DistortionType.BITCRUSH; chorus = 0.279f; delay = 0.458f
            reverb = 0.475f; volume = 0.75f; pan = -0.058f
        },
        p("Siren Factory Synth", "Industrial") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.SAW; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.262f; pulseWidth = 0.85f
            subLevel = 0.642f; noiseLevel = 0.237f; fmAmount = 0.2f
            unisonVoices = 3; unisonDetune = 0.75f; octave = -1
            glide = 0.05f; filterType = SynthFilterType.LOWPASS; cutoff = 0.463f
            resonance = 0.85f; filterEnvAmount = 0.15f; keyTrack = 0.55f
            attack = 0.102f; decay = 1.0f; sustain = 0.583f
            release = 1.1f; filterAttack = 0.4f; filterDecay = 0.315f
            filterSustain = 0.333f; filterRelease = 0.783f; chorus = 0.6f
            delay = 0.125f; reverb = 0.367f; volume = 0.825f
            pan = 0.35f
        },
        p("Bolt Cutter Synth", "Industrial") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.45f; pulseWidth = 0.485f
            subLevel = 0.767f; noiseLevel = 0.158f; fmAmount = 0.783f
            unisonVoices = 1; unisonDetune = 0.475f; octave = -1
            glide = 0.133f; filterType = SynthFilterType.BANDPASS; cutoff = 0.65f
            resonance = 0.625f; filterEnvAmount = -0.025f; keyTrack = 0.7f
            attack = 0.268f; decay = 0.625f; sustain = 0.492f
            release = 1.4f; filterAttack = 0.202f; filterDecay = 0.64f
            filterSustain = 0.242f; filterRelease = 1.033f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.475f; lfoRate = 0.54f; distortion = 0.283f
            distortionType = DistortionType.TUBE; chorus = 0.325f; delay = 0.333f
            reverb = 0.258f; volume = 0.9f; pan = 0.0f
        },
        p("Pressure Valve Synth", "Industrial") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SQUARE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.35f; noiseLevel = 0.08f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.4f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.25f; sustain = 0.4f
            release = 0.4f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.HARSH_CLIP; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Reverse Ghost FX", "FX") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.08f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.35f
            resonance = 0.45f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.05f; decay = 0.6f; sustain = 0.4f
            release = 1.0f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Frozen Sweep FX", "FX") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.511f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.537f
            resonance = 0.713f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.529f; decay = 1.3f; sustain = 0.95f
            release = 1.6f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Iron Rain FX", "FX") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.433f; fmAmount = 0.867f
            unisonVoices = 5; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.BANDPASS; cutoff = 0.725f
            resonance = 0.487f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 1.008f; decay = 0.7f; sustain = 0.85f
            release = 2.2f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Static Bloom FX", "FX") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.354f; fmAmount = 0.167f
            unisonVoices = 1; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.425f
            resonance = 0.75f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.242f; decay = 1.4f; sustain = 0.75f
            release = 2.8f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Deep Space FX", "FX") {
            wave1 = SynthWave.SINE; wave2 = SynthWave.HARMONIC; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.276f; fmAmount = 0.333f
            unisonVoices = 3; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.HIGHPASS; cutoff = 0.613f
            resonance = 0.525f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.721f; decay = 0.8f; sustain = 0.65f
            release = 3.4f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Glass Shards FX", "FX") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.198f; fmAmount = 0.5f
            unisonVoices = 5; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.8f
            resonance = 0.788f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 1.2f; decay = 1.5f; sustain = 0.55f
            release = 1.4f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Slow Siren FX", "FX") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -11.0; oscMix = 0.3f; pulseWidth = 0.302f
            subLevel = 0.167f; noiseLevel = 0.119f; fmAmount = 0.233f
            unisonVoices = 1; unisonDetune = 0.338f; octave = 0
            glide = 0.067f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.562f; filterEnvAmount = -0.113f; keyTrack = 0.45f
            attack = 0.433f; decay = 0.9f; sustain = 0.45f
            release = 2.0f; filterAttack = 0.102f; filterDecay = 0.38f
            filterSustain = 0.196f; filterRelease = 0.617f; lfoTarget = SynthLfoTarget.VOLUME
            lfoDepth = 0.312f; lfoRate = 0.33f; chorus = 0.188f
            delay = 0.167f; reverb = 0.204f; volume = 0.775f
            pan = -0.175f
        },
        p("Void Pulse FX", "FX") {
            wave1 = SynthWave.FM; wave2 = SynthWave.NOISE; osc2Semitones = 19
            osc2DetuneCents = 7.0; oscMix = 0.487f; pulseWidth = 0.728f
            subLevel = 0.267f; noiseLevel = 0.55f; fmAmount = 0.825f
            unisonVoices = 3; unisonDetune = 0.658f; octave = 0
            glide = 0.15f; filterType = SynthFilterType.BANDPASS; cutoff = 0.688f
            resonance = 0.825f; filterEnvAmount = 0.85f; keyTrack = 0.6f
            attack = 0.912f; decay = 1.6f; sustain = 1.0f
            release = 2.6f; filterAttack = 0.334f; filterDecay = 0.705f
            filterSustain = 0.7f; filterRelease = 0.867f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.692f; lfoRate = 0.593f; chorus = 0.508f
            delay = 0.375f; reverb = 0.8f; volume = 0.85f
            pan = 0.233f
        },
        p("Rainy Window Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.55f
            resonance = 0.1f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.6f; sustain = 0.2f
            release = 0.6f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Broken Upright Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.675f
            resonance = 0.246f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.006f; decay = 1.067f; sustain = 0.429f
            release = 0.75f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Velvet Piano", "Piano") {
            wave1 = SynthWave.FM; wave2 = SynthWave.SINE; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.867f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.8f
            resonance = 0.121f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.009f; decay = 0.667f; sustain = 0.388f
            release = 0.9f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Frozen Lake Piano", "Piano") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.TRIANGLE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.6f
            resonance = 0.267f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.004f; decay = 1.133f; sustain = 0.346f
            release = 1.05f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Night Train Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.HARMONIC; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.725f
            resonance = 0.142f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.007f; decay = 0.733f; sustain = 0.304f
            release = 1.2f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Candle Piano", "Piano") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.SINE; osc2Semitones = -5
            osc2DetuneCents = 18.0; oscMix = 0.6f; pulseWidth = 0.667f
            subLevel = 0.067f; noiseLevel = 0.03f; fmAmount = 0.5f
            unisonVoices = 3; unisonDetune = 0.613f; octave = 0
            glide = 0.2f; filterType = SynthFilterType.LOWPASS; cutoff = 0.85f
            resonance = 0.287f; filterEnvAmount = 0.062f; keyTrack = 0.3f
            attack = 0.01f; decay = 1.2f; sustain = 0.263f
            release = 0.7f; filterAttack = 0.301f; filterDecay = 0.9f
            filterSustain = 0.287f; filterRelease = 0.367f; chorus = 0.462f
            delay = 0.5f; reverb = 0.312f; volume = 0.7f
            pan = 0.175f
        },
        p("Dusty Chapel Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.1f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.01f; decay = 0.3f; sustain = 0.85f
            release = 0.3f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f
        },
        p("Iron Pipe Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.575f
            resonance = 0.275f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.039f; decay = 0.592f; sustain = 0.96f
            release = 0.45f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f
        },
        p("Slow Mass Organ", "Organ") {
            wave1 = SynthWave.SQUARE; wave2 = SynthWave.HARMONIC; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.7f
            resonance = 0.125f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.068f; decay = 0.342f; sustain = 0.94f
            release = 0.6f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Velvet Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SINE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.5f
            resonance = 0.3f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.022f; decay = 0.633f; sustain = 0.92f
            release = 0.75f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Frozen Organ", "Organ") {
            wave1 = SynthWave.HARMONIC; wave2 = SynthWave.SQUARE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.625f
            resonance = 0.15f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.051f; decay = 0.383f; sustain = 0.9f
            release = 0.9f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Iron Fanfare Brass", "Brass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 3; unisonDetune = 0.2f; octave = 0
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.4f
            resonance = 0.2f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.02f; decay = 0.35f; sustain = 0.65f
            release = 0.3f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; chorus = 0.05f
            delay = 0.0f; reverb = 0.15f; volume = 0.65f
            pan = -0.35f; chord = SynthChord.MINOR
        },
        p("Frozen Brass", "Brass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 5; unisonDetune = 0.521f; octave = 0
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.525f
            resonance = 0.375f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.07f; decay = 0.613f; sustain = 0.897f
            release = 0.425f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; chorus = 0.371f
            delay = 0.208f; reverb = 0.746f; volume = 0.725f
            pan = 0.058f; chord = SynthChord.MINOR7
        },
        p("Night Parade Brass", "Brass") {
            wave1 = SynthWave.SUPERSAW; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 3; unisonDetune = 0.246f; octave = 0
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.65f
            resonance = 0.225f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.12f; decay = 0.387f; sustain = 0.853f
            release = 0.55f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; chorus = 0.096f
            delay = 0.417f; reverb = 0.638f; volume = 0.8f
            pan = -0.292f
        },
        p("Velvet Brass", "Brass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SAW; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 5; unisonDetune = 0.567f; octave = 0
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.4f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.04f; decay = 0.65f; sustain = 0.808f
            release = 0.675f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f; chord = SynthChord.MAJOR
        },
        p("Dread Brass", "Brass") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.TRIANGLE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 3; unisonDetune = 0.292f; octave = 0
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.575f
            resonance = 0.25f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.09f; decay = 0.425f; sustain = 0.763f
            release = 0.8f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
            chord = SynthChord.OCTAVES
        },
        p("Velvet Clean Guitar-ish", "Guitar") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = -12
            osc2DetuneCents = -14.0; oscMix = 0.15f; pulseWidth = 0.12f
            subLevel = 0.0f; noiseLevel = 0.0f; fmAmount = 0.1f
            unisonVoices = 1; unisonDetune = 0.2f; octave = -1
            glide = 0.0f; filterType = SynthFilterType.LOWPASS; cutoff = 0.45f
            resonance = 0.15f; filterEnvAmount = -0.2f; keyTrack = 0.2f
            attack = 0.003f; decay = 0.35f; sustain = 0.2f
            release = 0.3f; filterAttack = 0.003f; filterDecay = 0.12f
            filterSustain = 0.15f; filterRelease = 0.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.15f; lfoRate = 0.12f; distortion = 0.18f
            distortionType = DistortionType.GRIT; chorus = 0.05f; delay = 0.0f
            reverb = 0.15f; volume = 0.65f; pan = -0.35f
        },
        p("Iron Rhythm Guitar-ish", "Guitar") {
            wave1 = SynthWave.SAW; wave2 = SynthWave.SQUARE; osc2Semitones = 0
            osc2DetuneCents = -7.0; oscMix = 0.338f; pulseWidth = 0.546f
            subLevel = 0.1f; noiseLevel = 0.11f; fmAmount = 0.267f
            unisonVoices = 3; unisonDetune = 0.521f; octave = -1
            glide = 0.083f; filterType = SynthFilterType.LOWPASS; cutoff = 0.596f
            resonance = 0.325f; filterEnvAmount = 0.762f; keyTrack = 0.35f
            attack = 0.006f; decay = 0.671f; sustain = 0.613f
            release = 0.425f; filterAttack = 0.235f; filterDecay = 0.445f
            filterSustain = 0.654f; filterRelease = 0.45f; lfoTarget = SynthLfoTarget.PITCH
            lfoDepth = 0.529f; lfoRate = 0.383f; distortion = 0.748f
            distortionType = DistortionType.CRUNCH; chorus = 0.371f; delay = 0.208f
            reverb = 0.746f; volume = 0.725f; pan = 0.058f
        },
        p("Frozen Guitar-ish", "Guitar") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.SAW; osc2Semitones = 0
            osc2DetuneCents = 5.0; oscMix = 0.525f; pulseWidth = 0.181f
            subLevel = 0.2f; noiseLevel = 0.09f; fmAmount = 0.433f
            unisonVoices = 1; unisonDetune = 0.246f; octave = -1
            glide = 0.167f; filterType = SynthFilterType.LOWPASS; cutoff = 0.742f
            resonance = 0.175f; filterEnvAmount = 0.588f; keyTrack = 0.5f
            attack = 0.009f; decay = 0.396f; sustain = 0.538f
            release = 0.55f; filterAttack = 0.036f; filterDecay = 0.77f
            filterSustain = 0.562f; filterRelease = 0.7f; distortion = 0.645f
            distortionType = DistortionType.FUZZ; chorus = 0.096f; delay = 0.417f
            reverb = 0.638f; volume = 0.8f; pan = -0.292f
        },
        p("Night Drive Guitar-ish", "Guitar") {
            wave1 = SynthWave.TRIANGLE; wave2 = SynthWave.PULSE; osc2Semitones = 7
            osc2DetuneCents = 9.0; oscMix = 0.225f; pulseWidth = 0.607f
            subLevel = 0.3f; noiseLevel = 0.07f; fmAmount = 0.167f
            unisonVoices = 3; unisonDetune = 0.567f; octave = -1
            glide = 0.033f; filterType = SynthFilterType.LOWPASS; cutoff = 0.508f
            resonance = 0.35f; filterEnvAmount = 0.413f; keyTrack = 0.65f
            attack = 0.004f; decay = 0.717f; sustain = 0.463f
            release = 0.675f; filterAttack = 0.268f; filterDecay = 0.25f
            filterSustain = 0.471f; filterRelease = 0.95f; lfoTarget = SynthLfoTarget.PULSE
            lfoDepth = 0.583f; lfoRate = 0.225f; chorus = 0.417f
            delay = 0.083f; reverb = 0.529f; volume = 0.875f
            pan = 0.117f
        },
        p("Hollow Guitar-ish", "Guitar") {
            wave1 = SynthWave.PULSE; wave2 = SynthWave.TRIANGLE; osc2Semitones = 12
            osc2DetuneCents = 13.0; oscMix = 0.412f; pulseWidth = 0.242f
            subLevel = 0.4f; noiseLevel = 0.05f; fmAmount = 0.333f
            unisonVoices = 1; unisonDetune = 0.292f; octave = -1
            glide = 0.117f; filterType = SynthFilterType.LOWPASS; cutoff = 0.654f
            resonance = 0.2f; filterEnvAmount = 0.238f; keyTrack = 0.8f
            attack = 0.007f; decay = 0.442f; sustain = 0.388f
            release = 0.8f; filterAttack = 0.069f; filterDecay = 0.575f
            filterSustain = 0.379f; filterRelease = 1.2f; lfoTarget = SynthLfoTarget.FILTER
            lfoDepth = 0.258f; lfoRate = 0.488f; distortion = 0.438f
            distortionType = DistortionType.WAVEFOLD; chorus = 0.142f; delay = 0.292f
            reverb = 0.421f; volume = 0.95f; pan = -0.233f
        },
        p("Init Synth", "Lead") { }
    )

    val CATEGORIES: List<String> =
        listOf("Piano", "Organ", "Strings", "Brass", "Guitar", "Choir",
            "Bass", "Lead", "Pad", "Pluck", "Arp", "Keys", "Bells",
            "Drone", "Horror", "Industrial", "FX")

    fun byName(name: String): SynthPatch =
        (ALL.firstOrNull { it.name == name } ?: ALL.last()).copy()

    /** Search the whole library by name or category word. */
    fun search(query: String, extra: List<SynthPatch> = emptyList()): List<SynthPatch> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return ALL + extra
        return (ALL + extra).filter {
            q in it.name.lowercase() || q in it.category.lowercase()
        }
    }
}

/** Synth sound browser logic: filter + previous/next (testable). */
object SynthBrowser {
    fun filter(
        all: List<SynthPatch>, query: String, category: String
    ): List<SynthPatch> {
        val q = query.trim().lowercase()
        return all.filter { patch ->
            (category == "All" || patch.category == category) &&
                (q.isEmpty() || q in patch.name.lowercase() ||
                    q in patch.category.lowercase())
        }
    }

    fun neighbor(all: List<SynthPatch>, currentName: String, dir: Int): SynthPatch {
        if (all.isEmpty()) return SynthPresets.byName("Init Synth")
        val idx = all.indexOfFirst { it.name == currentName }
        val next = if (idx < 0) 0 else
            ((idx + dir) % all.size + all.size) % all.size
        return all[next]
    }
}

/** One recorded synth note, in musical steps (16ths). */
data class SynthNote(
    var midi: Int,
    var startStep: Double,
    var lengthSteps: Double,
    var velocity: Float = 0.9f
)

/** One layer of a layered/split sound. */
class SynthLayer(
    var patch: SynthPatch = SynthPresets.byName("Cathedral Scream Lead"),
    var enabled: Boolean = true,
    var volume: Float = 0.85f,
    var pan: Float = 0f,
    var octave: Int = 0,
    var zoneLow: Int = 0,
    var zoneHigh: Int = 127
) {
    fun copy(): SynthLayer =
        SynthLayer(patch.copy(), enabled, volume, pan, octave, zoneLow, zoneHigh)

    fun clampAll(): SynthLayer {
        volume = (if (volume.isFinite()) volume else 0.8f).coerceIn(0f, 1.2f)
        pan = (if (pan.isFinite()) pan else 0f).coerceIn(-1f, 1f)
        octave = octave.coerceIn(-3, 3)
        zoneLow = zoneLow.coerceIn(0, 127)
        zoneHigh = zoneHigh.coerceIn(0, 127)
        if (zoneHigh < zoneLow) { val t = zoneLow; zoneLow = zoneHigh; zoneHigh = t }
        patch.clampAll()
        return this
    }

    fun gainFor(midi: Int): Float {
        if (!enabled || midi < zoneLow || midi > zoneHigh) return 0f
        var gain = 1f
        if (zoneLow > 0) gain = min(gain, (midi - zoneLow + 1) / 3f)
        if (zoneHigh < 127) gain = min(gain, (zoneHigh - midi + 1) / 3f)
        return gain.coerceIn(0f, 1f)
    }
}

/** Up to 4 sounds stacked/split on the same keys. */
class LayeredSynth(
    var name: String = "My Layered Sound",
    val layers: MutableList<SynthLayer> = mutableListOf()
) {
    fun copy(): LayeredSynth =
        LayeredSynth(name, layers.map { it.copy() }.toMutableList())

    companion object { const val MAX_LAYERS = 4 }
}

/** A saved piece of synth music: sound (or layers) + notes. */
class SynthSong(
    var name: String = "My Synth Song",
    var patch: SynthPatch = SynthPresets.byName("Cathedral Scream Lead"),
    val notes: MutableList<SynthNote> = mutableListOf(),
    var bpm: Double = 140.0,
    var lengthSteps: Int = 32,
    var volume: Float = 0.85f,
    var loop: Boolean = true,
    var layered: LayeredSynth? = null,
    /** Play with grid/vocals in Play Everything Together + export. */
    var together: Boolean = true
) {
    fun copy(): SynthSong = SynthSong(
        name, patch.copy(), notes.map { it.copy() }.toMutableList(),
        bpm, lengthSteps, volume, loop, layered?.copy(), together
    )
}

/**
 * Plain-text save format for synth songs + user sounds, stored inside
 * the project file so synth work travels with the song. Stable and
 * human-readable; unknown fields are ignored, never a crash.
 */
object SynthIO {
    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\n", "\\n")
            .replace("\r", "\\r").replace("=", "\\e")
            .replace(";", "\\s")

    // Single pass: chained replaces corrupted names that
    // literally contain \s, \e or \n (deep 3.28). Old files
    // still read the same: their backslashes were doubled.
    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    's' -> { sb.append(';'); i += 2 }
                    'e' -> { sb.append('='); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c); i++ }
                }
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    fun encodePatch(pIn: SynthPatch): String {
        val p = pIn.copy().clampAll()
        p.name = pIn.name; p.category = pIn.category
        val f = linkedMapOf<String, String>(
            "name" to esc(p.name), "category" to esc(p.category),
            "wave1" to p.wave1.name, "wave2" to p.wave2.name,
            "osc2Semi" to p.osc2Semitones.toString(),
            "osc2Detune" to p.osc2DetuneCents.toString(),
            "oscMix" to p.oscMix.toString(),
            "pulseWidth" to p.pulseWidth.toString(),
            "sub" to p.subLevel.toString(), "noise" to p.noiseLevel.toString(),
            "fm" to p.fmAmount.toString(),
            "unison" to p.unisonVoices.toString(),
            "unisonDetune" to p.unisonDetune.toString(),
            "octave" to p.octave.toString(), "glide" to p.glide.toString(),
            "filterType" to p.filterType.name,
            "cutoff" to p.cutoff.toString(),
            "resonance" to p.resonance.toString(),
            "filterEnv" to p.filterEnvAmount.toString(),
            "keyTrack" to p.keyTrack.toString(),
            "attack" to p.attack.toString(), "decay" to p.decay.toString(),
            "sustain" to p.sustain.toString(), "release" to p.release.toString(),
            "fAttack" to p.filterAttack.toString(),
            "fDecay" to p.filterDecay.toString(),
            "fSustain" to p.filterSustain.toString(),
            "fRelease" to p.filterRelease.toString(),
            "lfoRate" to p.lfoRate.toString(), "lfoDepth" to p.lfoDepth.toString(),
            "lfoTarget" to p.lfoTarget.name,
            "distortion" to p.distortion.toString(),
            "distortionType" to p.distortionType.name,
            "chorus" to p.chorus.toString(), "delay" to p.delay.toString(),
            "reverb" to p.reverb.toString(), "volume" to p.volume.toString(),
            "pan" to p.pan.toString(), "chord" to p.chord.name,
            "arpMode" to p.arpMode.name, "arpRate" to p.arpRateSteps.toString(),
            "transpose" to p.transpose.toString(),
            "touch" to p.touchSensitivity.toString()
        )
        return f.entries.joinToString(";") { "${it.key}=${it.value}" }
    }

    fun decodePatch(text: String): SynthPatch {
        val map = text.split(";").mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
        }.toMap()
        fun fl(k: String, d: Float): Float = map[k]?.toFloatOrNull() ?: d
        fun db(k: String, d: Double): Double = map[k]?.toDoubleOrNull() ?: d
        fun itg(k: String, d: Int): Int = map[k]?.toIntOrNull() ?: d
        val p = SynthPatch()
        p.name = unesc(map["name"] ?: p.name)
        p.category = unesc(map["category"] ?: p.category)
        p.wave1 = runCatching { SynthWave.valueOf(map["wave1"] ?: "") }.getOrDefault(p.wave1)
        p.wave2 = runCatching { SynthWave.valueOf(map["wave2"] ?: "") }.getOrDefault(p.wave2)
        p.osc2Semitones = itg("osc2Semi", p.osc2Semitones)
        p.osc2DetuneCents = db("osc2Detune", p.osc2DetuneCents)
        p.oscMix = fl("oscMix", p.oscMix)
        p.pulseWidth = fl("pulseWidth", p.pulseWidth)
        p.subLevel = fl("sub", p.subLevel)
        p.noiseLevel = fl("noise", p.noiseLevel)
        p.fmAmount = fl("fm", p.fmAmount)
        p.unisonVoices = itg("unison", p.unisonVoices)
        p.unisonDetune = fl("unisonDetune", p.unisonDetune)
        p.octave = itg("octave", p.octave)
        p.glide = fl("glide", p.glide)
        p.filterType = runCatching { SynthFilterType.valueOf(map["filterType"] ?: "") }.getOrDefault(p.filterType)
        p.cutoff = fl("cutoff", p.cutoff)
        p.resonance = fl("resonance", p.resonance)
        p.filterEnvAmount = fl("filterEnv", p.filterEnvAmount)
        p.keyTrack = fl("keyTrack", p.keyTrack)
        p.attack = fl("attack", p.attack); p.decay = fl("decay", p.decay)
        p.sustain = fl("sustain", p.sustain); p.release = fl("release", p.release)
        p.filterAttack = fl("fAttack", p.filterAttack)
        p.filterDecay = fl("fDecay", p.filterDecay)
        p.filterSustain = fl("fSustain", p.filterSustain)
        p.filterRelease = fl("fRelease", p.filterRelease)
        p.lfoRate = fl("lfoRate", p.lfoRate); p.lfoDepth = fl("lfoDepth", p.lfoDepth)
        p.lfoTarget = runCatching { SynthLfoTarget.valueOf(map["lfoTarget"] ?: "") }.getOrDefault(p.lfoTarget)
        p.distortion = fl("distortion", p.distortion)
        p.distortionType = runCatching { DistortionType.valueOf(map["distortionType"] ?: "") }.getOrDefault(p.distortionType)
        p.chorus = fl("chorus", p.chorus); p.delay = fl("delay", p.delay)
        p.reverb = fl("reverb", p.reverb); p.volume = fl("volume", p.volume)
        p.pan = fl("pan", p.pan)
        p.chord = runCatching { SynthChord.valueOf(map["chord"] ?: "") }.getOrDefault(p.chord)
        p.arpMode = runCatching { SynthArpMode.valueOf(map["arpMode"] ?: "") }.getOrDefault(p.arpMode)
        p.arpRateSteps = db("arpRate", p.arpRateSteps)
        p.transpose = itg("transpose", p.transpose)
        p.touchSensitivity = fl("touch", p.touchSensitivity)
        return p.clampAll()
    }

    fun encodeSongs(songs: List<SynthSong>): String {
        val sb = StringBuilder()
        for (song in songs) {
            sb.appendLine("SYNTHSONG1")
            sb.appendLine("name=${esc(song.name)}")
            sb.appendLine("bpm=${if (song.bpm.isFinite()) song.bpm else 140.0}")
            sb.appendLine("lengthSteps=${song.lengthSteps.coerceIn(16, 8192)}")
            sb.appendLine("volume=${if (song.volume.isFinite()) song.volume else 0.85f}")
            sb.appendLine("loop=${song.loop}")
            sb.appendLine("together=${song.together}")
            sb.appendLine("patch=${encodePatch(song.patch)}")
            song.layered?.let { setup ->
                sb.appendLine("layeredname=${esc(setup.name)}")
                for (layer in setup.layers.take(LayeredSynth.MAX_LAYERS)) {
                    val safeLayer = layer.copy().clampAll()
                    sb.appendLine(
                        "layer=${safeLayer.enabled},${safeLayer.volume},${safeLayer.pan}," +
                            "${safeLayer.octave},${safeLayer.zoneLow},${safeLayer.zoneHigh}"
                    )
                    sb.appendLine("layerpatch=${encodePatch(layer.patch)}")
                }
            }
            for (n in song.notes) {
                fun fin(v: Double, d: Double) = if (v.isFinite()) v else d
                sb.appendLine(
                    "note=${n.midi.coerceIn(0, 127)}," +
                        "${fin(n.startStep, 0.0).coerceIn(0.0, 8192.0)}," +
                        "${fin(n.lengthSteps, 1.0).coerceIn(0.05, 8192.0)}," +
                        "${if (n.velocity.isFinite()) n.velocity.coerceIn(0.05f, 1f) else 0.9f}")
            }
            sb.appendLine("END")
        }
        return sb.toString()
    }

    fun decodeSongs(text: String): List<SynthSong> {
        val songs = mutableListOf<SynthSong>()
        var cur: SynthSong? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line == "SYNTHSONG1" -> cur = SynthSong()
                line == "END" -> cur?.let { songs.add(it); cur = null }
                cur != null && line.startsWith("name=") ->
                    cur!!.name = unesc(line.substring(5))
                cur != null && line.startsWith("bpm=") ->
                    cur!!.bpm = (line.substring(4).toDoubleOrNull()
                        ?.takeIf { it.isFinite() } ?: 140.0).coerceIn(30.0, 300.0)
                cur != null && line.startsWith("lengthSteps=") ->
                    cur!!.lengthSteps = (line.substring(12).toIntOrNull() ?: 32).coerceIn(16, 8192)
                cur != null && line.startsWith("volume=") ->
                    cur!!.volume = (line.substring(7).toFloatOrNull()
                        ?.takeIf { it.isFinite() } ?: 0.85f).coerceIn(0f, 1.2f)
                cur != null && line.startsWith("loop=") ->
                    cur!!.loop = line.substring(5).toBoolean()
                cur != null && line.startsWith("together=") ->
                    cur!!.together = line.substring(9).toBoolean()
                cur != null && line.startsWith("patch=") ->
                    cur!!.patch = decodePatch(line.substring(6))
                cur != null && line.startsWith("layeredname=") ->
                    cur!!.layered = LayeredSynth(unesc(line.substring(12)))
                cur != null && line.startsWith("layerpatch=") ->
                    cur!!.layered?.layers?.lastOrNull()?.patch =
                        decodePatch(line.substring(11))
                cur != null && line.startsWith("layer=") -> {
                    val v = line.substring(6).split(",")
                    if (v.size >= 6) {
                        val setup = cur!!.layered
                            ?: LayeredSynth().also { cur!!.layered = it }
                        if (setup.layers.size < LayeredSynth.MAX_LAYERS) {
                            setup.layers.add(
                                SynthLayer(
                                    enabled = v[0].toBoolean(),
                                    volume = v[1].toFloatOrNull() ?: 0.85f,
                                    pan = v[2].toFloatOrNull() ?: 0f,
                                    octave = v[3].toIntOrNull() ?: 0,
                                    zoneLow = v[4].toIntOrNull() ?: 0,
                                    zoneHigh = v[5].toIntOrNull() ?: 127
                                ).clampAll()
                            )
                        }
                    }
                }
                cur != null && line.startsWith("note=") -> {
                    val parts = line.substring(5).split(",")
                    if (parts.size >= 4) {
                        val midi = parts[0].toIntOrNull()
                        val start = parts[1].toDoubleOrNull()
                        val len = parts[2].toDoubleOrNull()
                        val vel = parts[3].toFloatOrNull()
                        if (midi != null && start != null && len != null && vel != null &&
                            start.isFinite() && len.isFinite() && vel.isFinite()) {
                            cur!!.notes.add(
                                SynthNote(
                                    midi.coerceIn(0, 127),
                                    start.coerceIn(0.0, 8192.0),
                                    len.coerceIn(0.05, 8192.0),
                                    vel.coerceIn(0.05f, 1f)
                                )
                            )
                        }
                    }
                }
            }
        }
        return songs
    }

    fun encodePatches(patches: List<SynthPatch>): String =
        patches.joinToString("\n") { "USERPATCH=${encodePatch(it)}" }

    fun decodePatches(text: String): List<SynthPatch> =
        text.lineSequence().mapNotNull { line ->
            val t = line.trim()
            if (t.startsWith("USERPATCH=")) decodePatch(t.substring(10)) else null
        }.toList()
}

/**
 * Desktop synth renderer: patch + notes -> interleaved stereo.
 * Written for the desktop engine's render model (whole-buffer,
 * 48 kHz), not copied from any phone code.
 */
object DesktopSynth {
    const val SR = 48000
    private val EMPTY_NOISE = DoubleArray(0)
    private val EMPTY_COMBS = emptyArray<DoubleArray>()

    fun midiFreq(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)

    private fun waveSample(wave: SynthWave, phase: Double, pw: Float, fm: Float): Double {
        val ph = phase - floor(phase)
        return when (wave) {
            SynthWave.SAW -> 2.0 * ph - 1.0
            SynthWave.SQUARE -> if (ph < 0.5) 0.85 else -0.85
            SynthWave.PULSE -> if (ph < pw) 0.85 else -0.85
            SynthWave.SINE -> Dsp.sinPhase(ph).toDouble()
            SynthWave.TRIANGLE -> if (ph < 0.5) 4.0 * ph - 1.0 else 3.0 - 4.0 * ph
            SynthWave.SUPERSAW -> {
                var s = 0.0
                for (k in -1..1) {
                    val p2 = phase * (1.0 + k * 0.0027) + k * 0.19
                    s += 2.0 * (p2 - floor(p2)) - 1.0
                }
                s / 3.0
            }
            SynthWave.FM -> Dsp.sinPhase(
                ph + fm * 3.5 * Dsp.sinPhase(ph * 2.0) / (2.0 * PI)).toDouble()
            SynthWave.HARMONIC ->
                (Dsp.sinPhase(ph) + 0.5 * Dsp.sinPhase(ph * 2.0) +
                    0.33 * Dsp.sinPhase(ph * 3.0) +
                    0.2 * Dsp.sinPhase(ph * 4.0)) / 1.6
            SynthWave.NOISE -> 0.0 // noise added separately, unpitched
        }
    }

    private fun adsr(t: Double, gate: Double, a: Float, d: Float, s: Float, r: Float): Double {
        val atk = max(0.001, a.toDouble())
        return when {
            t < atk -> t / atk
            t < atk + d -> 1.0 - (1.0 - s) * ((t - atk) / max(0.01, d.toDouble()))
            t < gate -> s.toDouble()
            else -> {
                val rel = (t - gate) / max(0.01, r.toDouble())
                if (rel >= 1.0) 0.0 else s * exp(-3.0 * rel)
            }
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
            DistortionType.TUBE -> Dsp.fastTanh((x * drive * 0.7 + 0.12 * x * x).toFloat()).toDouble() * 0.95
            DistortionType.HARSH_CLIP -> (x * drive).coerceIn(-0.92, 0.92)
        }
    }

    /**
     * Render one held note (chord/arp already expanded by caller or
     * here when [expand] is true) into [out] at [startSample].
     * Glide slides from [glideFromMidi] when set and patch.glide > 0.
     */
    fun renderNoteInto(
        out: FloatArray, startSample: Int, patchIn: SynthPatch,
        midi: Int, velocity: Float, gateSec: Double, bpm: Double,
        glideFromMidi: Int? = null, seed: Long = 12345L,
        /** Held Tone (v2.4.4): constant sustain + pitch bend shape. */
        heldSpec: HeldToneSpec? = null,
        // 3.32 graceful degrade: extreme layer+chord stacks cap
        // unison / lighten reverb instead of taking seconds.
        unisonCap: Int = 7, fxLight: Boolean = false
    ) {
        val patch = patchIn.copy().clampAll()
        val held = heldSpec?.clamped()
        val safeGate = (if (gateSec.isFinite()) gateSec else 0.25)
            .coerceIn(0.01, 120.0)
        val totalSec = safeGate + (held?.releaseSec ?: patch.release.toDouble()) + 0.05
        val frames = (totalSec * SR).toInt()
        val safeVel = if (velocity.isFinite()) velocity else 0.9f
        val velGain = (1.0 - patch.touchSensitivity) * 0.9 +
            patch.touchSensitivity * safeVel.coerceIn(0.05f, 1f)
        val baseMidi = midi.coerceIn(0, 127) + patch.octave * 12 + patch.transpose
        // Noise buffer only when the patch can use it (3.32):
        // every key used to allocate + fill a whole note of
        // random doubles even for a pure sine patch.
        val needsNoise = patch.noiseLevel > 0f ||
            patch.wave1 == SynthWave.NOISE || patch.wave2 == SynthWave.NOISE
        val noiseBuf = if (needsNoise) {
            val rng = Random(seed + midi * 7919L)
            DoubleArray(frames) { rng.nextDouble() * 2 - 1 }
        } else EMPTY_NOISE
        // state-variable filter state
        var low = 0.0; var band = 0.0
        val lfoHz = 0.05 + patch.lfoRate * patch.lfoRate * 14.0
        val voices = max(1, min(patch.unisonVoices, unisonCap))
        val phases1 = DoubleArray(voices) { it * 0.17 }
        val phases2 = DoubleArray(voices) { it * 0.23 + 0.1 }
        var subPhase = 0.0
        val glideSec = patch.glide * 0.35
        // simple stereo FX state: chorus/delay/reverb combs
        val safeBpm = (if (bpm.isFinite()) bpm else 140.0).coerceIn(30.0, 300.0)
        // FX buffers only when that effect is on (3.32).
        val delaySamples = max(1, (SR * 60.0 / safeBpm * 0.75).toInt())
        val delayBuf = if (patch.delay > 0.001f) DoubleArray(delaySamples)
            else EMPTY_NOISE
        var delayPos = 0
        val combLens = if (fxLight) intArrayOf(1557, 1491, 1277)
            else intArrayOf(1557, 1617, 1491, 1422, 1277, 1356)
        val combs = if (patch.reverb > 0.001f)
            Array(combLens.size) { DoubleArray(combLens[it]) }
            else EMPTY_COMBS
        val combPos = IntArray(combLens.size)
        val chorusBuf = if (patch.chorus > 0.001f) DoubleArray(2048)
            else EMPTY_NOISE
        var chorusPos = 0
        // Unison detune factors hoisted (3.32): the old loop ran
        // two Math.pow calls per voice per sample — tens of
        // millions per layered key, seconds on a weak CPU.
        val detuneFactors = DoubleArray(voices) { v ->
            val detune = if (voices == 1) 0.0 else
                (v - (voices - 1) / 2.0) * patch.unisonDetune * 18.0
            2.0.pow(detune / 1200.0)
        }
        val osc2Factor = 2.0.pow(
            (patch.osc2Semitones * 100.0 + patch.osc2DetuneCents) / 1200.0)
        val panL = cos((patch.pan + 1.0) * PI / 4.0)
        val panR = sin((patch.pan + 1.0) * PI / 4.0)
        var heldBend = held?.startSemitones ?: 0.0
        // Control-rate (3.32): envelope/LFO/pitch/filter coeffs
        // update every 16 samples (0.33 ms) instead of running
        // two pow() + adsr + trig per sample per note. Held
        // values at 3 kHz are inaudible as steps; the audio
        // path itself stays per-sample.
        var env = 0.0; var fEnv = 0.0; var lfo = 0.0
        var freq = midiFreq(baseMidi.toDouble())
        var pw = patch.pulseWidth
        var filtF = 0.1; var filtQ = 1.0 - patch.resonance * 0.92
        var midiNow = baseMidi.toDouble()
        for (i in 0 until frames) {
            val t = i.toDouble() / SR
            if (i % 16 == 0) {
            env = if (held != null) {
                // Held Tone: fade in, hold flat at the held level for
                // the whole gate, fade out over the release. Constant.
                when {
                    t < held.attackSec ->
                        held.sustainLevel * (t / held.attackSec)
                    t < safeGate -> held.sustainLevel.toDouble()
                    else -> held.sustainLevel *
                        exp(-3.0 * (t - safeGate) / held.releaseSec)
                }
            } else adsr(t, safeGate, patch.attack, patch.decay, patch.sustain, patch.release)
            fEnv = adsr(t, safeGate, patch.filterAttack, patch.filterDecay,
                patch.filterSustain, patch.filterRelease)
            lfo = Dsp.sinPhase(lfoHz * t).toDouble()
            midiNow = baseMidi.toDouble()
            if (glideFromMidi != null && glideSec > 0.001 && t < glideSec) {
                val from = glideFromMidi + patch.octave * 12 + patch.transpose
                midiNow = from + (baseMidi - from) * (t / glideSec)
            }
            if (patch.lfoTarget == SynthLfoTarget.PITCH) {
                midiNow += lfo * patch.lfoDepth * 0.6
            }
            if (held != null) {
                val target = HeldTone.pitchAt(held, t / safeGate)
                heldBend = HeldTone.smoothPitch(heldBend, target, held.glideSec, SR)
                midiNow += heldBend
            }
            freq = midiFreq(midiNow)
            pw = if (patch.lfoTarget == SynthLfoTarget.PULSE) {
                (patch.pulseWidth + lfo * patch.lfoDepth * 0.3).toFloat().coerceIn(0.05f, 0.95f)
            } else patch.pulseWidth
            var cutoffNorm = patch.cutoff +
                patch.filterEnvAmount * fEnv.toFloat() * 0.45f +
                (patch.keyTrack * (midiNow - 60.0) / 96.0).toFloat()
            if (patch.lfoTarget == SynthLfoTarget.FILTER) {
                cutoffNorm += (lfo * patch.lfoDepth * 0.35).toFloat()
            }
            cutoffNorm = cutoffNorm.coerceIn(0.02f, 0.99f)
            val cutoffHz = 60.0 * 2.0.pow(cutoffNorm * 7.5)
            filtF = min(0.95, 2.0 * Dsp.sinPhase(
                min(cutoffHz, SR * 0.45) / (2.0 * SR)))
            filtQ = 1.0 - patch.resonance * 0.92
            }
            if (env <= 0.0001 && t > safeGate) continue
            var sample = 0.0
            for (v in 0 until voices) {
                val f1 = freq * detuneFactors[v]
                val f2 = f1 * osc2Factor
                phases1[v] += f1 / SR
                phases2[v] += f2 / SR
                val o1 = waveSample(patch.wave1, phases1[v], pw, patch.fmAmount)
                val o2 = waveSample(patch.wave2, phases2[v], pw, patch.fmAmount)
                sample += o1 * (1.0 - patch.oscMix) + o2 * patch.oscMix
            }
            sample /= voices
            subPhase += (freq / 2.0) / SR
            sample += Dsp.sinPhase(subPhase) * patch.subLevel * 0.7
            if (patch.noiseLevel > 0f || patch.wave1 == SynthWave.NOISE ||
                patch.wave2 == SynthWave.NOISE
            ) {
                val nLevel = max(patch.noiseLevel.toDouble(),
                    if (patch.wave1 == SynthWave.NOISE) 0.6 else 0.0)
                sample += noiseBuf[i] * nLevel * 0.7
            }
            // filter (coeffs at control rate above)
            val high = sample - low - filtQ * band
            band += filtF * high
            low += filtF * band
            var filtered = when (patch.filterType) {
                SynthFilterType.LOWPASS -> low
                SynthFilterType.BANDPASS -> band
                SynthFilterType.HIGHPASS -> high
            }
            filtered = distort(filtered, patch.distortion, patch.distortionType)
            var amp = env * velGain * patch.volume
            if (patch.lfoTarget == SynthLfoTarget.VOLUME) {
                amp *= 1.0 - patch.lfoDepth * 0.5 * (0.5 + 0.5 * lfo)
            }
            var mono = filtered * amp * 0.55
            // chorus
            if (patch.chorus > 0.001f) {
                val readPos = (chorusPos - 700 -
                    (Dsp.sinPhase(0.6 * t) * 220).toInt() + 4096) % 2048
                mono += chorusBuf[readPos] * patch.chorus * 0.35
                chorusBuf[chorusPos % 2048] = mono
                chorusPos++
            }
            // tempo delay
            var wet = mono
            if (patch.delay > 0.001f) {
                val delayed = delayBuf[delayPos]
                wet += delayed * patch.delay * 0.55
                delayBuf[delayPos] = mono + delayed * 0.35
                delayPos = (delayPos + 1) % delaySamples
            }
            // reverb combs
            if (patch.reverb > 0.001f) {
                var rev = 0.0
                for (c in combs.indices) {
                    val buf = combs[c]
                    val pos = combPos[c]
                    val y = buf[pos]
                    buf[pos] = mono * 0.5 + y * 0.78
                    combPos[c] = (pos + 1) % buf.size
                    rev += y
                }
                wet += rev / combs.size * patch.reverb * 0.8
            }
            val idx = (startSample + i) * 2
            if (idx in 0 until out.size - 1) {
                out[idx] += (wet * panL).toFloat()
                out[idx + 1] += (wet * panR).toFloat()
            }
        }
    }

    /** Expand chord/arp for one played/recorded note into plain notes. */
    fun expandNote(patchIn: SynthPatch, noteIn: SynthNote, seed: Long = 99L): List<SynthNote> {
        val patch = patchIn.copy().clampAll()
        fun fin(v: Double, d: Double) = if (v.isFinite()) v else d
        val note = SynthNote(
            noteIn.midi.coerceIn(0, 127),
            fin(noteIn.startStep, 0.0).coerceIn(0.0, 8192.0),
            fin(noteIn.lengthSteps, 1.0).coerceIn(0.05, 8192.0),
            if (noteIn.velocity.isFinite()) noteIn.velocity.coerceIn(0.05f, 1f) else 0.9f)
        val chordNotes = patch.chord.intervals.map { note.midi + it }
        if (patch.arpMode == SynthArpMode.OFF) {
            return chordNotes.map {
                SynthNote(it, note.startStep, note.lengthSteps, note.velocity)
            }
        }
        val pool = when (patch.arpMode) {
            SynthArpMode.UP -> chordNotes.sorted()
            SynthArpMode.DOWN -> chordNotes.sortedDescending()
            SynthArpMode.UPDOWN -> chordNotes.sorted() +
                chordNotes.sortedDescending().drop(1).dropLast(1)
            SynthArpMode.OCTAVE -> listOf(note.midi, note.midi + 12, note.midi + 24, note.midi + 12)
            SynthArpMode.RANDOM -> {
                val rng = Random(seed + note.midi)
                List(8) { chordNotes[rng.nextInt(chordNotes.size)] }
            }
            SynthArpMode.OFF -> chordNotes
        }
        if (pool.isEmpty()) return emptyList()
        val out = mutableListOf<SynthNote>()
        var step = note.startStep
        var k = 0
        while (step < note.startStep + note.lengthSteps - 0.001) {
            val len = min(patch.arpRateSteps, note.startStep + note.lengthSteps - step)
            out.add(SynthNote(pool[k % pool.size], step, len * 0.92, note.velocity))
            step += patch.arpRateSteps
            k++
            if (k > 512) break
        }
        return out
    }

    /** Render a whole synth song (layers included) to stereo. */
    @JvmOverloads
    fun renderSong(
        song: SynthSong, bpmOverride: Double? = null, tailSec: Double = 2.0
    ): FloatArray {
        val rawBpm = bpmOverride ?: song.bpm
        val bpm = (if (rawBpm.isFinite()) rawBpm else 140.0).coerceIn(30.0, 300.0)
        val secPerStep = 60.0 / bpm / 4.0
        val lengthSec = song.lengthSteps.coerceIn(1, 8192) * secPerStep +
            (if (tailSec.isFinite()) tailSec else 2.0).coerceIn(0.0, 10.0)
        val out = FloatArray((lengthSec * SR).toInt() * 2)
        renderSongInto(out, 0, song, bpm)
        // DC blocker (~8 Hz one-pole): some patches (drones,
        // asymmetric drive) sit off-centre; centre them so
        // synth songs/live notes don't thump or eat headroom.
        var inL = 0f; var outL = 0f; var inR = 0f; var outR = 0f
        var peak = 0f
        var i = 0
        while (i + 1 < out.size) {
            val l = out[i]; val r = out[i + 1]
            outL = l - inL + 0.999f * outL; inL = l
            outR = r - inR + 0.999f * outR; inR = r
            out[i] = outL; out[i + 1] = outR
            // Peak in the same pass (3.32): one less whole-buffer
            // scan per key/song.
            peak = max(peak, max(abs(outL), abs(outR)))
            i += 2
        }
        // gentle ceiling so stacked layers never clip harshly
        if (peak > 0.98f) {
            val g = 0.98f / peak
            for (i in out.indices) out[i] *= g
        }
        return out
    }

    fun renderSongInto(out: FloatArray, startSample: Int, song: SynthSong, bpm: Double) {
        val safeBpm = (if (bpm.isFinite()) bpm else 140.0).coerceIn(30.0, 300.0)
        val secPerStep = 60.0 / safeBpm / 4.0
        val layers = song.layered?.layers?.filter { it.enabled }
            ?.take(LayeredSynth.MAX_LAYERS)
        var lastMidi: Int? = null
        for (note in song.notes.sortedBy { it.startStep }) {
            // Oscillator budget per key (3.32): layers x chord
            // notes x unison was unbounded — a 4-layer chord
            // stack rendered 16 notes x 7 unison x 2 supersaws
            // per key. Normal sounds stay under the budget and
            // are unchanged; extreme stacks shed unison first.
            val totalNotes = if (layers.isNullOrEmpty()) {
                expandNote(song.patch, note).size
            } else layers.sumOf { expandNote(it.patch, note).size }
            val unisonCap = max(1, 28 / max(1, totalNotes))
            val fxLight = totalNotes >= 8
            if (layers.isNullOrEmpty()) {
                for (n in expandNote(song.patch, note)) {
                    val p = song.patch.copy().clampAll()
                    val songVol = if (song.volume.isFinite()) song.volume else 0.85f
                    p.volume = (p.volume * songVol).coerceIn(0f, 1.2f)
                    renderNoteInto(
                        out,
                        startSample + (n.startStep * secPerStep * SR).toInt(),
                        p, n.midi, n.velocity,
                        max(0.05, (if (n.lengthSteps.isFinite()) n.lengthSteps else 1.0)
                            .coerceIn(0.05, 8192.0) * secPerStep), safeBpm,
                        glideFromMidi = lastMidi,
                        unisonCap = unisonCap, fxLight = fxLight
                    )
                }
            } else {
                for (layer in layers) {
                    val gain = layer.gainFor(note.midi)
                    if (gain <= 0.001f) continue
                    for (n in expandNote(layer.patch, note)) {
                        val safeLayer = layer.copy().clampAll()
                        val p = safeLayer.patch.copy().clampAll()
                        val songVol = if (song.volume.isFinite()) song.volume else 0.85f
                        p.volume = (p.volume * songVol * safeLayer.volume * gain)
                            .coerceIn(0f, 1.2f)
                        p.pan = (p.pan + safeLayer.pan).coerceIn(-1f, 1f)
                        renderNoteInto(
                            out,
                            startSample + (n.startStep * secPerStep * SR).toInt(),
                            p, n.midi + layer.octave * 12, n.velocity,
                            max(0.05, (if (n.lengthSteps.isFinite()) n.lengthSteps else 1.0)
                            .coerceIn(0.05, 8192.0) * secPerStep), safeBpm,
                            glideFromMidi = lastMidi,
                            unisonCap = unisonCap, fxLight = fxLight
                        )
                    }
                }
            }
            lastMidi = note.midi
        }
    }

    // Live-key buffer cache (3.32 stress fix): playing lots of
    // keys fast used to re-render every key from scratch on the
    // UI thread — a layered sound took seconds per key on a
    // weak PC, freezing the app and stacking late buffers into
    // distortion. Same sound + same key + same tempo now comes
    // straight from cache. Bounded by entries and total floats;
    // returned buffers must not be mutated by callers.
    private val liveCache = LinkedHashMap<String, FloatArray>()
    private var liveCacheFloats = 0L
    private const val LIVE_CACHE_MAX_ENTRIES = 48
    private const val LIVE_CACHE_MAX_FLOATS = 8_000_000L

    private fun liveCacheKey(
        patch: SynthPatch, layered: LayeredSynth?, midi: Int,
        velocity: Float, bpm: Double, holdSec: Double
    ): String {
        val sb = StringBuilder()
        sb.append(SynthIO.encodePatch(patch))
        if (layered != null) for (layer in layered.layers) {
            sb.append('|').append(SynthIO.encodePatch(layer.patch))
                .append(',').append(layer.enabled)
                .append(',').append(layer.volume)
                .append(',').append(layer.pan)
                .append(',').append(layer.octave)
                .append(',').append(layer.zoneLow)
                .append(',').append(layer.zoneHigh)
        }
        sb.append('#').append(midi)
            .append(',').append(kotlin.math.round(velocity * 20))
            .append(',').append(kotlin.math.round(bpm * 2))
            .append(',').append(kotlin.math.round(holdSec * 20))
        return sb.toString()
    }

    /** One live key hit (with layers/chord/arp) as a stereo buffer. */
    fun renderLiveNote(
        patch: SynthPatch, layered: LayeredSynth?,
        midi: Int, velocity: Float, bpm: Double, holdSec: Double = 1.6
    ): FloatArray {
        val safeBpm = (if (bpm.isFinite()) bpm else 140.0).coerceIn(30.0, 300.0)
        val safeHold = (if (holdSec.isFinite()) holdSec else 1.6).coerceIn(0.05, 30.0)
        val key = liveCacheKey(patch, layered, midi, velocity, safeBpm, safeHold)
        synchronized(liveCache) { liveCache[key]?.let { return it } }
        // Buffer only as long as the note can sound (3.32): the
        // old fixed 64-step song + 2 s tail made every key a
        // ~7 s buffer to allocate, copy, scan and mix as zeros.
        var maxRelease = patch.release.coerceIn(0f, 4f).toDouble()
        if (layered != null) for (layer in layered.layers) {
            if (layer.enabled) maxRelease = max(
                maxRelease, layer.patch.release.coerceIn(0f, 4f).toDouble())
        }
        val secPerStep = 60.0 / safeBpm / 4.0
        val steps = max(4, kotlin.math.ceil(
            (safeHold + maxRelease) / secPerStep).toInt())
        val song = SynthSong(
            patch = patch.copy(),
            notes = mutableListOf(
                SynthNote(midi, 0.0, safeHold / secPerStep, velocity)),
            bpm = safeBpm, lengthSteps = steps, layered = layered?.copy()
        )
        val full = renderSong(song, safeBpm, tailSec = 0.25)
        // Trim trailing silence (3.32): release tails differ per
        // layer, so the buffer ends when the sound does.
        var lastAudible = full.size - 1
        while (lastAudible > 0 && abs(full[lastAudible]) < 0.0005f) {
            lastAudible--
        }
        val keepFrames = minOf(full.size / 2,
            lastAudible / 2 + SR / 10)
        val rendered = if (keepFrames < full.size / 2) {
            full.copyOf(keepFrames * 2)
        } else full
        synchronized(liveCache) {
            liveCache[key]?.let { return it }
            liveCache[key] = rendered
            liveCacheFloats += rendered.size
            val iter = liveCache.entries.iterator()
            while (iter.hasNext() &&
                (liveCache.size > LIVE_CACHE_MAX_ENTRIES ||
                    liveCacheFloats > LIVE_CACHE_MAX_FLOATS)
            ) {
                val e = iter.next()
                if (e.key == key) break
                liveCacheFloats -= e.value.size
                iter.remove()
            }
        }
        return rendered
    }

    /** Random sound: a library sound reshaped, never a refusal. */
    @JvmOverloads
    fun randomPatch(rng: Random = Random.Default): SynthPatch {
        val base = SynthPresets.ALL[rng.nextInt(SynthPresets.ALL.size)].copy()
        base.name = "Random ${base.category}"
        base.cutoff = 0.25f + rng.nextFloat() * 0.7f
        base.resonance = rng.nextFloat() * 0.8f
        base.distortion = rng.nextFloat() * 0.5f
        base.chorus = rng.nextFloat() * 0.6f
        base.delay = rng.nextFloat() * 0.5f
        base.reverb = rng.nextFloat() * 0.6f
        return base.clampAll()
    }

    /**
     * Morph (DarkFamiliar parity): blend patch [a] toward patch
     * [b] by [amount] (0 = a, 1 = b). Every continuous knob
     * crossfades; switches (waves, filter, chord, arp) flip at
     * the halfway point. Neither input is changed.
     */
    fun morphPatch(a: SynthPatch, b: SynthPatch, amount: Float): SynthPatch {
        val t = amount.coerceIn(0f, 1f)
        fun f(x: Float, y: Float) = x + (y - x) * t
        fun d(x: Double, y: Double) = x + (y - x) * t
        fun i(x: Int, y: Int) = kotlin.math.round(x + (y - x) * t).toInt()
        val out = a.copy()
        if (t >= 0.5f) {
            out.wave1 = b.wave1; out.wave2 = b.wave2
            out.filterType = b.filterType; out.lfoTarget = b.lfoTarget
            out.distortionType = b.distortionType
            out.chord = b.chord; out.arpMode = b.arpMode
        }
        out.osc2Semitones = i(a.osc2Semitones, b.osc2Semitones)
        out.osc2DetuneCents = d(a.osc2DetuneCents, b.osc2DetuneCents)
        out.oscMix = f(a.oscMix, b.oscMix)
        out.pulseWidth = f(a.pulseWidth, b.pulseWidth)
        out.subLevel = f(a.subLevel, b.subLevel)
        out.noiseLevel = f(a.noiseLevel, b.noiseLevel)
        out.fmAmount = f(a.fmAmount, b.fmAmount)
        out.unisonVoices = i(a.unisonVoices, b.unisonVoices)
        out.unisonDetune = f(a.unisonDetune, b.unisonDetune)
        out.octave = i(a.octave, b.octave)
        out.glide = f(a.glide, b.glide)
        out.cutoff = f(a.cutoff, b.cutoff)
        out.resonance = f(a.resonance, b.resonance)
        out.filterEnvAmount = f(a.filterEnvAmount, b.filterEnvAmount)
        out.keyTrack = f(a.keyTrack, b.keyTrack)
        out.attack = f(a.attack, b.attack)
        out.decay = f(a.decay, b.decay)
        out.sustain = f(a.sustain, b.sustain)
        out.release = f(a.release, b.release)
        out.filterAttack = f(a.filterAttack, b.filterAttack)
        out.filterDecay = f(a.filterDecay, b.filterDecay)
        out.filterSustain = f(a.filterSustain, b.filterSustain)
        out.filterRelease = f(a.filterRelease, b.filterRelease)
        out.lfoRate = f(a.lfoRate, b.lfoRate)
        out.lfoDepth = f(a.lfoDepth, b.lfoDepth)
        out.distortion = f(a.distortion, b.distortion)
        out.chorus = f(a.chorus, b.chorus)
        out.delay = f(a.delay, b.delay)
        out.reverb = f(a.reverb, b.reverb)
        out.volume = f(a.volume, b.volume)
        out.pan = f(a.pan, b.pan)
        out.arpRateSteps = d(a.arpRateSteps, b.arpRateSteps)
        out.transpose = i(a.transpose, b.transpose)
        out.touchSensitivity = f(a.touchSensitivity, b.touchSensitivity)
        out.name = when {
            t <= 0f -> a.name
            t >= 1f -> b.name
            else -> a.name + " → " + b.name
        }
        out.category = if (t >= 0.5f) b.category else a.category
        return out.clampAll()
    }

    /**
     * Mutate (DarkFamiliar parity): nudge every knob of [patch]
     * a little at random — same family, new creature. Amount
     * 0..1 (0.35 default). The input is not changed.
     */
    @JvmOverloads
    fun mutatePatch(
        patch: SynthPatch, amount: Float = 0.35f,
        rng: Random = Random.Default
    ): SynthPatch {
        val amt = amount.coerceIn(0f, 1f)
        fun nudge(x: Float, scale: Float): Float =
            x + (rng.nextFloat() * 2f - 1f) * amt * scale
        val out = patch.copy()
        out.oscMix = nudge(out.oscMix, 0.6f)
        out.pulseWidth = nudge(out.pulseWidth, 0.5f)
        out.subLevel = nudge(out.subLevel, 0.5f)
        out.noiseLevel = nudge(out.noiseLevel, 0.3f)
        out.fmAmount = nudge(out.fmAmount, 0.6f)
        out.unisonDetune = nudge(out.unisonDetune, 0.5f)
        out.glide = nudge(out.glide, 0.4f)
        out.cutoff = nudge(out.cutoff, 0.7f)
        out.resonance = nudge(out.resonance, 0.6f)
        out.filterEnvAmount = nudge(out.filterEnvAmount, 0.6f)
        out.attack = nudge(out.attack, 0.4f)
        out.decay = nudge(out.decay, 0.8f)
        out.sustain = nudge(out.sustain, 0.6f)
        out.release = nudge(out.release, 1.2f)
        out.lfoRate = nudge(out.lfoRate, 0.6f)
        out.lfoDepth = nudge(out.lfoDepth, 0.5f)
        out.distortion = nudge(out.distortion, 0.5f)
        out.chorus = nudge(out.chorus, 0.5f)
        out.delay = nudge(out.delay, 0.5f)
        out.reverb = nudge(out.reverb, 0.5f)
        out.pan = nudge(out.pan, 0.4f)
        if (rng.nextFloat() < amt * 0.35f) {
            out.wave1 = SynthWave.values()[rng.nextInt(SynthWave.values().size)]
        }
        if (rng.nextFloat() < amt * 0.35f) {
            out.wave2 = SynthWave.values()[rng.nextInt(SynthWave.values().size)]
        }
        out.name = patch.name + " (mutated)"
        return out.clampAll()
    }

    /** Ready-made layered/split combinations (original recipes). */
    fun layeredPresets(): List<LayeredSynth> {
        fun layer(
            sound: String, volume: Float = 0.85f, pan: Float = 0f,
            octave: Int = 0, zoneLow: Int = 0, zoneHigh: Int = 127
        ) = SynthLayer(
            SynthPresets.byName(sound), true, volume, pan, octave, zoneLow, zoneHigh
        ).clampAll()
        return listOf(
            LayeredSynth("Piano + Strings", mutableListOf(
                layer("Grand Hall Piano", 0.9f), layer("String Ensemble", 0.55f))),
            LayeredSynth("Piano + Pad Glow", mutableListOf(
                layer("Moonlit Piano Keys", 0.9f),
                layer("Moonlight Pad", 0.5f, octave = 1))),
            LayeredSynth("Bass Split Lead", mutableListOf(
                layer("Factory Reese Bass", 0.95f, zoneHigh = 59),
                layer("Cathedral Scream Lead", 0.85f, zoneLow = 60))),
            LayeredSynth("Bass Split Arp", mutableListOf(
                layer("Dark Club Bass", 0.95f, zoneHigh = 55),
                layer("Midnight Arp", 0.8f, zoneLow = 56))),
            LayeredSynth("Cathedral Choir Keys", mutableListOf(
                layer("Chapel Organ", 0.8f), layer("Choir Aahs", 0.6f),
                layer("Dark Bell Keys", 0.35f, octave = 1))),
            LayeredSynth("Terror Stack", mutableListOf(
                layer("Factory Drone", 0.75f, octave = -1),
                layer("Terror Choir Pad", 0.65f),
                layer("Metal Clang Synth", 0.4f),
                layer("Steam Hiss Synth", 0.3f, pan = 0.4f))),
            LayeredSynth("Glass + Choir", mutableListOf(
                layer("Glass Lead", 0.8f),
                layer("Dark Choir Oohs", 0.6f, octave = -1),
                layer("Music Box", 0.35f, octave = 1))),
            LayeredSynth("Horror Split Bells", mutableListOf(
                layer("Black Earth Drone", 0.8f, zoneHigh = 59),
                layer("Funeral Bell", 0.8f, zoneLow = 60)))
        )
    }
}
