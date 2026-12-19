package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * v3.22 voice-effect stack: ordered layers, presets as layers,
 * add/reorder/remove/bypass heard live, Apply/Bake into a new
 * copy with the original kept (and bake again), own chorus /
 * delay / reverb / ring-mod / bitcrush controls, pitch
 * correction key/scale/strength/speed/formant-keep, genre
 * scream presets, and old songs loading exactly as before.
 */
class VocalStackTest {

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

    private fun song(): Project {
        val p = Project()
        p.bpm = 120.0
        VocalGridRows.ensure(p)
        return p
    }

    @Test
    fun addReorderRemoveBypassInListOrder() {
        val p = song()
        val t = p.vocalTracks[0]
        // Old song: no stack until touched, one legacy layer sounds.
        assertTrue(t.effectLayers.isEmpty())
        assertEquals(1, VocalStack.effective(t).size)
        VocalStack.ensure(t)
        assertEquals(1, t.effectLayers.size)
        val first = t.effectLayers[0].preset
        assertEquals(1, VocalStack.addPreset(t, VocalPreset.HARPY_SHRIEK))
        assertEquals(2, VocalStack.addPreset(t, VocalPreset.DEMON_GROWL))
        assertEquals(
            listOf(first, VocalPreset.HARPY_SHRIEK, VocalPreset.DEMON_GROWL),
            t.effectLayers.map { it.preset }
        )
        // Reorder: growl heard before shriek.
        assertEquals(1, VocalStack.move(t, 2, -1))
        assertEquals(
            listOf(first, VocalPreset.DEMON_GROWL, VocalPreset.HARPY_SHRIEK),
            t.effectLayers.map { it.preset }
        )
        assertEquals(first, t.preset) // mirror follows layer 1
        // Bypass keeps the layer in the list, marked plainly.
        assertTrue(VocalStack.setBypass(t, 1, true))
        assertTrue(VocalStack.describe(VocalStack.effective(t))
            .contains("Demon Growl (bypassed)"))
        // Remove, then removing the last leaves one Clean layer.
        assertTrue(VocalStack.remove(t, 1))
        assertEquals(2, t.effectLayers.size)
        assertTrue(VocalStack.remove(t, 0))
        assertTrue(VocalStack.remove(t, 0))
        assertEquals(1, t.effectLayers.size)
        assertEquals(VocalPreset.CLEAN, t.effectLayers[0].preset)
        // Ceiling is plain, not silent.
        repeat(VocalStack.MAX_LAYERS - 1) {
            assertTrue(VocalStack.addPreset(t, VocalPreset.ROBOT) >= 0)
        }
        assertEquals(-1, VocalStack.addPreset(t, VocalPreset.ROBOT))
    }

    @Test
    fun orderChangesTheSound() {
        val input = vocalLike()
        val distortionFirst = listOf(
            VocalEffectLayer.fromPreset(VocalPreset.HARSH_EBM_SCREAM),
            VocalEffectLayer.fromPreset(VocalPreset.GOTH_CATHEDRAL)
        )
        val reverbFirst = listOf(
            VocalEffectLayer.fromPreset(VocalPreset.GOTH_CATHEDRAL),
            VocalEffectLayer.fromPreset(VocalPreset.HARSH_EBM_SCREAM)
        )
        val a = bakeVocalStack(input, distortionFirst, 120.0)
        val b = bakeVocalStack(input, reverbFirst, 120.0)
        assertTrue("order must matter", diffRms(a, b) > 0.01)
        assertTrue(rms(a) > 0.01 && rms(b) > 0.01)
        assertTrue(a.all { it.isFinite() && abs(it) <= 1.01f })
    }

    @Test
    fun bypassedLayerSoundsLikeItIsNotThere() {
        val input = vocalLike()
        val base = VocalEffectLayer.fromPreset(VocalPreset.CLASSIC_HELLEKTRO)
        val extra = VocalEffectLayer.fromPreset(VocalPreset.GORE_GROWL)
        val withExtra = bakeVocalStack(input, listOf(base.copy(), extra.copy()), 120.0)
        val bypassed = bakeVocalStack(
            input, listOf(base.copy(), extra.copy().apply { bypass = true }), 120.0
        )
        val baseOnly = bakeVocalStack(input, listOf(base.copy()), 120.0)
        assertTrue(diffRms(withExtra, bypassed) > 0.01)
        assertEquals(0.0, diffRms(bypassed, baseOnly), 1e-6)
    }

