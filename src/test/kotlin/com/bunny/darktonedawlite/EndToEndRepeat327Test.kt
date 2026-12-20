package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/**
 * Repeat thorough e2e bug hunt (v3.27, Bunny Dec 19 2026):
 * several full songs built from scratch with every major
 * function, edited heavily in combination, plus targeted
 * regression tests for the five 3.27 fixes and the new bugs
 * this repeat hunt found. 120 BPM = one step 0.125 s unless
 * a song says otherwise.
 */
class EndToEndRepeat327Test {

    // ---------- helpers ----------

    private fun voice(seconds: Double, baseHz: Double = 220.0,
                      leadingSilenceSec: Double = 0.0): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        val scale = doubleArrayOf(1.0, 1.122, 1.189, 1.335, 1.498, 1.587, 1.782, 2.0)
        for (i in out.indices) {
            val t = i / 48000.0
            if (t < leadingSilenceSec) continue
            val seg = minOf(15, t.toInt())
            val hz = baseHz * scale[seg % scale.size]
            val env = 0.75 + 0.25 * sin(2 * PI * 2.0 * t)
            out[i] = ((sin(2 * PI * hz * t) * 0.30 +
                sin(2 * PI * hz * 2 * t) * 0.12 +
                sin(2 * PI * hz * 3 * t) * 0.05) * env).toFloat()
        }
        return out
    }

    private fun rms(a: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * 48000).toInt() * 2
        val to = minOf(a.size, (toSec * 48000).toInt() * 2)
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += a[i].toDouble() * a[i]
        return sqrt(sum / (to - from))
    }

    private fun assertSounds(name: String, a: FloatArray, minRms: Double = 0.003) {
        assertTrue("$name empty", a.isNotEmpty())
        var peak = 0f
        for (s in a) {
            assertTrue("$name non-finite sample", s.isFinite())
            if (abs(s) > peak) peak = abs(s)
        }
        assertTrue("$name peak $peak", peak > 0.01f)
        assertTrue("$name rms", rms(a, 0.0, a.size / 96000.0) > minRms)
    }

    private fun assertFinite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    private fun cleanRows(p: Project) {
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) {
            t.preset = VocalPreset.CLEAN
            t.params = VocalChain.paramsFor(VocalPreset.CLEAN)
            t.effectLayers.clear(); VocalStack.ensure(t)
            t.volume = 0.9f; t.pan = 0f; t.mute = false; t.solo = false
            t.speed = 1.0; t.offsetMs = 0.0
        }
    }

    private fun row(p: Project, r: Int) = VocalGridRows.blocksOn(p, r)
    private fun spans(p: Project, r: Int) = row(p, r)
        .map { it.startStep(p.stepsPerBar) to it.durationSteps }
        .sortedWith(compareBy({ it.first }, { it.second }))

    private fun invariants(p: Project, where: String) {
        for (c in p.vocalClips) {
            assertTrue("$where start finite", c.startStep(p.stepsPerBar).isFinite())
            assertTrue("$where start >= 0", c.startStep(p.stepsPerBar) >= -0.001)
            assertTrue("$where duration finite", c.durationSteps.isFinite())
            assertTrue("$where duration >= 0", c.durationSteps >= 0)
            assertTrue("$where trimStart finite >=0",
                c.trimStartSec.isFinite() && c.trimStartSec >= 0)
            assertTrue("$where trimEnd sane",
                c.trimEndSec.isFinite() &&
                    (c.trimEndSec <= 0 || c.trimEndSec > c.trimStartSec))
            assertTrue("$where fades sane",
                c.fadeInSteps.isFinite() && c.fadeOutSteps.isFinite() &&
                    c.fadeInSteps >= 0 && c.fadeOutSteps >= 0)
            assertTrue("$where volume/pan sane",
                c.volume.isFinite() && c.pan.isFinite())
        }
        val saved = ProjectIO.save(p)
        assertEquals("$where save/load stable", saved,
            ProjectIO.save(ProjectIO.load(saved)))
    }

    // ===============================================================
    // Song A: aggrotech — every major function, heavy combined edits
    // ===============================================================

    @Test fun fullSongAggrotechEveryFunction() {
        val p = Project(); p.name = "Repeat Hunt Aggrotech"; p.bpm = 140.0
        p.swing = 0.08f; p.humanize = 0.05f; p.masterVolume = 0.9f
        p.delayBeats = 0.75; p.reverbRoom = 0.8f; p.chorusLevel = 0.4f
        cleanRows(p)
        val undo = mutableListOf<String>()
        fun pushUndo() { undo.add(ProjectIO.save(p)) }

        // --- Verse pattern: drums/bass/pad/lead/pluck/choir + shape
        val verse = p.patterns[0]; verse.name = "Verse"; verse.lengthSteps = 32
        fun ch(pat: Pattern, inst: InstrumentId) =
            pat.channels.first { it.instrument == inst }
        for (s in 0..28 step 4) ch(verse, InstrumentId.KICK)
            .notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        for (s in listOf(4, 12, 20, 28)) ch(verse, InstrumentId.SNARE)
            .notes.add(NoteEvent(s.toDouble(), 1.0, 38, 0.9f))
        for (s in 2..30 step 4) ch(verse, InstrumentId.HAT)
            .notes.add(NoteEvent(s.toDouble(), 0.5, 42, 0.55f))
        for (s in listOf(14, 30)) ch(verse, InstrumentId.CLAP)
            .notes.add(NoteEvent(s.toDouble(), 1.0, 39, 0.7f))
        val bass = ch(verse, InstrumentId.BASS)
        bass.drive = 0.7f; bass.cutoff = 0.55f; bass.eqLow = 0.4f
        bass.compAmount = 0.5f; bass.bus = "Bass"
        for ((s, m) in listOf(0 to 38, 4 to 38, 8 to 45, 12 to 38,
                              16 to 41, 20 to 41, 24 to 43, 28 to 45))
            bass.notes.add(NoteEvent(s.toDouble(), 3.0, m, 0.95f))
        val pad = ch(verse, InstrumentId.PAD)
        pad.shape.tone = 0.35f; pad.reverbSend = 0.6f; pad.delaySend = 0.25f
        pad.chorusSend = 0.4f; pad.volume = 0.55f
        for (m in listOf(62, 65, 69)) {
            pad.notes.add(NoteEvent(0.0, 16.0, m, 0.75f))
            pad.notes.add(NoteEvent(16.0, 16.0, m, 0.75f))
        }
        val lead = ch(verse, InstrumentId.LEAD)
        lead.shape.tone = 0.3f; lead.reverbSend = 0.45f; lead.delaySend = 0.35f
        lead.pan = 0.15f
        for ((s, m) in listOf(0 to 74, 4 to 72, 8 to 69, 12 to 65,
                              16 to 74, 20 to 77, 24 to 74, 28 to 69))
            lead.notes.add(NoteEvent(s.toDouble(), 2.0, m, 0.85f))
        // Held Tone block on the lead row.
        val held = NoteEvent(16.0, 16.0, 62, 0.8f)
        held.heldTone = HeldTone.preset("Falling Doom")!!.spec
        lead.notes.add(held)
        val pluck = ch(verse, InstrumentId.PLUCK)
        for (s in 0..30 step 2)
            pluck.notes.add(NoteEvent(s.toDouble(), 1.0,
                62 + intArrayOf(0, 3, 7, 10)[(s / 2) % 4], 0.5f))
        val choir = ch(verse, InstrumentId.CHOIR)
        choir.reverbSend = 0.7f; choir.volume = 0.5f
        for (m in listOf(50, 53, 57))
            choir.notes.add(NoteEvent(0.0, 32.0, m, 0.6f))

        // --- Chorus pattern: copy verse, transpose-ish edits, tools
        val chorus = verse.copy("Chorus")
        p.patterns.add(chorus)
        StudioTools.chordStamp(chorus, chorus.channels.indexOfFirst {
            it.instrument == InstrumentId.PAD }, 0, 62, listOf(0, 3, 7, 12))
        StudioTools.arpeggiate(chorus, chorus.channels.indexOfFirst {
            it.instrument == InstrumentId.PLUCK }, listOf(62, 65, 69, 74), "Up", 1.0, 1)
        StudioTools.makeRoll(chorus, chorus.channels.indexOfFirst {
            it.instrument == InstrumentId.SNARE }, 28, 4)
        StudioTools.addFill(chorus, chorus.channels.indexOfFirst {
            it.instrument == InstrumentId.HAT }, 2)
        StudioTools.velocityPaint(chorus, chorus.channels.indexOfFirst {
            it.instrument == InstrumentId.HAT }, 0, 32, 0.4f, 0.9f)
        // A loop-library pattern as third section.
        val loopPat = Loops.library()[3].copy("Loop section")
        p.patterns.add(loopPat)
        // Playlist: verse x2, chorus x2, loop, chorus (bars, 32-step
        // patterns = 2 bars each).
        p.blocks.addAll(listOf(Block(0, 0), Block(0, 2), Block(1, 4),
            Block(1, 6), Block(2, 8), Block(1, 10)))
        p.sections.addAll(listOf(SectionLabel(0, "Verse"),
            SectionLabel(4, "Chorus"), SectionLabel(8, "Break")))
        p.automation.add(AutomationLane(
            verse.channels.indexOfFirst { it.instrument == InstrumentId.LEAD },
            "volume", mutableListOf(AutoPoint(0.0, 0.6f),
                AutoPoint(64.0, 1.0f), AutoPoint(128.0, 0.8f))))
        p.busLevels["Bass"] = 0.9f

        // Extra music rows: add + duplicate + remove.
        val extra = Rows.addRow(p, InstrumentId.INDUSTRIAL)
        assertTrue(extra > 0)
        p.patterns[0].channels[extra].notes
            .add(NoteEvent(0.0, 1.0, 40, 0.8f))
        val dupRow = Rows.duplicateRow(p, extra)
        assertTrue(dupRow > extra)
        assertTrue(Rows.removeRow(p, dupRow))

        // --- Synth: 260 sounds exist, search/browser, patch IO,
        //     morph/mutate/random, layered, song together in mix.
        assertEquals(260, SynthPresets.ALL.size)
        assertTrue(SynthPresets.search("bass").isNotEmpty())
        assertNotNull(SynthBrowser.neighbor(SynthPresets.ALL, "Init Synth", 1))
        val patch = SynthPresets.byName("Factory Reese Bass")
        val morphed = DesktopSynth.morphPatch(patch,
            SynthPresets.byName("Funeral Bell"), 0.5f)
        val mutated = DesktopSynth.mutatePatch(patch, 0.35f)
        val random = DesktopSynth.randomPatch(Random(7))
        for (pp in listOf(patch, morphed, mutated, random)) {
            val back = SynthIO.decodePatch(SynthIO.encodePatch(pp))
            assertEquals(pp.name, back.name)
        }
        p.synthUserData = SynthIO.encodePatches(listOf(morphed, mutated))
        assertEquals(2, SynthIO.decodePatches(p.synthUserData).size)
        val synthSong = SynthSong("Together", patch,
            mutableListOf(SynthNote(38, 0.0, 8.0, 0.9f), SynthNote(45, 8.0, 8.0, 0.9f),
                SynthNote(50, 16.0, 16.0, 0.85f)),
            140.0, 32, 0.8f, true, DesktopSynth.layeredPresets()[0].copy(), true)
        p.synthData = SynthIO.encodeSongs(listOf(synthSong))
        assertSounds("synth song", DesktopSynth.renderSong(synthSong, 140.0))
        assertSounds("live synth note",
            DesktopSynth.renderLiveNote(patch, null, 50, 0.9f, 140.0, 1.0))
        assertSounds("synth stem", Engine.renderSynthStem(p))

        // --- Vocals: lead + harmony + adlib rows over the music.
        val leadTake = voice(6.857, 220.0, leadingSilenceSec = 0.2) // ~64 steps @140
        val harmTake = voice(3.43, 330.0)
        val adlib = voice(1.71, 440.0)
        val audio = mutableMapOf("lead.wav" to leadTake,
            "harm.wav" to harmTake, "adlib.wav" to adlib)
        val leadClip = VocalClip("lead.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, leadClip, 0, 0.0, leadTake.size)
        val harmClip = VocalClip("harm.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, harmClip, 1, 64.0, harmTake.size)
        val adClip = VocalClip("adlib.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, adClip, 2, 128.0, adlib.size)
        p.vocalTracks[0].name = "Lead"; p.vocalTracks[1].name = "Harmony"
        p.vocalTracks[2].name = "Ad-libs"
        // Row effect stacks: preset + extra layers, bypass, reorder.
        assertTrue(VocalStack.replaceLayer(p.vocalTracks[0], 0,
            VocalPreset.MODERN_AGGROTECH,
            VocalChain.paramsFor(VocalPreset.MODERN_AGGROTECH)))
        assertTrue(VocalStack.addPreset(p.vocalTracks[0],
            VocalPreset.VOICE_PITCHER_AGGROTECH) >= 0)
        assertTrue(VocalStack.setBypass(p.vocalTracks[0], 1, true))
        assertTrue(VocalStack.setBypass(p.vocalTracks[0], 1, false))
        VocalStack.move(p.vocalTracks[0], 1, -1)
        VocalStack.move(p.vocalTracks[0], 0, 1)
        VocalStack.syncToClips(p, p.vocalTracks[0])
        assertTrue(VocalStack.replaceLayer(p.vocalTracks[1], 0,
            VocalPreset.CHOIR, VocalChain.paramsFor(VocalPreset.CHOIR)))
        VocalStack.syncToClips(p, p.vocalTracks[1])

        // Play: pattern loop, live session blocks, full render.
        assertSounds("pattern loop", Engine.renderPatternLoop(p, 0, 2, audio))
        val session = RenderSession(p, audio, emptyMap(), emptyMap())
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(0.0)
        var livePeak = 0f
        repeat(30) {
            val b = session.renderBlock(4096); assertFinite("live block", b)
            for (s in b) livePeak = max(livePeak, abs(s))
        }
        assertTrue("live session sounds", livePeak > 0.01f)
        session.stopAllNotes(); session.stopVocalPlaybacks()

        // --- Heavy combined voice edits.
        pushUndo()
        val leadDur = leadClip.durationSteps
        assertTrue(VocalClipEdit.splitAt(p, leadClip, 16.0).ok)
        assertTrue(VocalClipEdit.copyPart(p, 0, 0.0, 16.0).ok)
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 16.0).clipboard
        assertTrue(VocalClipEdit.pasteOverlay(p, 2, copy, 144.0, 0.5).ok)
        assertTrue(VocalClipEdit.pasteInsert(p, 1, copy, 64.0).ok)
        assertTrue(VocalClipEdit.deletePart(p, 1, 64.0, 80.0, true).ok)
        val iso = VocalClipEdit.isolatePart(p, 0, 16.0, 24.0)
        assertTrue(iso.message, iso.ok)
        assertTrue(VocalStack.replaceLayer(iso.clip!!, 0,
            VocalPreset.VOICE_PITCHER_FEMININE,
            VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE)))
        assertTrue(VocalClipEdit.setPieceLevels(iso.clip!!, 0.7, 0.3, 1.0, 1.0).ok)
        invariants(p, "songA after voice edits")

        // Match lead row (chopped + own piece must stay put).
        val spansBefore = spans(p, 0)
        val trimsBefore = row(p, 0).map { it.trimStartSec to it.trimEndSec }
        val match = VocalMusicMatch.apply(p, p.vocalTracks[0], audio)
        assertTrue(match.message, match.analysis.hasMusic)
        // Starts and trim windows exact; a fractional tail piece
        // may only grow to whole steps (never shorten, no extra
        // voice: the trim window caps the sound).
        assertEquals(spansBefore.map { it.first }, spans(p, 0).map { it.first })
        for ((before, after) in spansBefore.zip(spans(p, 0))) {
            assertTrue("duration shortened $before -> $after",
                after.second >= before.second - 1e-9)
            assertEquals(after.second, round(after.second), 0.001)
        }
        assertEquals(trimsBefore, row(p, 0).map { it.trimStartSec to it.trimEndSec })
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE,
            row(p, 0).first { it.ownEffect }.preset)

        // Grid selection: capture music+vocal rectangle, paste later,
        // duplicate, delete, cut — with undo snapshots.
        val musicRows = verse.channels.size
        val rect = GridSelectionRect(0, musicRows, 0, 15) // incl vocal row 0
        val clipb = GridSelection.capture(p, 0, musicRows, rect)
        assertFalse(clipb.isEmpty)
        pushUndo()
        val paste = GridSelection.paste(p, 0, musicRows, clipb, 0, 64, 1)
        assertTrue(paste.message, paste.success)
        val dup = GridSelection.duplicateSelection(p, 0, musicRows,
            GridSelectionRect(0, 3, 0, 15))
        assertTrue(dup.message, dup.success)
        invariants(p, "songA after selection paste")
        // Undo selection paste exactly.
        var p2 = GridSelection.restore(undo.last())
        assertEquals(undo.last(), ProjectIO.save(p2))

        // Loop region on: live session wraps inside it; export ignores.
        LoopRegion.setFromUiNumbers(p, 9, 24)
        assertTrue(p.loopRegionOn && LoopRegion.active(p))
        val loopSession = RenderSession(p, audio, emptyMap(), emptyMap())
        loopSession.mode = PlayMode.PATTERN; loopSession.seekStep(0.0)
        repeat(60) { assertFinite("loop block", loopSession.renderBlock(6000)) }
        assertTrue("playhead in loop ${loopSession.playheadStep}",
            loopSession.playheadStep >= 8.0 && loopSession.playheadStep < 24.0)
        p.loopRegionOn = false

        // Groove the verse (swing/humanize tools), then render all.
        StudioTools.applyGroove(verse, 0.12f, 0.1f, 3)
        val mix = Engine.renderProject(p, audio)
        assertSounds("songA mix", mix)
        assertSounds("songA music stem", Engine.renderMusicStem(p, audio))
        assertSounds("songA vocal stem", Engine.renderVocalStem(p, audio))
        for (t in p.vocalTracks)
            assertSounds("songA vocal track stem ${t.name}",
                Engine.renderVocalTrackStem(p, t.id, audio), 0.0005)
        assertSounds("songA kick stem",
            Engine.renderStem(p, InstrumentId.KICK, audio), 0.0005)
        assertSounds("songA row stem",
            Engine.renderStemByIndex(p, 5, audio), 0.0005)
        assertFinite("songA clip stem", Engine.renderClipStem(p, audio))
        // Master every preset + WAV roundtrip.
        for (preset in listOf("Raw Demo", "Streaming", "Club Loud")) {
            val m = StudioTools.master(mix, 48000, preset, true, true)
            assertSounds("master $preset", m.audio)
            var peak = 0f; for (s in m.audio) peak = max(peak, abs(s))
            assertTrue("master $preset peak $peak", peak <= 1.0f)
        }
        val wav = WavIO.write(mix)
        val back = WavIO.readFull(wav)
        assertEquals(48000, back.sampleRate); assertEquals(2, back.channels)
        assertEquals(mix.size, back.samples.size)
        // MIDI song + pattern.
        val midiSong = MidiExport.exportSong(p)
        assertTrue(midiSong.size > 100)
        assertTrue(MidiExport.readInfo(midiSong).trackCount > 1)
        assertTrue(MidiExport.exportPattern(p, 1).size > 50)
        // Save/load exact, re-render same shape.
        val saved = ProjectIO.save(p)
        val loaded = ProjectIO.load(saved)
        assertEquals(saved, ProjectIO.save(loaded))
        assertEquals(p.vocalClips.size, loaded.vocalClips.size)
        assertSounds("songA reloaded mix", Engine.renderProject(loaded, audio))
        invariants(p, "songA final")
        assertTrue(leadDur > 60)
    }

    // ===============================================================
    // Song B: slow 3/4 goth ballad, mute/solo, audio clip, beatbox-ish
    // ===============================================================

    @Test fun fullSongBalladMuteSoloAudioClip() {
        val p = Project(); p.name = "Ballad"; p.bpm = 72.0; p.stepsPerBar = 12
        cleanRows(p)
        val pat = p.patterns[0]; pat.lengthSteps = 24
        fun ch(inst: InstrumentId) = pat.channels.first { it.instrument == inst }
        for (m in listOf(50, 53, 57, 62)) {
            ch(InstrumentId.PAD).notes.add(NoteEvent(0.0, 12.0, m, 0.7f))
            ch(InstrumentId.PAD).notes.add(NoteEvent(12.0, 12.0, m - 2, 0.7f))
            ch(InstrumentId.CHOIR).notes.add(NoteEvent(0.0, 24.0, m - 12, 0.55f))
        }
        ch(InstrumentId.BASS).notes.add(NoteEvent(0.0, 12.0, 38, 0.9f))
        ch(InstrumentId.BASS).notes.add(NoteEvent(12.0, 12.0, 41, 0.9f))
        for (s in 0..22 step 6)
            ch(InstrumentId.KICK).notes.add(NoteEvent(s.toDouble(), 1.0, 36, 0.8f))
        val held = NoteEvent(0.0, 24.0, 69, 0.75f)
        held.heldTone = HeldTone.preset("Slow Rise")?.spec
            ?: HeldTone.PRESETS[0].spec
        ch(InstrumentId.LEAD).notes.add(held)
        for (bar in listOf(0, 2, 4, 6)) p.blocks.add(Block(0, bar))

        val take = voice(6.67, 196.0, leadingSilenceSec = 0.3)
        val harm = voice(6.67, 294.0)
        val audio = mutableMapOf("ballad.wav" to take, "ballad-h.wav" to harm)
        val c1 = VocalClip("ballad.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, c1, 0, 0.0, take.size)
        val c2 = VocalClip("ballad-h.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, c2, 1, 0.0, harm.size)
        assertTrue(VocalStack.replaceLayer(p.vocalTracks[0], 0,
            VocalPreset.GOTH_CATHEDRAL,
            VocalChain.paramsFor(VocalPreset.GOTH_CATHEDRAL)))
        VocalStack.syncToClips(p, p.vocalTracks[0])
        // Imported audio clip (stereo loop) on the playlist.
        val clipStereo = FloatArray(48000 * 2 * 2) { i ->
            (sin(2 * PI * 110.0 * (i / 2) / 48000.0) * 0.25).toFloat()
        }
        p.audioClips.add(AudioClip("drone.wav", "Drone", 0, 0.0, 0.0, -1.0,
            2, 0.7f, -0.2f, 0.0, 1.0, false, VocalPreset.CLEAN,
            VocalChain.paramsFor(VocalPreset.CLEAN),
            0f, 0f, 0f, 2.0, 0.0, 0.0, false, 1.0))
        val clipAudio = mapOf("drone.wav" to clipStereo)
        assertSounds("ballad mix", Engine.renderProject(p, audio, clipAudio))
        assertSounds("ballad clip stem", Engine.renderClipStem(p, audio, clipAudio))

        // Mute/solo matrix: each state renders finite; vocal-only
        // and music-only differ from full in the right direction.
        val full = Engine.renderProject(p, audio, clipAudio)
        p.musicMute = true
        val noMusic = Engine.renderProject(p, audio, clipAudio)
        assertSounds("music muted (voice+clip)", noMusic)
        p.musicMute = false; p.vocalMute = true
        val noVoice = Engine.renderProject(p, audio, clipAudio)
        assertSounds("voice muted (music)", noVoice)
        assertTrue(rms(noVoice, 1.0, 3.0) != rms(full, 1.0, 3.0))
        p.vocalMute = false
        p.vocalTracks[0].mute = true
        assertSounds("lead row muted", Engine.renderProject(p, audio, clipAudio))
        p.vocalTracks[0].mute = false; p.vocalTracks[1].solo = true
        assertSounds("harmony solo", Engine.renderProject(p, audio, clipAudio))
        p.vocalTracks[1].solo = false
        c1.mute = true
        assertSounds("take muted", Engine.renderProject(p, audio, clipAudio))
        c1.mute = false
        // DarkTools + StudioTools vocal processing on the take.
        for (processed in listOf(
            DarkTools.ringMod(take, 48000, 80.0, 0.5f),
            DarkTools.telephone(take, 48000, 0.6f),
            DarkTools.deEss(take, 48000, 0.5f),
            DarkTools.gate(take, 48000, -40.0, 0.1f),
            StudioTools.vocalCleanup(take, 48000, 0.3f, 0.3f, 0.3f, 0.3f, 0.3f),
            StudioTools.normalize(take),
            StudioTools.timeStretch(take, 1.25),
            StudioTools.pitchCorrect(take, 48000, 2, true, 0.8f, 0.5f)
        )) assertFinite("processed vocal", processed)
        assertTrue(StudioTools.estimatePitchHz(
            voice(0.5, 220.0), 48000) in 180.0..270.0)
        // Chop ballad vocal, overlay harmony part, match, save/load.
        assertTrue(VocalClipEdit.splitAt(p, c1, 12.0).ok)
        val cp = VocalClipEdit.copyPart(p, 1, 0.0, 12.0)
        assertTrue(cp.ok)
        assertTrue(VocalClipEdit.pasteOverlay(p, 0, cp.clipboard, 24.0, 1.0).ok)
        val m = VocalMusicMatch.apply(p, p.vocalTracks[0], audio)
        assertTrue(m.message, m.analysis.hasMusic)
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        assertSounds("ballad final", Engine.renderProject(p, audio, clipAudio))
        invariants(p, "ballad final")
    }

    // ===============================================================
    // Song C: long dense + seeded random vocal ops stress
    // ===============================================================

    @Test fun longDenseRandomOpsStress() {
        val p = Project(); p.name = "Stress repeat"; p.bpm = 200.0
        cleanRows(p)
        p.patterns[0].lengthSteps = 64
        var notes = 0
        for ((ci, ch) in p.patterns[0].channels.withIndex()) {
            ch.volume = 0.5f; ch.reverbSend = 0.2f; ch.delaySend = 0.15f
            for (s in 0 until 64 step 2) {
                ch.notes.add(NoteEvent(s.toDouble(), 2.0,
                    36 + ((ci * 7 + s) % 36), 0.65f)); notes++
            }
        }
        assertTrue(notes >= 300)
        for (bar in listOf(0, 4, 8, 12)) p.blocks.add(Block(0, bar))
        val take = voice(19.2, 220.0) // 256 steps @200bpm
        val take2 = voice(9.6, 330.0)
        val audio = mapOf("s.wav" to take, "s2.wav" to take2)
        val c = VocalClip("s.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, c, 0, 0.0, take.size)
        val c2 = VocalClip("s2.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, c2, 1, 128.0, take2.size)
        assertEquals(256.0, c.durationSteps, 0.5)

        val rnd = Random(20261219)
        var clipboard: VocalClipEdit.Clipboard? = null
        var okOps = 0; var refused = 0
        repeat(300) { i ->
            val rowIdx = rnd.nextInt(3)
            val a = rnd.nextInt(0, 240).toDouble()
            val b = a + rnd.nextInt(1, 33)
            val before = ProjectIO.save(p)
            val r = when (rnd.nextInt(9)) {
                0 -> VocalClipEdit.copyPart(p, rowIdx, a, b)
                    .also { if (it.ok) clipboard = it.clipboard }
                1 -> VocalClipEdit.pasteInsert(p, rowIdx, clipboard, a)
                2 -> VocalClipEdit.pasteOverwrite(p, rowIdx, clipboard, a, 0.5)
                3 -> VocalClipEdit.pasteOverlay(p, rowIdx, clipboard, a, 0.5)
                4 -> VocalClipEdit.deletePart(p, rowIdx, a, b, rnd.nextBoolean())
                5 -> VocalClipEdit.isolatePart(p, rowIdx, a, b)
                6 -> {
                    val pieces = row(p, rowIdx)
                    if (pieces.isEmpty()) VocalClipEdit.copyPart(p, rowIdx, a, b)
                    else {
                        val piece = pieces[rnd.nextInt(pieces.size)]
                        val start = piece.startStep(p.stepsPerBar)
                        VocalClipEdit.splitAt(p, piece,
                            start + piece.durationSteps / 2)
                    }
                }
                7 -> {
                    val pieces = row(p, rowIdx)
                    if (pieces.isEmpty()) VocalClipEdit.copyPart(p, rowIdx, a, b)
                    else VocalClipEdit.setPieceLevels(
                        pieces[rnd.nextInt(pieces.size)],
                        rnd.nextDouble(0.0, 1.4), rnd.nextDouble(-1.0, 1.0),
                        rnd.nextDouble(0.0, 2.0), rnd.nextDouble(0.0, 2.0))
                }
                else -> {
                    val pieces = row(p, rowIdx)
                    if (pieces.isEmpty()) VocalClipEdit.copyPart(p, rowIdx, a, b)
                    else {
                        val piece = pieces[rnd.nextInt(pieces.size)]
                        val start = piece.startStep(p.stepsPerBar)
                        VocalClipEdit.cropTo(p, piece, start,
                            start + max(1.0, piece.durationSteps - 1))
                    }
                }
            }
            if (r.ok) okOps++ else {
                refused++
                assertEquals("refused op $i changed song", before,
                    ProjectIO.save(p))
            }
            if (i % 50 == 49) invariants(p, "stress op $i")
            // Keep piece count bounded so render stays sane.
            if (p.vocalClips.size > 400) {
                VocalClipEdit.deletePart(p, 2, 0.0, 512.0, false)
            }
        }
        assertTrue("okOps $okOps", okOps > 100)
        invariants(p, "stress final")
        assertSounds("stress mix", Engine.renderProject(p, audio))
        assertSounds("stress vocal stem", Engine.renderVocalStem(p, audio))
        assertTrue(take.all { it.isFinite() })
    }

    // ===============================================================
    // Regression: the five 3.27 fixes, targeted
    // ===============================================================

    private fun dMinorSong(): Project {
        val p = Project(); p.bpm = 120.0; cleanRows(p)
        val pat = p.patterns[0]
        pat.channels.first { it.instrument == InstrumentId.BASS }.notes
            .addAll(listOf(NoteEvent(0.0, 4.0, 38, 0.95f),
                NoteEvent(8.0, 4.0, 45, 0.9f)))
        val pad = pat.channels.first { it.instrument == InstrumentId.PAD }
        pad.shape.tone = 0.4f; pad.reverbSend = 0.6f
        for (m in listOf(62, 65, 69))
            pad.notes.add(NoteEvent(0.0, 16.0, m, 0.8f))
        p.blocks.add(Block(0, 0))
        return p
    }

    @Test fun regression1MatchChoppedTakeNotRetrimmed() {
        val p = dMinorSong()
        val take = voice(4.0, 220.0, leadingSilenceSec = 0.25)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        assertTrue(VocalClipEdit.splitAt(p, clip, 16.0).ok)
        val before = row(p, 0).map {
            listOf(it.startStep(16), it.durationSteps, it.trimStartSec, it.trimEndSec)
        }
        val r = VocalMusicMatch.apply(p, p.vocalTracks[0], mapOf("t.wav" to take))
        assertEquals(0, r.silenceTrimmed)
        assertEquals(before, row(p, 0).map {
            listOf(it.startStep(16), it.durationSteps, it.trimStartSec, it.trimEndSec)
        })
        // Whole unchopped take still gets silence trimmed (3.25 kept).
        val p2 = dMinorSong()
        val whole = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p2, whole, 0, 0.0, take.size)
        val r2 = VocalMusicMatch.apply(p2, p2.vocalTracks[0], mapOf("t.wav" to take))
        assertEquals(1, r2.silenceTrimmed)
        assertTrue(whole.trimStartSec in 0.10..0.30)
    }

    @Test fun regression2StaleSelectionPredicate() {
        // Row edits replace pieces with copies: the old chosen
        // object must no longer be in the song (Main clears the
        // selection on exactly this predicate before Bake/Add).
        val p = dMinorSong()
        val take = voice(4.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val chosen = clip
        assertTrue(p.vocalClips.contains(chosen))
        assertTrue(VocalClipEdit.deletePart(p, 0, 8.0, 16.0, false).ok)
        assertFalse("stale chosen still in song", p.vocalClips.contains(chosen))
        // Copy does not replace: chosen stays live.
        val live = row(p, 0).first()
        assertTrue(VocalClipEdit.copyPart(p, 0, 0.0, 8.0).ok)
        assertTrue(p.vocalClips.contains(live))
    }

    @Test fun regression3TrimStartKeepsEndSquare() {
        val p = dMinorSong()
        val take = voice(4.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 16.0, take.size)
        assertTrue(VocalGridRows.trimBlock(p, clip, 17.0, 31.0))
        assertEquals(48.0, clip.startStep(16) + clip.durationSteps, 0.001)
        assertEquals(0.125, clip.trimStartSec, 0.001)
        assertTrue(VocalGridRows.trimBlock(p, clip, 16.0, 32.0))
        assertEquals(0.0, clip.trimStartSec, 0.001)
        assertEquals(48.0, clip.startStep(16) + clip.durationSteps, 0.001)
    }

    @Test fun regression4And5BakeExportPieceSemantics() {
        // Engine-level semantics Main's bake/export rely on: the
        // piece window (trim+fades) and its own layers, with the
        // piece volume/pan carried onto the baked copy.
        val p = dMinorSong()
        val take = voice(4.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val iso = VocalClipEdit.isolatePart(p, 0, 8.0, 16.0)
        assertTrue(iso.ok)
        val piece = iso.clip!!
        assertTrue(VocalClipEdit.setPieceLevels(piece, 0.45, -0.6, 1.0, 1.0).ok)
        assertTrue(VocalStack.replaceLayer(piece, 0, VocalPreset.ROBOT,
            VocalChain.paramsFor(VocalPreset.ROBOT)))
        // Piece audio = 1 s window (8 steps @120), not whole 4 s.
        val from = (piece.trimStartSec * 48000).toInt()
        val to = (piece.trimEndSec * 48000).toInt()
        assertEquals(48000, to - from)
        val slice = take.copyOfRange(from, to)
        for (i in slice.indices) slice[i] *=
            VocalClipEdit.fadeGain(i, slice.size, 6000, 6000)
        val baked = bakeVocalStack(slice, VocalStack.effective(piece), 120.0, 48000)
        assertSounds("baked piece", baked)
        assertTrue("bake shorter than whole take", baked.size / 2 < take.size)
        // Baked copy carries piece volume/pan (Main construction).
        val bakedClip = VocalClip("baked.wav", piece.startBar,
            VocalPreset.CLEAN, piece.volume,
            VocalChain.paramsFor(VocalPreset.CLEAN), 99, false, false)
        bakedClip.pan = piece.pan
        assertEquals(0.45f, bakedClip.volume, 0.001f)
        assertEquals(-0.6f, bakedClip.pan, 0.001f)
        assertTrue(take.all { it.isFinite() })
    }

    // ===============================================================
    // New bugs found by this repeat hunt
    // ===============================================================

    @Test fun matchDoesNotChopFractionalTakeTail() {
        // A take whose length is not whole steps (32.4): Match
        // rounding duration DOWN to 32 cut the last 0.4 step of
        // voice (block length caps the sound). It must never
        // shorten: whole steps, voice all kept.
        val p = dMinorSong()
        val take = voice(4.05) // 32.4 steps @120
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        assertEquals(32.4, clip.durationSteps, 0.01)
        val r = VocalMusicMatch.apply(p, p.vocalTracks[0], mapOf("t.wav" to take))
        assertTrue(r.message, r.analysis.hasMusic)
        assertTrue("duration ${clip.durationSteps} shortened",
            clip.durationSteps >= 32.4)
        assertEquals("whole steps", clip.durationSteps,
            round(clip.durationSteps), 0.001)
        // Tail still sounds in the stem (4.0..4.05 s window).
        val stem = Engine.renderVocalStem(p, mapOf("t.wav" to take))
        assertTrue("tail rms ${rms(stem, 3.95, 4.05)}",
            rms(stem, 3.95, 4.05) > 0.01)
        // Exact whole-step duration stays exact.
        val p2 = dMinorSong()
        val exact = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p2, exact, 0, 0.0, voice(4.0).size)
        VocalMusicMatch.apply(p2, p2.vocalTracks[0],
            mapOf("t.wav" to voice(4.0)))
        assertEquals(32.0, exact.durationSteps, 0.001)
    }

    @Test fun gridRowsRejectNaNHugeAndKeepSong() {
        val p = dMinorSong()
        val take = voice(4.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val before = ProjectIO.save(p)
        assertFalse(VocalGridRows.moveBlock(p, clip, 0, Double.NaN))
        assertFalse(VocalGridRows.moveBlock(p, clip, 0, Double.POSITIVE_INFINITY))
        assertFalse(VocalGridRows.moveBlock(p, clip, 0, 1e9))
        assertNull(VocalGridRows.copyBlock(p, clip, 0, Double.NaN))
        assertNull(VocalGridRows.copyBlock(p, clip, 0, 1e9))
        assertFalse(VocalGridRows.trimBlock(p, clip, Double.NaN, 16.0))
        assertFalse(VocalGridRows.trimBlock(p, clip, 0.0, Double.NaN))
        assertFalse(VocalGridRows.trimBlock(p, clip, 0.0, Double.POSITIVE_INFINITY))
        assertFalse(VocalGridRows.trimBlock(p, clip, 1e9, 16.0))
        assertNull(VocalGridRows.splitBlock(p, clip, Double.NaN))
        assertNull(VocalGridRows.splitBlock(p, clip, Double.POSITIVE_INFINITY))
        assertEquals(before, ProjectIO.save(p))
        invariants(p, "after NaN/huge refusals")
        // Paste far past the grid end refuses plainly (spinner
        // allows square 100000; that song could never render).
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        assertTrue(copy.ok)
        assertFalse(VocalClipEdit.pasteOverlay(p, 0, copy.clipboard, 99999.0).ok)
        assertFalse(VocalClipEdit.pasteInsert(p, 0, copy.clipboard, 99999.0).ok)
        assertFalse(VocalClipEdit.pasteOverwrite(p, 0, copy.clipboard, 99999.0).ok)
        assertEquals(before, ProjectIO.save(p))
        // Paste past the end of the song but on the grid still works.
        assertTrue(VocalClipEdit.pasteOverlay(p, 0, copy.clipboard, 512.0).ok)
        invariants(p, "after far paste")
    }

    @Test fun renameRecordingKeepsChoppedPieces() {
        // Chopped pieces share one recording file. Renaming must
        // rename every piece using it, never steal another
        // take's name, and refuse an empty name.
        val p = dMinorSong()
        val take = voice(4.0)
        val clip = VocalClip("lead.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        assertTrue(VocalClipEdit.splitAt(p, clip, 16.0).ok)
        val other = VocalClip("harm.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, other, 1, 0.0, take.size)
        val existing = setOf("lead.wav", "harm.wav")
        val renamed = VocalGridRows.renameRecording(p, clip, "Chorus Lead", existing)
        assertEquals("Chorus Lead.wav", renamed)
        assertTrue(row(p, 0).all { it.fileName == "Chorus Lead.wav" })
        assertEquals("harm.wav", other.fileName)
        // Name already taken by another recording: unique-ified.
        val clash = VocalGridRows.renameRecording(p, other, "Chorus Lead",
            setOf("Chorus Lead.wav", "harm.wav"))
        assertNotNull(clash); assertTrue(clash != "Chorus Lead.wav")
        assertEquals(clash, other.fileName)
        // Empty / symbols-only: refused, nothing changes.
        val before = ProjectIO.save(p)
        assertNull(VocalGridRows.renameRecording(p, other, "   ", setOf(clash!!)))
        assertNull(VocalGridRows.renameRecording(p, other, "!!!", setOf(clash)))
        assertEquals(before, ProjectIO.save(p))
        invariants(p, "after renames")
    }

    // ===============================================================
    // Edges: empty / delete all / missing / silent / corrupt-ish
    // ===============================================================

    @Test fun edgesEmptyDeleteAllMissingSilent() {
        val p = dMinorSong()
        val take = voice(2.0)
        val clip = VocalClip("t.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        // Delete ALL voice, then every edit refuses plainly.
        assertTrue(VocalClipEdit.deletePart(p, 0, 0.0, 16.0, false).ok)
        assertTrue(row(p, 0).isEmpty())
        assertFalse(VocalClipEdit.copyPart(p, 0, 0.0, 8.0).ok)
        assertFalse(VocalClipEdit.deletePart(p, 0, 0.0, 8.0, true).ok)
        assertFalse(VocalClipEdit.isolatePart(p, 0, 0.0, 8.0).ok)
        val m = VocalMusicMatch.apply(p, p.vocalTracks[0], emptyMap())
        assertTrue(m.message.isNotEmpty())
        assertSounds("music after delete-all voice",
            Engine.renderProject(p, emptyMap()))
        // Missing audio + silent audio + empty project.
        val p2 = dMinorSong()
        val ghost = VocalClip("ghost.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p2, ghost, 0, 0.0, 96000)
        assertSounds("missing vocal file", Engine.renderProject(p2, emptyMap()))
        assertFinite("silent vocal",
            Engine.renderVocalStem(p2, mapOf("ghost.wav" to FloatArray(96000))))
        assertFinite("empty project", Engine.renderProject(Project(), emptyMap()))
        assertFinite("empty vocal stem", Engine.renderVocalStem(Project(), emptyMap()))
        // Reversed / zero / negative ranges change nothing.
        val before = ProjectIO.save(p2)
        assertFalse(VocalClipEdit.copyPart(p2, 0, 16.0, 8.0).ok)
        assertFalse(VocalClipEdit.deletePart(p2, 0, -8.0, 8.0, false).ok)
        assertFalse(VocalClipEdit.isolatePart(p2, 0, 8.0, 8.0).ok)
        assertEquals(before, ProjectIO.save(p2))
        invariants(p2, "edges")
    }
}
