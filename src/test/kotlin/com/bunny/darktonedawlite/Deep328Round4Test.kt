package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Deep 3.28 hunt, round 4: fresh angles — vocal grid rows,
 * scroll/folder/panel/record-mode logic, MIDI export->import
 * roundtrip, pattern loop + stem-by-index bounds, held-tone
 * bend audible, undo guard + mix capture caps, synth song
 * encode/decode, grid selection with vocals.
 */
class Deep328Round4Test {

    private fun voice(seconds: Double, hz: Double = 220.0): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) {
            val t = i / 48000.0
            out[i] = (sin(2 * PI * hz * t) * 0.3).toFloat()
        }
        return out
    }

    private fun finite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    private fun song(): Project {
        val p = Project(); p.bpm = 120.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        fun ch(inst: InstrumentId) = pat.channels.first { it.instrument == inst }
        for (s in 0..60 step 4) ch(InstrumentId.KICK).notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        for (s in 0..56 step 8) ch(InstrumentId.LEAD).notes.add(NoteEvent(s.toDouble(), 6.0, 72, 0.8f))
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(0, 4))
        return p
    }

    @Test fun vocalGridRowsOps() {
        val p = song()
        val rowsBefore = p.vocalTracks.size
        VocalGridRows.ensure(p); VocalGridRows.ensure(p)
        assertEquals(rowsBefore, p.vocalTracks.size)
        val added = VocalGridRows.addRow(p, "Harmony")
        assertTrue(added >= 0)
        val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0
        vc.trackId = p.vocalTracks[0].id
        p.vocalClips.add(vc)
        val dup = VocalGridRows.duplicateRow(p, 0)
        assertTrue(dup >= 0)
        assertFalse(VocalGridRows.removeRow(p, 9999))
        assertFalse(VocalGridRows.removeRow(p, -1))
        assertTrue(VocalGridRows.renameRow(p, 0, "Lead Vox"))
        assertFalse(VocalGridRows.renameRow(p, 9999, "x"))
        assertTrue(VocalGridRows.blocksOn(p, 0).isNotEmpty())
        assertTrue(VocalGridRows.blocksOn(p, 9999).isEmpty())
        // Move/copy block extremes refuse or clamp, never crash.
        VocalGridRows.moveBlock(p, vc, 9999, 0.0)
        VocalGridRows.moveBlock(p, vc, 0, 1e12)
        VocalGridRows.copyBlock(p, vc, -5, -100.0)
        assertTrue(VocalGridRows.secondsPerStep(Double.NaN).isFinite())
        assertTrue(VocalGridRows.durationStepsFor(Int.MAX_VALUE, Double.NaN).isFinite())
        assertTrue(VocalGridRows.durationStepsFor(-5, 1e9).isFinite())
        VocalGridRows.ensureDuration(vc, Int.MAX_VALUE, Double.NaN, Double.NaN)
        assertTrue(vc.durationSteps.isFinite())
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        finite("rows render", Engine.renderProject(p,
            mapOf("v.wav" to voice(4.0))))
    }

    @Test fun scrollFolderPanelRecordModeLogic() {
        val scroll = ScrollMemory()
        scroll.save("grid", 100, 200)
        assertEquals(100, scroll.restore("grid").x)
        scroll.save("grid", Int.MAX_VALUE, Int.MIN_VALUE)
        val pos = scroll.restore("grid").clamped(500, 500)
        assertTrue(pos.x in 0..500 && pos.y in 0..500)
        assertFalse(scroll.has("nope"))
        scroll.forget("grid")
        assertFalse(scroll.has("grid"))
        val snap = scroll.snapshot()
        scroll.restoreSnapshot(snap)
        // Folder prefs corrupt decode.
        for (bad in listOf("", "garbage", "===", "\n\n\n", "x".repeat(10000))) {
            val prefs = FolderPrefs.decode(bad)
            assertNotNull(prefs)
            FolderPrefs.encode(prefs)
        }
        var prefs = FolderPrefs()
        prefs = prefs.withChosen(FolderKind.PROJECT, "/tmp/music")
        assertEquals("/tmp/music", prefs.chosenFolder(FolderKind.PROJECT))
        prefs = prefs.withRecentFile(FolderKind.PROJECT, "/tmp/music/a.json")
        assertEquals(prefs, FolderPrefs.decode(FolderPrefs.encode(prefs)))
        // Panel toggle + descriptions for every preset.
        assertEquals(5, GridVocalPanel.toggle(null, 5))
        assertNull(GridVocalPanel.toggle(5, 5))
        for (preset in VocalPreset.values())
            assertTrue(GridVocalPanel.presetDescription(preset).isNotBlank())
        // Record modes plan extremes.
        for (mode in VocalRecordMode.values()) {
            val plan = VocalRecordModes.plan(mode, true, true)
            assertNotNull(plan)
        }
    }

    @Test fun midiExportImportRoundtrip() {
        val p = song()
        val bytes = MidiExport.exportSong(p)
        assertTrue(bytes.size > 14)
        assertEquals(ImportKind.MIDI, ImportDetect.detect(bytes, "song.mid"))
        val info = MidiExport.readInfo(bytes)
        assertNotNull(info)
        val result = MidiImport.parse(bytes)
        assertTrue(result.tracks.isNotEmpty())
        assertTrue(result.durationSteps > 0)
        val p2 = Project(); VocalGridRows.ensure(p2)
        val mapping = result.tracks.associate { it.index to InstrumentId.LEAD }
        val msg = MidiImport.applyToProject(p2, result, mapping)
        assertTrue(msg.isNotBlank())
        finite("midi roundtrip render", Engine.renderProject(p2, emptyMap()))
        // Corrupt MIDI bytes refuse plainly.
        for (bad in listOf(ByteArray(0), "MThd".toByteArray(),
            ByteArray(100) { 0x7F }, bytes.copyOf(20))) {
            try {
                MidiImport.parse(bad)
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.isNotBlank())
            }
        }
    }

    @Test fun patternLoopAndStemIndexBounds() {
        val p = song()
        for (bars in listOf(1, 4, 16)) {
            val loop = Engine.renderPatternLoop(p, 0, bars, emptyMap())
            finite("loop $bars", loop)
            assertTrue(loop.isNotEmpty())
        }
        finite("loop bad pattern", Engine.renderPatternLoop(p, 9999, 4, emptyMap()))
        finite("loop neg bars", Engine.renderPatternLoop(p, 0, -5, emptyMap()))
        finite("stem idx 0", Engine.renderStemByIndex(p, 0, emptyMap()))
        finite("stem idx huge", Engine.renderStemByIndex(p, 99999, emptyMap()))
        finite("stem idx neg", Engine.renderStemByIndex(p, -1, emptyMap()))
        finite("clip stem", Engine.renderClipStem(p, emptyMap()))
        finite("track stem missing", Engine.renderVocalTrackStem(p, 99999, emptyMap()))
    }

    @Test fun heldToneBendAudibleAndFinite() {
        val p = song()
        val pat = p.patterns[0]
        val lead = pat.channels.first { it.instrument == InstrumentId.LEAD }
        lead.notes.clear()
        val note = NoteEvent(0.0, 32.0, 69, 0.9f)
        note.heldTone = HeldToneSpec(
            enabled = true, synthSound = "",
            startSemitones = -12.0, endSemitones = 12.0,
            shape = HeldBendShape.STRAIGHT, amountSemitones = 0.0,
            attackSec = 0.05, releaseSec = 0.4, sustainLevel = 0.9f,
            glideSec = 0.1)
        lead.notes.add(note)
        val bent = Engine.renderProject(p, emptyMap())
        finite("held bent", bent)
        assertTrue(peakOf(bent) > 0.01f)
        // Corrupt held spec stays finite.
        note.heldTone = HeldToneSpec(
            enabled = true, synthSound = "",
            startSemitones = Double.NaN, endSemitones = 1e9,
            shape = HeldBendShape.STRAIGHT, amountSemitones = Double.NaN,
            attackSec = Double.NaN, releaseSec = -5.0,
            sustainLevel = Float.NaN, glideSec = Double.NaN)
        finite("held corrupt", Engine.renderProject(p, emptyMap()))
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
    }

    @Test fun undoGuardAndMixCaptureCaps() {
        val stack = java.util.ArrayDeque<String>()
        repeat(200) { stack.addFirst("snapshot-$it-" + "x".repeat(1000)) }
        UndoGuard.trim(stack)
        assertTrue(stack.size <= UndoGuard.MAX_COUNT)
        assertTrue(UndoGuard.totalChars(stack) <= UndoGuard.MAX_CHARS ||
            stack.size <= UndoGuard.KEEP_AT_LEAST)
        // Huge single snapshots: keep at least the newest.
        val big = java.util.ArrayDeque<String>()
        repeat(5) { big.addFirst("y".repeat(20 * 1024 * 1024)) }
        UndoGuard.trim(big)
        assertTrue(big.size >= UndoGuard.KEEP_AT_LEAST)
        // Mix capture cap.
        val cap = MixCapture(48000, 4800)
        cap.start()
        var guard = 0
        while (cap.addBlock(ShortArray(2048) { 1000 }) && guard++ < 100) { }
        assertTrue(cap.frames <= 4800)
        val out = cap.stopToStereoFloat()
        finite("mix capture", out)
        assertTrue(out.size <= 9600)
        val cap2 = MixCapture(-5, -100)
        cap2.start()
        assertFalse(cap2.addBlock(ShortArray(100)))
        finite("mix capture bad", cap2.stopToStereoFloat())
    }

    @Test fun synthSongEncodeDecodeAndGridSelectionVocals() {
        val patch = SynthPresets.ALL[10]
        val synthSong = SynthSong("Test Song", patch.copy(),
            mutableListOf(SynthNote(48, 0.0, 8.0), SynthNote(72, 8.0, 8.0),
                SynthNote(9999, Double.NaN, -5.0)),
            140.0, 32, 0.8f, true, null, false)
        val encoded = SynthIO.encodeSongs(listOf(synthSong))
        val decoded = SynthIO.decodeSongs(encoded)
        assertTrue(decoded.isNotEmpty())
        finite("synth song render", DesktopSynth.renderSong(decoded[0], 140.0))
        for (bad in listOf("", "garbage", "song|", "||||", "x".repeat(5000))) {
            try {
                for (s in SynthIO.decodeSongs(bad)) {
                    finite("bad synth song", DesktopSynth.renderSong(s, Double.NaN))
                }
            } catch (e: Exception) {
                assertTrue(e is IllegalArgumentException || e is NumberFormatException)
            }
        }
        // Grid selection capturing music + vocal rows, paste elsewhere.
        val p = song()
        val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        val musicRows = p.patterns[0].channels.size
        val rect = GridSelectionRect(0, musicRows, 0, 63)
        val clip = GridSelection.capture(p, 0, musicRows, rect)
        assertFalse(clip.isEmpty)
        val paste = GridSelection.paste(p, 0, musicRows, clip, 0, 64)
        assertTrue(paste.message, paste.success)
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        finite("selection render", Engine.renderProject(p,
            mapOf("v.wav" to voice(8.0))))
    }
}