    @Test
    fun liveAddAndBypassHeardMidPlayback() {
        val p = song()
        val t = p.vocalTracks[0]
        t.preset = VocalPreset.CLEAN
        t.params = VocalChain.paramsFor(VocalPreset.CLEAN)
        val clip = VocalClip("probe.wav", 0, VocalPreset.CLEAN)
        clip.durationSteps = 64.0
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        val input = vocalLike(4.0)
        val session = RenderSession(p, mapOf("probe.wav" to input), emptyMap(), emptyMap())
        session.mode = PlayMode.SONG
        session.loopSong = false
        session.seekStep(0.0)
        val before = session.renderBlock(24000)
        // Add a monster layer while it plays: next blocks change.
        VocalStack.addPreset(t, VocalPreset.GORE_GROWL)
        VocalStack.syncToClips(p, t)
        val afterAdd = session.renderBlock(24000)
        assertTrue("adding a layer live must be heard",
            diffRms(before, afterAdd) > 0.005)
        // Bypass it live: sound drops back toward clean.
        VocalStack.setBypass(t, 1, true)
        val afterBypass = session.renderBlock(24000)
        assertTrue(diffRms(afterAdd, afterBypass) > 0.005)
        assertTrue(rms(afterBypass) > 0.001)
    }

    @Test
    fun bakeKeepsOriginalAndBakesAgain() {
        val input = vocalLike()
        val original = input.copyOf()
        val layers = listOf(
            VocalEffectLayer.fromPreset(VocalPreset.AGGROTECH_SCREAM),
            VocalEffectLayer.fromPreset(VocalPreset.HELLEKTRO_SHRIEK)
        )
        val baked = bakeVocalStack(input, layers, 120.0)
        assertArrayEquals(original, input, 0f)
        assertTrue(rms(baked) > 0.01)
        assertTrue(baked.size > input.size) // tails included
        // Bake again on the baked copy with more layers.
        val mono = FloatArray(baked.size / 2) { (baked[it * 2] + baked[it * 2 + 1]) / 2f }
        val monoBefore = mono.copyOf()
        val twice = bakeVocalStack(
            mono,
            listOf(
                VocalEffectLayer.fromPreset(VocalPreset.HARSH_EBM_SHOUT),
                VocalEffectLayer.fromPreset(VocalPreset.DEATH_GROWL)
            ),
            120.0
        )
        assertArrayEquals(monoBefore, mono, 0f)
        assertTrue(rms(twice) > 0.01)
        assertTrue(diffRms(baked, twice) > 0.01)
    }

    @Test
    fun presetsAndSavedVersionsAsLayers() {
        val p = song()
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        // A saved version carrying a whole stack adds all its layers.
        val saved = UserVocalPreset(
            "My Stack", VocalPreset.ROBOT,
            VocalChain.paramsFor(VocalPreset.ROBOT),
            mutableListOf(
                VocalEffectLayer.fromPreset(VocalPreset.ROBOT),
                VocalEffectLayer.fromPreset(VocalPreset.WITCH_SHRIEK)
            )
        )
        val at = VocalStack.addUserPreset(t, saved)
        assertEquals(1, at)
        assertEquals(3, t.effectLayers.size)
        assertEquals(VocalPreset.WITCH_SHRIEK, t.effectLayers[2].preset)
        // Replacing one layer leaves the others in place.
        assertTrue(VocalStack.replaceLayer(
            t, 1, VocalPreset.SIREN_SCREAM,
            VocalChain.paramsFor(VocalPreset.SIREN_SCREAM)
        ))
        assertEquals(VocalPreset.SIREN_SCREAM, t.effectLayers[1].preset)
        assertEquals(VocalPreset.WITCH_SHRIEK, t.effectLayers[2].preset)
        // Clips on the row carry the stack too.
        val clip = VocalClip("a.wav", 0, VocalPreset.CLEAN)
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        VocalStack.syncToClips(p, t)
        assertEquals(3, clip.effectLayers.size)
        assertEquals(t.effectLayers[0].preset, clip.preset)
    }

