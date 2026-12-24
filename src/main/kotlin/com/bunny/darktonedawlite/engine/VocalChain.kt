package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Vocal processing chains, built from scratch.
 *
 * Classic Hellektro recipe (our implementation of the classic pitch-cluster
 * technique): HP 120 Hz -> hard compression -> pitch cluster
 * (dry 100%, -1 st 60% pan -0.4 predelay 7 ms, +1 st 60% pan +0.4 predelay
 * 13 ms, -2 st 50% pan -0.7 predelay 19 ms, +2 st 50% pan +0.7 predelay 0)
 * -> chorus -> parallel saturation grit -> LP 9.5 kHz -> compression ->
 * dotted-8th delay + dark reverb sends. The copies 1-2 semitones apart comb
 * against each other: that metallic monstrous-voice interference IS the sound.
 * Best fed with a forced whisper, not a scream.
 */
object VocalChain {

    fun paramsFor(preset: VocalPreset): VocalParams = when (preset) {
        VocalPreset.CLASSIC_HELLEKTRO -> VocalParams(cluster = 0.85f, grit = 0.30f, metal = 0.15f, space = 0.45f, monster = 0.25f, words = 0.35f)
        VocalPreset.MODERN_AGGROTECH -> VocalParams(cluster = 0.90f, grit = 0.75f, metal = 0.55f, space = 0.40f, monster = 0.60f, words = 0.30f)
        VocalPreset.DARK_WHISPER -> VocalParams(cluster = 0.55f, grit = 0.45f, metal = 0.20f, space = 0.65f, monster = 0.45f, words = 0.25f)
        VocalPreset.EBM_SHOUT -> VocalParams(cluster = 0.35f, grit = 0.35f, metal = 0.10f, space = 0.25f, monster = 0.10f, words = 0.60f)
        VocalPreset.GOTH_CATHEDRAL -> VocalParams(cluster = 0.25f, grit = 0.10f, metal = 0.0f, space = 0.85f, monster = 0.15f, words = 0.55f)
        // Clean doubled melodic vocal: micro-pitch unison, clear words, dotted delay + hall.
        VocalPreset.FUTUREPOP -> VocalParams(cluster = 0.50f, grit = 0.05f, metal = 0.0f, space = 0.55f, monster = 0.0f, words = 0.85f)
        // Intimate clean: serial compression feel, micro-shift, ducked space.
        VocalPreset.EMO_CLEAN -> VocalParams(cluster = 0.30f, grit = 0.10f, metal = 0.0f, space = 0.50f, monster = 0.0f, words = 0.80f)
        // Screamed verse: hard comp, saturation, fake-low layer, parallel grit.
        VocalPreset.EMO_METAL_SCREAM -> VocalParams(cluster = 0.50f, grit = 0.65f, metal = 0.30f, space = 0.35f, monster = 0.50f, words = 0.45f)
        // Robot Voice: ring-mod + bitcrush heavy. NOT a vocoder (no filterbank);
        // it is honestly a ring-modulated, crushed voice.
        VocalPreset.ROBOT -> VocalParams(cluster = 0.25f, grit = 0.35f, metal = 0.95f, space = 0.20f, monster = 0.20f, words = 0.30f)
        // Harmonizer choir: +4/+7/+12 st copies low under the dry voice + big reverb.
        VocalPreset.CHOIR -> VocalParams(cluster = 0.80f, grit = 0.0f, metal = 0.0f, space = 0.80f, monster = 0.0f, words = 0.60f)
        VocalPreset.CLEAN -> VocalParams(cluster = 0.0f, grit = 0.05f, metal = 0.0f, space = 0.30f, monster = 0.0f, words = 0.25f)
        // Research presets: macros exactly as specified (Cluster/Monster/
        // Grit/Metal/Space/Words), rack fields from the chain recipes.
        VocalPreset.HELLEKTRO_SCREAM -> VocalParams(
            cluster = 0.70f, grit = 0.20f, metal = 0.10f, space = 0.45f,
            monster = 0.40f, words = 0.50f, formantShift = -1.0,
            distortionAmount = 0.15f, distortionType = DistortionType.TUBE,
            deEss = 0.4f, gateAmount = 0.35f)
        VocalPreset.AGGROTECH_TERROR -> VocalParams(
            cluster = 0.85f, grit = 0.80f, metal = 0.55f, space = 0.50f,
            monster = 0.75f, words = 0.35f, pitchShift = -2.0, formantShift = -3.0,
            distortionAmount = 0.60f, distortionType = DistortionType.FUZZ,
            flanger = 0.15f, vocoderAmount = 0.25f, deEss = 0.6f, gateAmount = 0.4f)
        VocalPreset.DARK_ELECTRO_WHISPER -> VocalParams(
            cluster = 0.50f, grit = 0.45f, metal = 0.05f, space = 0.70f,
            monster = 0.55f, words = 0.40f, formantShift = -2.0,
            distortionAmount = 0.45f, distortionType = DistortionType.TUBE,
            whisperEnhance = 0.5f, deEss = 0.5f, gateAmount = 0.2f)
        VocalPreset.INDUSTRIAL_SHOUT -> VocalParams(
            cluster = 0.60f, grit = 0.55f, metal = 0.15f, space = 0.30f,
            monster = 0.35f, words = 0.65f, formantShift = -1.0,
            distortionAmount = 0.35f, distortionType = DistortionType.HARSH_CLIP,
            gateAmount = 0.5f)
        VocalPreset.CYBER_DEMON -> VocalParams(
            cluster = 0.75f, grit = 0.70f, metal = 0.45f, space = 0.55f,
            monster = 0.95f, words = 0.25f, pitchShift = -5.0, formantShift = -4.0,
            distortionAmount = 0.55f, distortionType = DistortionType.FUZZ,
            growlEnhance = 0.6f)
        VocalPreset.TERROR_CLUSTER_WIDE -> VocalParams(
            cluster = 1.0f, grit = 0.0f, metal = 0.50f, space = 0.45f,
            monster = 0.45f, words = 0.45f, flanger = 0.45f, deEss = 0.4f)
        VocalPreset.CLUB_STOMP_SHOUT -> VocalParams(
            cluster = 0.70f, grit = 0.65f, metal = 0.25f, space = 0.35f,
            monster = 0.60f, words = 0.50f, pitchShift = -2.0, formantShift = -2.0,
            distortionAmount = 0.50f, distortionType = DistortionType.CRUNCH,
            vocoderAmount = 0.20f)
        VocalPreset.PIERCING_HIGH_SCREAM -> VocalParams(
            cluster = 0.75f, grit = 0.40f, metal = 0.30f, space = 0.55f,
            monster = 0.30f, words = 0.55f, pitchShift = 1.0, formantShift = -2.0,
            distortionAmount = 0.30f, distortionType = DistortionType.TUBE,
            toneEq = 0.35f, deEss = 0.7f)
        VocalPreset.RAW_EXCESS_SCREAM -> VocalParams(
            cluster = 0.80f, grit = 0.90f, metal = 0.65f, space = 0.45f,
            monster = 0.80f, words = 0.30f, pitchShift = -3.0, formantShift = -3.0,
            distortionAmount = 0.70f, distortionType = DistortionType.FUZZ,
            flanger = 0.2f, deEss = 0.6f)
        VocalPreset.ALIEN_ROBOT -> VocalParams(
            cluster = 0.40f, grit = 0.35f, metal = 0.80f, space = 0.40f,
            monster = 0.65f, words = 0.20f, pitchShift = -7.0, formantShift = -2.0,
            correctionStrength = 0.9f, correctionSpeed = 0.95f,
            vocoderAmount = 0.45f)
        VocalPreset.EBM_COMMAND -> VocalParams(
            cluster = 0.15f, grit = 0.25f, metal = 0.0f, space = 0.25f,
            monster = 0.10f, words = 0.90f,
            distortionAmount = 0.25f, distortionType = DistortionType.TUBE)
        VocalPreset.GANG_CHANT -> VocalParams(
            cluster = 0.55f, grit = 0.30f, metal = 0.10f, space = 0.75f,
            monster = 0.50f, words = 0.40f, harmonizer = 0.7f,
            distortionAmount = 0.25f, distortionType = DistortionType.CRUNCH)
        // Mid screams: pitch -2..+2, classic +/-1/2 cluster,
        // formant down a little, heavy mids distortion, de-essed,
        // words layer kept so consonants punch through.
        VocalPreset.MID_RIOT_SCREAM -> VocalParams(
            cluster = 0.85f, grit = 0.80f, metal = 0.30f, space = 0.40f,
            monster = 0.35f, words = 0.45f, pitchShift = 1.0,
            formantShift = -1.0, toneEq = 0.10f,
            distortionAmount = 0.65f, distortionType = DistortionType.HARSH_CLIP,
            deEss = 0.6f, gateAmount = 0.4f)
        VocalPreset.MID_CLUSTER_SHOUT -> VocalParams(
            cluster = 1.0f, grit = 0.65f, metal = 0.25f, space = 0.35f,
            monster = 0.25f, words = 0.55f, pitchShift = 0.0,
            formantShift = -1.0, toneEq = 0.0f,
            distortionAmount = 0.55f, distortionType = DistortionType.CRUNCH,
            deEss = 0.55f, gateAmount = 0.45f)
        VocalPreset.FACTORY_MID_GROWL -> VocalParams(
            cluster = 0.80f, grit = 0.85f, metal = 0.55f, space = 0.45f,
            monster = 0.60f, words = 0.35f, pitchShift = -2.0,
            formantShift = -2.0, toneEq = -0.20f,
            distortionAmount = 0.70f, distortionType = DistortionType.FUZZ,
            vocoderAmount = 0.20f, deEss = 0.5f, gateAmount = 0.4f)
        // High screams: pitch UP +5..+9, formant up, strong
        // cluster, heavy distortion, bright tone, strong de-ess.
        // Pitch/Tone are plain params, so the Pitch and Tone
        // sliders show and move them live.
        VocalPreset.HIGH_TERROR_SCREAM -> VocalParams(
            cluster = 0.95f, grit = 0.80f, metal = 0.35f, space = 0.45f,
            monster = 0.15f, words = 0.35f, pitchShift = 5.0,
            formantShift = 2.0, toneEq = 0.45f,
            distortionAmount = 0.70f, distortionType = DistortionType.HARSH_CLIP,
            deEss = 0.7f, gateAmount = 0.35f)
        VocalPreset.HIGH_CLUSTER_BANSHEE -> VocalParams(
            cluster = 1.0f, grit = 0.85f, metal = 0.50f, space = 0.55f,
            monster = 0.05f, words = 0.25f, pitchShift = 7.0,
            formantShift = 3.0, toneEq = 0.60f,
            distortionAmount = 0.75f, distortionType = DistortionType.FUZZ,
            flanger = 0.2f, deEss = 0.75f, gateAmount = 0.3f)
        VocalPreset.GLASS_SHRIEK -> VocalParams(
            cluster = 0.90f, grit = 0.60f, metal = 0.75f, space = 0.65f,
            monster = 0.0f, words = 0.30f, pitchShift = 6.0,
            formantShift = 4.0, toneEq = 0.75f,
            distortionAmount = 0.55f, distortionType = DistortionType.WAVEFOLD,
            deEss = 0.8f, gateAmount = 0.25f)
        VocalPreset.SIREN_RIOT -> VocalParams(
            cluster = 0.85f, grit = 0.70f, metal = 0.45f, space = 0.50f,
            monster = 0.0f, words = 0.30f, pitchShift = 9.0,
            formantShift = 3.0, toneEq = 0.55f,
            distortionAmount = 0.65f, distortionType = DistortionType.CRUNCH,
            telephone = 0.35f, megaphone = 0.30f,
            flanger = 0.3f, deEss = 0.75f, gateAmount = 0.3f)
        // v2.3 voice tools presets.
        VocalPreset.CATHEDRAL_SCREAM -> VocalParams(
            cluster = 0.65f, grit = 0.25f, metal = 0.05f, space = 0.95f,
            monster = 0.35f, words = 0.50f, formantShift = -1.0,
            distortionAmount = 0.20f, distortionType = DistortionType.TUBE,
            deEss = 0.5f)
        VocalPreset.FACTORY_ROBOT -> VocalParams(
            cluster = 0.35f, grit = 0.55f, metal = 0.90f, space = 0.30f,
            monster = 0.45f, words = 0.35f, pitchShift = -3.0, formantShift = -2.0,
            distortionAmount = 0.45f, distortionType = DistortionType.BITCRUSH,
            vocoderAmount = 0.35f, gateAmount = 0.45f)
        VocalPreset.TERROR_WHISPER -> VocalParams(
            cluster = 0.60f, grit = 0.50f, metal = 0.15f, space = 0.80f,
            monster = 0.65f, words = 0.35f, pitchShift = -2.0, formantShift = -3.0,
            distortionAmount = 0.40f, distortionType = DistortionType.TUBE,
            whisperEnhance = 0.65f, deEss = 0.55f, gateAmount = 0.3f)
        VocalPreset.MEGAPHONE_RIOT -> VocalParams(
            cluster = 0.30f, grit = 0.70f, metal = 0.35f, space = 0.20f,
            monster = 0.30f, words = 0.70f,
            distortionAmount = 0.55f, distortionType = DistortionType.HARSH_CLIP,
            toneEq = 0.3f, gateAmount = 0.4f)
        VocalPreset.GRAVE_CHOIR -> VocalParams(
            cluster = 0.85f, grit = 0.10f, metal = 0.0f, space = 0.95f,
            monster = 0.55f, words = 0.45f, pitchShift = -4.0, formantShift = -3.0,
            harmonizer = 0.85f)
        VocalPreset.CLUB_TERROR_SHOUT -> VocalParams(
            cluster = 0.80f, grit = 0.75f, metal = 0.40f, space = 0.40f,
            monster = 0.70f, words = 0.45f, pitchShift = -2.0, formantShift = -2.0,
            distortionAmount = 0.60f, distortionType = DistortionType.CRUNCH,
            vocoderAmount = 0.25f, deEss = 0.5f, gateAmount = 0.5f)
        // v3.22 high screams / shrieks: whole voice pitched UP,
        // formant up with it, bright tone, hard distortion kind
        // each, strong de-ess so the top does not tear ears off.
        VocalPreset.HARPY_SHRIEK -> VocalParams(
            cluster = 0.90f, grit = 0.65f, metal = 0.45f, space = 0.50f,
            monster = 0.0f, words = 0.30f, pitchShift = 8.0,
            formantShift = 4.0, toneEq = 0.65f,
            distortionAmount = 0.60f, distortionType = DistortionType.WAVEFOLD,
            flanger = 0.25f, deEss = 0.8f, gateAmount = 0.3f,
            chorusAmount = 1.4f, ringModAmount = 1.3f)
        VocalPreset.WITCH_SHRIEK -> VocalParams(
            cluster = 0.85f, grit = 0.55f, metal = 0.35f, space = 0.70f,
            monster = 0.10f, words = 0.35f, pitchShift = 6.0,
            formantShift = 3.0, toneEq = 0.50f,
            distortionAmount = 0.50f, distortionType = DistortionType.FUZZ,
            harmonizer = 0.35f, deEss = 0.75f, gateAmount = 0.25f,
            reverbAmount = 1.5f, delayAmount = 1.2f)
        VocalPreset.SIREN_SCREAM -> VocalParams(
            cluster = 0.95f, grit = 0.75f, metal = 0.55f, space = 0.45f,
            monster = 0.0f, words = 0.30f, pitchShift = 10.0,
            formantShift = 5.0, toneEq = 0.70f,
            distortionAmount = 0.70f, distortionType = DistortionType.HARSH_CLIP,
            telephone = 0.25f, deEss = 0.85f, gateAmount = 0.35f,
            chorusAmount = 0.6f, bitcrushAmount = 1.4f)
        // v3.22 growls: pitch DOWN, formant down further, dark
        // tone, octave-down monster layer, growl enhance up.
        VocalPreset.DEMON_GROWL -> VocalParams(
            cluster = 0.70f, grit = 0.80f, metal = 0.40f, space = 0.45f,
            monster = 0.85f, words = 0.35f, pitchShift = -6.0,
            formantShift = -5.0, toneEq = -0.35f,
            distortionAmount = 0.65f, distortionType = DistortionType.FUZZ,
            growlEnhance = 0.8f, deEss = 0.45f, gateAmount = 0.4f,
            reverbAmount = 1.3f)
        VocalPreset.GORE_GROWL -> VocalParams(
            cluster = 0.80f, grit = 0.90f, metal = 0.60f, space = 0.35f,
            monster = 0.95f, words = 0.25f, pitchShift = -8.0,
            formantShift = -6.0, toneEq = -0.45f,
            distortionAmount = 0.80f, distortionType = DistortionType.HARSH_CLIP,
            growlEnhance = 0.95f, vocoderAmount = 0.20f,
            deEss = 0.4f, gateAmount = 0.45f, bitcrushAmount = 1.3f)
        VocalPreset.DEATH_GROWL -> VocalParams(
            cluster = 0.60f, grit = 0.85f, metal = 0.30f, space = 0.55f,
            monster = 1.0f, words = 0.30f, pitchShift = -10.0,
            formantShift = -7.0, toneEq = -0.55f,
            distortionAmount = 0.70f, distortionType = DistortionType.CRUNCH,
            growlEnhance = 0.85f, harmonizer = 0.30f,
            deEss = 0.35f, gateAmount = 0.4f,
            chorusAmount = 0.5f, delayAmount = 0.7f, reverbAmount = 1.4f)
        // Genre screams: aggrotech = hard cluster + fuzz/crunch
        // mids, pitched down a little, vocoder/ring edge, words
        // still punching; hellektro = classic +/-1/2 cluster
        // scream, brighter and wider; harsh EBM = dry, barked,
        // slapback, distortion forward, space kept tight.
        VocalPreset.AGGROTECH_SCREAM -> VocalParams(
            cluster = 0.90f, grit = 0.85f, metal = 0.50f, space = 0.45f,
            monster = 0.65f, words = 0.40f, pitchShift = -2.0,
            formantShift = -3.0, toneEq = 0.15f,
            distortionAmount = 0.70f, distortionType = DistortionType.FUZZ,
            vocoderAmount = 0.30f, deEss = 0.6f, gateAmount = 0.45f,
            chorusAmount = 0.8f, ringModAmount = 1.2f)
        VocalPreset.AGGROTECH_GROWL -> VocalParams(
            cluster = 0.85f, grit = 0.90f, metal = 0.60f, space = 0.40f,
            monster = 0.90f, words = 0.30f, pitchShift = -5.0,
            formantShift = -5.0, toneEq = -0.20f,
            distortionAmount = 0.75f, distortionType = DistortionType.CRUNCH,
            growlEnhance = 0.75f, vocoderAmount = 0.25f,
            deEss = 0.5f, gateAmount = 0.5f, bitcrushAmount = 1.2f)
        VocalPreset.HELLEKTRO_SHRIEK -> VocalParams(
            cluster = 1.0f, grit = 0.55f, metal = 0.40f, space = 0.55f,
            monster = 0.35f, words = 0.45f, pitchShift = 3.0,
            formantShift = 1.0, toneEq = 0.40f,
            distortionAmount = 0.45f, distortionType = DistortionType.TUBE,
            flanger = 0.30f, deEss = 0.7f, gateAmount = 0.35f,
            chorusAmount = 1.5f, delayAmount = 1.2f)
        VocalPreset.HELLEKTRO_TERROR_SCREAM -> VocalParams(
            cluster = 1.0f, grit = 0.80f, metal = 0.55f, space = 0.50f,
            monster = 0.60f, words = 0.35f, pitchShift = 1.0,
            formantShift = -1.0, toneEq = 0.25f,
            distortionAmount = 0.65f, distortionType = DistortionType.HARSH_CLIP,
            deEss = 0.65f, gateAmount = 0.4f,
            chorusAmount = 1.3f, reverbAmount = 1.2f)
        VocalPreset.HARSH_EBM_SCREAM -> VocalParams(
            cluster = 0.65f, grit = 0.80f, metal = 0.35f, space = 0.25f,
            monster = 0.40f, words = 0.65f, pitchShift = 0.0,
            formantShift = -1.0, toneEq = 0.20f,
            distortionAmount = 0.70f, distortionType = DistortionType.HARSH_CLIP,
            deEss = 0.55f, gateAmount = 0.55f,
            chorusAmount = 0.4f, delayAmount = 0.8f, reverbAmount = 0.5f)
        VocalPreset.HARSH_EBM_SHOUT -> VocalParams(
            cluster = 0.45f, grit = 0.70f, metal = 0.25f, space = 0.20f,
            monster = 0.25f, words = 0.80f, pitchShift = -1.0,
            formantShift = -1.0, toneEq = 0.10f,
            distortionAmount = 0.60f, distortionType = DistortionType.CRUNCH,
            megaphone = 0.25f, deEss = 0.5f, gateAmount = 0.5f,
            chorusAmount = 0.3f, delayAmount = 0.7f, reverbAmount = 0.4f)
        // v3.24 Voice Pitcher: pitch + formant together in
        // sensible ratios (formant a little less than pitch, so
        // it stays a voice, not a cartoon — Childlike/Monster
        // push further on purpose). Clean chain underneath:
        // no cluster/grit/metal unless the variant asks for it,
        // Words 0 so Mix is the true original-vs-pitched blend.
        VocalPreset.VOICE_PITCHER_SOFT_FEMININE -> VocalParams(
            cluster = 0.0f, grit = 0.0f, metal = 0.0f, space = 0.20f,
            monster = 0.0f, words = 0.0f, pitchShift = 3.0,
            formantShift = 2.0, toneEq = 0.15f, deEss = 0.3f,
            breathiness = 0.35f, voicePitcherMix = 1f)
        VocalPreset.VOICE_PITCHER_FEMININE -> VocalParams(
            cluster = 0.0f, grit = 0.0f, metal = 0.0f, space = 0.22f,
            monster = 0.0f, words = 0.0f, pitchShift = 5.0,
            formantShift = 3.5, toneEq = 0.25f, deEss = 0.4f,
            breathiness = 0.45f, voicePitcherMix = 1f)
        VocalPreset.VOICE_PITCHER_MASCULINE -> VocalParams(
            cluster = 0.0f, grit = 0.0f, metal = 0.0f, space = 0.18f,
            monster = 0.0f, words = 0.0f, pitchShift = -4.0,
            formantShift = -3.0, toneEq = -0.15f, deEss = 0.25f,
            breathiness = 0.10f, voicePitcherMix = 1f)
        VocalPreset.VOICE_PITCHER_DEEP_MASCULINE -> VocalParams(
            cluster = 0.0f, grit = 0.05f, metal = 0.0f, space = 0.20f,
            monster = 0.10f, words = 0.0f, pitchShift = -7.0,
            formantShift = -5.0, toneEq = -0.30f, deEss = 0.2f,
            breathiness = 0.05f, voicePitcherMix = 1f)
        VocalPreset.VOICE_PITCHER_CHILDLIKE -> VocalParams(
            cluster = 0.0f, grit = 0.0f, metal = 0.0f, space = 0.25f,
            monster = 0.0f, words = 0.0f, pitchShift = 8.0,
            formantShift = 6.0, toneEq = 0.35f, deEss = 0.5f,
            breathiness = 0.30f, voicePitcherMix = 1f)
        VocalPreset.VOICE_PITCHER_MONSTER -> VocalParams(
            cluster = 0.25f, grit = 0.25f, metal = 0.10f, space = 0.35f,
            monster = 0.35f, words = 0.0f, pitchShift = -9.0,
            formantShift = -7.0, toneEq = -0.40f, deEss = 0.2f,
            growlEnhance = 0.4f, breathiness = 0.15f,
            voicePitcherMix = 1f, screamAmount = 0.25f)
        // Full-chain variants: the whole aggrotech / hellektro /
        // harsh chain in one Voice Pitcher layer — distortion
        // kind + drive, scream, cluster, chorus, echo, reverb,
        // ring-mod, bitcrush, EQ, gate and compression all set
        // here and each its own live knob in the panel.
        VocalPreset.VOICE_PITCHER_AGGROTECH -> VocalParams(
            cluster = 0.90f, grit = 0.85f, metal = 0.50f, space = 0.45f,
            monster = 0.65f, words = 0.35f, pitchShift = -3.0,
            formantShift = -3.5, toneEq = 0.15f,
            distortionAmount = 0.70f, distortionType = DistortionType.FUZZ,
            vocoderAmount = 0.25f, deEss = 0.6f, gateAmount = 0.45f,
            chorusAmount = 0.8f, delayAmount = 1.0f, reverbAmount = 1.0f,
            ringModAmount = 1.2f, bitcrushAmount = 0.8f,
            breathiness = 0.10f, voicePitcherMix = 1f,
            screamAmount = 0.65f, compressionAmount = 0.7f)
        VocalPreset.VOICE_PITCHER_HELLEKTRO -> VocalParams(
            cluster = 1.0f, grit = 0.55f, metal = 0.40f, space = 0.55f,
            monster = 0.35f, words = 0.45f, pitchShift = 2.0,
            formantShift = 1.0, toneEq = 0.40f,
            distortionAmount = 0.45f, distortionType = DistortionType.TUBE,
            flanger = 0.30f, deEss = 0.7f, gateAmount = 0.35f,
            chorusAmount = 1.5f, delayAmount = 1.2f, reverbAmount = 1.1f,
            ringModAmount = 0.7f, bitcrushAmount = 0.5f,
            breathiness = 0.20f, voicePitcherMix = 1f,
            screamAmount = 0.45f, compressionAmount = 0.6f)
        VocalPreset.VOICE_PITCHER_HARSH -> VocalParams(
            cluster = 0.65f, grit = 0.85f, metal = 0.45f, space = 0.28f,
            monster = 0.50f, words = 0.55f, pitchShift = -2.0,
            formantShift = -2.5, toneEq = 0.20f,
            distortionAmount = 0.75f, distortionType = DistortionType.HARSH_CLIP,
            megaphone = 0.20f, deEss = 0.55f, gateAmount = 0.55f,
            chorusAmount = 0.4f, delayAmount = 0.8f, reverbAmount = 0.6f,
            ringModAmount = 0.9f, bitcrushAmount = 1.3f,
            breathiness = 0.05f, voicePitcherMix = 1f,
            screamAmount = 0.80f, compressionAmount = 0.85f)

    }

