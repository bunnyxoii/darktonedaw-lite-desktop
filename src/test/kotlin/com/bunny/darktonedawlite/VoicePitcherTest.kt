package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * v3.24 Voice Pitcher: Feminine / Masculine / Childlike /
 * Monster (+ Soft Feminine / Deep Masculine) pitch+formant
 * presets, aggrotech / hellektro / harsh full-chain variants,
 * Breathiness + Mix + Scream + Compression as their own knobs,
 * layerable in the stack, bake keeps the original, params save
 * in the project, and old songs load exactly as before.
 */
class VoicePitcherTest {

    private fun vocalLike(seconds: Double = 1.5, hz: Double = 220.0): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = 0.75 + 0.25 * sin(2 * PI * 3.0 * t)
            ((sin(2 * PI * hz * t) * 0.55 +
                sin(2 * PI * hz * 2 * t) * 0.25 +
                sin(2 * PI * hz * 3.01 * t) * 0.12) * env * 0.6).toFloat()
        }
    }

    private fun rms(a: FloatArray): Double {
        var sum = 0.0
        for (v in a) sum += v.toDouble() * v
        return sqrt(sum / maxOf(1, a.size))
    }

    private fun diffRms(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a[i] - b[i]).toDouble()
            sum += d * d
        }
        return sqrt(sum / maxOf(1, n))
    }

    /** Zero-crossing rate: a rough pitch-direction ear. */
    private fun zcr(a: FloatArray): Double {
        var crossings = 0
        for (i in 1 until a.size) {
            if ((a[i - 1] < 0f) != (a[i] < 0f)) crossings++
        }
        return crossings.toDouble() / maxOf(1, a.size)
    }

    private fun mono(stereo: FloatArray): FloatArray =
        FloatArray(stereo.size / 2) { (stereo[it * 2] + stereo[it * 2 + 1]) / 2f }

    private fun song(): Project {
        val p = Project()
        p.bpm = 120.0
        VocalGridRows.ensure(p)
        return p
    }

    @Test
    fun presetsExistWithPitchAndFormantTogether() {
        assertEquals(57, VocalPreset.values().size)
        assertEquals(9, VoicePitcher.PRESETS.size)
        for (preset in VoicePitcher.PRESETS) {
            assertTrue(preset.displayName.startsWith("Voice Pitcher — "))
            assertTrue(VoicePitcher.isVoicePitcher(preset))
            assertTrue(VoicePitcher.describe(preset).contains("Voice Pitcher"))
            assertTrue(GridVocalPanel.presetDescription(preset)
                .contains("Voice Pitcher"))
        }
        fun params(p: VocalPreset) = VocalChain.paramsFor(p)
        // Feminine direction: pitch AND formant up together.
        val soft = params(VocalPreset.VOICE_PITCHER_SOFT_FEMININE)
        val fem = params(VocalPreset.VOICE_PITCHER_FEMININE)
        assertTrue(soft.pitchShift > 0 && soft.formantShift > 0)
        assertTrue(fem.pitchShift > soft.pitchShift)
        assertTrue(fem.formantShift > soft.formantShift)
        assertTrue(fem.breathiness > 0f)
        // Masculine direction: pitch AND formant down together.
        val masc = params(VocalPreset.VOICE_PITCHER_MASCULINE)
        val deep = params(VocalPreset.VOICE_PITCHER_DEEP_MASCULINE)
        assertTrue(masc.pitchShift < 0 && masc.formantShift < 0)
        assertTrue(deep.pitchShift < masc.pitchShift)
        assertTrue(deep.formantShift < masc.formantShift)
        // Childlike way up, Monster way down.
        val child = params(VocalPreset.VOICE_PITCHER_CHILDLIKE)
        val monster = params(VocalPreset.VOICE_PITCHER_MONSTER)
        assertTrue(child.pitchShift > fem.pitchShift)
        assertTrue(child.formantShift > fem.formantShift)
        assertTrue(monster.pitchShift < deep.pitchShift)
        assertTrue(monster.formantShift < deep.formantShift)
        // Formant moves a little less than pitch (stays a voice).
        for (p in listOf(soft, fem, masc, deep, child, monster)) {
            assertTrue(abs(p.formantShift) < abs(p.pitchShift))
            assertEquals(1f, p.voicePitcherMix, 0.001f)
        }
    }

    @Test
    fun fullChainVariantsCarryTheWholeChain() {
        val agg = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_AGGROTECH)
        assertEquals(DistortionType.FUZZ, agg.distortionType)
        assertTrue(agg.distortionAmount > 0.5f && agg.screamAmount > 0.5f)
        assertTrue(agg.cluster > 0.5f && agg.compressionAmount > 0.5f)
        assertTrue(agg.gateAmount > 0f && agg.ringModAmount > 1f)
        assertTrue(agg.pitchShift < 0 && agg.formantShift < 0)
        val hel = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_HELLEKTRO)
        assertEquals(DistortionType.TUBE, hel.distortionType)
        assertTrue(hel.cluster >= 1f && hel.chorusAmount > 1f)
        assertTrue(hel.delayAmount > 1f && hel.screamAmount > 0f)
        assertTrue(hel.pitchShift > 0 && hel.formantShift > 0)
        val harsh = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_HARSH)
        assertEquals(DistortionType.HARSH_CLIP, harsh.distortionType)
        assertTrue(harsh.screamAmount > agg.screamAmount)
        assertTrue(harsh.bitcrushAmount > 1f && harsh.compressionAmount > 0.5f)
        assertTrue(harsh.gateAmount > 0.5f)
    }

    @Test
    fun feminineSoundsHigherMasculineSoundsLower() {
        val input = vocalLike()
        val clean = mono(bakeVocalStack(input,
            listOf(VocalEffectLayer.fromPreset(VocalPreset.CLEAN)), 120.0))
        val fem = mono(bakeVocalStack(input,
            listOf(VocalEffectLayer.fromPreset(
                VocalPreset.VOICE_PITCHER_FEMININE)), 120.0))
        val masc = mono(bakeVocalStack(input,
            listOf(VocalEffectLayer.fromPreset(
                VocalPreset.VOICE_PITCHER_MASCULINE)), 120.0))
        val n = input.size
        assertTrue("feminine zcr ${zcr(fem.copyOf(n))} vs clean ${zcr(clean.copyOf(n))}",
            zcr(fem.copyOf(n)) > zcr(clean.copyOf(n)) * 1.15)
        assertTrue("masculine zcr ${zcr(masc.copyOf(n))} vs clean ${zcr(clean.copyOf(n))}",
            zcr(masc.copyOf(n)) < zcr(clean.copyOf(n)) * 0.9)
        assertTrue(rms(fem) > 0.01 && rms(masc) > 0.01)
    }

    @Test
    fun breathinessAddsAirAndStaysSilentInGaps() {
        val input = vocalLike()
        val dry = VoicePitcher.breathiness(input, SAMPLE_RATE, 0f)
        assertTrue(diffRms(input, dry) < 1e-6)
        val wet = VoicePitcher.breathiness(input, SAMPLE_RATE, 0.8f)
        assertTrue(diffRms(input, wet) > 0.005)
        // Deterministic: same input, same breath.
        val wet2 = VoicePitcher.breathiness(input, SAMPLE_RATE, 0.8f)
        assertTrue(diffRms(wet, wet2) < 1e-6)
        // Silence in, silence out (breath follows the voice).
        val silence = FloatArray(SAMPLE_RATE)
        assertTrue(rms(VoicePitcher.breathiness(silence, SAMPLE_RATE, 1f)) < 1e-4)
        // Heard through a bake too.
        val layer = VocalEffectLayer.fromPreset(VocalPreset.CLEAN)
        val plain = bakeVocalStack(input, listOf(layer), 120.0)
        layer.params.breathiness = 0.9f
        val breathy = bakeVocalStack(input, listOf(layer), 120.0)
        assertTrue(diffRms(plain, breathy) > 0.002)
    }

    @Test
    fun mixBlendsOriginalAndPitched() {
        val input = vocalLike()
        val layer = VocalEffectLayer.fromPreset(
            VocalPreset.VOICE_PITCHER_FEMININE)
        val allPitched = bakeVocalStack(input, listOf(layer), 120.0)
        layer.params.voicePitcherMix = 0f
        val allOriginal = bakeVocalStack(input, listOf(layer), 120.0)
        layer.params.voicePitcherMix = 0.5f
        val half = bakeVocalStack(input, listOf(layer), 120.0)
        assertTrue(diffRms(allPitched, allOriginal) > 0.01)
        assertTrue(diffRms(half, allPitched) > 0.002)
        assertTrue(diffRms(half, allOriginal) > 0.002)
        // Mix 0 keeps the original pitch direction.
        val n = input.size
        assertTrue(zcr(mono(allOriginal).copyOf(n)) <
            zcr(mono(allPitched).copyOf(n)))
    }

    @Test
    fun screamAndCompressionAreTheirOwnKnobs() {
        val input = vocalLike()
        val layer = VocalEffectLayer.fromPreset(
            VocalPreset.VOICE_PITCHER_AGGROTECH)
        val full = bakeVocalStack(input, listOf(layer), 120.0)
        layer.params.screamAmount = 0f
        val noScream = bakeVocalStack(input, listOf(layer), 120.0)
        assertTrue(diffRms(full, noScream) > 0.002)
        layer.params.compressionAmount = 0f
        val noComp = bakeVocalStack(input, listOf(layer), 120.0)
        assertTrue(diffRms(noScream, noComp) > 0.001)
        assertTrue(rms(full) > 0.01)
        // Offline chain hears them too.
        val p = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_HARSH)
        val off = VocalChain.process(input, SAMPLE_RATE,
            VocalPreset.VOICE_PITCHER_HARSH, p)
        p.screamAmount = 0f; p.compressionAmount = 0f; p.breathiness = 0f
        val off2 = VocalChain.process(input, SAMPLE_RATE,
            VocalPreset.VOICE_PITCHER_HARSH, p)
        assertTrue(diffRms(off, off2) > 0.001)
    }

    @Test
    fun stacksReordersBypassesRemovesAndBakes() {
        val p = song()
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        val at = VocalStack.addPreset(t, VocalPreset.VOICE_PITCHER_FEMININE)
        assertEquals(1, at)
        VocalStack.addPreset(t, VocalPreset.VOICE_PITCHER_AGGROTECH)
        assertEquals(3, t.effectLayers.size)
        assertTrue(VocalStack.describe(VocalStack.effective(t))
            .contains("Voice Pitcher — Feminine"))
        // Reorder + bypass + edit knobs on the layer.
        assertEquals(1, VocalStack.move(t, 2, -1))
        assertTrue(VocalStack.setBypass(t, 1, true))
        t.effectLayers[2].params.pitchShift = 6.0
        t.effectLayers[2].params.breathiness = 0.6f
        // Bake: original input untouched, output sounds.
        val input = vocalLike()
        val before = input.copyOf()
        val baked = bakeVocalStack(input, VocalStack.effective(t), 120.0)
        assertTrue(input.contentEquals(before))
        assertTrue(rms(baked) > 0.01)
        // Bake again on the baked copy with another pitcher layer.
        val bakedMono = mono(baked)
        val again = bakeVocalStack(bakedMono,
            listOf(VocalEffectLayer.fromPreset(
                VocalPreset.VOICE_PITCHER_HELLEKTRO)), 120.0)
        assertTrue(rms(again) > 0.005)
        // Remove works; signature notices knob changes.
        val sig1 = VocalStack.signature(VocalStack.effective(t))
        t.effectLayers[2].params.voicePitcherMix = 0.4f
        assertNotEquals(sig1, VocalStack.signature(VocalStack.effective(t)))
        assertTrue(VocalStack.remove(t, 2))
        assertEquals(2, t.effectLayers.size)
    }

    @Test
    fun paramsSaveAndLoadInProject() {
        val p = song()
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        VocalStack.addPreset(t, VocalPreset.VOICE_PITCHER_FEMININE)
        val layer = t.effectLayers[1]
        layer.params.pitchShift = 4.5
        layer.params.formantShift = 3.0
        layer.params.breathiness = 0.55f
        layer.params.voicePitcherMix = 0.7f
        layer.params.screamAmount = 0.3f
        layer.params.compressionAmount = 0.65f
        layer.params.distortionType = DistortionType.FUZZ
        layer.params.chorusAmount = 1.4f
        VocalStack.syncToClips(p, t)
        val back = ProjectIO.load(ProjectIO.save(p))
        val loaded = back.vocalTracks[0].effectLayers[1]
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, loaded.preset)
        assertEquals(4.5, loaded.params.pitchShift, 0.001)
        assertEquals(3.0, loaded.params.formantShift, 0.001)
        assertEquals(0.55f, loaded.params.breathiness, 0.001f)
        assertEquals(0.7f, loaded.params.voicePitcherMix, 0.001f)
        assertEquals(0.3f, loaded.params.screamAmount, 0.001f)
        assertEquals(0.65f, loaded.params.compressionAmount, 0.001f)
        assertEquals(DistortionType.FUZZ, loaded.params.distortionType)
        assertEquals(1.4f, loaded.params.chorusAmount, 0.001f)
        // copy() keeps every Voice Pitcher knob too.
        val copied = layer.params.copy()
        assertEquals(0.55f, copied.breathiness, 0.001f)
        assertEquals(0.7f, copied.voicePitcherMix, 0.001f)
        assertEquals(1.4f, copied.chorusAmount, 0.001f)
    }

    @Test
    fun oldSongsLoadExactlyAsBefore() {
        // A pre-3.24 song: no Voice Pitcher fields anywhere.
        val p = song()
        val t = p.vocalTracks[0]
        t.preset = VocalPreset.CLASSIC_HELLEKTRO
        t.params = VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO)
        val json = ProjectIO.save(p)
        val stripped = json
            .replace(Regex(", \"breathiness\": [^,}]+"), "")
            .replace(Regex(", \"voicePitcherMix\": [^,}]+"), "")
            .replace(Regex(", \"screamAmount\": [^,}]+"), "")
            .replace(Regex(", \"compressionAmount\": [^,}]+"), "")
        assertFalse(stripped.contains("breathiness"))
        val back = ProjectIO.load(stripped)
        val loaded = back.vocalTracks[0]
        assertEquals(VocalPreset.CLASSIC_HELLEKTRO, loaded.preset)
        assertEquals(0f, loaded.params.breathiness, 0.001f)
        assertEquals(1f, loaded.params.voicePitcherMix, 0.001f)
        assertEquals(0f, loaded.params.screamAmount, 0.001f)
        assertEquals(0f, loaded.params.compressionAmount, 0.001f)
        // And it sounds the same as the untouched save.
        val input = vocalLike()
        val a = bakeVocalStack(input, VocalStack.effective(t), 120.0)
        val b = bakeVocalStack(input, VocalStack.effective(loaded), 120.0)
        assertTrue(diffRms(a, b) < 1e-4)
    }
}