    @Test
    fun saveLoadStackAndOldSongUnchanged() {
        val p = song()
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        VocalStack.addPreset(t, VocalPreset.HARPY_SHRIEK)
        VocalStack.setBypass(t, 1, true)
        t.effectLayers[0].params.chorusAmount = 0.25f
        t.effectLayers[0].params.delayAmount = 0f
        t.effectLayers[0].params.reverbAmount = 1.75f
        t.effectLayers[0].params.ringModAmount = 0f
        t.effectLayers[0].params.bitcrushAmount = 2f
        t.effectLayers[0].params.correctionScale = "Harmonic Minor"
        t.effectLayers[0].params.formantKeep = true
        val clip = VocalClip("a.wav", 0, VocalPreset.CLEAN)
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        VocalStack.syncToClips(p, t)
        p.userVocalPresets.add(UserVocalPreset(
            "Mine", t.preset, t.params.copy(),
            t.effectLayers.map { it.copy() }.toMutableList()
        ))
        val json = ProjectIO.save(p)
        assertTrue(json.contains("effectLayers"))
        val back = ProjectIO.load(json)
        val bt = back.vocalTracks[0]
        assertEquals(2, bt.effectLayers.size)
        assertEquals(VocalPreset.HARPY_SHRIEK, bt.effectLayers[1].preset)
        assertTrue(bt.effectLayers[1].bypass)
        assertEquals(0.25f, bt.effectLayers[0].params.chorusAmount)
        assertEquals(0f, bt.effectLayers[0].params.delayAmount)
        assertEquals(1.75f, bt.effectLayers[0].params.reverbAmount)
        assertEquals(2f, bt.effectLayers[0].params.bitcrushAmount)
        assertEquals("Harmonic Minor", bt.effectLayers[0].params.correctionScale)
        assertTrue(bt.effectLayers[0].params.formantKeep)
        assertEquals(2, back.vocalClips[0].effectLayers.size)
        assertEquals(2, back.userVocalPresets[0].effectLayers.size)
        // Save -> load -> save is stable.
        assertEquals(json, ProjectIO.save(back))

        // Old song JSON (no stack, no new knobs) loads as one
        // legacy layer with neutral own-controls.
        val old = ProjectIO.load(
            """{"format":"darktonedaw-project","version":3,"name":"Old",
            "vocalTracks":[{"id":1,"name":"Vocal 1","preset":"CLASSIC_HELLEKTRO",
            "params":{"cluster":0.85,"grit":0.3}}],
            "vocalClips":[{"file":"a.wav","bar":0,"preset":"CLASSIC_HELLEKTRO"}]}"""
        )
        assertTrue(old.vocalTracks[0].effectLayers.isEmpty())
        assertEquals(1, VocalStack.effective(old.vocalTracks[0]).size)
        assertEquals(1f, old.vocalTracks[0].params.chorusAmount)
        assertEquals("", old.vocalTracks[0].params.correctionScale)
        assertFalse(old.vocalTracks[0].params.formantKeep)
    }

    @Test
    fun ownControlsEachChangeTheSound() {
        val input = vocalLike()
        fun render(mutate: VocalParams.() -> Unit): FloatArray {
            val layer = VocalEffectLayer.fromPreset(VocalPreset.MODERN_AGGROTECH)
            layer.params.mutate()
            return bakeVocalStack(input, listOf(layer), 120.0)
        }
        val base = render { }
        assertTrue("chorus off", diffRms(base, render { chorusAmount = 0f }) > 0.002)
        assertTrue("delay off", diffRms(base, render { delayAmount = 0f }) > 0.002)
        assertTrue("reverb off", diffRms(base, render { reverbAmount = 0f }) > 0.002)
        assertTrue("ring off", diffRms(base, render { ringModAmount = 0f }) > 0.002)
        assertTrue("crush off", diffRms(base, render { bitcrushAmount = 0f }) > 0.002)
        assertTrue("reverb double", diffRms(base, render { reverbAmount = 2f }) > 0.002)
    }

