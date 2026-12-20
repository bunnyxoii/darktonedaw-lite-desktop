package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

/**
 * Deep 3.28 hunt, round 3: new angles — every instrument voice,
 * every vocal preset baked, deterministic export, stems vs mix,
 * automation/bus audibility, clip-edit isolate/crossfade heard in
 * a render, PatternGuard/AtomicSave corrupt recovery, import
 * detection, bundle with missing media, beatbox/overdub/record
 * apply+undo in a song, many rows/clips, 1024-bar song length.
 */
class Deep328Round3Test {

    private fun voice(seconds: Double, hz: Double = 220.0): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) {
            val t = i / 48000.0
            out[i] = (sin(2 * PI * hz * t) * 0.3 +
                sin(2 * PI * hz * 2 * t) * 0.1).toFloat()
        }
        return out
    }

    private fun finite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    private fun rms(a: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * 48000).toInt() * 2
        val to = minOf(a.size, (toSec * 48000).toInt() * 2)
        if (to <= from) return 0.0
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from))
    }

    private fun song(bpm: Double = 120.0): Project {
        val p = Project(); p.bpm = bpm
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        fun ch(inst: InstrumentId) = pat.channels.first { it.instrument == inst }
        for (s in 0..60 step 4) ch(InstrumentId.KICK).notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        for (s in 0..60 step 8) ch(InstrumentId.BASS).notes.add(NoteEvent(s.toDouble(), 6.0, 36, 0.95f))
        for (s in 0..56 step 8) ch(InstrumentId.LEAD).notes.add(NoteEvent(s.toDouble(), 6.0, 72, 0.8f))
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(0, 4))
        return p
    }

    @Test fun everyInstrumentVoiceFiniteMostlyAudible() {
        var audible = 0
        for (inst in InstrumentId.values()) {
            val ch = Channel.defaultFor(inst)
            val mix = FloatArray(48000 * 2)
            val bus = FloatArray(48000 * 2)
            val v = Voice.fromChannel(ch, inst.defaultMidi, 0.95f, 24000)
            v.render(mix, bus, bus, bus, 0, 48000, null)
            finite("voice $inst", mix)
            if (peakOf(mix) > 0.003f) audible++
            // Corrupt channel knobs must not poison the voice.
            ch.volume = Float.NaN; ch.pan = 99f; ch.drive = Float.NaN
            ch.cutoff = -5f; ch.delaySend = Float.NaN
            val mix2 = FloatArray(48000)
            val v2 = Voice.fromChannel(ch, 9999, Float.NaN, Long.MAX_VALUE)
            v2.render(mix2, bus, bus, bus, 0, 24000, null)
            finite("voice corrupt $inst", mix2)
        }
        assertTrue("only $audible/${InstrumentId.values().size} voices audible",
            audible >= InstrumentId.values().size - 5)
    }

    @Test fun everyVocalPresetBakesFinite() {
        val input = voice(1.0, 196.0)
        var audible = 0
        for (preset in VocalPreset.values()) {
            val params = VocalChain.paramsFor(preset)
            val baked = bakeAdjustedVocal(input, preset, params, 140.0)
            finite("bake $preset", baked)
            if (peakOf(baked) > 0.005f) audible++
            val stack = bakeVocalStack(input,
                listOf(VocalEffectLayer("layer", preset, params)), 140.0)
            finite("stack bake $preset", stack)
        }
        assertTrue("only $audible/${VocalPreset.values().size} presets audible",
            audible >= VocalPreset.values().size - 3)
        // Poisoned input + NaN params bake finite.
        val poisoned = input.copyOf().also {
            it[5] = Float.NaN; it[9] = Float.POSITIVE_INFINITY; it[13] = 1e30f
        }
        val bad = VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO)
        bad.pitchShift = Double.NaN; bad.space = Float.NaN; bad.grit = 99f
        finite("bake poisoned", bakeAdjustedVocal(poisoned,
            VocalPreset.CLASSIC_HELLEKTRO, bad, Double.NaN))
    }

    @Test fun deterministicExportAndStemsVsMix() {
        val p = song()
        val vc = VocalClip("v.wav", 0, VocalPreset.CLASSIC_HELLEKTRO)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        val audio = mapOf("v.wav" to voice(4.0, 174.0))
        val a = Engine.renderProject(p, audio)
        val b = Engine.renderProject(p, audio)
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals("nondeterministic at $i", a[i], b[i], 0f)
        finite("mix", a)
        val music = Engine.renderMusicStem(p, audio)
        val vocals = Engine.renderVocalStem(p, audio)
        finite("music stem", music); finite("vocal stem", vocals)
        assertTrue(rms(music, 0.1, 3.0) > 0.003)
        assertTrue(rms(vocals, 0.1, 3.0) > 0.001)
        // Music stem alone has no voice: quieter than mix in vocal band
        // is hard to prove; instead vocal stem must be near-silent
        // where the clip is absent (clip is bars 0-4 = 0-8s at 120;
        // song is 8 bars = 16s). Check second half.
        assertTrue("vocal stem leaks past clip rms=${rms(vocals, 12.0, 15.0)}",
            rms(vocals, 12.0, 15.0) < 0.002)
    }

    @Test fun automationAndBusAudible() {
        val p = song()
        val pat = p.patterns[0]
        val leadIdx = pat.channels.indexOfFirst { it.instrument == InstrumentId.LEAD }
        val plain = Engine.renderProject(p, emptyMap())
        // Automation lane: lead volume to 0 for whole song.
        val lane = AutomationLane(leadIdx, "volume")
        lane.points.add(AutoPoint(0.0, 0f)); lane.points.add(AutoPoint(128.0, 0f))
        p.automation.add(lane)
        val automated = Engine.renderProject(p, emptyMap())
        finite("automated", automated)
        assertTrue("automation had no audible effect",
            abs(rms(plain, 0.1, 7.0) - rms(automated, 0.1, 7.0)) > 0.001)
        p.automation.clear()
        // Bus level 0 on bass bus vs 1.
        pat.channels.first { it.instrument == InstrumentId.BASS }.bus = "Bass"
        p.busLevels["Bass"] = 0f
        val noBass = Engine.renderProject(p, emptyMap())
        p.busLevels["Bass"] = 1.5f
        val loudBass = Engine.renderProject(p, emptyMap())
        finite("bus0", noBass); finite("bus15", loudBass)
        assertTrue("bus level had no audible effect",
            rms(loudBass, 0.1, 7.0) > rms(noBass, 0.1, 7.0) + 0.001)
        // NaN bus/automation values stay finite.
        p.busLevels["Bass"] = Float.NaN
        val lane2 = AutomationLane(leadIdx, "volume")
        lane2.points.add(AutoPoint(Double.NaN, Float.NaN))
        lane2.points.add(AutoPoint(1e12, 99f))
        p.automation.add(lane2)
        finite("nan bus/auto", Engine.renderProject(p, emptyMap()))
    }

    @Test fun clipEditIsolateCrossfadeHeard() {
        val p = song()
        val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 128.0; p.vocalClips.add(vc)
        val audio = mapOf("v.wav" to voice(16.0, 220.0))
        val before = Engine.renderVocalStem(p, audio)
        assertTrue(rms(before, 0.5, 3.0) > 0.001)
        // Isolate first half, give it own effect, mute it via levels.
        val iso = VocalClipEdit.isolatePart(p, 0, 0.0, 64.0)
        assertTrue(iso.message, iso.ok)
        val piece = iso.clip!!
        assertTrue(piece.ownEffect)
        val levels = VocalClipEdit.setPieceLevels(piece, 0.0, 0.0, 0.0, 0.0)
        assertTrue(levels.ok)
        val after = Engine.renderVocalStem(p, audio)
        finite("isolated stem", after)
        assertTrue("muted isolated piece still sounds rms=${rms(after, 0.5, 3.0)}",
            rms(after, 0.5, 3.0) < rms(before, 0.5, 3.0) * 0.5)
        assertTrue("second half should still sound", rms(after, 9.0, 12.0) > 0.001)
        // Crossfade edges + save/load exact after edits.
        assertTrue(VocalClipEdit.crossfadeEdges(piece, 4.0).ok)
        assertFalse(VocalClipEdit.crossfadeEdges(piece, Double.NaN).ok)
        assertFalse(VocalClipEdit.setPieceLevels(piece, Double.NaN, 0.0, 0.0, 0.0).ok)
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
    }

    @Test fun patternGuardAtomicSaveCorruptRecovery() {
        val p = song()
        val snap = PatternGuard.snapshot(p)
        val fp = PatternGuard.fingerprint(p)
        assertTrue(PatternGuard.musicUnchanged(p, fp))
        // Damage music, restore brings it back; vocals untouched.
        val vc = VocalClip("keep.wav", 0, VocalPreset.CLEAN)
        p.vocalClips.add(vc)
        p.patterns[0].channels[0].notes.clear()
        p.bpm = 99.0
        assertFalse(PatternGuard.musicUnchanged(p, fp))
        assertTrue(PatternGuard.restoreMusicIfChanged(p, snap))
        assertTrue(PatternGuard.musicUnchanged(p, fp))
        assertEquals(120.0, p.bpm, 0.001)
        assertTrue(p.vocalClips.any { it.fileName == "keep.wav" })
        // Corrupt snapshot: no crash, no change.
        assertFalse(PatternGuard.restoreMusicIfChanged(p, "{broken"))
        assertFalse(PatternGuard.restoreMusicIfChanged(p, ""))
        // AtomicSave roundtrip + backup + corrupt first file skipped.
        val dir = createTempDir("deep328")
        try {
            val f = File(dir, "autosave.json")
            AtomicSave.write(f, "{\"v\":1}")
            AtomicSave.write(f, "{\"v\":2}")
            assertEquals("{\"v\":2}", f.readText())
            assertEquals("{\"v\":1}", AtomicSave.backupOf(f).readText())
            val good = AtomicSave.readFirstGood(
                listOf(File(dir, "missing.json"), f)) { text ->
                if (text.contains("\"v\":2")) text else null
            }
            assertEquals("{\"v\":2}", good)
            val none = AtomicSave.readFirstGood(listOf(f)) { null }
            assertNull(none)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun importDetectionAndBundleMissingMedia() {
        fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        assertEquals(ImportKind.MIDI,
            ImportDetect.detect("MThdxxxx".toByteArray(), "x.bin"))
        assertEquals(ImportKind.AUDIO,
            ImportDetect.detect("OggSxxxx".toByteArray(), "x.bin"))
        assertEquals(ImportKind.AUDIO,
            ImportDetect.detect(bytes(0xFF, 0xFB, 0, 0), "x.bin"))
        assertEquals(ImportKind.AUDIO,
            ImportDetect.detect("ID3xxxxx".toByteArray(), "x.bin"))
        assertEquals(ImportKind.AUDIO,
            ImportDetect.detect(ByteArray(0), "song.mp3"))
        assertEquals(ImportKind.UNKNOWN,
            ImportDetect.detect(ByteArray(0), "song.wma"))
        assertEquals(ImportKind.UNKNOWN,
            ImportDetect.detect("hello world".toByteArray(), "x.txt"))
        assertTrue(ImportDetect.plainUnsupported("x.wma").contains("x.wma"))
        // Limits refuse plainly, NaN included.
        for (bad in listOf(Double.NaN, -1.0, 0.0, 1e9)) {
            try {
                ImportLimits.checkClipSeconds(bad); fail("clip $bad accepted")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.isNotBlank())
            }
        }
        // Bundle with missing media: project loads, render finite.
        val p = song()
        val vc = VocalClip("missing.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        val bundle = ZipImport.writeProjectBundle(p, emptyMap())
        val read = ZipImport.read(bundle)
        assertNotNull(read.projectJson)
        val loaded = ProjectIO.load(read.projectJson!!)
        finite("missing media render", Engine.renderProject(loaded, emptyMap()))
        // Stems zip: plain WAVs in, media out with plain names.
        val wav = WavIO.write(voice(0.5), 48000)
        val stems = ZipImport.writeProjectBundle(p,
            mapOf("kick stem.wav" to wav, "../evil.wav" to wav))
        val read2 = ZipImport.read(stems)
        assertTrue(read2.media.none { it.name.contains("/") || it.name.contains("..") })
    }

    @Test fun beatboxOverdubRecordApplyUndoInSong() {
        val p = song()
        val pat = p.patterns[0]
        val before = ProjectIO.save(p)
        // Beatbox: synthetic boom/tss hits.
        val audio = FloatArray(48000 * 2)
        for (hitAt in listOf(0, 24000, 48000, 72000)) {
            for (i in 0 until 4000) {
                val t = i / 48000.0
                audio[hitAt + i] += (sin(2 * PI * 90 * t) *
                    exp(-t * 30) * 0.8).toFloat()
            }
        }
        val result = Beatbox.analyse(audio)
        val layer = Beatbox.applyToPattern(p, pat, result.hits, 2, 1f, 0f)
        assertTrue(layer.id > 0)
        Beatbox.removeLayer(p, layer.id)
        // Overdub pass + undo.
        val passId = Overdub.beginPass(p, "test pass")
        Overdub.recordNote(pat, 0, 36, 0.9f, 2.0, 1.0, passId,
            QuantizeStrength.FULL)
        assertEquals(1, Overdub.layerNoteCount(p, passId))
        assertEquals("test pass", Overdub.undoLastPass(p))
        assertEquals(0, Overdub.layerNoteCount(p, passId))
        // SimpleRecord apply + undo restores exactly.
        val played = listOf(
            PlayedKey(36, 0.9f, 0, 0L, 100L),
            PlayedKey(38, 0.8f, 1, 500L, 600L))
        val take = SimpleRecord.applyTake(p, 0, played, 120.0,
            TakeMode.LAYER, QuantizeStrength.FULL, 0.0, "keys take")
        assertNotNull(take)
        assertTrue(take!!.notesWritten > 0)
        SimpleRecord.undoTake(p, take)
        assertEquals("apply+undo must restore song exactly",
            before, ProjectIO.save(p))
    }

    @Test fun manyRowsClipsAnd1024BarSong() {
        val p = song()
        val pat = p.patterns[0]
        // 200 extra rows with notes.
        repeat(200) { i ->
            val ch = Channel.defaultFor(InstrumentId.values()[i % 20])
            ch.notes.add(NoteEvent((i % 64).toDouble(), 1.0, 60, 0.5f))
            pat.channels.add(ch)
        }
        // 100 vocal clips across tracks.
        val audio = HashMap<String, FloatArray>()
        repeat(20) { t -> TrackMix.addTrack(p, "V$t") }
        repeat(100) { i ->
            val vc = VocalClip("c${i % 5}.wav", i % 8, VocalPreset.CLEAN)
            vc.durationSteps = 16.0
            vc.trackId = p.vocalTracks[i % p.vocalTracks.size].id
            p.vocalClips.add(vc)
        }
        repeat(5) { audio["c$it.wav"] = voice(1.0, 180.0 + it * 20) }
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        val range = Renderer.renderRange(p, 0.0, 48000, audio)
        finite("many rows range", range)
        assertTrue(rms(range, 0.05, 0.9) > 0.001)
        // 1024-bar song: length maths + short range render only.
        val big = song()
        big.blocks.clear()
        big.blocks.add(Block(0, 1020))
        assertTrue("songLengthBars=${big.songLengthBars()}",
            big.songLengthBars() in 1024..1028)
        finite("1024-bar range", Renderer.renderRange(big, 0.0, 24000, emptyMap()))
        val bigSaved = ProjectIO.save(big)
        assertEquals(bigSaved, ProjectIO.save(ProjectIO.load(bigSaved)))
    }

    @Test fun sampleLoadedChannelAndChop() {
        val p = song()
        val pat = p.patterns[0]
        val ch = pat.channels.first { it.instrument == InstrumentId.LEAD }
        ch.sampleFileName = "mysample.wav"
        ch.sampleDisplayName = "My Sample"
        ch.sampleRootMidi = 72
        val sample = voice(1.0, 523.0)
        val audio = mapOf("mysample.wav" to sample)
        val mix = Engine.renderProject(p, audio)
        finite("sample channel", mix)
        assertTrue(rms(mix, 0.1, 3.0) > 0.001)
        // Missing sample file: finite, song still plays.
        finite("missing sample", Engine.renderProject(p, emptyMap()))
        // Chop points / pattern extremes.
        val points = AudioTools.chopPoints(voice(2.0), 8)
        assertTrue(points.isNotEmpty())
        for (pt in points) assertTrue(pt.isFinite())
        try {
            AudioTools.chopPoints(FloatArray(0), 8)
            fail("empty chop accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.isNotBlank())
        }
        val poisoned = voice(1.0).also { it[3] = Float.NaN; it[7] = 1e30f }
        for (pt in AudioTools.chopPoints(poisoned, 8))
            assertTrue(pt.isFinite())
        try {
            AudioTools.chopPoints(poisoned, 9999)
            fail("9999 slices accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }
}
