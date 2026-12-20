package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Deep 3.28 hunt, round 2: a different full song (aggrotech),
 * every one of the 260 synth sounds, and corrupt/NaN/huge probes
 * at the objects round 1 did not aim at (DarkTools, StudioTools,
 * Beatbox, LiveVocal, GridDrag, DSP classes, import caps,
 * clip-edit/stack/track operations, typed numbers that overflow
 * the other way).
 */
class Deep328Round2Test {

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

    // ---------- full aggrotech song, mute/solo/bus/master ----------

    @Test fun aggrotechFullSongMuteSoloBusMasterStems() {
        val p = Project(); p.name = "Aggro Deep"; p.bpm = 150.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        fun ch(inst: InstrumentId) = pat.channels.first { it.instrument == inst }
        for (s in 0..60 step 4) ch(InstrumentId.KICK).notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        for (s in 0..60 step 8) ch(InstrumentId.SNARE).notes.add(NoteEvent((s + 4).toDouble(), 1.0, 38, 0.9f))
        for (s in 0..62 step 2) ch(InstrumentId.HAT).notes.add(NoteEvent(s.toDouble(), 0.5, 42, 0.45f))
        val bass = ch(InstrumentId.BASS); bass.bus = "Bass"
        for ((s, m) in listOf(0 to 36, 6 to 36, 12 to 39, 18 to 41, 24 to 36, 38 to 44, 48 to 43, 56 to 41))
            bass.notes.add(NoteEvent(s.toDouble(), 5.0, m, 0.95f))
        val lead = ch(InstrumentId.LEAD)
        for ((s, m) in listOf(0 to 72, 8 to 75, 16 to 79, 24 to 75, 32 to 72, 40 to 70, 48 to 75, 56 to 82))
            lead.notes.add(NoteEvent(s.toDouble(), 6.0, m, 0.8f))
        StudioTools.makeRoll(pat, pat.channels.indexOfFirst { it.instrument == InstrumentId.SNARE }, 60, 8)
        StudioTools.addFill(pat, pat.channels.indexOfFirst { it.instrument == InstrumentId.HAT }, 3)
        for (bar in 0..12 step 4) p.blocks.add(Block(0, bar))
        p.busLevels["Bass"] = 0.7f
        val vc = VocalClip("aggro.wav", 4, VocalPreset.AGGROTECH_TERROR)
        vc.durationSteps = 128.0; p.vocalClips.add(vc)
        val audio = mapOf("aggro.wav" to voice(6.4, 147.0))
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        val mix = Engine.renderProject(p, audio)
        // 16 bars at 150 BPM = 25.6 s + 2 s tail.
        assertEquals((25.6 + 2) * 48000 * 2, mix.size.toDouble(), 8.0)
        finite("aggro mix", mix)
        assertTrue(rms(mix, 0.1, 6.0) > 0.003)
        assertTrue(rms(mix, 20.0, 25.0) > 0.003)
        assertTrue(peakOf(mix) <= 1.05f)
        for (preset in listOf("Streaming", "Club Loud", "Raw Demo", "Bogus")) {
            val m = StudioTools.master(mix, 48000, preset, true, true)
            finite("master $preset", m.audio)
            assertTrue(m.peakDb.isFinite() && m.rmsDb.isFinite())
            assertTrue(peakOf(m.audio) <= 1.0f)
        }
        // Music mute: only vocals in the vocal window, near silence before.
        p.musicMute = true
        val vocalOnly = Engine.renderProject(p, audio)
        finite("vocal only", vocalOnly)
        assertTrue("intro should be quiet rms=${rms(vocalOnly, 0.1, 5.5)}",
            rms(vocalOnly, 0.1, 5.5) < 0.002)
        assertTrue(rms(vocalOnly, 7.0, 12.0) > 0.003)
        p.musicMute = false; p.vocalMute = true
        val musicOnly = Engine.renderProject(p, audio)
        assertTrue(rms(musicOnly, 0.1, 6.0) > 0.003)
        p.vocalMute = false
        // Channel solo: kick stem-like behaviour through the mix.
        ch(InstrumentId.KICK).solo = true
        val kickSolo = Engine.renderProject(p, audio)
        finite("kick solo", kickSolo)
        assertTrue(rms(kickSolo, 0.05, 1.0) > 0.003)
        ch(InstrumentId.KICK).solo = false
        // Loop region is a listening setting: export stays whole.
        LoopRegion.setFromUiNumbers(p, 9, 24)
        assertTrue(LoopRegion.active(p))
        val looped = Engine.renderProject(p, audio)
        assertEquals(mix.size, looped.size)
        // Renderer range + session extremes.
        val range = Renderer.renderRange(p, 0.0, 48000, audio)
        finite("range", range); assertEquals(96000, range.size)
        val session = RenderSession(p, audio)
        finite("block neg", session.renderBlock(-100))
        finite("block zero", session.renderBlock(0))
        session.seekStep(Double.NaN)
        finite("block after NaN seek", session.renderBlock(4096))
        session.seekStep(1e12)
        finite("block after huge seek", session.renderBlock(4096))
        session.liveNoteOn(InstrumentId.LEAD, 9999, Float.NaN)
        session.liveNoteOn(InstrumentId.BASS, -50, 99f)
        finite("live notes", session.renderBlock(8192))
        session.liveNoteOff(InstrumentId.LEAD, 9999)
        session.queueSynthBuffer(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, 0.5f, -0.5f), true)
        session.queueVocalPreview(floatArrayOf(Float.NaN, 0.5f), true)
        finite("queued NaN buffers", session.renderBlock(8192))
    }

    @Test fun all260SynthSoundsFiniteMostlyAudible() {
        assertEquals("synth sound count", 260, SynthPresets.ALL.size)
        val names = SynthPresets.ALL.map { it.name }
        assertEquals("duplicate synth names", names.size, names.toSet().size)
        var audible = 0
        for (patch in SynthPresets.ALL) {
            val out = FloatArray(48000) // 0.5 s stereo
            DesktopSynth.renderNoteInto(out, 0, patch, 60, 0.9f, 0.35, 140.0)
            finite("synth ${patch.name}", out)
            if (peakOf(out) > 0.005f) audible++
            // Encode/decode exact for every factory sound.
            val back = SynthIO.decodePatch(SynthIO.encodePatch(patch))
            assertEquals(patch.name, back.name)
            assertEquals(patch.category, back.category)
        }
        assertTrue("only $audible/260 synth sounds audible", audible >= 250)
        // Search / browse / morph / mutate / random extremes.
        assertTrue(SynthPresets.search("bass").isNotEmpty())
        assertTrue(SynthPresets.search("").isNotEmpty())
        assertTrue(SynthPresets.search("zzzznope").isEmpty())
        val a = SynthPresets.ALL[0]; val b = SynthPresets.ALL[100]
        for (amt in listOf(0f, 0.5f, 1f, -5f, 99f, Float.NaN)) {
            val m = DesktopSynth.morphPatch(a, b, amt).clampAll()
            val out = FloatArray(24000)
            DesktopSynth.renderNoteInto(out, 0, m, 60, 0.9f, 0.2, 140.0)
            finite("morph $amt", out)
        }
        for (seed in 1..20) {
            val r = DesktopSynth.randomPatch(kotlin.random.Random(seed))
            val out = FloatArray(24000)
            DesktopSynth.renderNoteInto(out, 0, r, 60, 0.9f, 0.2, 140.0)
            finite("random $seed", out)
        }
        val layered = DesktopSynth.layeredPresets()
        assertTrue(layered.isNotEmpty())
        for (setup in layered) {
            val song = SynthSong("L", a.copy(),
                mutableListOf(SynthNote(48, 0.0, 8.0), SynthNote(72, 8.0, 8.0)),
                140.0, 32, 0.8f, true, setup.copy(), true)
            finite("layered ${setup.name}", DesktopSynth.renderSong(song, 140.0))
        }
    }

    @Test fun darkAndStudioToolsCorruptInputs() {
        val input = voice(1.0, 330.0)
        val poisoned = input.copyOf().also {
            it[10] = Float.NaN; it[20] = Float.POSITIVE_INFINITY; it[30] = 1e30f
        }
        for (src in listOf(input, poisoned, FloatArray(0), FloatArray(48000))) {
            finite("ringMod", DarkTools.ringMod(src, 48000, Double.NaN, Float.NaN))
            finite("ringMod huge", DarkTools.ringMod(src, 48000, 1e12, 99f))
            finite("comb", DarkTools.combResonance(src, 48000, Double.NaN, Float.NaN, 99f))
            finite("formant", DarkTools.formantShape(src, 48000, 1e9, Float.NaN))
            finite("deEss", DarkTools.deEss(src, 48000, Float.NaN))
            finite("gate", DarkTools.gate(src, 48000, Double.NaN, Float.NaN))
            finite("telephone", DarkTools.telephone(src, 48000, 99f))
            finite("multiband", DarkTools.multibandDistortion(src, 48000, Float.NaN))
            finite("stutter", DarkTools.stutter(src, 48000, Double.NaN, 9999, Float.NaN))
            finite("convolve", DarkTools.convolve(src, floatArrayOf(Float.NaN, 1f, -1f)))
            finite("convReverb", DarkTools.convolutionReverb(src, 48000,
                DarkTools.Room.CATHEDRAL, Float.NaN))
            finite("cleanup", StudioTools.vocalCleanup(src, 48000,
                Float.NaN, 99f, -5f, Float.POSITIVE_INFINITY, 1f))
            finite("eq", StudioTools.vocalEqPreset(src, 48000, "Bogus"))
            finite("normalize", StudioTools.normalize(src, Float.NaN))
            finite("vocoder", StudioTools.vocoder(src, 48000, Double.NaN))
            finite("pitchCorrect", StudioTools.pitchCorrect(src, 48000, 99, true,
                Float.NaN, 99f))
            val pitch = StudioTools.estimatePitchHz(src, 48000)
            assertTrue("pitch $pitch", pitch.isFinite() && pitch >= 0)
        }
        for (room in DarkTools.Room.values()) {
            finite("ir $room", DarkTools.impulseResponse(room, 48000))
            finite("ir bad rate", DarkTools.impulseResponse(room, 0))
        }
        for (ratio in listOf(Double.NaN, 0.0, -2.0, 1e9, 0.25, 4.0)) {
            val out = StudioTools.timeStretch(input, ratio)
            finite("stretch $ratio", out)
            assertTrue("stretch $ratio size ${out.size}", out.size <= 48000 * 8)
        }
        assertTrue(StudioTools.hzToMidi(440.0) in 68.9..69.1)
        for (hz in listOf(0.0, -440.0, Double.NaN, 1e12)) {
            val m = StudioTools.hzToMidi(hz)
            assertTrue("hzToMidi $hz -> $m", m.isFinite())
        }
        for (midi in listOf(Double.NaN, -1e9, 1e9, 60.4)) {
            val n = StudioTools.nearestScaleMidi(midi, 99, true, "Bogus")
            assertTrue("nearest $midi -> $n", n.isFinite() && n in -12.0..140.0)
        }
        val hits = StudioTools.sliceByHits(poisoned, 48000, 9999)
        assertTrue(hits.all { it in 0..poisoned.size })
        // Pattern tools with bad channel/step/density.
        val pat = Pattern("T", 32)
        pat.channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        StudioTools.applyGroove(pat, Float.NaN, 99f, 1)
        for (n in pat.channels[0].notes) {
            assertTrue(n.startStep.isFinite() && n.velocity.isFinite())
        }
        StudioTools.addFill(pat, 9999, 9999)
        StudioTools.addFill(pat, -1, -5)
        StudioTools.makeRoll(pat, 0, 9999, 9999)
        StudioTools.makeRoll(pat, -3, -10, -2)
        StudioTools.chordStamp(pat, 9999, 0, 60, listOf(0, 4, 7))
        StudioTools.chordStamp(pat, 0, 9999, 9999, listOf(0, 100, -100))
        StudioTools.arpeggiate(pat, 0, listOf(60, 64, 67), "Bogus", Double.NaN, 9999)
        StudioTools.velocityPaint(pat, 0, 9999, -9999, Float.NaN, 99f)
        for (ch in pat.channels) for (n in ch.notes) {
            assertTrue("note start ${n.startStep}", n.startStep.isFinite())
            assertTrue("note midi ${n.midi}", n.midi in 0..127)
            assertTrue("note vel ${n.velocity}", n.velocity.isFinite())
        }
        assertTrue("pattern notes exploded",
            pat.channels.sumOf { it.notes.size } < 10000)
    }

    @Test fun beatboxLiveVocalMatchPitcherCorrupt() {
        val poisoned = voice(2.0, 180.0).also {
            it[100] = Float.NaN; it[200] = 1e30f
        }
        for (src in listOf(poisoned, FloatArray(0), FloatArray(48000),
            FloatArray(48000) { 0.9f })) {
            val r = Beatbox.analyse(src)
            assertTrue(r.hits.all { it.timeSec.isFinite() && it.timeSec >= 0 })
            val notes = Beatbox.toNotes(r.hits, Double.NaN, 99999, Float.NaN, Float.NaN)
                .values.flatten()
            assertTrue(notes.all {
                it.startStep.isFinite() && it.midi in 0..127 })
            assertTrue(notes.size < 10000)
        }
        // Live vocal: every preset, NaN params/input.
        val block = voice(0.25, 196.0)
        for (preset in VocalPreset.values()) {
            val proc = LiveVocalProcessor(preset, 48000)
            val params = VocalChain.paramsFor(preset)
            val out = FloatArray(block.size * 2)
            proc.processBlock(block, 0, block.size, params, 140.0, out)
            finite("live $preset", out)
        }
        val proc = LiveVocalProcessor(VocalPreset.CLASSIC_HELLEKTRO, 48000)
        val badParams = VocalParams(cluster = Float.NaN, pitchShift = 1e9,
            formantShift = Double.NaN, distortionAmount = 99f, stutter = Float.NaN)
        val liveOut = FloatArray(block.size * 2)
        proc.processBlock(block.copyOf().also { it[5] = Float.NaN },
            0, block.size, badParams, Double.NaN, liveOut)
        finite("live bad params", liveOut)
        assertTrue(proc.tailSamples(badParams) in 0..48000 * 10)
        val stack = LiveVocalStackProcessor(48000)
        val layers = listOf(
            VocalEffectLayer("a", VocalPreset.ROBOT, badParams),
            VocalEffectLayer("b", VocalPreset.CHOIR, VocalChain.paramsFor(VocalPreset.CHOIR)))
        val stackOut = FloatArray(block.size * 2)
        stack.processBlock(block, 0, block.size, layers, Double.NaN, stackOut)
        finite("live stack", stackOut)
        assertTrue(stack.tailSamples(layers) in 0..48000 * 10)
        // Vocal Music Match corrupt.
        val p = Project(); VocalGridRows.ensure(p)
        val vc = VocalClip("x.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        p.bpm = Double.NaN
        val analysis = VocalMusicMatch.analyze(p)
        assertTrue(analysis.keyFit.isFinite() && analysis.musicLevel.isFinite())
        val m = VocalMusicMatch.apply(p, p.vocalTracks[0],
            mapOf("x.wav" to poisoned))
        assertTrue(m.message.isNotBlank())
        assertTrue(VocalMusicMatch.leadingSilenceSec(poisoned).isFinite())
        assertTrue(VocalMusicMatch.activeRms(poisoned).isFinite())
        // Voice Pitcher extremes.
        for (amt in listOf(Float.NaN, -5f, 99f, 0.5f)) {
            finite("breathiness $amt", VoicePitcher.breathiness(poisoned, 48000, amt))
            finite("pitcher mix $amt", VoicePitcher.mix(block, block, amt))
        }
        finite("pitcher mix mismatch",
            VoicePitcher.mix(FloatArray(100) { 0.5f }, FloatArray(5000) { 0.5f }, 0.5f))
    }

    @Test fun gridDragLoopResourceMixRecordStepOverdubExtremes() {
        val p = Project(); VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        val note = NoteEvent(0.0, 1.0, 36, 1f)
        pat.channels[0].notes.add(note)
        val before = ProjectIO.save(p)
        for ((row, step) in listOf(0 to Int.MAX_VALUE, 0 to 99999,
            -1 to 0, 9999 to 0, 0 to -5)) {
            val r = GridDrag.moveMusicBlock(p, 0, 0, note, row, step)
            assertFalse("move $row,$step: ${r.message}", r.success)
            val c = GridDrag.copyMusicBlock(p, 0, 0, note, row, step)
            assertFalse("copy $row,$step: ${c.message}", c.success)
        }
        assertEquals(before, ProjectIO.save(p))
        val rect = GridSelectionRect(0, 0, 0, 15)
        for ((dr, ds) in listOf(0 to Int.MAX_VALUE, Int.MAX_VALUE to 0,
            0 to -99999, -99999 to 0)) {
            val r = GridDrag.moveHighlight(p, 0, pat.channels.size, rect, dr, ds)
            assertFalse("moveHighlight $dr,$ds: ${r.message}", r.success)
            val c = GridDrag.copyHighlight(p, 0, pat.channels.size, rect, dr, ds)
            assertFalse("copyHighlight $dr,$ds: ${c.message}", c.success)
        }
        assertEquals(before, ProjectIO.save(p))
        // Loop region typed numbers.
        for ((a, b) in listOf(0 to 16, 16 to 9, -5 to 10, 1 to Int.MAX_VALUE,
            Int.MAX_VALUE to Int.MAX_VALUE)) {
            val msg = LoopRegion.setFromUiNumbers(p, a, b)
            assertTrue(msg.isNotBlank())
            if (LoopRegion.active(p)) {
                assertTrue(p.loopStartStep in 0..8192)
                assertTrue(p.loopEndStep in 1..8192)
            }
        }
        // Typed bar numbers that overflow Int the positive way.
        val r = TouchSelect.manualByBars("200000000", "200000001",
            "", "", 13, 64, 16)
        assertNull(r.problem)
        assertEquals(63, r.selection!!.stepStart)
        assertEquals(63, r.selection!!.stepEnd)
        assertNull(TouchSelect.parseNumber("99999999999999999999"))
        // Resource guards.
        val cache = BoundedAudioCache(2, 1000)
        cache.getOrPut("a") { FloatArray(600) }
        cache.getOrPut("b") { FloatArray(600) }
        cache.getOrPut("c") { FloatArray(600) }
        assertTrue(cache.size <= 2 && cache.totalFloats <= 1000)
        val cache2 = BoundedAudioCache(0, 0)
        cache2.getOrPut("x") { FloatArray(10) }
        assertTrue(cache2.size <= 1)
        // Mix capture + naming.
        val cap = MixCapture(48000)
        cap.start()
        repeat(10) { cap.addBlock(ShortArray(8192) { 1000 }) }
        finite("mix capture", cap.stopToStereoFloat())
        assertTrue(VocalNaming.suggestedTakeName("", -5).isNotBlank())
        assertTrue(VocalNaming.suggestedMixName("x".repeat(500)).length <= 255)
        // Simple record / step input / overdub extremes.
        assertTrue(SimpleRecord.stepDurationMs(Double.NaN).isFinite())
        assertTrue(SimpleRecord.msToSteps(Long.MAX_VALUE, Double.NaN).isFinite())
        assertTrue(SimpleRecord.countInMs(1e9) in 0..60000)
        assertTrue(SimpleRecord.blockForStep(Double.NaN) in -1..8192)
        val session = SimpleRecordSession(Double.NaN, 0, 9999, 0L, 0L)
        session.noteOn(9999, Float.NaN, 9999, 1000L)
        session.noteOn(-5, 99f, -1, 1000L)
        val played = session.finish(2000L)
        assertTrue(played.all { it.midi in 0..127 })
        val stepState = StepInputState()
        stepState.writeKey(pat, 9999, Float.NaN)
        stepState.fillRow(pat, 9999, Float.NaN)
        stepState.fillColumn(pat, -5, 99f)
        for (ch in pat.channels) for (n in ch.notes) {
            assertTrue(n.midi in 0..127 && n.velocity.isFinite() &&
                n.startStep.isFinite())
        }
        for (s in listOf(Double.NaN, -1e9, 1e9, 3.7)) {
            val q = Overdub.quantize(s, QuantizeStrength.values()[0])
            assertTrue("quantize $s -> $q", q.isFinite())
        }
    }

    @Test fun clipEditStackTrackRowsExtremes() {
        val p = Project(); VocalGridRows.ensure(p)
        val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        val before = ProjectIO.save(p)
        for (at in listOf(Double.NaN, -100.0, 1e12, 0.0, 64.0)) {
            val r = VocalClipEdit.splitAt(p, vc, at)
            if (!r.ok) assertEquals(before, ProjectIO.save(p))
            else break
        }
        val p2 = Project(); VocalGridRows.ensure(p2)
        val vc2 = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc2.durationSteps = 64.0; p2.vocalClips.add(vc2)
        for ((a, b) in listOf(Double.NaN to 10.0, 50.0 to 10.0,
            -100.0 to 1e12, 0.0 to 0.0)) {
            val r = VocalClipEdit.copyPart(p2, 0, a, b)
            if (r.ok) {
                val paste = VocalClipEdit.pasteOverlay(p2, 0, r.clipboard!!, 1e12)
                assertFalse(paste.message, paste.ok)
                val paste2 = VocalClipEdit.pasteInsert(p2, 0, r.clipboard!!, Double.NaN)
                assertFalse(paste2.message, paste2.ok)
                val paste3 = VocalClipEdit.pasteOverwrite(p2, 9999, r.clipboard!!, 0.0)
                assertFalse(paste3.message, paste3.ok)
            }
        }
        assertTrue(VocalClipEdit.fadeGain(0, 0, 0, 0).isFinite())
        assertTrue(VocalClipEdit.fadeGain(Int.MAX_VALUE, Int.MAX_VALUE,
            Int.MAX_VALUE, Int.MAX_VALUE).isFinite())
        // Stack bad indexes + layer cap.
        val track = p2.vocalTracks[0]
        repeat(30) { VocalStack.addPreset(track, VocalPreset.ROBOT) }
        assertTrue("layers ${track.effectLayers.size}",
            track.effectLayers.size <= VocalStack.MAX_LAYERS)
        assertFalse(VocalStack.remove(track, 9999))
        assertFalse(VocalStack.setBypass(track, -1, true))
        VocalStack.move(track, 0, Int.MAX_VALUE)
        VocalStack.move(track, 9999, -9999)
        // TrackMix / Rows bad indexes.
        assertFalse(TrackMix.deleteTrack(p2, 99999))
        assertTrue(TrackMix.offsetSteps(Double.NaN, Double.NaN).isFinite())
        assertTrue(TrackMix.beatMs(Double.NaN).isFinite())
        assertEquals(-1, Rows.duplicateRow(p2, 99999))
        assertFalse(Rows.removeRow(p2, -1))
        assertFalse(Rows.removeRow(p2, 99999))
        val added = Rows.addRow(p2, InstrumentId.HK_KICK)
        assertTrue(added >= 0)
        assertTrue(Rows.removeRow(p2, added))
        // GridLength / Keyboard / Scroll extremes.
        assertTrue(GridLength.fiveMinuteSteps(Double.NaN) in 1..8192)
        assertTrue(GridLength.fiveMinuteSteps(1e9) in 1..8192)
        assertTrue(GridLength.widthUnits(Int.MAX_VALUE, Int.MAX_VALUE) > 0)
        assertTrue(GridLength.bars(Int.MAX_VALUE) > 0)
        assertTrue(GridLength.vocalLoopSteps(64, Double.NaN) in 1..8192)
        assertTrue(KeyboardLayout.panelTargetHeightDp(Int.MAX_VALUE, Double.NaN, false) >= 0)
        assertTrue(KeyboardLayout.panelKeyboardHeightDp(-9999, true) >= 0)
        val scroll = ScrollMemory()
        scroll.save("k", Int.MAX_VALUE, Int.MIN_VALUE)
        val pos = scroll.restore("k").clamped(100, 100)
        assertTrue(pos.x in 0..100 && pos.y in 0..100)
    }

    @Test fun importCapsAndCorruptBundles() {
        // Project bundle roundtrip with traversal-ish names.
        val p = Project(); p.name = "Bundle"
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        val bundle = ZipImport.writeProjectBundle(p, mapOf(
            "../evil.wav" to WavIO.write(FloatArray(9600) { 0.2f }),
            "take.wav" to WavIO.write(FloatArray(9600) { 0.3f })))
        val back = ZipImport.read(bundle)
        assertNotNull(back.projectJson)
        assertTrue(back.media.all { !it.name.contains("/") && !it.name.contains("..") })
        assertEquals("Bundle", ProjectIO.load(back.projectJson!!).name)
        for (bad in listOf(ByteArray(0), ByteArray(100) { 7 },
            "PK".toByteArray() + ByteArray(100) { -1 })) {
            try {
                ZipImport.read(bad)
                fail("corrupt zip should refuse plainly")
            } catch (e: IllegalArgumentException) { }
        }
        // MIDI apply with absurd duration must not allocate forever.
        val hugeResult = MidiImportResult(1, Double.NaN, 0,
            listOf(MidiTrackImport(0, "T", 0, 0,
                listOf(NoteEvent(0.0, 1.0, 60, 0.9f)), false)),
            1e12, emptyList())
        try {
            val msg = MidiImport.applyToProject(Project(), hugeResult,
                mapOf(0 to InstrumentId.LEAD))
            assertTrue(msg.isNotBlank())
        } catch (e: IllegalArgumentException) { }
        // Old project versions + unknown fields load.
        val old = """{"version":1,"name":"Old","bpm":120,"futureField":{"x":[1,2,3]},
          "patterns":[{"name":"P","channels":[{"instrument":"KICK",
          "notes":[{"start":0,"length":1,"midi":36,"velocity":1}]}]}],
          "blocks":[{"pattern":0,"bar":0}]}"""
        val oldP = ProjectIO.load(old)
        assertEquals("Old", oldP.name)
        finite("old render", Engine.renderProject(oldP))
        // Huge lists in a corrupt file are capped, not OOM.
        val manyBlocks = buildString {
            append("{\"version\":3,\"name\":\"Many\",\"patterns\":[{\"name\":\"P\",\"lengthSteps\":16,\"channels\":[{\"instrument\":\"KICK\",\"notes\":[]}]}],\"blocks\":[")
            for (i in 0 until 200000) {
                if (i > 0) append(",")
                append("{\"pattern\":0,\"bar\":0}")
            }
            append("]}")
        }
        val manyP = ProjectIO.load(manyBlocks)
        assertTrue("blocks ${manyP.blocks.size}", manyP.blocks.size <= 10000)
        // Synth text garbage.
        assertTrue(SynthIO.decodeSongs("garbage\nnote=1,2,3,4\n").isEmpty())
        assertTrue(SynthIO.decodeSongs("SYNTHSONG1\nname=X\n").isEmpty() ||
            SynthIO.decodeSongs("SYNTHSONG1\nname=X\n").size == 1)
        val patch = SynthIO.decodePatch("")
        finite("empty patch render", DesktopSynth.renderSong(
            SynthSong("E", patch, mutableListOf(SynthNote(60, 0.0, 4.0)), 140.0, 32), 140.0))
        // MIDI readInfo corrupt.
        try {
            MidiExport.readInfo(ByteArray(100) { 7 })
            fail("corrupt midi info should refuse plainly")
        } catch (e: IllegalArgumentException) { }
        try {
            MidiExport.exportPattern(Project(), 9999)
            fail("bad pattern index should refuse plainly")
        } catch (e: IllegalArgumentException) { }
    }

    @Test fun dspClassesCorruptParams() {
        val input = voice(0.5, 440.0)
        val biquad = Biquad(48000)
        biquad.setLowpass(Double.NaN, Double.NaN)
        finite("biquad nan", FloatArray(input.size) { biquad.process(input[it]) })
        biquad.setPeaking(1e12, -5.0, 1e9)
        finite("biquad huge", FloatArray(input.size) { biquad.process(input[it]) })
        val onePole = OnePole(48000); onePole.setCutoff(Double.NaN)
        finite("onepole", FloatArray(input.size) { onePole.process(input[it]) })
        val chorus = Chorus(48000)
        chorus.rateHz = Double.NaN; chorus.depthMs = 1e9; chorus.baseMs = -100.0
        val mix = FloatArray(input.size * 2)
        val send = FloatArray(input.size * 2) { input[it / 2] }
        chorus.processSend(send, mix, 0, input.size, Float.NaN)
        finite("chorus", mix)
        chorus.processSend(send, mix, -9999, Int.MAX_VALUE, 1f)
        finite("chorus bad range", mix)
        val delay = TempoDelay(48000)
        delay.bpm = Double.NaN; delay.beats = 1e9; delay.feedback = 99f
        delay.processSend(send, mix, 0, input.size, Float.NaN)
        finite("delay", mix)
        val reverb = SchroederReverb(48000)
        reverb.roomSize = Float.NaN; reverb.damping = 99f
        reverb.processSend(send, mix, 0, input.size, 1f)
        finite("reverb", mix)
        val comp = Compressor(48000)
        comp.thresholdDb = Double.NaN; comp.ratio = 1e9
        comp.attackMs = Double.NaN; comp.releaseMs = -5.0; comp.makeupDb = 1e9
        val compBuf = send.copyOf()
        comp.process(compBuf, 0, input.size)
        finite("compressor", compBuf)
        val limiter = Limiter(48000); limiter.ceiling = Float.NaN
        val limBuf = send.copyOf()
        limiter.process(limBuf, 0, input.size)
        finite("limiter", limBuf)
        assertTrue(peakOf(limBuf) <= 1.5f)
        assertTrue(Dsp.clamp(Float.NaN, -1f, 1f).isFinite())
        assertTrue(Dsp.midiToFreq(Double.NaN).isFinite())
        assertTrue(Dsp.drive(Float.NaN, Float.NaN).isFinite())
        val gains = FloatArray(2)
        Dsp.panGains(Float.NaN, gains)
        assertTrue(gains.all { it.isFinite() })
        Dsp.panGains(99f, gains)
        assertTrue(gains.all { it.isFinite() })
    }
}
