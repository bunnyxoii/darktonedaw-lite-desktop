package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Deep 3.28 hunt, round 1 (Dec 19 2026): full songs with lots going
 * on, stems in the right windows, save/load exact, Undo snapshots,
 * plus corrupt/NaN/huge/reversed inputs the earlier rounds did not
 * aim at (JSON parser depth/trailing junk, WAV chunk lies, synth
 * text escaping, typed bar numbers, song-length overflow).
 */
class Deep328Round1Test {

    private fun voice(seconds: Double, hz: Double = 196.0): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) {
            val t = i / 48000.0
            val f = hz * (1.0 + 0.25 * ((t * 2).toInt() % 4) / 3.0)
            out[i] = (sin(2 * PI * f * t) * 0.32 +
                sin(2 * PI * f * 2 * t) * 0.11).toFloat()
        }
        return out
    }

    private fun rms(a: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * 48000).toInt() * 2
        val to = minOf(a.size, (toSec * 48000).toInt() * 2)
        if (to <= from) return 0.0
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from))
    }

    private fun finite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    private fun sounds(name: String, a: FloatArray, from: Double, to: Double) {
        finite(name, a)
        assertTrue("$name silent $from-$to rms=${rms(a, from, to)}",
            rms(a, from, to) > 0.003)
    }

    private fun quiet(name: String, a: FloatArray, from: Double, to: Double) {
        finite(name, a)
        assertTrue("$name should be quiet $from-$to rms=${rms(a, from, to)}",
            rms(a, from, to) < 0.0015)
    }

    // ---------- full song, everything at once ----------

    @Test fun witchHouseFullSongEverythingStemsWindowsUndoExact() {
        val p = Project(); p.name = "Deep \"Witch\" \\ House\n🦇"; p.bpm = 120.0
        p.swing = 0.06f; p.humanize = 0.04f; p.masterVolume = 0.9f
        p.delayBeats = 0.75; p.delayFeedback = 0.4f; p.reverbRoom = 0.9f
        p.chorusLevel = 0.5f; p.sections.add(SectionLabel(0, "Intro"))
        p.sections.add(SectionLabel(4, "Chorus 🦇"))
        p.busLevels["Drums"] = 0.8f; p.busLevels["Vocals"] = 1.1f
        VocalGridRows.ensure(p)
        val undo = java.util.ArrayDeque<String>()
        fun snap() { undo.addLast(ProjectIO.save(p)); UndoGuard.trim(undo) }

        // Verse (bars 0-1 in pattern, placed twice) + chorus pattern.
        val verse = p.patterns[0]; verse.name = "Verse"; verse.lengthSteps = 32
        fun ch(pat: Pattern, inst: InstrumentId) =
            pat.channels.first { it.instrument == inst }
        for (s in 0..28 step 4) ch(verse, InstrumentId.KICK)
            .notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        for (s in listOf(4, 12, 20, 28)) ch(verse, InstrumentId.SNARE)
            .notes.add(NoteEvent(s.toDouble(), 1.0, 38, 0.9f))
        for (s in 2..30 step 4) ch(verse, InstrumentId.HAT)
            .notes.add(NoteEvent(s.toDouble(), 0.5, 42, 0.5f))
        val bass = ch(verse, InstrumentId.BASS)
        bass.bus = "Bass"; bass.eqLow = 0.3f; bass.compAmount = 0.4f
        for ((s, m) in listOf(0 to 38, 8 to 38, 16 to 41, 24 to 43))
            bass.notes.add(NoteEvent(s.toDouble(), 7.0, m, 0.95f))
        val pad = ch(verse, InstrumentId.PAD)
        pad.reverbSend = 0.65f; pad.chorusSend = 0.4f
        for (m in listOf(62, 65, 69))
            pad.notes.add(NoteEvent(0.0, 32.0, m, 0.7f))
        val held = NoteEvent(0.0, 32.0, 50, 0.8f)
        held.heldTone = HeldTone.preset("Witch House Drone")!!.spec
        ch(verse, InstrumentId.LEAD).notes.add(held)
        val leadNote = NoteEvent(8.0, 4.0, 74, 0.85f)
        leadNote.blockPitch = 3.0; leadNote.blockTone = 0.4f
        leadNote.blockDistortion = 0.5f; leadNote.blockPan = -0.3f
        leadNote.blockLength = 1.5
        ch(verse, InstrumentId.LEAD).notes.add(leadNote)

        val chorus = verse.copy("Chorus"); p.patterns.add(chorus)
        StudioTools.chordStamp(chorus,
            chorus.channels.indexOfFirst { it.instrument == InstrumentId.PAD },
            0, 58, listOf(0, 3, 7, 12))
        StudioTools.arpeggiate(chorus,
            chorus.channels.indexOfFirst { it.instrument == InstrumentId.PLUCK },
            listOf(70, 73, 77, 82), "Up-Down", 1.0, 1)
        StudioTools.velocityPaint(chorus,
            chorus.channels.indexOfFirst { it.instrument == InstrumentId.HAT },
            0, 31, 0.3f, 0.9f)
        StudioTools.applyGroove(chorus, 0.1f, 0.05f, 7)
        // Blocks: verse, verse, gap bar, chorus, chorus = 9 bars at
        // 120 BPM (2 s/bar) = 18 s + 2 s tail.
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(0, 2))
        p.blocks.add(Block(1, 5)); p.blocks.add(Block(1, 7))
        p.automation.add(AutomationLane(
            verse.channels.indexOfFirst { it.instrument == InstrumentId.BASS },
            "volume", mutableListOf(AutoPoint(0.0, 0.4f),
                AutoPoint(64.0, 1.0f), AutoPoint(128.0, 0.7f))))

        // Vocals: lead on row 0 over chorus, harmony row 1, ad-lib row 2.
        val lead = VocalClip("lead.wav", 5, VocalPreset.CLASSIC_HELLEKTRO)
        lead.durationSteps = 64.0
        p.vocalClips.add(lead)
        val harm = VocalClip("harm.wav", 5, VocalPreset.CHOIR)
        harm.durationSteps = 64.0; harm.trackId = p.vocalTracks[1].id
        p.vocalClips.add(harm)
        val adlib = VocalClip("adlib.wav", 1, VocalPreset.ROBOT)
        adlib.durationSteps = 16.0; adlib.trackId = p.vocalTracks[2].id
        p.vocalClips.add(adlib)
        VocalStack.addPreset(p.vocalTracks[0], VocalPreset.GOTH_CATHEDRAL)
        // Audio clip in the gap bar (bar 4 = 8-10 s).
        val clip = AudioClip("loop.wav", "Loop", 4, 0.0, 0.0, -1.0, 2,
            0.8f, 0.2f, 0.0, 1.0, false, VocalPreset.CLEAN,
            VocalChain.paramsFor(VocalPreset.CLEAN), 0.2f, 0.3f, 0f, 1.0)
        p.audioClips.add(clip)
        // Synth song together.
        val song = SynthSong("Deep Synth",
            SynthPresets.byName("Factory Reese Bass"),
            mutableListOf(SynthNote(38, 0.0, 8.0), SynthNote(41, 8.0, 8.0),
                SynthNote(43, 16.0, 8.0), SynthNote(38, 24.0, 8.0)),
            120.0, 32, 0.7f, true, DesktopSynth.layeredPresets()[0].copy(), true)
        p.synthData = SynthIO.encodeSongs(listOf(song))
        val mine = SynthPresets.byName("Glass Lead").copy()
        mine.name = "Mine \\s \\e \\n = ; 🦇"; mine.category = "My Sounds"
        p.synthUserData = SynthIO.encodePatches(listOf(mine))

        snap()
        // Heavy edits: selection copy/paste, clip split/copy/paste,
        // match, pitcher preset, row add/duplicate/remove.
        val musicRows = verse.channels.size
        val cb = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(0, musicRows + 2, 0, 15))
        assertTrue(cb.blockCount > 10)
        val paste = GridSelection.paste(p, 1, musicRows, cb, 0, 16)
        assertTrue(paste.message, paste.success)
        val split = VocalClipEdit.splitAt(p, lead, 96.0)
        assertTrue(split.message, split.ok)
        val part = VocalClipEdit.copyPart(p, 0, 80.0, 96.0)
        assertTrue(part.message, part.ok)
        val over = VocalClipEdit.pasteOverlay(p, 0, part.clipboard!!, 32.0)
        assertTrue(over.message, over.ok)
        val match = VocalMusicMatch.apply(p, p.vocalTracks[0], mapOf(
            "lead.wav" to voice(8.0), "harm.wav" to voice(8.0, 294.0),
            "adlib.wav" to voice(2.0, 147.0)))
        assertTrue(match.message, match.message.isNotBlank())
        p.vocalTracks[2].preset = VocalPreset.VOICE_PITCHER_FEMININE
        p.vocalTracks[2].params =
            VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE)
        val added = Rows.addRow(p, InstrumentId.HK_AGGRO_LEAD)
        assertTrue(added >= musicRows)
        val dup = Rows.duplicateRow(p, added)
        assertTrue(dup > added)
        assertTrue(Rows.removeRow(p, dup))
        snap()

        // Save/load exact, twice.
        val saved = ProjectIO.save(p)
        val back = ProjectIO.load(saved)
        assertEquals(saved, ProjectIO.save(back))
        assertEquals(saved, ProjectIO.save(ProjectIO.load(ProjectIO.save(back))))
        assertEquals("Mine \\s \\e \\n = ; 🦇",
            SynthIO.decodePatches(back.synthUserData)[0].name)

        val vocalAudio = mapOf("lead.wav" to voice(8.0),
            "harm.wav" to voice(8.0, 294.0), "adlib.wav" to voice(2.0, 147.0))
        val loopStereo = FloatArray(48000 * 2) { i ->
            (sin(2 * PI * 110.0 * (i / 2) / 48000.0) * 0.4).toFloat() }
        val clipAudio = mapOf("loop.wav" to loopStereo)
        val mix = Engine.renderProject(back, vocalAudio, clipAudio)
        assertEquals("mix length bars=${back.songLengthBars()}",
            (back.songLengthBars() * 2 + 2) * 48000 * 2, mix.size)
        sounds("mix intro", mix, 0.1, 3.5)
        sounds("mix gap clip", mix, 8.2, 9.8)
        sounds("mix chorus", mix, 10.2, 17.5)
        assertTrue("mix peak ${peakOf(mix)}", peakOf(mix) <= 1.05f)
        val dc = mix.average()
        assertTrue("mix DC $dc", abs(dc) < 0.02)

        val vocalStem = Engine.renderVocalStem(back, vocalAudio, clipAudio)
        assertEquals(mix.size, vocalStem.size)
        sounds("vocal stem chorus", vocalStem, 10.2, 15.0)
        val musicStem = Engine.renderMusicStem(back, vocalAudio, clipAudio)
        assertEquals(mix.size, musicStem.size)
        sounds("music stem intro", musicStem, 0.1, 3.5)
        val kickStem = Engine.renderStem(back, InstrumentId.KICK,
            vocalAudio, clipAudio)
        sounds("kick stem", kickStem, 0.05, 1.0)
        val clipStem = Engine.renderClipStem(back, vocalAudio, clipAudio)
        quiet("clip stem before gap", clipStem, 0.1, 7.5)
        sounds("clip stem gap", clipStem, 8.2, 9.8)
        val synthStem = Engine.renderSynthStem(back)
        sounds("synth stem", synthStem, 0.1, 3.0)
        val trackStem = Engine.renderVocalTrackStem(back,
            back.vocalTracks[1].id, vocalAudio, clipAudio)
        sounds("harmony track stem", trackStem, 10.2, 15.0)

        // WAV + MIDI export roundtrips.
        val wav = WavIO.write(mix)
        val wavBack = WavIO.readStereo(wav)
        assertEquals(mix.size, wavBack.size)
        sounds("wav back", wavBack, 0.1, 3.5)
        val midi = MidiExport.exportSong(back)
        assertTrue(midi.size > 100)
        val midiBack = MidiImport.parse(midi)
        assertTrue("midi notes ${midiBack.tracks.sumOf { it.notes.size }}",
            midiBack.tracks.sumOf { it.notes.size } > 50)

        // Undo: restore pre-edit snapshot exactly, then re-apply.
        val restored = GridSelection.restore(undo.first())
        assertEquals(undo.first(), ProjectIO.save(restored))
        val restored2 = GridSelection.restore(undo.last())
        assertEquals(undo.last(), ProjectIO.save(restored2))
    }

    @Test fun longDenseSongStress() {
        // 32 bars at 200 BPM (1.2 s/bar), every row busy, 3 vocal
        // rows, synth together: export + stems finite, right length.
        val p = Project(); p.bpm = 200.0; p.name = "Dense"
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        val rng = kotlin.random.Random(42)
        for ((ci, channel) in pat.channels.withIndex()) {
            channel.volume = 0.5f; channel.reverbSend = 0.3f
            channel.delaySend = 0.2f; channel.chorusSend = 0.2f
            for (s in 0 until 64 step 2) {
                if ((s / 2 + ci) % 3 != 0)
                    channel.notes.add(NoteEvent(s.toDouble(), 1.5,
                        36 + rng.nextInt(48), 0.4f + rng.nextFloat() * 0.5f))
            }
        }
        // Extra rows past the core ten.
        for (inst in listOf(InstrumentId.HK_KICK, InstrumentId.HK_AGGRO_LEAD,
            InstrumentId.HK_HORROR_PAD, InstrumentId.HK_DARK_ARP)) {
            val row = Rows.addRow(p, inst)
            for (s in 0 until 64 step 4)
                pat.channels[row].notes.add(
                    NoteEvent(s.toDouble(), 3.0, 45 + (s % 12), 0.7f))
        }
        for (bar in 0 until 32 step 4) p.blocks.add(Block(0, bar))
        for (r in 0..2) {
            val c = VocalClip("v$r.wav", r * 8, VocalPreset.values()[r * 7])
            c.durationSteps = 128.0; c.trackId = p.vocalTracks[r].id
            p.vocalClips.add(c)
        }
        val song = SynthSong("Dense Synth", SynthPresets.byName("Dark Pad"),
            (0 until 16).map { SynthNote(50 + it % 12, it * 4.0, 4.0) }
                .toMutableList(), 200.0, 64, 0.6f, true, null, true)
        p.synthData = SynthIO.encodeSongs(listOf(song))
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        val audio = mapOf("v0.wav" to voice(9.6), "v1.wav" to voice(9.6, 262.0),
            "v2.wav" to voice(9.6, 330.0))
        val mix = Engine.renderProject(p, audio)
        assertEquals((32 * 1.2 + 2) * 48000 * 2, mix.size.toDouble(), 4.0)
        sounds("dense start", mix, 0.1, 5.0)
        sounds("dense middle", mix, 15.0, 20.0)
        sounds("dense end", mix, 35.0, 38.0)
        assertTrue("dense peak ${peakOf(mix)}", peakOf(mix) <= 1.1f)
        val stem = Engine.renderStemByIndex(p, 0, audio)
        assertEquals(mix.size, stem.size)
        sounds("dense kick stem", stem, 0.05, 3.0)
    }

    @Test fun emptyAndSilentSongsExportClean() {
        val p = Project(); p.bpm = 140.0
        VocalGridRows.ensure(p)
        val mix = Engine.renderProject(p)
        finite("empty mix", mix)
        assertTrue(mix.isNotEmpty())
        assertTrue("empty peak", peakOf(mix) < 0.001f)
        val stem = Engine.renderVocalStem(p)
        finite("empty vocal stem", stem)
        assertEquals(mix.size, stem.size)
        val loop = Engine.renderPatternLoop(p, 0, 2)
        finite("empty loop", loop)
        assertTrue(loop.isNotEmpty())
        // Pattern index past the end must not crash the loop export.
        val badLoop = Engine.renderPatternLoop(p, 99, 1)
        finite("bad pattern loop", badLoop)
        val negLoop = Engine.renderPatternLoop(p, -3, 1)
        finite("negative pattern loop", negLoop)
        // Zero/negative bars: empty or tiny, never a crash.
        finite("zero bars", Engine.renderPatternLoop(p, 0, 0))
        finite("negative bars", Engine.renderPatternLoop(p, 0, -5))
    }

    // ---------- corrupt / NaN / huge ----------

    @Test fun corruptJsonNeverCrashesWithError() {
        val bad = listOf("", " ", "{", "[", "null", "42", "\"x\"",
            "{\"name\":}", "{\"a\":1,}", "{'a':1}", "{\"a\":01x}",
            "{\"name\":\"\\u12\"}", "{\"name\":\"\\uzzzz\"}",
            "{\"name\":\"unterminated}", "{\"bpm\":-}",
            "{\"bpm\":1e999,\"patterns\":[]}",
            ProjectIO.save(Project()) + " GARBAGE",
            ProjectIO.save(Project()) + "{}")
        for (json in bad) {
            try {
                val p = ProjectIO.load(json)
                // If it loads, it must re-save and re-load cleanly.
                val again = ProjectIO.save(p)
                assertEquals(again, ProjectIO.save(ProjectIO.load(again)))
            } catch (e: IllegalArgumentException) {
                // plain refusal is fine
            }
            // Any other throwable (StackOverflow, IndexOutOfBounds,
            // NumberFormat is IllegalArgument) fails the test.
        }
        // Deep nesting: plain refusal, not a stack overflow crash.
        val deep = "{\"a\":".repeat(5000) + "1" + "}".repeat(5000)
        try {
            ProjectIO.load(deep)
            fail("deep JSON should be refused plainly")
        } catch (e: IllegalArgumentException) { }
        val deepArr = "[".repeat(5000) + "]".repeat(5000)
        try {
            ProjectIO.load(deepArr)
            fail("deep JSON array should be refused plainly")
        } catch (e: IllegalArgumentException) { }
    }

    @Test fun corruptNumbersInProjectFileSanitized() {
        val json = """{"version":3,"name":"Corrupt","bpm":1e999,
          "masterVolume":1e9,"swing":-5,"stepsPerBar":9999,
          "patterns":[{"name":"P","lengthSteps":1e9,"channels":[
            {"instrument":"BASS","volume":1e9,"pan":-99,
             "notes":[{"start":-50,"length":1e9,"midi":9999,"velocity":99},
                      {"start":1e999,"length":-3,"midi":-9,"velocity":-2}]}]}],
          "blocks":[{"pattern":99,"bar":99999},{"pattern":-1,"bar":-5}],
          "vocalTracks":[{"id":1,"name":"V","preset":"CLEAN","speed":99,
            "params":{"cluster":1e9,"grit":-1e9,"pitchShift":1e9,
                      "formantShift":-1e9,"distortionAmount":1e9,
                      "correctionStrength":1e9,"harmonizer":1e9,
                      "stutter":1e9,"vocoderAmount":1e9}}],
          "vocalClips":[{"file":"v.wav","bar":99999,"preset":"CLEAN",
            "durationSteps":1e9,"trimStart":1e9,"trimEnd":-5}],
          "audioClips":[{"file":"a.wav","bar":99999,"speed":1e9,
            "stretch":-9,"pitch":999,"duration":1e9,"loops":9999}],
          "userSoundPresets":[{"name":"U","instrument":"BASS",
            "drive":1e9,"cutoff":-1e9,"delaySend":1e9,
            "reverbSend":1e9,"chorusSend":1e9}],
          "automation":[{"channel":9999,"param":"volume",
            "points":[{"step":1e999,"value":1e9},{"step":-5,"value":-9}]}],
          "synthData":"SYNTHSONG1\nname=X\nbpm=NaN\nvolume=NaN\npatch=name=Y;cutoff=NaN;volume=Infinity;pan=NaN\nnote=60,NaN,NaN,NaN\nnote=999,1e9,1e9,99\nEND\n"}"""
        val p = ProjectIO.load(json)
        assertTrue(p.bpm.isFinite() && p.bpm in 30.0..300.0)
        assertTrue(p.songLengthBars() in 0..1024)
        val mix = Engine.renderProject(p,
            mapOf("v.wav" to voice(2.0)),
            mapOf("a.wav" to FloatArray(96000) { 0.2f }))
        finite("corrupt mix", mix)
        assertTrue("corrupt peak ${peakOf(mix)}", peakOf(mix) <= 1.5f)
        val saved = ProjectIO.save(p)
        assertFalse("saved NaN", saved.contains("NaN"))
        assertFalse("saved Infinity", saved.contains("Infinity"))
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        // User sound preset knobs sanitized too.
        val u = p.userSoundPresets[0]
        for (v in listOf(u.drive, u.cutoff, u.delaySend, u.reverbSend,
            u.chorusSend)) assertTrue("user preset knob $v", v in 0f..2f)
        // Vocal params sanitized to sane ranges.
        val prm = p.vocalTracks[0].params
        assertTrue(prm.cluster in -2f..2f)
        assertTrue(prm.pitchShift in -24.0..24.0)
        assertTrue(prm.formantShift in -24.0..24.0)
    }

    @Test fun inMemoryNaNHugeNeverPoisonsExportOrSave() {
        val p = Project(); p.bpm = Double.NaN; p.masterVolume = Float.NaN
        p.swing = Float.POSITIVE_INFINITY; p.humanize = Float.NaN
        p.delayFeedback = 5f; p.reverbRoom = Float.NaN
        p.chorusRateHz = Double.NaN; p.stepsPerBar = 0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 32
        val ch = pat.channels[0]
        ch.volume = Float.NaN; ch.pan = 99f; ch.drive = Float.NaN
        ch.notes.add(NoteEvent(Double.NaN, Double.NaN, 36, Float.NaN))
        ch.notes.add(NoteEvent(-100.0, -5.0, -50, -1f))
        ch.notes.add(NoteEvent(0.0, 4.0, 1000, 99f))
        ch.notes.add(NoteEvent(8.0, 1e9, 60, 0.9f))
        pat.channels[5].notes.add(NoteEvent(0.0, 16.0, 38, 0.9f))
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(99, 2))
        p.blocks.add(Block(0, Int.MAX_VALUE))
        val vc = VocalClip("v.wav", Int.MAX_VALUE, VocalPreset.CLEAN)
        vc.durationSteps = Double.NaN; vc.volume = Float.NaN
        p.vocalClips.add(vc)
        val ac = AudioClip("a.wav", "A", Int.MAX_VALUE)
        ac.speed = Double.NaN; ac.stretch = Double.POSITIVE_INFINITY
        ac.durationSec = Double.NaN; ac.loopCount = Int.MAX_VALUE
        p.audioClips.add(ac)
        assertTrue("song bars ${p.songLengthBars()}",
            p.songLengthBars() in 1..1024)
        assertTrue(ac.playLengthSec().isFinite())
        val mix = Engine.renderProject(p, mapOf("v.wav" to voice(1.0)),
            mapOf("a.wav" to FloatArray(96000) { 0.2f }))
        finite("nan mix", mix)
        assertTrue(mix.size <= (1024 * 16 * 24000 + 96000) * 2)
        val saved = ProjectIO.save(p)
        assertFalse(saved.contains("NaN"))
        assertFalse(saved.contains("Infinity"))
        val back = ProjectIO.load(saved)
        finite("nan reload mix", Engine.renderProject(back))
    }

    @Test fun songLengthOverflowCapsInsteadOfWrapping() {
        val p = Project(); p.bpm = 120.0
        p.blocks.add(Block(0, Int.MAX_VALUE))
        assertEquals(1024, p.songLengthBars())
        val q = Project()
        val vc = VocalClip("v.wav", Int.MAX_VALUE, VocalPreset.CLEAN)
        vc.durationSteps = 16.0
        q.vocalClips.add(vc)
        assertEquals(1024, q.songLengthBars())
        val pat = Pattern("Huge", Int.MAX_VALUE, Channel.defaultChannels())
        assertTrue("lengthBars ${pat.lengthBars}", pat.lengthBars > 1000)
        val lane = AutomationLane(0, "volume", mutableListOf(
            AutoPoint(Double.NaN, Float.NaN), AutoPoint(0.0, 0.5f),
            AutoPoint(16.0, 1.0f), AutoPoint(16.0, 0.25f)))
        val v = lane.valueAt(8.0)
        assertTrue("automation $v", v == null || v.isFinite())
        val v2 = lane.valueAt(Double.NaN)
        assertTrue("automation NaN step $v2", v2 == null || v2.isFinite())
    }

    @Test fun corruptWavPlainErrorsAndFiniteSamples() {
        fun wavWith(chunkSize: Int, format: Int = 1, bits: Int = 16,
                    rate: Int = 48000, channels: Int = 1,
                    data: ByteArray = ByteArray(200)): ByteArray {
            val out = ByteArray(44 + data.size)
            fun ascii(o: Int, s: String) {
                for (i in s.indices) out[o + i] = s[i].code.toByte() }
            fun intAt(o: Int, v: Int) {
                for (i in 0..3) out[o + i] = ((v shr (8 * i)) and 0xFF).toByte() }
            fun shortAt(o: Int, v: Int) {
                out[o] = (v and 0xFF).toByte()
                out[o + 1] = ((v shr 8) and 0xFF).toByte() }
            ascii(0, "RIFF"); intAt(4, 36 + data.size); ascii(8, "WAVE")
            ascii(12, "fmt "); intAt(16, 16); shortAt(20, format)
            shortAt(22, channels); intAt(24, rate)
            intAt(28, rate * channels * 2); shortAt(32, channels * 2)
            shortAt(34, bits); ascii(36, "data"); intAt(40, chunkSize)
            data.copyInto(out, 44)
            return out
        }
        // Negative / overflowing data chunk size: plain refusal.
        for (bad in listOf(wavWith(-100), wavWith(Int.MAX_VALUE),
            wavWith(200, rate = 0), wavWith(200, rate = -48000),
            wavWith(200, rate = Int.MAX_VALUE),
            wavWith(200, channels = 0), wavWith(200, channels = 99),
            wavWith(200, bits = 0), wavWith(200, bits = 12),
            ByteArray(0), ByteArray(43), ByteArray(100) { 7 })) {
            try {
                val d = WavIO.readFull(bad)
                finite("wav samples", d.samples)
                assertTrue("wav rate ${d.sampleRate}",
                    d.sampleRate in 4000..384000)
            } catch (e: IllegalArgumentException) { }
        }
        // Float WAV carrying NaN/Inf/huge: samples come back finite.
        val floatData = ByteArray(16)
        val vals = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY,
            -Float.POSITIVE_INFINITY, 1e30f)
        for ((i, v) in vals.withIndex()) {
            val bits = v.toRawBits()
            for (b in 0..3) floatData[i * 4 + b] =
                ((bits shr (8 * b)) and 0xFF).toByte()
        }
        val d = WavIO.readFull(wavWith(16, format = 3, bits = 32,
            data = floatData))
        finite("float wav", d.samples)
        for (s in d.samples) assertTrue(abs(s) <= 1.5f)
        // Decode path agrees and stays finite.
        finite("decode float wav",
            AudioTools.decodeWavToStereo48k(
                wavWith(16, format = 3, bits = 32, data = floatData)
                    .let { // pad to >0.01 s so the clip check passes
                        val big = ByteArray(44 + 4800 * 4)
                        it.copyInto(big, 0, 0, 44)
                        floatData.copyInto(big, 44)
                        big[40] = (4800 * 4 and 0xFF).toByte()
                        big[41] = ((4800 * 4 shr 8) and 0xFF).toByte()
                        big[42] = ((4800 * 4 shr 16) and 0xFF).toByte()
                        big
                    }))
        // Writing NaN/Inf samples produces a readable finite WAV.
        val written = WavIO.write(floatArrayOf(Float.NaN,
            Float.POSITIVE_INFINITY, -Float.POSITIVE_INFINITY, 5f, -5f, 0.5f))
        finite("written wav", WavIO.readStereo(written))
    }

    @Test fun resampleAndClipRenderEdgeInputs() {
        val mono = voice(0.5)
        for ((ch, from, to) in listOf(
            Triple(1, 48000, 0), Triple(1, 48000, -48000),
            Triple(3, 48000, 48000), Triple(0, 48000, 24000),
            Triple(1, 0, 48000), Triple(1, -1, 48000),
            Triple(2, 48000, Int.MAX_VALUE))) {
            try {
                val out = AudioTools.resample(mono, ch, from, to)
                finite("resample $ch $from->$to", out)
                assertTrue(out.size < 48000 * 20)
            } catch (e: IllegalArgumentException) { }
        }
        try {
            finite("toStereo 3ch", AudioTools.toStereo48k(mono, 3, 48000))
            fail("3 channels should refuse plainly")
        } catch (e: IllegalArgumentException) { }
        // renderClip with NaN/huge/reversed trims and settings.
        val stereo = FloatArray(96000) { i ->
            (sin(2 * PI * 220.0 * (i / 2) / 48000.0) * 0.4).toFloat() }
        for (mutate in listOf<(AudioClip) -> Unit>(
            { it.trimStartSec = Double.NaN },
            { it.trimStartSec = 5.0; it.trimEndSec = 1.0 },
            { it.trimStartSec = -10.0; it.trimEndSec = 1e9 },
            { it.speed = Double.NaN; it.stretch = Double.NaN },
            { it.speed = 0.0; it.stretch = 0.0; it.pitchSemitones = Double.NaN },
            { it.fadeInSec = Double.NaN; it.fadeOutSec = 1e9 },
            { it.reversed = true; it.loopCount = 3 },
            { it.useVocalPreset = true; it.preset = VocalPreset.ROBOT }
        )) {
            val clip = AudioClip("a.wav", "A", 0, 0.0, 0.0, -1.0, 1,
                0.9f, 0f, 0.0, 1.0, false, VocalPreset.CLEAN,
                VocalChain.paramsFor(VocalPreset.CLEAN), 0f, 0f, 0f, 1.0)
            mutate(clip)
            val out = AudioTools.renderClip(clip, stereo, 120.0)
            finite("renderClip", out)
            assertTrue("renderClip size ${out.size}", out.size in 2..96000 * 8)
        }
        // NaN samples inside the source never poison the render.
        val poisoned = stereo.copyOf()
        poisoned[100] = Float.NaN; poisoned[200] = Float.POSITIVE_INFINITY
        val clip = AudioClip("a.wav", "A")
        finite("renderClip poisoned",
            AudioTools.renderClip(clip, poisoned, 120.0))
    }

    @Test fun synthTextEscapingAndCorruptPatch() {
        val names = listOf("plain", "a\\sb", "a\\eb", "a\\nb", "a\\\\b",
            "semi;colon", "eq=ual", "new\nline", "trailing\\",
            "\\s\\e\\n\\\\", "🦇 \\s mix; = \n end")
        for (name in names) {
            val patch = SynthPresets.byName("Glass Lead").copy()
            patch.name = name; patch.category = name
            val back = SynthIO.decodePatch(SynthIO.encodePatch(patch))
            assertEquals("patch name <$name>", name, back.name)
            assertEquals("patch category <$name>", name, back.category)
            val song = SynthSong(name, patch.copy(),
                mutableListOf(SynthNote(60, 0.0, 4.0)), 120.0, 32)
            val songs = SynthIO.decodeSongs(SynthIO.encodeSongs(listOf(song)))
            assertEquals(1, songs.size)
            assertEquals("song name <$name>", name, songs[0].name)
            assertEquals("song patch name <$name>", name, songs[0].patch.name)
        }
        // Corrupt patch numbers: every knob finite and in range,
        // render finite and not silent-by-NaN.
        val corrupt = SynthIO.decodePatch(
            "name=X;cutoff=NaN;volume=Infinity;pan=NaN;attack=NaN;" +
            "decay=-Infinity;sustain=NaN;release=NaN;oscMix=NaN;" +
            "pulseWidth=NaN;sub=NaN;noise=NaN;fm=NaN;unison=9999;" +
            "octave=999;glide=NaN;resonance=NaN;filterEnv=NaN;" +
            "keyTrack=NaN;lfoRate=NaN;lfoDepth=NaN;distortion=NaN;" +
            "chorus=NaN;delay=NaN;reverb=NaN;arpRate=NaN;transpose=999;" +
            "touch=NaN;osc2Detune=NaN;unisonDetune=NaN")
        val song = SynthSong("C", corrupt,
            mutableListOf(SynthNote(60, 0.0, 8.0)), 120.0, 32)
        val audio = DesktopSynth.renderSong(song, 120.0)
        finite("corrupt synth", audio)
        assertTrue("corrupt synth peak", peakOf(audio) > 0.005f)
        // Corrupt song text.
        val songs = SynthIO.decodeSongs(
            "SYNTHSONG1\nname=X\nbpm=NaN\nvolume=NaN\nlengthSteps=999999\n" +
            "layeredname=L\nlayer=true,NaN,NaN,999,-99,9999\n" +
            "note=60,NaN,NaN,NaN\nnote=-5,-100,-100,-5\n" +
            "note=999,1e9,1e9,99\nEND\n")
        assertEquals(1, songs.size)
        finite("corrupt synth song", DesktopSynth.renderSong(songs[0], 120.0))
        assertTrue(songs[0].bpm.isFinite())
        assertTrue(songs[0].volume.isFinite())
        for (n in songs[0].notes) {
            assertTrue(n.startStep.isFinite() && n.startStep >= 0)
            assertTrue(n.lengthSteps.isFinite() && n.lengthSteps > 0)
            assertTrue(n.velocity.isFinite())
        }
    }

    @Test fun touchManualHugeAndReversedNumbers() {
        // Typed bar numbers huge enough to overflow Int maths must
        // clamp to the end of the grid, not wrap to the start.
        val r = TouchSelect.manualByBars("99999999", "100000000",
            "", "", 13, 64, 16)
        assertNull(r.problem)
        assertEquals(63, r.selection!!.stepEnd)
        assertEquals(63, r.selection!!.stepStart)
        val r2 = TouchSelect.manualByBars("100000000", "99999999",
            "99999999", "1", 13, 64, 16)
        assertNull(r2.problem)
        assertEquals(63, r2.selection!!.stepEnd)
        assertEquals(0, r2.selection!!.rowStart)
        assertEquals(12, r2.selection!!.rowEnd)
        val r3 = TouchSelect.manualBySquares("-99999999", "99999999",
            "", "", 13, 64)
        assertNull(r3.problem)
        assertEquals(0, r3.selection!!.stepStart)
        assertEquals(63, r3.selection!!.stepEnd)
        // NaN finger positions never select a random cell / scroll.
        assertEquals(0, TouchSelect.edgeScroll(Float.NaN, Float.NaN,
            0f, 0f, 800f, 600f, 48f, 24f).dx)
        val cell = TouchSelect.cellClamped(Float.NaN, Float.NaN,
            40f, 40f, 20f, 64, 13)
        assertTrue("NaN cell $cell", cell == null ||
            (cell.first in 0..12 && cell.second in 0..63))
        val pan = TouchSelect.panTarget(100, 100, 0f, 0f,
            Float.POSITIVE_INFINITY, Float.NaN, 500, 500)
        assertTrue(pan.first in 0..500 && pan.second in 0..500)
    }

    @Test fun gridSelectionHugeRepeatAndTargetRefused() {
        val p = Project(); VocalGridRows.ensure(p)
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        val cb = GridSelection.capture(p, 0, 10,
            GridSelectionRect(0, 0, 0, 15))
        assertEquals(1, cb.blockCount)
        val before = ProjectIO.save(p)
        for ((targetStep, repeat) in listOf(
            Int.MAX_VALUE to 1, 0 to Int.MAX_VALUE, 16 to 100000,
            -1 to 1, 0 to 0, 0 to -3)) {
            val res = GridSelection.paste(p, 0, 10, cb, 0, targetStep, repeat)
            assertFalse("paste step=$targetStep repeat=$repeat: ${res.message}",
                res.success)
            assertEquals("paste changed song", before, ProjectIO.save(p))
        }
        // A sane repeat still works.
        val ok = GridSelection.paste(p, 0, 10, cb, 0, 16, 4)
        assertTrue(ok.message, ok.success)
        assertEquals(4, ok.notesPasted)
    }

    @Test fun folderPrefsAndSafeNamesEdge() {
        val weird = listOf("/music/My Songs = ; \\s", "C:\\Users\\Bunny\\Songs",
            "/home/bunny/🦇 songs\nnewline", "relative/path", "/")
        for (path in weird) {
            val prefs = FolderPrefs().withChosen(FolderKind.SONG, path)
                .withRecentFile(FolderKind.SONG, "$path/Song.json")
            val back = FolderPrefs.decode(FolderPrefs.encode(prefs))
            assertEquals(path, back.chosen[FolderKind.SONG])
        }
        assertEquals("My Song.json", FolderPrefs.safeFileName("", "json"))
        assertEquals("My Song.json", FolderPrefs.safeFileName("...", "json"))
        assertEquals("a b.json", FolderPrefs.safeFileName("a/b", "json"))
        assertEquals("a b.json", FolderPrefs.safeFileName("a\\b", ".json"))
        val long = FolderPrefs.safeFileName("x".repeat(500), "json")
        assertTrue("safe name length ${long.length}", long.length <= 255)
        assertFalse(long.contains("/"))
        assertFalse(long.contains("\\"))
    }

    @Test fun allVocalPresetsAndPitchersFiniteAudible() {
        val input = voice(1.5, 220.0)
        for (preset in VocalPreset.values()) {
            val out = VocalChain.process(input, 48000, preset,
                VocalChain.paramsFor(preset), 140.0)
            finite("preset $preset", out)
            assertTrue("preset $preset silent peak=${peakOf(out)}",
                peakOf(out) > 0.01f)
            assertTrue("preset $preset peak ${peakOf(out)}",
                peakOf(out) <= 1.5f)
        }
        // Every knob at both extremes at once.
        for (hi in listOf(true, false)) {
            val prm = VocalParams()
            val f = if (hi) 1f else 0f
            prm.cluster = f; prm.grit = f; prm.metal = f; prm.space = f
            prm.monster = f; prm.words = f; prm.toneEq = if (hi) 1f else -1f
            prm.distortionAmount = f; prm.harmonizer = f; prm.flanger = f
            prm.phaser = f; prm.gateAmount = f; prm.deEss = f
            prm.telephone = f; prm.megaphone = f; prm.stutter = f
            prm.vocoderAmount = f; prm.breathiness = f
            prm.screamAmount = f; prm.compressionAmount = f
            prm.pitchShift = if (hi) 12.0 else -12.0
            prm.formantShift = if (hi) 12.0 else -12.0
            prm.reverse = hi; prm.normalize = hi
            val out = VocalChain.process(input, 48000,
                VocalPreset.CLASSIC_HELLEKTRO, prm, 140.0)
            finite("extreme params hi=$hi", out)
            assertTrue(peakOf(out) <= 1.5f)
        }
        // Silence and DC and clipped square in: finite out.
        for (src in listOf(FloatArray(48000), FloatArray(48000) { 0.5f },
            FloatArray(48000) { if (it % 100 < 50) 1f else -1f },
            FloatArray(48000) { Float.NaN })) {
            val out = VocalChain.process(src, 48000,
                VocalPreset.AGGROTECH_TERROR,
                VocalChain.paramsFor(VocalPreset.AGGROTECH_TERROR), 140.0)
            finite("vocal edge input", out)
        }
    }

    @Test fun midiExportCorruptNotesReimports() {
        val p = Project(); p.bpm = Double.NaN
        val ch = p.patterns[0].channels[0]
        ch.notes.add(NoteEvent(Double.NaN, Double.NaN, 36, Float.NaN))
        ch.notes.add(NoteEvent(-100.0, -5.0, -50, -1f))
        ch.notes.add(NoteEvent(0.0, 4.0, 1000, 99f))
        ch.notes.add(NoteEvent(1e9, 1e9, 60, 0.9f))
        ch.notes.add(NoteEvent(8.0, 4.0, 60, 0.9f))
        p.blocks.add(Block(0, 0))
        val bytes = MidiExport.exportSong(p)
        assertTrue(bytes.isNotEmpty())
        val back = MidiImport.parse(bytes)
        assertTrue(back.tracks.sumOf { it.notes.size } >= 1)
        for (t in back.tracks) for (n in t.notes) {
            assertTrue(n.midi in 0..127)
            assertTrue(n.startStep.isFinite() && n.startStep >= 0)
            assertTrue(n.lengthSteps.isFinite() && n.lengthSteps > 0)
        }
        // Corrupt MIDI bytes: plain refusal or empty, never a crash
        // type other than IllegalArgumentException.
        for (bad in listOf(ByteArray(0), ByteArray(100) { 7 },
            "MThd".toByteArray() + ByteArray(100) { -1 },
            bytes.copyOf(20), bytes.copyOf(bytes.size / 2))) {
            try {
                MidiImport.parse(bad)
            } catch (e: IllegalArgumentException) { }
        }
    }
}
