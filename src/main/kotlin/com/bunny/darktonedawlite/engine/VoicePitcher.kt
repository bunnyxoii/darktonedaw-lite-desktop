package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Voice Pitcher (v3.24): pitch and formant moved together, in
 * sensible ratios, so a voice can sound more feminine, more
 * masculine, childlike or monstrous — plus aggrotech, hellektro
 * and harsh full-chain variants. Every preset is only a starting
 * point: Pitch, Formant, Breathiness, Mix, distortion kind and
 * drive, scream, chorus, reverb, delay, ring-mod, bitcrush,
 * EQ/tone, gate and compression are each their own live knob on
 * the layer, and a Voice Pitcher layer stacks, reorders,
 * bypasses, removes and bakes like any other layer.
 */
object VoicePitcher {

    /** The Voice Pitcher presets, in panel order. */
    val PRESETS: List<VocalPreset> = listOf(
        VocalPreset.VOICE_PITCHER_SOFT_FEMININE,
        VocalPreset.VOICE_PITCHER_FEMININE,
        VocalPreset.VOICE_PITCHER_MASCULINE,
        VocalPreset.VOICE_PITCHER_DEEP_MASCULINE,
        VocalPreset.VOICE_PITCHER_CHILDLIKE,
        VocalPreset.VOICE_PITCHER_MONSTER,
        VocalPreset.VOICE_PITCHER_AGGROTECH,
        VocalPreset.VOICE_PITCHER_HELLEKTRO,
        VocalPreset.VOICE_PITCHER_HARSH
    )

    fun isVoicePitcher(preset: VocalPreset): Boolean = preset in PRESETS

    /** Short plain label for buttons: "Feminine", "Aggrotech", ... */
    fun shortName(preset: VocalPreset): String =
        preset.displayName.removePrefix("Voice Pitcher — ")

    fun describe(preset: VocalPreset): String = when (preset) {
        VocalPreset.VOICE_PITCHER_SOFT_FEMININE ->
            "Voice Pitcher — Soft Feminine: pitch and formant up a little, " +
                "with breathiness. A gentle starting point; move Pitch and " +
                "Formant while it plays until it sounds like you want."
        VocalPreset.VOICE_PITCHER_FEMININE ->
            "Voice Pitcher — Feminine: pitch and formant up together, " +
                "breathy and bright. Starting point only — every knob is yours."
        VocalPreset.VOICE_PITCHER_MASCULINE ->
            "Voice Pitcher — Masculine: pitch and formant down together, " +
                "darker and heavier. Starting point only — every knob is yours."
        VocalPreset.VOICE_PITCHER_DEEP_MASCULINE ->
            "Voice Pitcher — Deep Masculine: pitch and formant well down, " +
                "big and dark. Starting point only — every knob is yours."
        VocalPreset.VOICE_PITCHER_CHILDLIKE ->
            "Voice Pitcher — Childlike: pitch and formant way up, small " +
                "and bright. Starting point only — every knob is yours."
        VocalPreset.VOICE_PITCHER_MONSTER ->
            "Voice Pitcher — Monster: pitch and formant way down with a " +
                "growl underneath. Starting point only — every knob is yours."
        VocalPreset.VOICE_PITCHER_AGGROTECH ->
            "Voice Pitcher — Aggrotech: pitched-down cluster voice with " +
                "fuzz distortion, scream and ring-mod edge, full chain in " +
                "one layer. Every knob moves live."
        VocalPreset.VOICE_PITCHER_HELLEKTRO ->
            "Voice Pitcher — Hellektro: the classic pitch-cluster voice, " +
                "pitched and formant-shaped, wide chorus and echo. " +
                "Every knob moves live."
        VocalPreset.VOICE_PITCHER_HARSH ->
            "Voice Pitcher — Harsh Industrial: hard-clipped, gated, " +
                "compressed shout with bitcrush bite. Every knob moves live."
        else -> preset.displayName
    }

    /**
     * Breathiness: airy top added back plus breath noise shaped
     * by the voice's own loudness, so it breathes with the words
     * and stays silent in the gaps. Deterministic (fixed seed),
     * so previews, bakes and tests agree.
     */
    fun breathiness(inputIn: FloatArray, sampleRateIn: Int, amount: Float): FloatArray {
        val input = FloatArray(inputIn.size) {
            Dsp.fin(inputIn[it], 0f).coerceIn(-1.5f, 1.5f)
        }
        val sampleRate = sampleRateIn.coerceIn(4000, 384000)
        val a = Dsp.fin(amount, 0f).coerceIn(0f, 1f)
        if (a <= 0.001f || input.isEmpty()) return input
        val air = Biquad(sampleRate).apply { setHighpass(4500.0) }
        val out = FloatArray(input.size)
        var env = 0.0
        val attack = exp(-1.0 / (0.004 * sampleRate))
        val release = exp(-1.0 / (0.090 * sampleRate))
        var seed = 0x2545F491
        var noiseLp = 0.0
        val noiseCoef = exp(-2.0 * Math.PI * 2500.0 / sampleRate)
        for (i in input.indices) {
            val x = input[i]
            val level = abs(x).toDouble()
            val c = if (level > env) attack else release
            env = c * env + (1.0 - c) * level
            // Deterministic white noise, softened to breath band.
            seed = seed * 1103515245 + 12345
            val white = ((seed ushr 9) and 0x7FFFFF) / 4194304.0 - 1.0
            noiseLp = noiseCoef * noiseLp + (1.0 - noiseCoef) * white
            val breath = (white - noiseLp) * env * a * 0.55
            out[i] = Dsp.fin(
                (x + air.process(x) * a * 1.4f + breath).toFloat(), 0f)
        }
        return out
    }

    /** Mix: 1 = all pitched voice, 0 = the original voice. */
    fun mix(dry: FloatArray, wet: FloatArray, mix: Float): FloatArray {
        val m = Dsp.fin(mix, 1f).coerceIn(0f, 1f)
        val out = FloatArray(wet.size)
        for (i in wet.indices) {
            val d = if (i < dry.size) Dsp.fin(dry[i], 0f) else 0f
            out[i] = d * (1f - m) + Dsp.fin(wet[i], 0f) * m
        }
        return out
    }
}