    internal class Config(
        val hpHz: Double,
        val compRatio: Double,
        val compThresholdDb: Double,
        val clusterScale: Double,     // multiplies the +/-1, +/-2 st offsets (EBM = micro-pitch)
        val baseShiftSt: Double,      // whole-voice shift incl. dry (dark whisper)
        val extraLayerSt: Double,     // fixed extra layer, 0 = none
        val extraLayerGain: Float,
        val chorusMix: Float,
        val lpHz: Double,
        val delayBeats: Double,
        val delayFeedback: Float,
        val reverbRoom: Float,
        val gateFloor: Float,
        val ringHz: Double = 90.0,
        val metalScale: Float = 0.45f,
        val crushBits: Int = 9,
        val crushHold: Int = 2,
        val harmony: Boolean = false   // CHOIR: +4/+7/+12 st copies instead of cluster
    )

    internal fun configFor(preset: VocalPreset): Config = when (preset) {
        VocalPreset.CLASSIC_HELLEKTRO -> Config(120.0, 8.0, -20.0, 1.0, 0.0, 0.0, 0f, 0.35f, 9500.0, 0.75, 0.34f, 0.82f, 0.30f)
        VocalPreset.MODERN_AGGROTECH -> Config(100.0, 10.0, -22.0, 1.0, 0.0, -7.0, 0.28f, 0.30f, 9000.0, 0.75, 0.36f, 0.80f, 0.25f)
        VocalPreset.DARK_WHISPER -> Config(110.0, 10.0, -24.0, 0.8, -2.0, 0.0, 0f, 0.30f, 8500.0, 0.75, 0.40f, 0.90f, 0.20f)
        VocalPreset.EBM_SHOUT -> Config(100.0, 6.0, -18.0, 0.08, 0.0, 0.0, 0f, 0.18f, 10000.0, 0.25, 0.22f, 0.55f, 0.40f) // slapback-ish
        VocalPreset.GOTH_CATHEDRAL -> Config(85.0, 4.0, -16.0, 0.5, 0.0, -12.0, 0.12f, 0.40f, 10500.0, 1.0, 0.42f, 0.95f, 0.50f)
        // Micro-pitch unison double (clusterScale 0.07 = ~7 cents), bright, hall + dotted delay.
        VocalPreset.FUTUREPOP -> Config(90.0, 6.0, -18.0, 0.07, 0.0, 0.0, 0f, 0.30f, 12000.0, 0.75, 0.32f, 0.85f, 0.55f)
        VocalPreset.EMO_CLEAN -> Config(90.0, 6.0, -20.0, 0.05, 0.0, 0.0, 0f, 0.22f, 11500.0, 0.75, 0.30f, 0.80f, 0.45f)
        // Fake-low -7 st layer under the scream, darker top, tighter space.
        VocalPreset.EMO_METAL_SCREAM -> Config(100.0, 6.0, -18.0, 0.6, 0.0, -7.0, 0.22f, 0.20f, 9000.0, 0.5, 0.26f, 0.70f, 0.30f)
        // Ring carrier in the android range, coarse crush, band-limited top.
        VocalPreset.ROBOT -> Config(150.0, 8.0, -20.0, 0.5, 0.0, 0.0, 0f, 0.10f, 6500.0, 0.5, 0.20f, 0.60f, 0.35f,
            ringHz = 180.0, metalScale = 0.95f, crushBits = 6, crushHold = 4)
        VocalPreset.CHOIR -> Config(90.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.35f, 10500.0, 1.0, 0.38f, 0.95f, 0.50f,
            harmony = true)
        VocalPreset.CLEAN -> Config(90.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.16f, 12000.0, 0.75, 0.28f, 0.78f, 0.60f)
        VocalPreset.HELLEKTRO_SCREAM -> Config(120.0, 8.0, -20.0, 1.0, 0.0, 0.0, 0f, 0.22f, 9500.0, 0.75, 0.28f, 0.82f, 0.30f)
        VocalPreset.AGGROTECH_TERROR -> Config(100.0, 6.0, -20.0, 1.4, -2.0, -12.0, 0.3f, 0.30f, 9000.0, 0.75, 0.36f, 0.85f, 0.25f,
            ringHz = 85.0, metalScale = 0.6f, crushBits = 9, crushHold = 2)
        VocalPreset.DARK_ELECTRO_WHISPER -> Config(110.0, 10.0, -24.0, 0.8, 0.0, 0.0, 0f, 0.18f, 9000.0, 1.0, 0.32f, 0.92f, 0.20f)
        VocalPreset.INDUSTRIAL_SHOUT -> Config(100.0, 6.0, -18.0, 1.0, 0.0, 0.0, 0f, 0.15f, 10000.0, 0.12, 0.18f, 0.55f, 0.40f)
        VocalPreset.CYBER_DEMON -> Config(80.0, 8.0, -20.0, 1.0, -5.0, -12.0, 0.45f, 0.15f, 8000.0, 0.75, 0.34f, 0.88f, 0.22f,
            ringHz = 65.0, metalScale = 0.55f, crushBits = 8, crushHold = 2)
        VocalPreset.TERROR_CLUSTER_WIDE -> Config(130.0, 10.0, -20.0, 1.0, 0.0, 0.0, 0f, 0.25f, 10000.0, 0.75, 0.30f, 0.80f, 0.35f)
        VocalPreset.CLUB_STOMP_SHOUT -> Config(110.0, 8.0, -20.0, 1.6, -2.0, 0.0, 0f, 0.20f, 9500.0, 0.75, 0.28f, 0.60f, 0.35f)
        VocalPreset.PIERCING_HIGH_SCREAM -> Config(140.0, 6.0, -18.0, 1.0, 1.0, 0.0, 0f, 0.28f, 11000.0, 0.75, 0.35f, 0.82f, 0.40f,
            crushBits = 10, crushHold = 2)
        VocalPreset.RAW_EXCESS_SCREAM -> Config(90.0, 6.0, -20.0, 1.5, -3.0, -12.0, 0.35f, 0.20f, 8500.0, 0.12, 0.22f, 0.85f, 0.22f,
            ringHz = 110.0, metalScale = 0.7f, crushBits = 8, crushHold = 3)
        VocalPreset.ALIEN_ROBOT -> Config(100.0, 8.0, -20.0, 0.6, -7.0, 0.0, 0f, 0.15f, 8000.0, 1.0, 0.30f, 0.70f, 0.30f,
            ringHz = 240.0, metalScale = 0.8f, crushBits = 9, crushHold = 2)
        VocalPreset.EBM_COMMAND -> Config(100.0, 5.0, -16.0, 0.04, 0.0, 0.0, 0f, 0.12f, 11000.0, 0.11, 0.16f, 0.55f, 0.55f)
        VocalPreset.GANG_CHANT -> Config(110.0, 6.0, -18.0, 0.7, 0.0, -12.0, 0.25f, 0.35f, 9000.0, 0.75, 0.34f, 0.92f, 0.35f,
            harmony = true)
        // Mid screams: HP 100-130, hard comp, top cut at 9-9.5k,
        // dotted-8th delay + dark reverb (space macro sends).
        VocalPreset.MID_RIOT_SCREAM -> Config(120.0, 9.0, -20.0, 1.0, 0.0, -12.0, 0.15f, 0.25f, 9500.0, 0.75, 0.30f, 0.82f, 0.25f,
            ringHz = 140.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.MID_CLUSTER_SHOUT -> Config(110.0, 8.0, -19.0, 1.0, 0.0, 0.0, 0f, 0.22f, 9000.0, 0.75, 0.28f, 0.80f, 0.28f,
            ringHz = 120.0, metalScale = 0.5f, crushBits = 9, crushHold = 2)
        VocalPreset.FACTORY_MID_GROWL -> Config(100.0, 10.0, -21.0, 1.1, 0.0, -12.0, 0.25f, 0.30f, 9000.0, 0.75, 0.34f, 0.85f, 0.22f,
            ringHz = 90.0, metalScale = 0.65f, crushBits = 8, crushHold = 3)
        // High screams: mud cut hard, bright top, an octave-up
        // shriek layer over the cluster. Whole-voice pitch-up is
        // in params (Pitch slider), not hidden here.
        VocalPreset.HIGH_TERROR_SCREAM -> Config(170.0, 9.0, -20.0, 1.1, 0.0, 12.0, 0.16f, 0.28f, 11500.0, 0.75, 0.30f, 0.82f, 0.25f,
            ringHz = 260.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.HIGH_CLUSTER_BANSHEE -> Config(190.0, 10.0, -20.0, 1.3, 0.0, 12.0, 0.20f, 0.32f, 12000.0, 0.75, 0.34f, 0.85f, 0.22f,
            ringHz = 320.0, metalScale = 0.65f, crushBits = 8, crushHold = 2)
        VocalPreset.GLASS_SHRIEK -> Config(200.0, 8.0, -20.0, 1.2, 0.0, 12.0, 0.18f, 0.38f, 13000.0, 0.75, 0.38f, 0.88f, 0.25f,
            ringHz = 380.0, metalScale = 0.8f, crushBits = 10, crushHold = 2)
        VocalPreset.SIREN_RIOT -> Config(180.0, 10.0, -19.0, 1.4, 0.0, 12.0, 0.22f, 0.30f, 10500.0, 0.75, 0.32f, 0.84f, 0.22f,
            ringHz = 300.0, metalScale = 0.6f, crushBits = 8, crushHold = 2)
        VocalPreset.CATHEDRAL_SCREAM -> Config(90.0, 6.0, -18.0, 0.9, 0.0, -12.0, 0.18f, 0.35f, 10000.0, 1.0, 0.40f, 0.98f, 0.40f)
        VocalPreset.FACTORY_ROBOT -> Config(140.0, 9.0, -20.0, 0.6, -3.0, 0.0, 0f, 0.12f, 7000.0, 0.5, 0.22f, 0.65f, 0.30f,
            ringHz = 150.0, metalScale = 0.9f, crushBits = 7, crushHold = 3)
        VocalPreset.TERROR_WHISPER -> Config(105.0, 10.0, -24.0, 0.9, -2.0, -12.0, 0.25f, 0.25f, 8800.0, 1.0, 0.38f, 0.95f, 0.18f)
        VocalPreset.MEGAPHONE_RIOT -> Config(380.0, 8.0, -18.0, 0.25, 0.0, 0.0, 0f, 0.08f, 3400.0, 0.12, 0.15f, 0.45f, 0.35f,
            crushBits = 10, crushHold = 2)
        VocalPreset.GRAVE_CHOIR -> Config(80.0, 5.0, -17.0, 0.8, -4.0, -12.0, 0.35f, 0.40f, 9200.0, 1.0, 0.42f, 0.98f, 0.45f,
            harmony = true)
        VocalPreset.CLUB_TERROR_SHOUT -> Config(115.0, 9.0, -21.0, 1.5, -2.0, -12.0, 0.28f, 0.22f, 9400.0, 0.75, 0.30f, 0.70f, 0.28f,
            ringHz = 95.0, metalScale = 0.55f, crushBits = 8, crushHold = 2)
        VocalPreset.HARPY_SHRIEK -> Config(210.0, 9.0, -20.0, 1.3, 0.0, 12.0, 0.20f, 0.34f, 12500.0, 0.75, 0.34f, 0.86f, 0.24f,
            ringHz = 340.0, metalScale = 0.65f, crushBits = 9, crushHold = 2)
        VocalPreset.WITCH_SHRIEK -> Config(190.0, 8.0, -20.0, 1.2, 0.0, 12.0, 0.18f, 0.36f, 12000.0, 0.75, 0.38f, 0.92f, 0.26f,
            ringHz = 300.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.SIREN_SCREAM -> Config(230.0, 10.0, -19.0, 1.4, 0.0, 12.0, 0.22f, 0.26f, 13000.0, 0.75, 0.32f, 0.82f, 0.22f,
            ringHz = 420.0, metalScale = 0.75f, crushBits = 8, crushHold = 2)
        VocalPreset.DEMON_GROWL -> Config(75.0, 9.0, -20.0, 1.1, 0.0, -12.0, 0.40f, 0.24f, 8200.0, 0.75, 0.34f, 0.88f, 0.24f,
            ringHz = 60.0, metalScale = 0.55f, crushBits = 8, crushHold = 3)
        VocalPreset.GORE_GROWL -> Config(70.0, 10.0, -21.0, 1.2, 0.0, -12.0, 0.45f, 0.18f, 7600.0, 0.5, 0.28f, 0.80f, 0.22f,
            ringHz = 55.0, metalScale = 0.70f, crushBits = 7, crushHold = 3)
        VocalPreset.DEATH_GROWL -> Config(65.0, 9.0, -20.0, 1.0, 0.0, -12.0, 0.48f, 0.20f, 7000.0, 1.0, 0.36f, 0.94f, 0.26f,
            ringHz = 48.0, metalScale = 0.50f, crushBits = 8, crushHold = 3)
        VocalPreset.AGGROTECH_SCREAM -> Config(105.0, 10.0, -21.0, 1.4, -2.0, -12.0, 0.32f, 0.26f, 9200.0, 0.75, 0.34f, 0.82f, 0.24f,
            ringHz = 90.0, metalScale = 0.65f, crushBits = 8, crushHold = 2)
        VocalPreset.AGGROTECH_GROWL -> Config(85.0, 10.0, -21.0, 1.3, -3.0, -12.0, 0.42f, 0.22f, 8400.0, 0.75, 0.32f, 0.84f, 0.22f,
            ringHz = 70.0, metalScale = 0.70f, crushBits = 7, crushHold = 3)
        VocalPreset.HELLEKTRO_SHRIEK -> Config(140.0, 9.0, -20.0, 1.0, 0.0, 12.0, 0.16f, 0.40f, 11000.0, 0.75, 0.36f, 0.88f, 0.26f,
            ringHz = 220.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.HELLEKTRO_TERROR_SCREAM -> Config(125.0, 10.0, -20.0, 1.1, 0.0, -12.0, 0.28f, 0.34f, 10000.0, 0.75, 0.34f, 0.86f, 0.24f,
            ringHz = 160.0, metalScale = 0.65f, crushBits = 8, crushHold = 2)
        VocalPreset.HARSH_EBM_SCREAM -> Config(110.0, 8.0, -19.0, 0.7, 0.0, -12.0, 0.20f, 0.14f, 9800.0, 0.12, 0.20f, 0.60f, 0.34f,
            ringHz = 130.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.HARSH_EBM_SHOUT -> Config(105.0, 7.0, -18.0, 0.35, 0.0, 0.0, 0f, 0.12f, 10200.0, 0.11, 0.18f, 0.55f, 0.40f,
            ringHz = 120.0, metalScale = 0.45f, crushBits = 10, crushHold = 2)
        // Voice Pitcher clean voices: gentle comp, wide top, no
        // hidden shift — pitch/formant live in the params so the
        // sliders show and move them. Variants get their genre
        // chain (cluster scale, ring carrier, crush) underneath.
        VocalPreset.VOICE_PITCHER_SOFT_FEMININE -> Config(85.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.16f, 12500.0, 0.75, 0.24f, 0.75f, 0.60f)
        VocalPreset.VOICE_PITCHER_FEMININE -> Config(90.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.16f, 12500.0, 0.75, 0.24f, 0.75f, 0.60f)
        VocalPreset.VOICE_PITCHER_MASCULINE -> Config(75.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.14f, 11500.0, 0.75, 0.22f, 0.72f, 0.60f)
        VocalPreset.VOICE_PITCHER_DEEP_MASCULINE -> Config(65.0, 5.0, -17.0, 1.0, 0.0, 0.0, 0f, 0.14f, 10500.0, 0.75, 0.24f, 0.78f, 0.55f)
        VocalPreset.VOICE_PITCHER_CHILDLIKE -> Config(120.0, 4.0, -16.0, 1.0, 0.0, 0.0, 0f, 0.18f, 13000.0, 0.75, 0.26f, 0.78f, 0.60f)
        VocalPreset.VOICE_PITCHER_MONSTER -> Config(60.0, 8.0, -19.0, 1.0, 0.0, -12.0, 0.30f, 0.18f, 8000.0, 0.75, 0.30f, 0.85f, 0.35f,
            ringHz = 55.0, metalScale = 0.5f, crushBits = 8, crushHold = 3)
        VocalPreset.VOICE_PITCHER_AGGROTECH -> Config(105.0, 10.0, -21.0, 1.4, 0.0, -12.0, 0.32f, 0.26f, 9200.0, 0.75, 0.34f, 0.82f, 0.24f,
            ringHz = 90.0, metalScale = 0.65f, crushBits = 8, crushHold = 2)
        VocalPreset.VOICE_PITCHER_HELLEKTRO -> Config(130.0, 9.0, -20.0, 1.0, 0.0, 0.0, 0f, 0.34f, 11000.0, 0.75, 0.32f, 0.86f, 0.28f,
            ringHz = 200.0, metalScale = 0.55f, crushBits = 9, crushHold = 2)
        VocalPreset.VOICE_PITCHER_HARSH -> Config(110.0, 9.0, -20.0, 0.8, 0.0, -12.0, 0.22f, 0.14f, 9800.0, 0.12, 0.20f, 0.62f, 0.32f,
            ringHz = 130.0, metalScale = 0.6f, crushBits = 8, crushHold = 2)
    }

    fun process(input: FloatArray, sampleRate: Int, preset: VocalPreset): FloatArray =
        process(input, sampleRate, preset, paramsFor(preset))

    /**
     * Process mono vocal audio to interleaved stereo.
     * Output is longer than the input by a reverb/delay tail (~2 s).
     */
    fun process(
        input: FloatArray,
        sampleRate: Int,
        preset: VocalPreset,
        params: VocalParams,
        bpm: Double = 140.0
    ): FloatArray {
        // Corrupt values never poison the chain: non-finite
        // samples become silence, every knob clamps to its
        // slider range, on a copy so the song is untouched
        // (deep 3.28). Normal values pass through unchanged.
        val params = sanitizeParams(params)
        val sampleRate = sampleRate.coerceIn(4000, 384000)
        val bpm = (if (bpm.isFinite()) bpm else 140.0).coerceIn(30.0, 300.0)
        // ---- Vocal rack: cleanup + correction before, effects after ----
        var mono = FloatArray(input.size) {
            val s = input[it]
            if (s.isFinite()) s.coerceIn(-1.5f, 1.5f) else 0f
        }
        if (params.reverse) mono = mono.reversedArray()
        mono = StudioTools.vocalCleanup(
            mono, sampleRate, params.gateAmount, params.deEss,
            params.breathReduce, params.humRemove, params.clickReduce
        )
        if (params.correctionStrength > 0.001f) {
            mono = StudioTools.pitchCorrect(
                mono, sampleRate, params.correctionKey, params.correctionMinor,
                params.correctionStrength, params.correctionSpeed,
                params.correctionScale
            )
        }
        // Voice Pitcher compression (own knob; 0 = as before).
        if (params.compressionAmount > 0.001f) {
            val c = params.compressionAmount.coerceIn(0f, 1f)
            val comp = Compressor(sampleRate).apply {
                ratio = 2.0 + 8.0 * c; thresholdDb = -10.0 - 14.0 * c
                attackMs = 3.0; releaseMs = 110.0; makeupDb = 6.0 * c
            }
            mono = FloatArray(mono.size) { comp.processMono(mono[it]) }
        }
        // Original voice, kept for the Voice Pitcher Mix blend.
        val dryVoice = mono
        if (kotlin.math.abs(params.pitchShift) > 0.01) {
            val shifter = PitchShifter(params.pitchShift, sampleRate)
            mono = FloatArray(mono.size) { shifter.process(mono[it]) }
        }
        // Formant keep: counter the body shift the pitch move
        // would cause, so a pitched-up voice keeps its size.
        val effectiveFormant = params.formantShift -
            if (params.formantKeep) params.pitchShift * 0.7 else 0.0
        if (kotlin.math.abs(effectiveFormant) > 0.01) {
            // Formant move approximation: spectral tilt via shelf pair
            // opposite the shift direction (honest approximation, labelled
            // in the UI as formant-ish tone shaping).
            val shelf = Biquad(sampleRate).apply {
                setPeaking(900.0, 0.7, effectiveFormant * 1.6)
            }
            val shelf2 = Biquad(sampleRate).apply {
                setPeaking(2600.0, 0.7, -effectiveFormant * 1.2)
            }
            mono = FloatArray(mono.size) { shelf2.process(shelf.process(mono[it])) }
        }
        // Breathiness, then Mix against the original voice.
        mono = VoicePitcher.breathiness(mono, sampleRate, params.breathiness)
        mono = VoicePitcher.mix(dryVoice, mono, params.voicePitcherMix)
        var stereo = processBase(mono, sampleRate, preset, params, bpm)
        stereo = applyRackEffects(stereo, mono, sampleRate, params, bpm)
        if (params.normalize) {
            val peak = stereo.maxOfOrNull { kotlin.math.abs(it) } ?: 0f
            if (peak > 0.001f) {
                val gain = 0.95f / peak
                for (i in stereo.indices) stereo[i] *= gain
            }
        }
        Limiter(sampleRate).apply { ceiling = 0.97f }
            .process(stereo, 0, stereo.size / 2)
        for (i in stereo.indices) {
            if (!stereo[i].isFinite()) stereo[i] = 0f
        }
        return stereo
    }

    /** A copy of [src] with every knob finite and in range. */
    fun sanitizeParams(src: VocalParams): VocalParams =
        sanitizeInto(src, VocalParams())

    /** Same as [sanitizeParams] into a reused [dst] (v3.39:
     *  the live chain runs this every block in every layer;
     *  allocating a params copy each time fed GC chops). */
    fun sanitizeInto(src: VocalParams, dst: VocalParams): VocalParams {
        src.copyInto(dst)
        val p = dst
        fun f(v: Float, lo: Float, hi: Float, d: Float) =
            (if (v.isFinite()) v else d).coerceIn(lo, hi)
        p.cluster = f(p.cluster, 0f, 1f, 0.85f)
        p.grit = f(p.grit, 0f, 1f, 0.3f)
        p.metal = f(p.metal, 0f, 1f, 0.15f)
        p.space = f(p.space, 0f, 1f, 0.45f)
        p.monster = f(p.monster, 0f, 1f, 0.25f)
        p.words = f(p.words, 0f, 1f, 0.5f)
        p.pitchShift = (if (p.pitchShift.isFinite()) p.pitchShift else 0.0)
            .coerceIn(-24.0, 24.0)
        p.formantShift = (if (p.formantShift.isFinite()) p.formantShift else 0.0)
            .coerceIn(-24.0, 24.0)
        p.toneEq = f(p.toneEq, -1f, 1f, 0f)
        p.distortionAmount = f(p.distortionAmount, 0f, 1f, 0f)
        p.correctionStrength = f(p.correctionStrength, 0f, 1f, 0f)
        p.correctionSpeed = f(p.correctionSpeed, 0f, 1f, 0.5f)
        p.correctionKey = p.correctionKey.coerceIn(0, 11)
        p.harmonizer = f(p.harmonizer, 0f, 1f, 0f)
        p.flanger = f(p.flanger, 0f, 1f, 0f)
        p.phaser = f(p.phaser, 0f, 1f, 0f)
        p.gateAmount = f(p.gateAmount, 0f, 1f, 0f)
        p.deEss = f(p.deEss, 0f, 1f, 0f)
        p.breathReduce = f(p.breathReduce, 0f, 1f, 0f)
        p.humRemove = f(p.humRemove, 0f, 1f, 0f)
        p.clickReduce = f(p.clickReduce, 0f, 1f, 0f)
        p.telephone = f(p.telephone, 0f, 1f, 0f)
        p.megaphone = f(p.megaphone, 0f, 1f, 0f)
        p.whisperEnhance = f(p.whisperEnhance, 0f, 1f, 0f)
        p.growlEnhance = f(p.growlEnhance, 0f, 1f, 0f)
        p.stutter = f(p.stutter, 0f, 1f, 0f)
        p.vocoderAmount = f(p.vocoderAmount, 0f, 1f, 0f)
        p.chorusAmount = f(p.chorusAmount, 0f, 2f, 1f)
        p.delayAmount = f(p.delayAmount, 0f, 2f, 1f)
        p.reverbAmount = f(p.reverbAmount, 0f, 2f, 1f)
        p.ringModAmount = f(p.ringModAmount, 0f, 2f, 1f)
        p.bitcrushAmount = f(p.bitcrushAmount, 0f, 2f, 1f)
        p.breathiness = f(p.breathiness, 0f, 1f, 0f)
        p.voicePitcherMix = f(p.voicePitcherMix, 0f, 1f, 1f)
        p.screamAmount = f(p.screamAmount, 0f, 1f, 0f)
        p.compressionAmount = f(p.compressionAmount, 0f, 1f, 0f)
        return p
    }

    /** Post-chain rack effects on interleaved stereo. */
    private fun applyRackEffects(
        stereoIn: FloatArray, monoDry: FloatArray, sampleRate: Int,
        params: VocalParams, bpm: Double
    ): FloatArray {
        var stereo = stereoIn
        val frames = stereo.size / 2
        fun monoOf(): FloatArray =
            FloatArray(frames) { (stereo[it * 2] + stereo[it * 2 + 1]) * 0.5f }
        fun mixMono(wet: FloatArray, amount: Float, pan: Float = 0f) {
            val gains = FloatArray(2)
            Dsp.panGains(pan, gains)
            for (i in 0 until minOf(frames, wet.size)) {
                stereo[i * 2] += wet[i] * amount * gains[0] * 1.4142f
                stereo[i * 2 + 1] += wet[i] * amount * gains[1] * 1.4142f
            }
        }
        if (params.screamAmount > 0.001f) {
            // Scream: driven, torn layer blended over the voice,
            // harder and brighter as the knob rises.
            val s = params.screamAmount.coerceIn(0f, 1f)
            val hp = Biquad(sampleRate).apply { setHighpass(700.0) }
            val mono = monoOf()
            val wet = FloatArray(frames) {
                val driven = kotlin.math.tanh(
                    (hp.process(mono[it]) * (1f + s * 20f)).toDouble()).toFloat()
                driven * s * 0.65f
            }
            mixMono(wet, 1f)
        }
        if (params.harmonizer > 0.001f) {
            for ((semis, pan) in listOf(4.0 to -0.5f, 7.0 to 0.5f, 12.0 to 0f, -12.0 to 0f)) {
                val shifter = PitchShifter(semis, sampleRate)
                val wet = FloatArray(monoDry.size) { shifter.process(monoDry[it]) }
                mixMono(wet, params.harmonizer * 0.32f, pan)
            }
        }
        if (params.vocoderAmount > 0.001f) {
            val wet = StudioTools.vocoder(monoDry, sampleRate)
            mixMono(wet, params.vocoderAmount * 0.9f)
        }
        if (params.distortionAmount > 0.001f) {
            val a = params.distortionAmount
            for (i in stereo.indices) {
                val x = stereo[i]
                val wet = when (params.distortionType) {
                    DistortionType.FUZZ -> Dsp.fastTanh(x * (1f + a * 24f))
                    DistortionType.HARSH_CLIP -> (x * (1f + a * 14f)).coerceIn(-1f, 1f)
                    DistortionType.BITCRUSH -> {
                        val levels = 64f - a * 56f
                        kotlin.math.round(x * levels) / levels
                    }
                    DistortionType.WAVEFOLD -> {
                        var y = x * (1f + a * 4f)
                        y = 1f - kotlin.math.abs(((y + 1f) % 4f + 4f) % 4f - 2f)
                        y
                    }
                    DistortionType.TUBE ->
                        kotlin.math.tanh((x * (1f + a * 3f)).toDouble()).toFloat()
                    else -> Dsp.drive(x, a * 0.85f)
                }
                stereo[i] = x * (1f - a * 0.7f) + wet * a * 0.7f
            }
        }
        if (params.flanger > 0.001f) {
            val mono = monoOf()
            val wet = FloatArray(frames)
            val delayLine = DelayLine(sampleRate / 10)
            for (i in 0 until frames) {
                val t = i.toDouble() / sampleRate
                delayLine.delaySamples =
                    (sampleRate * (0.002 + 0.0018 * kotlin.math.sin(2 * Math.PI * 0.7 * t))).toInt()
                wet[i] = delayLine.process(mono[i])
            }
            mixMono(wet, params.flanger * 0.55f)
        }
        if (params.phaser > 0.001f) {
            // Phaser: cascaded allpass-style notches sweeping slowly.
            val mono = monoOf()
            val wet = FloatArray(frames)
            val stages = Array(4) { Biquad(sampleRate) }
            for (i in 0 until frames) {
                if (i % 256 == 0) {
                    val t = i.toDouble() / sampleRate
                    val freq = 600.0 + 500.0 * kotlin.math.sin(2 * Math.PI * 0.35 * t)
                    for ((index, stage) in stages.withIndex()) {
                        stage.setNotch(freq * (1.0 + index * 0.7), 2.5)
                    }
                }
                var v = mono[i]
                for (stage in stages) v = stage.process(v)
                wet[i] = v
            }
            mixMono(wet, params.phaser * 0.6f)
        }
        if (params.telephone > 0.001f || params.megaphone > 0.001f) {
            val amount = maxOf(params.telephone, params.megaphone)
            val hp = Biquad(sampleRate).apply { setHighpass(500.0) }
            val lp = Biquad(sampleRate).apply { setLowpass(3200.0) }
            val mono = monoOf()
            val wet = FloatArray(frames) {
                var v = lp.process(hp.process(mono[it]))
                if (params.megaphone > 0.001f) v = Dsp.drive(v, params.megaphone * 0.7f)
                v
            }
            for (i in 0 until frames) {
                stereo[i * 2] = stereo[i * 2] * (1 - amount) + wet[i] * amount
                stereo[i * 2 + 1] = stereo[i * 2 + 1] * (1 - amount) + wet[i] * amount
            }
        }
        if (params.whisperEnhance > 0.001f || params.growlEnhance > 0.001f) {
            val hp = Biquad(sampleRate).apply { setHighpass(4500.0) }
            val lp = Biquad(sampleRate).apply { setLowpass(500.0) }
            val mono = monoOf()
            for (i in 0 until frames) {
                val air = hp.process(mono[i]) * params.whisperEnhance * 2.2f +
                    mono[i] * params.whisperEnhance * 0.12f
                val growl = Dsp.drive(lp.process(mono[i]), params.growlEnhance * 0.8f) *
                    params.growlEnhance * 0.7f
                stereo[i * 2] += air + growl
                stereo[i * 2 + 1] += air + growl
            }
        }
        if (params.toneEq != 0f) {
            val shelfL = Biquad(sampleRate).apply {
                setHighShelf(5000.0, params.toneEq * 9.0)
            }
            val shelfR = Biquad(sampleRate).apply {
                setHighShelf(5000.0, params.toneEq * 9.0)
            }
            for (i in 0 until frames) {
                stereo[i * 2] = shelfL.process(stereo[i * 2])
                stereo[i * 2 + 1] = shelfR.process(stereo[i * 2 + 1])
            }
        }
        if (params.stutter > 0.001f) {
            val slice = (sampleRate * 60.0 / bpm / 4.0).toInt().coerceAtLeast(256)
            val out = stereo.copyOf()
            var i = 0
            while (i < frames) {
                val repeatFrom = maxOf(0, i - slice)
                for (j in 0 until slice) {
                    if (i + j >= frames) break
                    val src = if (j % 2 == 0) i + j else repeatFrom + j
                    if (src in 0 until frames) {
                        out[(i + j) * 2] = stereo[(i + j) * 2] * (1 - params.stutter) +
                            stereo[src * 2] * params.stutter
                        out[(i + j) * 2 + 1] = stereo[(i + j) * 2 + 1] * (1 - params.stutter) +
                            stereo[src * 2 + 1] * params.stutter
                    }
                }
                i += slice
            }
            stereo = out
        }
        return stereo
    }

    private fun processBase(
        input: FloatArray,
        sampleRate: Int,
        preset: VocalPreset,
        params: VocalParams,
        bpm: Double = 140.0
    ): FloatArray {
        val cfg = configFor(preset)
        val cluster = params.cluster.coerceIn(0f, 1f)
        val grit = params.grit.coerceIn(0f, 1f)
        val metal = params.metal.coerceIn(0f, 1f)
        val space = params.space.coerceIn(0f, 1f)
        val monster = params.monster.coerceIn(0f, 1f)
        val words = params.words.coerceIn(0f, 1f)

        val tail = (sampleRate * (0.6 + 1.8 * space)).toInt()
        val total = input.size + tail
        val out = FloatArray(total * 2)
        val chorusBus = FloatArray(total * 2)
        val delayBus = FloatArray(total * 2)
        val reverbBus = FloatArray(total * 2)

        val hp = Biquad(sampleRate).apply { setHighpass(cfg.hpHz) }
        val mudCut = Biquad(sampleRate).apply { setBandpass(300.0, 0.8) } // subtracted lightly
        val comp1 = Compressor(sampleRate).apply {
            ratio = cfg.compRatio; thresholdDb = cfg.compThresholdDb
            attackMs = 4.0; releaseMs = 110.0; makeupDb = 5.0
        }
        val comp2 = Compressor(sampleRate).apply {
            ratio = 4.0; thresholdDb = -14.0; attackMs = 3.0; releaseMs = 140.0; makeupDb = 2.0
        }
        val lpL = Biquad(sampleRate).apply { setLowpass(cfg.lpHz) }
        val lpR = Biquad(sampleRate).apply { setLowpass(cfg.lpHz) }

        // Pitch cluster voices: semitones, gain, pan, predelay ms.
        data class VoiceSpec(val st: Double, val gain: Float, val pan: Float, val predelayMs: Double)
        val specs = ArrayList<VoiceSpec>()
        // Dry (or base-shifted) centre voice.
        specs.add(VoiceSpec(cfg.baseShiftSt, 1.0f, 0f, 0.0))
        if (cluster > 0.01f && cfg.harmony) {
            // Harmonizer choir: major third, fifth and octave copies, low.
            specs.add(VoiceSpec(cfg.baseShiftSt + 4.0, 0.38f * cluster, -0.5f, 5.0))
            specs.add(VoiceSpec(cfg.baseShiftSt + 7.0, 0.38f * cluster, 0.5f, 11.0))
            specs.add(VoiceSpec(cfg.baseShiftSt + 12.0, 0.26f * cluster, 0f, 17.0))
            specs.add(VoiceSpec(cfg.baseShiftSt - 12.0, 0.18f * cluster, 0f, 9.0))
        } else if (cluster > 0.01f) {
            val lowBoost = 1f + monster * 0.5f   // monster fattens the low copies
            specs.add(VoiceSpec(cfg.baseShiftSt - 1.0 * cfg.clusterScale, 0.60f * cluster * lowBoost, -0.4f, 7.0))
            specs.add(VoiceSpec(cfg.baseShiftSt + 1.0 * cfg.clusterScale, 0.60f * cluster, 0.4f, 13.0))
            specs.add(VoiceSpec(cfg.baseShiftSt - 2.0 * cfg.clusterScale, 0.50f * cluster * lowBoost, -0.7f, 19.0))
            specs.add(VoiceSpec(cfg.baseShiftSt + 2.0 * cfg.clusterScale, 0.50f * cluster, 0.7f, 0.0))
        }
        if (monster > 0.01f) {
            specs.add(VoiceSpec(cfg.baseShiftSt - 12.0, 0.45f * monster, 0f, 4.0))
        }
        if (cfg.extraLayerGain > 0f) {
            specs.add(VoiceSpec(cfg.baseShiftSt + cfg.extraLayerSt, cfg.extraLayerGain, 0f, 9.0))
        }

        val shifters = specs.map { s ->
            if (abs(s.st) < 0.001) null else PitchShifter(s.st, sampleRate)
        }
        val predelays = specs.map { s ->
            DelayLine(sampleRate / 10).apply {
                delaySamples = (s.predelayMs * sampleRate / 1000.0).toInt()
            }
        }
        val panTmp = FloatArray(2)
        val gainsL = FloatArray(specs.size)
        val gainsR = FloatArray(specs.size)
        for (i in specs.indices) {
            Dsp.panGains(specs[i].pan, panTmp)
            gainsL[i] = specs[i].gain * panTmp[0] * 1.4142f
            gainsR[i] = specs[i].gain * panTmp[1] * 1.4142f
        }
        // Keep the summed cluster from exploding before the second compressor.
        val clusterNorm = 1f / (1f + cluster * 0.9f + monster * 0.3f)

        val ring = RingMod(sampleRate).apply { carrierHz = cfg.ringHz }
        val crush = Bitcrush().apply { bits = cfg.crushBits; holdSamples = cfg.crushHold }
        val gritLpL = OnePole(sampleRate).apply { setCutoff(6500.0) }
        val gritLpR = OnePole(sampleRate).apply { setCutoff(6500.0) }

        // Gentle downward expander so room noise between phrases drops away
        // without chopping quiet whispers.
        var gateEnv = 0.0
        val gateAttack = exp(-1.0 / (0.005 * sampleRate))
        val gateRelease = exp(-1.0 / (0.120 * sampleRate))

        for (i in 0 until total) {
            var x = if (i < input.size) input[i] else 0f
            x = hp.process(x)
            x -= mudCut.process(x) * 0.25f
            val level = abs(x).toDouble()
            val gc = if (level > gateEnv) gateAttack else gateRelease
            gateEnv = gc * gateEnv + (1.0 - gc) * level
            val gateGain = if (gateEnv > 0.004) 1f
                else cfg.gateFloor + (1f - cfg.gateFloor) * (gateEnv / 0.004).toFloat()
            x = comp1.processMono(x * gateGain)

            var l = 0f
            var r = 0f
            for (v in specs.indices) {
                val shifted = shifters[v]?.process(x) ?: x
                val delayed = predelays[v].process(shifted)
                l += delayed * gainsL[v]
                r += delayed * gainsR[v]
            }
            l *= clusterNorm
            r *= clusterNorm
            // Words: clean dry layer blended back so lyrics stay understandable.
            if (words > 0.01f) {
                val dry = x * words * 0.5f
                l += dry
                r += dry
            }

            // Parallel grit: saturated copy blended under the cluster.
            if (grit > 0.01f) {
                val mixAmt = grit * 0.55f
                l += gritLpL.process(Dsp.drive(l, 0.35f + grit * 0.6f)) * mixAmt
                r += gritLpR.process(Dsp.drive(r, 0.35f + grit * 0.6f)) * mixAmt
            }
            // Metal: ring-mod + bitcrush layers.
            if (metal > 0.01f) {
                val mono = (l + r) * 0.5f
                val ringed = ring.process(mono)
                val crushed = crush.process(mono)
                val metalSig = ringed * 0.7f * params.ringModAmount.coerceIn(0f, 2f) +
                    crushed * 0.5f * params.bitcrushAmount.coerceIn(0f, 2f)
                l += metalSig * metal * cfg.metalScale
                r -= metalSig * metal * cfg.metalScale   // opposite phase = wider, more android
            }

            l = lpL.process(l)
            r = lpR.process(r)

            val idx = i * 2
            out[idx] = l
            out[idx + 1] = r
            chorusBus[idx] = l
            chorusBus[idx + 1] = r
            delayBus[idx] = l * space * params.delayAmount.coerceIn(0f, 2f)
            delayBus[idx + 1] = r * space * params.delayAmount.coerceIn(0f, 2f)
            reverbBus[idx] = l * space * params.reverbAmount.coerceIn(0f, 2f)
            reverbBus[idx + 1] = r * space * params.reverbAmount.coerceIn(0f, 2f)
        }

        // Chorus after the cluster, then tempo delay + dark reverb sends.
        Chorus(sampleRate).apply { rateHz = 0.7; depthMs = 7.0 }
            .processSend(chorusBus, out, 0, total, cfg.chorusMix * params.chorusAmount.coerceIn(0f, 2f))
        TempoDelay(sampleRate).apply {
            this.bpm = bpm; beats = cfg.delayBeats; feedback = cfg.delayFeedback
        }.processSend(delayBus, out, 0, total, 0.55f)
        SchroederReverb(sampleRate).apply {
            roomSize = cfg.reverbRoom; damping = 0.55f
        }.processSend(reverbBus, out, 0, total, 0.85f)

        comp2.process(out, 0, total)
        Limiter(sampleRate).apply { ceiling = 0.97f }.process(out, 0, total)
        return out
    }
}