    @Test
    fun newScreamShriekGrowlAndGenrePresets() {
        assertEquals(57, VocalPreset.values().size)
        val input = vocalLike()
        val names = VocalPreset.values().map { it.displayName.lowercase() }
        assertTrue(names.none { it.contains("auto") && it.contains("tune") })
        for (preset in listOf(
            VocalPreset.HARPY_SHRIEK, VocalPreset.WITCH_SHRIEK,
            VocalPreset.SIREN_SCREAM, VocalPreset.DEMON_GROWL,
            VocalPreset.GORE_GROWL, VocalPreset.DEATH_GROWL,
            VocalPreset.AGGROTECH_SCREAM, VocalPreset.AGGROTECH_GROWL,
            VocalPreset.HELLEKTRO_SHRIEK, VocalPreset.HELLEKTRO_TERROR_SCREAM,
            VocalPreset.HARSH_EBM_SCREAM, VocalPreset.HARSH_EBM_SHOUT
        )) {
            val params = VocalChain.paramsFor(preset)
            // Tweakable: pitch/formant/distortion kind are plain knobs.
            assertTrue(preset.displayName, params.distortionAmount > 0.3f)
            val out = bakeVocalStack(
                input, listOf(VocalEffectLayer.fromPreset(preset)), 120.0
            )
            assertTrue(preset.displayName, rms(out) > 0.01)
            assertTrue(out.all { it.isFinite() })
            assertTrue(GridVocalPanel.presetDescription(preset).isNotBlank())
        }
        // High ones pitch up, growls pitch down.
        assertTrue(VocalChain.paramsFor(VocalPreset.SIREN_SCREAM).pitchShift >= 8.0)
        assertTrue(VocalChain.paramsFor(VocalPreset.DEATH_GROWL).pitchShift <= -8.0)
        // Genre screams stack and bake together.
        val stack = listOf(
            VocalEffectLayer.fromPreset(VocalPreset.HELLEKTRO_TERROR_SCREAM),
            VocalEffectLayer.fromPreset(VocalPreset.AGGROTECH_GROWL),
            VocalEffectLayer.fromPreset(VocalPreset.HARSH_EBM_SCREAM)
        )
        assertTrue(rms(bakeVocalStack(input, stack, 120.0)) > 0.01)
    }

    @Test
    fun pitchCorrectionScalesAndFormantKeep() {
        // Scale snapping: C major keeps E, harmonic minor has the
        // raised 7th, pentatonic has no 4th.
        assertEquals(64.0, StudioTools.nearestScaleMidi(64.4, 0, false, "Major"), 0.001)
        assertEquals(71.0, StudioTools.nearestScaleMidi(70.6, 0, true, "Harmonic Minor"), 0.001)
        assertEquals(64.0, StudioTools.nearestScaleMidi(65.0, 0, false, "Major Pentatonic"), 0.001)
        assertEquals(65.0, StudioTools.nearestScaleMidi(65.2, 0, false, "Chromatic"), 0.001)
        // Old behaviour: empty scale follows minor flag.
        assertEquals(
            StudioTools.nearestScaleMidi(63.4, 0, true),
            StudioTools.nearestScaleMidi(63.4, 0, true, ""), 0.001
        )
        assertEquals(8, StudioTools.CORRECTION_SCALES.size)
        // Correction as a layer: hard snap vs natural differ, and
        // formant keep changes a pitched-up corrected voice.
        val input = vocalLike(2.0, 233.0) // between notes
        fun render(mutate: VocalParams.() -> Unit): FloatArray {
            val layer = VocalEffectLayer.fromPreset(VocalPreset.CLEAN)
            layer.params.apply {
                cluster = 0f; grit = 0f; metal = 0f; monster = 0f; space = 0.1f
                correctionStrength = 1f; correctionKey = 0
                correctionScale = "Minor"
            }
            layer.params.mutate()
            return bakeVocalStack(input, listOf(layer), 120.0)
        }
        val hard = render { correctionSpeed = 0.98f }
        val natural = render { correctionSpeed = 0.1f }
        assertTrue(rms(hard) > 0.01)
        assertTrue("hard vs natural", diffRms(hard, natural) > 0.002)
        val kept = render { pitchShift = 7.0; formantKeep = true }
        val unkept = render { pitchShift = 7.0; formantKeep = false }
        assertTrue("formant keep", diffRms(kept, unkept) > 0.002)
        // Generic naming only in correction presets.
        assertTrue(GridVocalPanel.CORRECTION_PRESETS.none {
            it.first.lowercase().contains("auto")
        })
    }

    @Test
    fun audioClipStackRendersAndSaves() {
        val p = song()
        val clip = AudioClip("clip.wav", "Clip")
        clip.useVocalPreset = true
        clip.durationSec = 1.5
        VocalStack.ensure(clip)
        assertEquals(1, VocalStack.addPreset(clip, VocalPreset.HARSH_EBM_SCREAM))
        assertEquals(0, VocalStack.move(clip, 1, -1))
        assertTrue(VocalStack.setBypass(clip, 0, true))
        p.audioClips.add(clip)
        val back = ProjectIO.load(ProjectIO.save(p))
        assertEquals(2, back.audioClips[0].effectLayers.size)
        assertTrue(back.audioClips[0].effectLayers[0].bypass)
        val stereo = FloatArray(48000 * 2) { i ->
            (sin(2 * PI * 220 * (i / 2) / SAMPLE_RATE) * 0.5).toFloat()
        }
        val rendered = AudioTools.renderClip(back.audioClips[0], stereo, 120.0)
        assertTrue(rms(rendered) > 0.01)
    }
}
