package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Hard PC quality + crash hunt (v3.27 repeat, Bunny Dec 19
 * 2026): render/export quality (finite, levels, clipping,
 * timing, determinism), every instrument / vocal preset /
 * synth sound sounding sane, extremes and corrupt files
 * never crashing or hanging the song.
 */
class QualityCrash327Test {

    private fun peak(a: FloatArray): Float {
        var p = 0f; for (s in a) { assertTrue(s.isFinite()); p = max(p, abs(s)) }
        return p
    }
    private fun rms(a: FloatArray): Double {
        var s = 0.0; for (x in a) s += x.toDouble() * x
        return if (a.isEmpty()) 0.0 else sqrt(s / a.size)
    }
    private fun voice(seconds: Double, hz: Double = 220.0): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) {
            val t = i / 48000.0
            out[i] = (sin(2 * PI * hz * t) * 0.3 +
                sin(2 * PI * hz * 2 * t) * 0.12).toFloat()
        }
        return out
    }
    private fun cleanProject(bpm: Double = 120.0): Project {
        val p = Project(); p.bpm = bpm; VocalGridRows.ensure(p)
        for (t in p.vocalTracks) {
            t.preset = VocalPreset.CLEAN
            t.params = VocalChain.paramsFor(VocalPreset.CLEAN)
            t.effectLayers.clear(); VocalStack.ensure(t)
        }
        return p
    }

    @Test fun everyInstrumentSoundsSane() {
        // One pattern, a row per instrument (109), one note each;
        // render each row's stem: finite, audible, not clipping.
        val p = cleanProject()
        val pat = p.patterns[0]; pat.lengthSteps = 16
        pat.channels.clear()
        for (inst in InstrumentId.values()) {
            val ch = Channel.defaultFor(inst)
            ch.notes.add(NoteEvent(0.0, 8.0, inst.defaultMidi, 0.9f))
            pat.channels.add(ch)
        }
        p.blocks.add(Block(0, 0))
        var silent = 0
        for (i in pat.channels.indices) {
            val stem = Engine.renderStemByIndex(p, i)
            val pk = peak(stem)
            var d = 0.0; for (x in stem) d += x
            val dc = d / stem.size
            assertTrue("${pat.channels[i].instrument} dc $dc", abs(dc) < 0.02)
            assertTrue("${pat.channels[i].instrument} peak $pk", pk <= 1.01f)
            if (pk < 0.005f) silent++
        }
        assertEquals("silent instruments", 0, silent)
    }

    @Test fun everyVocalPresetBakesSane() {
        val take = voice(1.0)
        assertEquals(57, VocalPreset.values().size)
        for (preset in VocalPreset.values()) {
            val layers = listOf(VocalEffectLayer.fromPreset(preset))
            val baked = bakeVocalStack(take, layers, 120.0, 48000)
            val pk = peak(baked)
            assertTrue("$preset peak $pk", pk in 0.005f..1.01f)
            assertTrue("$preset rms ${rms(baked)}", rms(baked) > 0.002)
            var d = 0.0; for (x in baked) d += x
            assertTrue("$preset dc ${d / baked.size}", abs(d / baked.size) < 0.02)
        }
        // Full stack of the wildest presets together.
        val stack = listOf(VocalPreset.DEMON_GROWL, VocalPreset.HARPY_SHRIEK,
            VocalPreset.ROBOT, VocalPreset.VOICE_PITCHER_AGGROTECH,
            VocalPreset.GOTH_CATHEDRAL)
            .map { VocalEffectLayer.fromPreset(it) }
        val baked = bakeVocalStack(voice(2.0), stack, 140.0, 48000)
        assertTrue("wild stack peak ${peak(baked)}", peak(baked) <= 1.01f)
        assertTrue(rms(baked) > 0.005)
    }

    @Test fun everySynthSoundRendersSane() {
        assertEquals(260, SynthPresets.ALL.size)
        var silent = 0; var loudest = 0f
        for (patch in SynthPresets.ALL) {
            val audio = DesktopSynth.renderLiveNote(patch, null, 50, 0.9f, 140.0, 0.35)
            val pk = peak(audio)
            loudest = max(loudest, pk)
            assertTrue("${patch.name} peak $pk", pk <= 1.05f)
            var d = 0.0; for (x in audio) d += x
            assertTrue("${patch.name} dc ${d / audio.size}",
                abs(d / audio.size) < 0.05)
            if (pk < 0.003f) silent++
        }
        assertEquals("silent synth sounds", 0, silent)
        assertTrue("loudest $loudest", loudest > 0.1f)
    }

    @Test fun timingOnsetsLandOnTheirSteps() {
        // Kick only at step 16 (2.0 s @120): silence before,
        // onset within that step.
        val p = cleanProject()
        val pat = p.patterns[0]; pat.lengthSteps = 32
        val kick = pat.channels.first { it.instrument == InstrumentId.KICK }
        kick.notes.add(NoteEvent(16.0, 1.0, 36, 1f))
        p.blocks.addAll(listOf(Block(0, 0)))
        val stem = Engine.renderStem(p, InstrumentId.KICK)
        fun windowRms(fromSec: Double, toSec: Double): Double {
            val from = (fromSec * 48000).toInt() * 2
            val to = min(stem.size, (toSec * 48000).toInt() * 2)
            var s = 0.0; for (i in from until to) s += stem[i].toDouble() * stem[i]
            return sqrt(s / max(1, to - from))
        }
        assertTrue("before kick ${windowRms(0.5, 1.9)}", windowRms(0.5, 1.9) < 0.002)
        assertTrue("kick step ${windowRms(2.0, 2.125)}", windowRms(2.0, 2.125) > 0.02)
        // Vocal piece at step 32 (4.0 s): onset there, not before.
        val take = voice(2.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 32.0, take.size)
        val vst = Engine.renderVocalStem(p, mapOf("t.wav" to take))
        fun vRms(fromSec: Double, toSec: Double): Double {
            val from = (fromSec * 48000).toInt() * 2
            val to = min(vst.size, (toSec * 48000).toInt() * 2)
            var s = 0.0; for (i in from until to) s += vst[i].toDouble() * vst[i]
            return sqrt(s / max(1, to - from))
        }
        assertTrue("before voice ${vRms(3.0, 3.9)}", vRms(3.0, 3.9) < 0.002)
        assertTrue("voice step ${vRms(4.05, 4.5)}", vRms(4.05, 4.5) > 0.02)
    }

    @Test fun denseMixLevelsDeterminismAndExportQuality() {
        val p = cleanProject(160.0)
        p.patterns[0].lengthSteps = 64
        for ((ci, ch) in p.patterns[0].channels.withIndex()) {
            ch.volume = 1.0f; ch.drive = 0.8f
            ch.reverbSend = 0.5f; ch.delaySend = 0.4f; ch.chorusSend = 0.4f
            for (s in 0 until 64 step 2)
                ch.notes.add(NoteEvent(s.toDouble(), 2.0,
                    36 + ((ci * 5 + s) % 36), 1f))
        }
        for (bar in listOf(0, 4, 8)) p.blocks.add(Block(0, bar))
        val take = voice(9.6)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val audio = mapOf("t.wav" to take)
        val mix1 = Engine.renderProject(p, audio)
        val mix2 = Engine.renderProject(p, audio)
        // Deterministic: same song, same render, sample for sample.
        assertTrue("render not deterministic", mix1.contentEquals(mix2))
        val pk = peak(mix1)
        assertTrue("dense peak $pk", pk <= 1.0f)
        assertTrue("dense rms ${rms(mix1)}", rms(mix1) in 0.01..0.6)
        // No DC offset worth hearing.
        fun dcOf(a: FloatArray): Double { var d=0.0; for (x in a) d+=x; return d/a.size }
        println("DC mix=" + dcOf(mix1) + " music=" + dcOf(Engine.renderMusicStem(p, audio)) +
            " vocal=" + dcOf(Engine.renderVocalStem(p, audio)))
        var dc = 0.0; for (s in mix1) dc += s
        assertTrue("dc ${dc / mix1.size}", abs(dc / mix1.size) < 0.01)
        // Mastered export: peak capped, WAV quantization tiny.
        val mastered = StudioTools.master(mix1, 48000, "Club Loud", true, false)
        assertTrue(peak(mastered.audio) <= 1.0f)
        val wavBack = WavIO.readFull(WavIO.write(mastered.audio))
        var maxErr = 0f
        for (i in mastered.audio.indices)
            maxErr = max(maxErr, abs(mastered.audio[i] - wavBack.samples[i]))
        assertTrue("wav quant err $maxErr", maxErr < 0.001f)
        // Stems are the same length as the mix.
        assertEquals(mix1.size, Engine.renderMusicStem(p, audio).size)
        assertEquals(mix1.size, Engine.renderVocalStem(p, audio).size)
        assertEquals(mix1.size, Engine.renderSynthStem(p).size)
    }

    @Test fun extremesAndCorruptFilesDoNotCrash() {
        // Tempo extremes + max swing/humanize/feedback render finite.
        for (bpm in listOf(30.0, 60.0, 240.0, 300.0)) {
            val p = cleanProject(bpm)
            p.swing = 0.6f; p.humanize = 1f
            p.delayFeedback = 0.95f; p.reverbLevel = 1f; p.chorusLevel = 1f
            p.masterVolume = 1.5f
            val pat = p.patterns[0]
            for (ch in pat.channels) {
                ch.volume = 1.5f; ch.drive = 1f
                ch.notes.add(NoteEvent(0.0, 16.0, ch.instrument.defaultMidi, 1.5f))
                ch.notes.add(NoteEvent(15.0, 1.0, 127, 1.5f))
                ch.notes.add(NoteEvent(0.0, 1.0, 0, 1.5f))
            }
            p.blocks.add(Block(0, 0))
            val take = voice(2.0)
            val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
            VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
            p.vocalTracks[0].volume = 1.5f; p.vocalTracks[0].speed = 1.5
            p.vocalTracks[0].offsetMs = 500.0
            val mix = Engine.renderProject(p, mapOf("t.wav" to take))
            assertTrue("bpm $bpm peak ${peak(mix)}", peak(mix) <= 1.05f)
            val saved = ProjectIO.save(p)
            assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        }
        // Corrupt project files: plain refusal or safe load,
        // never a hang/crash of the process.
        val corrupt = listOf("", "not json", "{", "[]", "null",
            "{\"bpm\": 1e999}", "{\"bpm\": \"fast\"}",
            "{\"vocalClips\": [{\"file\": \"x.wav\", \"durationSteps\": 1e18}]}",
            "{\"patterns\": [{\"channels\": [{\"notes\": [{\"start\": -5}]}]}]}",
            ProjectIO.save(cleanProject()).dropLast(50))
        for (bad in corrupt) {
            try {
                val loaded = ProjectIO.load(bad)
                // If it loads, saving it back must work too.
                ProjectIO.save(loaded)
            } catch (e: Exception) {
                // Plain refusal is fine.
                assertTrue(e.message?.isNotEmpty() ?: true)
            }
        }
        // A loaded huge-duration clip must not make export try to
        // allocate forever: song length stays bounded or the
        // render is refused by size, not OOM. (Checked via
        // songLengthBars sanity, without rendering gigabytes.)
        try {
            val loaded = ProjectIO.load(
                "{\"vocalClips\": [{\"file\": \"x.wav\", \"durationSteps\": 1e18}]}")
            assertTrue("songLengthBars ${loaded.songLengthBars()}",
                loaded.songLengthBars() < 100000)
        } catch (e: Exception) {
            // Refused at load: also safe.
        }
    }
}
