package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v2.4.3: full vocal panel on the grid (every adjustment/filters/
 * voice effect per vocal row), live audible changes with no Apply
 * or restart, easy drag-and-drop blocks (music, vocal, whole
 * highlight), and one-click per-sound effects from the grid —
 * combined with the old grid, copy/paste, vocal rows, the 260
 * synth sounds, MIDI export and Stop Vocals. Nothing old breaks,
 * the pattern only changes by hand.
 */
class GridVocalPanelTest {

    private fun voice(seconds: Double = 2.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    private fun song(bpm: Double = 120.0, steps: Int = 64): Project {
        val p = Project(
            bpm = bpm,
            patterns = mutableListOf(Pattern("P1", steps)),
            blocks = mutableListOf(Block(0, 0))
        )
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) { t.preset = VocalPreset.CLEAN; t.params = cleanParams() }
        return p
    }

    private fun clip(p: Project, row: Int, step: Double, dur: Double,
                     name: String = "vox.wav"): VocalClip {
        val c = VocalClip(name, 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = dur
        p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, row, step)
        return c
    }

    private fun rms(audio: FloatArray): Double {
        var sum = 0.0
        for (f in audio) sum += f.toDouble() * f
        return sqrt(sum / maxOf(1, audio.size))
    }

    private fun diffRms(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        val n = minOf(a.size, b.size)
        for (i in 0 until n) { val d = a[i] - b[i]; sum += d.toDouble() * d }
        return sqrt(sum / maxOf(1, n))
    }

    // ---------- drag-and-drop: music blocks ----------

    @Test
    fun dragMusicBlockToAnotherSquareKeepsTweaks() {
        val p = song()
        val note = NoteEvent(4.0, 2.0, 60, 0.8f)
        note.blockPitch = 3.0; note.blockTone = 0.5f; note.blockPan = -0.4f
        p.patterns[0].channels[0].notes.add(note)
        val r = GridDrag.moveMusicBlock(p, 0, 0, note, 0, 20)
        assertTrue(r.message, r.success)
        assertEquals(20.0, note.startStep, 0.0)
        assertTrue(note in p.patterns[0].channels[0].notes)
        assertEquals(3.0, note.blockPitch, 0.0)
        assertEquals(0.5f, note.blockTone)
        assertEquals(-0.4f, note.blockPan)
        assertEquals(60, note.midi)
    }

    @Test
    fun dragMusicBlockToAnotherMusicRow() {
        val p = song()
        val note = NoteEvent(0.0, 1.0, 36, 0.95f)
        p.patterns[0].channels[0].notes.add(note)
        val r = GridDrag.moveMusicBlock(p, 0, 0, note, 3, 8)
        assertTrue(r.message, r.success)
        assertTrue(note !in p.patterns[0].channels[0].notes)
        assertTrue(note in p.patterns[0].channels[3].notes)
        assertEquals(8.0, note.startStep, 0.0)
    }

    @Test
    fun dragMusicBlockOntoOccupiedSquareSwaps() {
        val p = song()
        val a = NoteEvent(0.0, 1.0, 36, 0.9f); a.blockPitch = 2.0
        val b = NoteEvent(8.0, 1.0, 38, 0.7f); b.blockTone = -0.6f
        p.patterns[0].channels[0].notes.add(a)
        p.patterns[0].channels[1].notes.add(b)
        val r = GridDrag.moveMusicBlock(p, 0, 0, a, 1, 8)
        assertTrue(r.message, r.success)
        // a landed on b's square/row, b took a's — nothing lost.
        assertTrue(a in p.patterns[0].channels[1].notes)
        assertEquals(8.0, a.startStep, 0.0)
        assertTrue(b in p.patterns[0].channels[0].notes)
        assertEquals(0.0, b.startStep, 0.0)
        assertEquals(2.0, a.blockPitch, 0.0)
        assertEquals(-0.6f, b.blockTone)
        assertEquals(2, p.patterns[0].channels.sumOf { it.notes.size })
    }

    @Test
    fun dragMusicBlockOntoVocalRowRefusedNoChange() {
        val p = song()
        val note = NoteEvent(4.0, 1.0, 36, 0.9f)
        p.patterns[0].channels[0].notes.add(note)
        val before = ProjectIO.save(p)
        val musicRows = p.patterns[0].channels.size
        val r = GridDrag.moveMusicBlock(p, 0, 0, note, musicRows, 4)
        assertFalse(r.success)
        assertTrue(r.message.contains("vocal row"))
        assertEquals(before, ProjectIO.save(p))
        // Off the start too.
        assertFalse(GridDrag.moveMusicBlock(p, 0, 0, note, 0, -1).success)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test
    fun dragMusicBlockUndoSnapshotRestoresExact() {
        val p = song()
        val note = NoteEvent(4.0, 1.0, 36, 0.9f)
        p.patterns[0].channels[0].notes.add(note)
        val snap = GridSelection.snapshot(p)
        GridDrag.moveMusicBlock(p, 0, 0, note, 2, 30)
        val restored = GridSelection.restore(snap)
        assertEquals(1, restored.patterns[0].channels[0].notes.size)
        assertEquals(4.0, restored.patterns[0].channels[0].notes[0].startStep, 0.0)
        assertTrue(restored.patterns[0].channels[2].notes.isEmpty())
    }

    // ---------- drag-and-drop: vocal blocks + highlight ----------

    @Test
    fun dragVocalBlockAcrossRowsSoundsOnNewRow() {
        val p = song()
        val c = clip(p, 0, 0.0, 16.0)
        assertTrue(VocalGridRows.moveBlock(p, c, 2, 32.0))
        assertEquals(p.vocalTracks[2].id, c.trackId)
        assertEquals(32.0, c.startStep(p.stepsPerBar), 0.0)
        val stem = Engine.renderVocalTrackStem(p, p.vocalTracks[2].id,
            mapOf("vox.wav" to voice()), emptyMap(), emptyMap())
        assertTrue("moved block sounds on its new row", rms(stem) > 0.01)
        val empty = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            mapOf("vox.wav" to voice()), emptyMap(), emptyMap())
        assertTrue("old row silent", rms(empty) < 0.001)
    }

    @Test
    fun dragHighlightMovesMusicAndVocalsTogether() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[0].notes.add(NoteEvent(8.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[1].notes.add(NoteEvent(12.0, 1.0, 38, 0.9f))
        val c = clip(p, 0, 8.0, 8.0)
        // Highlight: music rows 0..1 + vocal row 0, steps 8..15.
        // Drag it down within its kinds is impossible (music would
        // hit vocals), so drag sideways +16 steps.
        val rect = GridSelectionRect(0, musicRows, 8, 15)
        val r = GridDrag.moveHighlight(p, 0, musicRows, rect, 0, 16)
        assertTrue(r.message, r.success)
        assertEquals(listOf(24.0),
            p.patterns[0].channels[0].notes.map { it.startStep })
        assertEquals(listOf(28.0),
            p.patterns[0].channels[1].notes.map { it.startStep })
        assertEquals(24.0, c.startStep(p.stepsPerBar), 0.0)
        assertEquals(p.vocalTracks[0].id, c.trackId)
    }

    @Test
    fun dragHighlightDownWithinMusicRows() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[1].notes.add(NoteEvent(4.0, 1.0, 38, 0.9f))
        val rect = GridSelectionRect(0, 1, 0, 7)
        val r = GridDrag.moveHighlight(p, 0, musicRows, rect, 2, 8)
        assertTrue(r.message, r.success)
        assertTrue(p.patterns[0].channels[0].notes.isEmpty())
        assertEquals(listOf(8.0),
            p.patterns[0].channels[2].notes.map { it.startStep })
        assertEquals(listOf(12.0),
            p.patterns[0].channels[3].notes.map { it.startStep })
    }

    @Test
    fun dragHighlightAcrossKindBoundaryRefusedNoChange() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[musicRows - 1].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        clip(p, 0, 0.0, 8.0)
        val before = ProjectIO.save(p)
        // Highlight last music row + first vocal row, drag down 1:
        // music would land on a vocal row.
        val rect = GridSelectionRect(musicRows - 1, musicRows, 0, 7)
        val r = GridDrag.moveHighlight(p, 0, musicRows, rect, 1, 0)
        assertFalse(r.success)
        assertEquals(before, ProjectIO.save(p))
        // Drag off the start, and off the bottom: refused, no change.
        assertFalse(GridDrag.moveHighlight(p, 0, musicRows, rect, 0, -4).success)
        assertEquals(before, ProjectIO.save(p))
        val vocalRect = GridSelectionRect(musicRows, musicRows + 2, 0, 7)
        assertFalse(GridDrag.moveHighlight(p, 0, musicRows, vocalRect, 1, 0).success)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test
    fun dragHighlightReplacesLandingBlocksUndoRestores() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[0].notes.add(NoteEvent(16.0, 1.0, 50, 0.9f))
        val snap = GridSelection.snapshot(p)
        val rect = GridSelectionRect(0, 0, 0, 7)
        val r = GridDrag.moveHighlight(p, 0, musicRows, rect, 0, 16)
        assertTrue(r.message, r.success)
        // Landing square replaced: only the moved block remains there.
        assertEquals(listOf(16.0),
            p.patterns[0].channels[0].notes.map { it.startStep })
        assertEquals(36, p.patterns[0].channels[0].notes[0].midi)
        val restored = GridSelection.restore(snap)
        assertEquals(2, restored.patterns[0].channels[0].notes.size)
    }

    @Test
    fun dragThenCopyPasteAndPasteThenDrag() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        val note = NoteEvent(0.0, 1.0, 36, 0.9f)
        p.patterns[0].channels[0].notes.add(note)
        clip(p, 0, 0.0, 8.0)
        GridDrag.moveMusicBlock(p, 0, 0, note, 0, 8)
        // Highlight the moved chorus and paste it later (Ctrl+C/V path).
        val rect = GridSelectionRect(0, musicRows, 0, 15)
        val clipboard = GridSelection.capture(p, 0, musicRows, rect)
        val paste = GridSelection.paste(p, 0, musicRows, clipboard, 0, 32)
        assertTrue(paste.message, paste.success)
        assertEquals(2, p.vocalClips.size)
        // Drag a pasted music block again.
        val pasted = p.patterns[0].channels[0].notes.first { it.startStep == 40.0 }
        assertTrue(GridDrag.moveMusicBlock(p, 0, 0, pasted, 1, 48).success)
        assertTrue(pasted in p.patterns[0].channels[1].notes)
    }

    // ---------- full vocal panel: every knob, per row, saved ----------

    private fun fullRackParams(): VocalParams = VocalParams(
        cluster = 0.7f, grit = 0.6f, metal = 0.5f, space = 0.8f,
        monster = 0.65f, words = 0.35f, pitchShift = -5.0,
        formantShift = 3.0, toneEq = 0.4f, distortionAmount = 0.55f,
        distortionType = DistortionType.BITCRUSH, correctionStrength = 0.7f,
        correctionSpeed = 0.9f, correctionKey = 9, correctionMinor = false,
        harmonizer = 0.45f, flanger = 0.3f, phaser = 0.25f,
        gateAmount = 0.2f, deEss = 0.5f, breathReduce = 0.4f,
        humRemove = 0.6f, clickReduce = 0.35f, telephone = 0.15f,
        megaphone = 0.1f, whisperEnhance = 0.2f, growlEnhance = 0.3f,
        reverse = true, stutter = 0.25f, vocoderAmount = 0.4f,
        normalize = true
    )

    @Test
    fun fullVocalPanelEveryKnobSavesAndLoadsExact() {
        val p = song()
        val t = p.vocalTracks[1]
        t.preset = VocalPreset.CLASSIC_HELLEKTRO
        t.params = fullRackParams()
        t.volume = 1.2f; t.pan = -0.35f; t.offsetMs = 120.0; t.speed = 1.1
        clip(p, 1, 0.0, 16.0)
        val loaded = ProjectIO.load(ProjectIO.save(p))
        val lt = loaded.vocalTracks[1]
        assertEquals(VocalPreset.CLASSIC_HELLEKTRO, lt.preset)
        assertEquals(fullRackParams(), lt.params)
        assertEquals(1.2f, lt.volume)
        assertEquals(-0.35f, lt.pan)
        assertEquals(120.0, lt.offsetMs, 0.0)
        assertEquals(1.1, lt.speed, 0.0)
        // The other rows kept their own clean settings.
        assertEquals(cleanParams(), loaded.vocalTracks[0].params)
        assertEquals(cleanParams(), loaded.vocalTracks[2].params)
    }

    @Test
    fun fullVocalPanelChangesSoundPerRowOnly() {
        val p = song()
        clip(p, 0, 0.0, 16.0)
        clip(p, 1, 0.0, 16.0, "vox2.wav")
        val audio = mapOf("vox.wav" to voice(), "vox2.wav" to voice())
        val before0 = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            audio, emptyMap(), emptyMap())
        val before1 = Engine.renderVocalTrackStem(p, p.vocalTracks[1].id,
            audio, emptyMap(), emptyMap())
        // Panel work on row 1 only: preset + full rack.
        p.vocalTracks[0].preset = VocalPreset.CLASSIC_HELLEKTRO
        p.vocalTracks[0].params = fullRackParams()
        val after0 = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            audio, emptyMap(), emptyMap())
        val after1 = Engine.renderVocalTrackStem(p, p.vocalTracks[1].id,
            audio, emptyMap(), emptyMap())
        assertTrue("row 1 sound changed", diffRms(before0, after0) > 0.01)
        assertTrue("row 2 untouched", diffRms(before1, after1) < 0.0001)
    }

    @Test
    fun vocalPanelNeverChangesPattern() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[2].notes.add(NoteEvent(8.0, 2.0, 45, 0.8f))
        clip(p, 0, 0.0, 16.0)
        val notesBefore = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.velocity) }
        }
        val lengthBefore = p.patterns[0].lengthSteps
        // Every panel move: preset, rack, vol/pan/mute/solo/timing/speed.
        val t = p.vocalTracks[0]
        t.preset = VocalPreset.CYBER_DEMON; t.params = fullRackParams()
        t.volume = 0.3f; t.pan = 0.8f; t.mute = true; t.solo = true
        t.offsetMs = -300.0; t.speed = 0.8
        val notesAfter = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.velocity) }
        }
        assertEquals(notesBefore, notesAfter)
        assertEquals(lengthBefore, p.patterns[0].lengthSteps)
    }

    // ---------- live: heard after every change, no restart ----------

    @Test
    fun liveVocalPanelChangeHeardNextBlockWhilePlaying() {
        val p = song()
        clip(p, 0, 0.0, 64.0)
        val session = RenderSession(p, mapOf("vox.wav" to voice(4.0)))
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(0.0)
        val cleanBlock = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("clean vocal sounds", rms(cleanBlock) > 0.01)
        // Turn the panel knobs mid-play: distortion + monster + space.
        val t = p.vocalTracks[0]
        t.params.distortionAmount = 0.9f
        t.params.monster = 0.9f
        t.params.space = 0.9f
        t.params.pitchShift = -7.0
        val dirtyBlock = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("change heard next block, still playing",
            diffRms(cleanBlock, dirtyBlock) > 0.01 && rms(dirtyBlock) > 0.005)
        // Volume to zero mid-play: next block silent.
        t.volume = 0f
        val silentBlock = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("volume change heard next block", rms(silentBlock) < 0.002)
        // Back up + preset swap mid-play: sound returns, different.
        t.volume = 1f
        t.preset = VocalPreset.CLASSIC_HELLEKTRO
        t.params = VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO)
        val presetBlock = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("preset heard next block", rms(presetBlock) > 0.005)
        assertTrue(diffRms(cleanBlock, presetBlock) > 0.01)
    }

    @Test
    fun liveMuteSoloHeardNextBlock() {
        val p = song()
        clip(p, 0, 0.0, 64.0)
        val session = RenderSession(p, mapOf("vox.wav" to voice(4.0)))
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(0.0)
        assertTrue(rms(session.renderBlock(SAMPLE_RATE / 2)) > 0.01)
        p.vocalTracks[0].mute = true
        assertTrue("mute heard next block",
            rms(session.renderBlock(SAMPLE_RATE / 2)) < 0.002)
        p.vocalTracks[0].mute = false
        assertTrue("unmute lands back in place",
            rms(session.renderBlock(SAMPLE_RATE / 2)) > 0.005)
    }

    @Test
    fun liveMusicShapeChangeHeardOnNextNotes() {
        val p = song()
        for (s in 0 until 64 step 4)
            p.patterns[0].channels[0].notes.add(NoteEvent(s.toDouble(), 2.0, 36, 0.95f))
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN; session.patternIndex = 0
        session.seekStep(0.0)
        val plain = session.renderBlock(SAMPLE_RATE)
        assertTrue(rms(plain) > 0.005)
        // Shape Sound from the grid, mid-play: distortion + drive + tone.
        val c = p.patterns[0].channels[0]
        c.shape.distortion = 0.95f
        c.drive = 0.9f
        c.shape.tone = -0.9f
        c.cutoff = 0.25f
        val shaped = session.renderBlock(SAMPLE_RATE)
        assertTrue("shape heard on next notes, no restart",
            diffRms(plain, shaped) > 0.005 && rms(shaped) > 0.003)
        // Channel volume to zero: next notes silent.
        c.volume = 0f
        // Let ringing tails die, then check.
        session.renderBlock(SAMPLE_RATE)
        assertTrue(rms(session.renderBlock(SAMPLE_RATE / 2)) < 0.002)
    }

    @Test
    fun stopVocalsStillStopsOnlyVocalsWithPanelOpen() {
        val p = song()
        for (s in 0 until 64 step 4)
            p.patterns[0].channels[0].notes.add(NoteEvent(s.toDouble(), 2.0, 36, 0.95f))
        clip(p, 0, 0.0, 64.0)
        p.vocalTracks[0].params = fullRackParams()
        val session = RenderSession(p, mapOf("vox.wav" to voice(4.0)))
        session.mode = PlayMode.PATTERN; session.patternIndex = 0
        session.patternVocals = true
        session.seekStep(0.0)
        val both = session.renderBlock(SAMPLE_RATE)
        assertTrue(rms(both) > 0.01)
        session.stopVocalPlaybacks()
        val musicOnly = session.renderBlock(SAMPLE_RATE)
        assertTrue("music keeps playing", rms(musicOnly) > 0.003)
        assertTrue("vocals gone", diffRms(both, musicOnly) > 0.01)
        // Pattern untouched by Stop Vocals.
        assertEquals(16, p.patterns[0].channels[0].notes.size)
    }

    // ---------- combinations with the rest of the app ----------

    @Test
    fun panelPlusSynth260PlusMidiExport() {
        assertTrue(SynthPresets.ALL.size >= 260)
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        clip(p, 0, 0.0, 16.0)
        p.vocalTracks[0].params = fullRackParams()
        val midi = MidiExport.exportSong(p)
        assertTrue(midi.isNotEmpty())
        assertTrue(MidiExport.readInfo(midi).trackCount >= 2)
        // Drag + panel + export mix still renders.
        val note = p.patterns[0].channels[0].notes[0]
        GridDrag.moveMusicBlock(p, 0, 0, note, 0, 16)
        val mix = Engine.renderProject(p, mapOf("vox.wav" to voice()),
            emptyMap(), emptyMap(), emptyMap())
        assertTrue(rms(mix) > 0.01)
    }

    @Test
    fun vocalTimingAndSpeedFromPanelApplyOnNextPlay() {
        val p = song()
        clip(p, 0, 0.0, 16.0)
        val audio = mapOf("vox.wav" to voice(1.0))
        val plain = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            audio, emptyMap(), emptyMap())
        // Timing offset +500 ms: the block sounds later.
        p.vocalTracks[0].offsetMs = 500.0
        val shifted = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            audio, emptyMap(), emptyMap())
        fun firstLoud(a: FloatArray): Int {
            for (i in a.indices) if (abs(a[i]) > 0.05f) return i / 2
            return -1
        }
        assertTrue(firstLoud(plain) >= 0)
        assertTrue("offset moved the sound later",
            firstLoud(shifted) > firstLoud(plain) + SAMPLE_RATE / 4)
        // Speed change re-renders without error and changes the sound.
        p.vocalTracks[0].offsetMs = 0.0
        p.vocalTracks[0].speed = 1.4
        val faster = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id,
            audio, emptyMap(), emptyMap())
        assertTrue(rms(faster) > 0.005)
        assertTrue(diffRms(plain, faster) > 0.005)
    }

    @Test
    fun oldSongLoadsAndPanelWorksOnIt() {
        // A pre-vocal-rows style song: no vocal tracks saved at all.
        val p = Project(bpm = 140.0,
            patterns = mutableListOf(Pattern("Old", 64)),
            blocks = mutableListOf(Block(0, 0)))
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.vocalTracks.clear()
        val loaded = ProjectIO.load(ProjectIO.save(p))
        VocalGridRows.ensure(loaded)
        assertTrue(loaded.vocalTracks.size >= 3)
        assertEquals(1, loaded.patterns[0].channels[0].notes.size)
        loaded.vocalTracks[0].params = fullRackParams()
        clip(loaded, 0, 0.0, 16.0)
        val stem = Engine.renderVocalTrackStem(loaded,
            loaded.vocalTracks[0].id, mapOf("vox.wav" to voice()),
            emptyMap(), emptyMap())
        assertTrue(rms(stem) > 0.005)
    }
}

/** v2.4.3 parity: the full DarkFamiliar panel inventory (minus
 *  the AI assistant), Hear Original, Loop Preview, drag COPY,
 *  synth Morph/Mutate. */
class GridVocalPanelParityTest {

    private fun voice(seconds: Double = 2.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    private fun song(): Project {
        val p = Project(bpm = 120.0,
            patterns = mutableListOf(Pattern("P1", 64)),
            blocks = mutableListOf(Block(0, 0)))
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) { t.preset = VocalPreset.CLEAN; t.params = cleanParams() }
        return p
    }

    private fun rms(audio: FloatArray): Double {
        var sum = 0.0; for (f in audio) sum += f.toDouble() * f
        return sqrt(sum / maxOf(1, audio.size))
    }

    @Test
    fun panelInventoryCoversEveryVocalParamsField() {
        // Every VocalParams field has a live panel control.
        val fields = VocalParams::class.java.declaredFields
            .map { it.name }.filter { !it.startsWith("$") }.toSet()
        val covered = GridVocalPanel.PARAM_CONTROL_FIELDS.values.toSet()
        assertEquals("panel must cover every VocalParams field",
            fields, covered)
        assertTrue(GridVocalPanel.CONTROL_IDS.size >= 70)
        // The whole DarkFamiliar panel list is present.
        for (id in listOf("record-alone", "record-over-music",
            "alone-count-in", "alone-metronome", "over-music-count-in",
            "music-mute-toggle", "vocals-mute-toggle", "track-chooser",
            "new-vocal-row", "sync-align-all", "play-both",
            "just-vocals", "play-vocals-pattern", "play-this-row",
            "play-vocal-with-effect", "stop-vocals",
            "stop-vocals-and-music", "record-whole-mix",
            "loop-preview", "hear-original", "vocal-preset",
            "delete-saved-preset", "preset-description", "pitch",
            "tone", "cluster", "monster", "grit", "metal", "space",
            "words", "distortion", "distortion-kind",
            "reset-to-preset", "undo-voice-changes",
            "correction-strength", "correction-speed",
            "correction-key", "correction-preset", "noise-gate",
            "de-esser", "breath-reducer", "hum-remover",
            "mouth-click-reducer", "cleanup-eq-preset", "normalize",
            "formant", "harmonizer", "vocoder", "flanger", "phaser",
            "telephone", "megaphone", "whisper-enhancer",
            "growl-enhancer", "stutter", "reverse", "row-volume",
            "row-pan", "row-mute", "row-solo", "timing-offset",
            "track-speed", "sync-align-row", "rename-row",
            "duplicate-row", "remove-row", "take-play",
            "use-this-take", "take-mute", "take-solo", "rename-take",
            "move-take", "delete-take", "take-volume",
            "hear-all-takes", "save-vocals-this-way",
            "save-my-version", "my-vocals", "load-voice-file",
            "vocal-starts-at-bar", "add-vocal-to-song",
            "latency-calibration", "voice-safety", "close-panel")) {
            assertTrue("missing panel control $id",
                id in GridVocalPanel.CONTROL_IDS)
        }
        // No AI assistant controls in the inventory.
        assertTrue(GridVocalPanel.CONTROL_IDS.none {
            it.contains("familiar") || it.contains("assistant") ||
                it.contains("ask") || it.contains("taste")
        })
    }

    @Test
    fun applyLiveTouchesOnlyThatRow() {
        val p = song()
        val c0 = VocalClip("a.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c0.durationSteps = 16.0; p.vocalClips.add(c0)
        VocalGridRows.moveBlock(p, c0, 0, 0.0)
        val c1 = VocalClip("b.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c1.durationSteps = 16.0; p.vocalClips.add(c1)
        VocalGridRows.moveBlock(p, c1, 1, 0.0)
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        val dirty = cleanParams().apply {
            distortionAmount = 0.9f; monster = 0.8f; reverse = true
        }
        val updated = GridVocalPanel.applyLive(p, p.vocalTracks[0].id,
            VocalPreset.CYBER_DEMON, dirty)
        assertEquals(1, updated)
        assertEquals(VocalPreset.CYBER_DEMON, p.vocalTracks[0].preset)
        assertEquals(0.9f, c0.params.distortionAmount)
        assertTrue(c0.params.reverse)
        // Other row + its block + pattern untouched.
        assertEquals(VocalPreset.CLEAN, p.vocalTracks[1].preset)
        assertEquals(cleanParams(), p.vocalTracks[1].params)
        assertEquals(cleanParams(), c1.params)
        assertEquals(1, p.patterns[0].channels[0].notes.size)
        // Toggle behaviour.
        assertEquals(5, GridVocalPanel.toggle(null, 5))
        assertNull(GridVocalPanel.toggle(5, 5))
        assertEquals(7, GridVocalPanel.toggle(5, 7))
    }

    @Test
    fun correctionAndCleanupPresetsMatchDarkFamiliar() {
        assertEquals(listOf("Natural (gentle)", "Polished",
            "Hard Snap (robotic)", "Soft Emo"),
            GridVocalPanel.CORRECTION_PRESETS.map { it.first })
        assertEquals(1f, GridVocalPanel.CORRECTION_PRESETS[2].second)
        assertEquals(listOf("Clean Vocal", "Bright Pop", "Warm",
            "Podcast-ish"),
            GridVocalPanel.CLEANUP_EQ_PRESETS.map { it.first })
        // Every preset has a plain description.
        for (preset in VocalPreset.values()) {
            assertTrue(GridVocalPanel.presetDescription(preset)
                .contains(preset.displayName.substringBefore(" ")))
        }
    }

    @Test
    fun hearOriginalBypassLiveMidPlay() {
        val p = song()
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = 64.0; p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, 0, 0.0)
        p.vocalTracks[0].preset = VocalPreset.CYBER_DEMON
        p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CYBER_DEMON)
        val session = RenderSession(p, mapOf("vox.wav" to voice(4.0)))
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(0.0)
        val effected = session.renderBlock(SAMPLE_RATE / 2)
        session.vocalBypass = true
        val original = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue(rms(original) > 0.01)
        var diff = 0.0
        for (i in effected.indices) {
            val d = effected[i] - original[i]; diff += d.toDouble() * d
        }
        assertTrue("bypass sounds different from effected",
            sqrt(diff / effected.size) > 0.01)
        // Project itself never changed by bypass.
        assertEquals(VocalPreset.CYBER_DEMON, p.vocalTracks[0].preset)
    }

    @Test
    fun loopPreviewQueuesLoopsAndStopVocalsStopsIt() {
        val p = song()
        val session = RenderSession(p)
        val buf = FloatArray(SAMPLE_RATE) { i ->
            (sin(2.0 * PI * 330 * i / SAMPLE_RATE) * 0.4).toFloat()
        }
        session.queueVocalPreview(buf, loop = true)
        assertTrue(session.vocalPreviewPlaying())
        assertTrue(rms(session.renderBlock(SAMPLE_RATE / 2)) > 0.01)
        // Still looping after the buffer length passes.
        session.renderBlock(SAMPLE_RATE)
        assertTrue(session.vocalPreviewPlaying())
        assertTrue(rms(session.renderBlock(SAMPLE_RATE / 2)) > 0.01)
        session.stopVocalPlaybacks()
        assertFalse(session.vocalPreviewPlaying())
    }

    @Test
    fun dragCopyMusicHighlightAndVocal() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        val note = NoteEvent(0.0, 1.0, 36, 0.9f); note.blockPitch = 5.0
        p.patterns[0].channels[0].notes.add(note)
        val r = GridDrag.copyMusicBlock(p, 0, 0, note, 1, 16)
        assertTrue(r.message, r.success)
        assertTrue(note in p.patterns[0].channels[0].notes)
        val copy = p.patterns[0].channels[1].notes.single()
        assertEquals(16.0, copy.startStep, 0.0)
        assertEquals(5.0, copy.blockPitch, 0.0)
        // Copy onto vocal row refused, no change.
        val before = ProjectIO.save(p)
        assertFalse(GridDrag.copyMusicBlock(p, 0, 0, note, musicRows, 0).success)
        assertEquals(before, ProjectIO.save(p))
        // Highlight copy: originals stay.
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = 8.0; p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, 0, 0.0)
        val rect = GridSelectionRect(0, musicRows, 0, 7)
        val hr = GridDrag.copyHighlight(p, 0, musicRows, rect, 0, 32)
        assertTrue(hr.message, hr.success)
        assertEquals(2, p.vocalClips.size)
        assertTrue(p.patterns[0].channels[0].notes.any { it.startStep == 0.0 })
        assertTrue(p.patterns[0].channels[0].notes.any { it.startStep == 32.0 })
    }

    @Test
    fun synthMorphAndMutate() {
        val a = SynthPresets.byName("Cathedral Scream Lead")
        val b = SynthPresets.byName("Factory Reese Bass")
        val at0 = DesktopSynth.morphPatch(a, b, 0f)
        assertEquals(a.cutoff, at0.cutoff)
        assertEquals(a.name, at0.name)
        val at1 = DesktopSynth.morphPatch(a, b, 1f)
        assertEquals(b.cutoff, at1.cutoff)
        assertEquals(b.wave1, at1.wave1)
        val mid = DesktopSynth.morphPatch(a, b, 0.5f)
        assertTrue(mid.cutoff in minOf(a.cutoff, b.cutoff)..maxOf(a.cutoff, b.cutoff))
        // Inputs unchanged, morph renders.
        val songProbe = SynthSong("M", mid,
            mutableListOf(SynthNote(60, 0.0, 4.0, 0.9f)),
            140.0, 32, 0.85f, true, null, true)
        assertTrue(rms(DesktopSynth.renderSong(songProbe, 140.0)) > 0.005)
        val mutated = DesktopSynth.mutatePatch(a, 0.35f,
            kotlin.random.Random(7))
        assertTrue(mutated.name.contains("mutated"))
        val songProbe2 = SynthSong("Mut", mutated,
            mutableListOf(SynthNote(60, 0.0, 4.0, 0.9f)),
            140.0, 32, 0.85f, true, null, true)
        assertTrue(rms(DesktopSynth.renderSong(songProbe2, 140.0)) > 0.005)
        // 260 sounds still there.
        assertTrue(SynthPresets.ALL.size >= 260)
    }
}

/** v2.4.3 maximal controls (Bunny: "as much ability to change
 *  things as possible to get just the right sounds"): every
 *  sound-shaping parameter has its own control, and each one
 *  actually changes the engine state/output. */
class MaximalControlsTest {

    private fun rms(audio: FloatArray): Double {
        var sum = 0.0; for (f in audio) sum += f.toDouble() * f
        return sqrt(sum / maxOf(1, audio.size))
    }

    private fun diff(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0; val n = minOf(a.size, b.size)
        for (i in 0 until n) { val d = a[i] - b[i]; sum += d.toDouble() * d }
        return sqrt(sum / maxOf(1, n))
    }

    private fun synthRender(patch: SynthPatch): FloatArray =
        DesktopSynth.renderSong(
            SynthSong("T", patch,
                mutableListOf(SynthNote(60, 0.0, 8.0, 0.9f)),
                140.0, 32, 0.85f, true, null, true), 140.0)

    @Test
    fun everySynthKnobChangesTheSound() {
        val base = SynthPresets.byName("Cathedral Scream Lead")
        val baseAudio = synthRender(base)
        assertTrue(rms(baseAudio) > 0.005)
        val tweaks: List<Pair<String, (SynthPatch) -> Unit>> = listOf(
            "osc2Semitones" to { it.osc2Semitones = 12 },
            "osc2DetuneCents" to { it.osc2DetuneCents = 90.0 },
            "pulseWidth" to { it.pulseWidth = 0.1f; it.wave1 = SynthWave.PULSE },
            "unisonDetune" to { it.unisonVoices = 5; it.unisonDetune = 0.95f },
            "octave" to { it.octave = 1 },
            "transpose" to { it.transpose = 7 },
            "filterEnvAmount" to { it.filterEnvAmount = -0.9f },
            "filterAttack" to { it.filterAttack = 1.5f },
            "filterDecay" to { it.filterDecay = 2.5f },
            "filterSustain" to { it.filterSustain = 0.05f },
            "filterRelease" to { it.filterRelease = 3.5f; it.release = 3.5f; it.filterEnvAmount = 1f; it.filterSustain = 1f },
        )
        for ((name, tweak) in tweaks) {
            val p = base.copy(); tweak(p)
            val audio = synthRender(p)
            assertTrue("$name knob changes output",
                diff(baseAudio, audio) > 0.001)
        }
        // Arp rate: with arp on, rate changes the pattern timing.
        val arpSlow = base.copy().apply {
            arpMode = SynthArpMode.UP; arpRateSteps = 4.0
            chord = SynthChord.MINOR
        }
        val arpFast = arpSlow.copy().apply { arpRateSteps = 0.25 }
        assertTrue("arpRateSteps changes output",
            diff(synthRender(arpSlow), synthRender(arpFast)) > 0.001)
        // Key tracking bites away from middle C: same patch at
        // note 84, keyTrack 0 vs 1 must differ.
        fun render84(patch: SynthPatch): FloatArray =
            DesktopSynth.renderSong(
                SynthSong("K", patch,
                    mutableListOf(SynthNote(84, 0.0, 8.0, 0.9f)),
                    140.0, 32, 0.85f, true, null, true), 140.0)
        val kt0 = base.copy().apply { keyTrack = 0f; cutoff = 0.4f }
        val kt1 = base.copy().apply { keyTrack = 1f; cutoff = 0.4f }
        assertTrue("keyTrack knob changes output at note 84",
            diff(render84(kt0), render84(kt1)) > 0.001)
        // Touch sensitivity bites at low velocity.
        fun renderSoft(patch: SynthPatch): FloatArray =
            DesktopSynth.renderSong(
                SynthSong("S", patch,
                    mutableListOf(SynthNote(60, 0.0, 8.0, 0.2f)),
                    140.0, 32, 0.85f, true, null, true), 140.0)
        val touch0 = base.copy().apply { touchSensitivity = 0f }
        val touch1 = base.copy().apply { touchSensitivity = 1f }
        assertTrue("touchSensitivity knob changes output",
            diff(renderSoft(touch0), renderSoft(touch1)) > 0.001)
    }

    @Test
    fun globalSendKnobsChangeOutputAndSaveLoad() {
        fun song(): Project {
            val p = Project(bpm = 120.0,
                patterns = mutableListOf(Pattern("P1", 64)),
                blocks = mutableListOf(Block(0, 0)))
            VocalGridRows.ensure(p)
            for (s in 0 until 64 step 8)
                p.patterns[0].channels[0].notes.add(
                    NoteEvent(s.toDouble(), 2.0, 36, 0.95f))
            p.patterns[0].channels[0].delaySend = 0.8f
            p.patterns[0].channels[0].reverbSend = 0.8f
            p.patterns[0].channels[0].chorusSend = 0.8f
            return p
        }
        val plain = Engine.renderProject(song(),
            emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue(rms(plain) > 0.005)
        val tweaks: List<Pair<String, (Project) -> Unit>> = listOf(
            "delayBeats" to { it.delayBeats = 0.25 },
            "delayFeedback" to { it.delayFeedback = 0.9f },
            "delayLevel" to { it.delayLevel = 0f },
            "reverbRoom" to { it.reverbRoom = 0.1f },
            "reverbDamping" to { it.reverbDamping = 0.95f },
            "reverbLevel" to { it.reverbLevel = 0f },
            "chorusRateHz" to { it.chorusRateHz = 6.0 },
            "chorusDepthMs" to { it.chorusDepthMs = 22.0 },
            "chorusBaseMs" to { it.chorusBaseMs = 35.0 },
            "chorusLevel" to { it.chorusLevel = 0f }
        )
        for ((name, tweak) in tweaks) {
            val p = song(); tweak(p)
            val audio = Engine.renderProject(p,
                emptyMap(), emptyMap(), emptyMap(), emptyMap())
            assertTrue("$name knob changes output",
                diff(plain, audio) > 0.0005)
        }
        // Save/load exact, old songs (fields absent) get defaults.
        val p = song()
        p.delayBeats = 0.5; p.delayFeedback = 0.7f; p.delayLevel = 1.1f
        p.reverbRoom = 0.3f; p.reverbDamping = 0.8f; p.reverbLevel = 0.4f
        p.chorusRateHz = 2.5; p.chorusDepthMs = 12.0
        p.chorusBaseMs = 20.0; p.chorusLevel = 0.9f
        p.stepsPerBar = 12; p.musicOffsetMs = 250.0
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertEquals(0.5, loaded.delayBeats, 0.0)
        assertEquals(0.7f, loaded.delayFeedback)
        assertEquals(1.1f, loaded.delayLevel)
        assertEquals(0.3f, loaded.reverbRoom)
        assertEquals(0.8f, loaded.reverbDamping)
        assertEquals(0.4f, loaded.reverbLevel)
        assertEquals(2.5, loaded.chorusRateHz, 0.0)
        assertEquals(12.0, loaded.chorusDepthMs, 0.0)
        assertEquals(20.0, loaded.chorusBaseMs, 0.0)
        assertEquals(0.9f, loaded.chorusLevel)
        assertEquals(12, loaded.stepsPerBar)
        assertEquals(250.0, loaded.musicOffsetMs, 0.0)
        val old = ProjectIO.load(
            """{"format":"darktonedaw-project","version":3,"name":"Old","bpm":140}""")
        assertEquals(0.75, old.delayBeats, 0.0)
        assertEquals(0.85f, old.reverbRoom)
        assertEquals(16, old.stepsPerBar)
    }

    @Test
    fun everyShapeAndChannelKnobChangesTheSound() {
        fun song(): Project {
            val p = Project(bpm = 120.0,
                patterns = mutableListOf(Pattern("P1", 64)),
                blocks = mutableListOf(Block(0, 0)))
            VocalGridRows.ensure(p)
            // A melodic row so pitch/tone/glide knobs bite.
            val ch = p.patterns[0].channels[5]
            for (s in 0 until 64 step 4)
                ch.notes.add(NoteEvent(s.toDouble(), 3.0, 57, 0.9f))
            return p
        }
        val plain = Engine.renderProject(song(),
            emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue(rms(plain) > 0.003)
        val tweaks: List<Pair<String, (Channel) -> Unit>> = listOf(
            "shape.distortion" to { it.shape.distortion = 0.9f },
            "shape.pitchSemitones" to { it.shape.pitchSemitones = 12.0 },
            "shape.fineCents" to { it.shape.fineCents = 90.0 },
            "shape.octave" to { it.shape.octave = 1 },
            "shape.tone" to { it.shape.tone = -0.95f },
            "shape.resonance" to { it.shape.resonance = 0.95f; it.cutoff = 0.5f },
            "shape.attackScale" to { it.shape.attackScale = 6f },
            "shape.lengthScale" to { it.shape.lengthScale = 0.1f },
            "shape.warmth" to { it.shape.warmth = 1f },
            "shape.sustain" to { it.shape.sustain = 0.05f },
            "shape.lfoAmount" to { it.shape.lfoAmount = 1f },
            "shape.gateAmount" to { it.shape.gateAmount = 0.9f },
            "shape.stutterAmount" to { it.shape.stutterAmount = 0.9f },
            "drive" to { it.drive = 1f },
            "cutoff" to { it.cutoff = 0.15f },
            "eqLow" to { it.eqLow = 1f },
            "eqMid" to { it.eqMid = -1f },
            "eqHigh" to { it.eqHigh = 1f },
            "compAmount" to { it.compAmount = 1f },
            "delaySend" to { it.delaySend = 1f },
            "reverbSend" to { it.reverbSend = 1f },
            "chorusSend" to { it.chorusSend = 1f },
            "pan" to { it.pan = -1f }
        )
        for ((name, tweak) in tweaks) {
            val p = song(); tweak(p.patterns[0].channels[5])
            val audio = Engine.renderProject(p,
                emptyMap(), emptyMap(), emptyMap(), emptyMap())
            assertTrue("$name knob changes output",
                diff(plain, audio) > 0.0005)
        }
        // Detune width bites on a lead/pad/choir recipe row.
        fun leadSong(width: Float): Project {
            val p = song()
            val ch = p.patterns[0].channels[6] // LEAD
            ch.notes.clear()
            for (s in 0 until 64 step 4)
                ch.notes.add(NoteEvent(s.toDouble(), 3.0, 57, 0.9f))
            ch.shape.detuneWidth = width
            return p
        }
        val narrow = Engine.renderProject(leadSong(0f),
            emptyMap(), emptyMap(), emptyMap(), emptyMap())
        val wide = Engine.renderProject(leadSong(2.5f),
            emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue("shape.detuneWidth knob changes output",
            diff(narrow, wide) > 0.0005)
    }
}

/** v2.4.3 Loop Region: two numbers at the top, replay between
 *  them over and over, music+vocals together. */
class LoopRegionTest {

    private fun voice(seconds: Double = 2.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    private fun song(steps: Int = 64): Project {
        val p = Project(bpm = 120.0,
            patterns = mutableListOf(Pattern("P1", steps)),
            blocks = mutableListOf(Block(0, 0)))
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) { t.preset = VocalPreset.CLEAN; t.params = cleanParams() }
        return p
    }

    private fun rms(audio: FloatArray): Double {
        var sum = 0.0; for (f in audio) sum += f.toDouble() * f
        return sqrt(sum / maxOf(1, audio.size))
    }

    @Test
    fun exactWrapPlayheadStaysInRegion() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(8.0, 1.0, 36, 0.95f))
        p.patterns[0].channels[0].notes.add(NoteEvent(40.0, 1.0, 36, 0.95f))
        val msg = LoopRegion.setFromUiNumbers(p, 9, 16)
        assertTrue(msg.contains("steps 9 to 16"))
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        // 120 BPM: step = 0.125 s. Region = 8 steps = 1 s.
        // Render 3.5 s in odd-sized blocks; playhead must always
        // be inside [8,16) after each block, note at step 40
        // never reached, region note sounds every pass.
        var peak = 0.0
        repeat(28) {
            val block = session.renderBlock(6000)
            peak = maxOf(peak, rms(block))
            assertTrue("playhead ${session.playheadStep} in region",
                session.playheadStep >= 8.0 && session.playheadStep < 16.0)
        }
        assertTrue(peak > 0.01)
    }

    @Test
    fun musicAndVocalsLoopTogetherInSync() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(8.0, 1.0, 36, 0.95f))
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = 8.0; p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, 0, 8.0)
        LoopRegion.setFromUiNumbers(p, 9, 16)
        val session = RenderSession(p, mapOf("vox.wav" to voice(1.0)))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        // First pass and second pass both carry music+vocal.
        val pass1 = session.renderBlock(SAMPLE_RATE) // 1 s = region
        val pass2 = session.renderBlock(SAMPLE_RATE)
        assertTrue("pass1 sounds", rms(pass1) > 0.01)
        assertTrue("pass2 sounds (wrapped)", rms(pass2) > 0.01)
        assertTrue(session.playheadStep >= 8.0 && session.playheadStep < 16.0)
        // Stop Vocals inside the region: music keeps looping.
        session.stopVocalPlaybacks()
        val musicOnly = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue(rms(musicOnly) > 0.003)
    }

    @Test
    fun liveRegionChangeAndOffRestoresWholeGrid() {
        val p = song()
        for (s in 0 until 64 step 8)
            p.patterns[0].channels[0].notes.add(
                NoteEvent(s.toDouble(), 1.0, 36, 0.95f))
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        session.renderBlock(SAMPLE_RATE)
        // Turn region on live, far from playhead: next block jumps in.
        LoopRegion.setFromUiNumbers(p, 33, 40)
        session.renderBlock(6000)
        assertTrue(session.playheadStep >= 32.0 && session.playheadStep < 40.0)
        // Move region live again.
        LoopRegion.setFromUiNumbers(p, 9, 12)
        session.renderBlock(6000)
        assertTrue(session.playheadStep >= 8.0 && session.playheadStep < 12.0)
        // Off: whole grid again, playhead leaves the region.
        p.loopRegionOn = false
        var left = false
        repeat(40) {
            session.renderBlock(12000)
            if (session.playheadStep >= 12.0) left = true
        }
        assertTrue("off restores whole grid", left)
    }

    @Test
    fun validatePlainWordsAndSaveLoadOldSongs() {
        val p = song()
        assertNotNull(LoopRegion.problem(8, 8))
        assertNotNull(LoopRegion.problem(16, 8))
        assertNull(LoopRegion.problem(8, 16))
        val before = ProjectIO.save(p)
        val msg = LoopRegion.setFromUiNumbers(p, 16, 9)
        assertTrue(msg.contains("bigger"))
        assertEquals(before, ProjectIO.save(p))
        assertFalse(p.loopRegionOn)
        // Save/load exact; old song defaults off.
        LoopRegion.setFromUiNumbers(p, 9, 24)
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertTrue(loaded.loopRegionOn)
        assertEquals(8, loaded.loopStartStep)
        assertEquals(24, loaded.loopEndStep)
        val old = ProjectIO.load(
            """{"format":"darktonedaw-project","version":3,"name":"Old","bpm":140}""")
        assertFalse(old.loopRegionOn)
    }

    @Test
    fun pasteInsideRegionAndFarRegionFullGrid() {
        val p = song(steps = GridLength.fiveMinuteSteps(120.0))
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[0].notes.add(NoteEvent(2000.0, 1.0, 36, 0.95f))
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = 16.0; p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, 0, 2000.0)
        // Paste a chorus inside the far region.
        val rect = GridSelectionRect(0, musicRows, 2000, 2015)
        val clipboard = GridSelection.capture(p, 0, musicRows, rect)
        val paste = GridSelection.paste(p, 0, musicRows, clipboard, 0, 2016)
        assertTrue(paste.message, paste.success)
        LoopRegion.setFromUiNumbers(p, 2001, 2032)
        val session = RenderSession(p, mapOf("vox.wav" to voice(2.0)))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        var peak = 0.0
        repeat(20) {
            peak = maxOf(peak, rms(session.renderBlock(12000)))
            assertTrue(session.playheadStep >= 2000.0 &&
                session.playheadStep < 2032.0)
        }
        assertTrue("far region sounds", peak > 0.01)
        assertFalse(session.patternFinished)
        // Export ignores the region: whole song renders.
        val mix = Engine.renderProject(p, mapOf("vox.wav" to voice(2.0)),
            emptyMap(), emptyMap(), emptyMap())
        assertTrue(mix.size > SAMPLE_RATE * 10)
    }
}

class LoopRegionClearTest {
    @Test
    fun clearWhilePlayingBackToWholeSongAndSaveLoadCleared() {
        val p = Project(bpm = 120.0,
            patterns = mutableListOf(Pattern("P1", 64)),
            blocks = mutableListOf(Block(0, 0)))
        VocalGridRows.ensure(p)
        for (s in 0 until 64 step 8)
            p.patterns[0].channels[0].notes.add(
                NoteEvent(s.toDouble(), 1.0, 36, 0.95f))
        LoopRegion.setFromUiNumbers(p, 9, 16)
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        repeat(10) { session.renderBlock(6000) }
        assertTrue(session.playheadStep in 8.0..16.0)
        // One-click Clear Loop / Whole Song, mid-play:
        p.loopRegionOn = false; p.loopStartStep = 0; p.loopEndStep = 16
        var leftRegion = false
        var peak = 0.0
        repeat(40) {
            val block = session.renderBlock(12000)
            var sum = 0.0; for (f in block) sum += f.toDouble() * f
            peak = maxOf(peak, sqrt(sum / block.size))
            if (session.playheadStep >= 16.0) leftRegion = true
        }
        assertTrue("playback continues past old loop end", leftRegion)
        assertTrue("music still sounds", peak > 0.003)
        // Cleared state saves/loads cleared.
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertFalse(loaded.loopRegionOn)
        assertEquals(0, loaded.loopStartStep)
        assertEquals(16, loaded.loopEndStep)
    }
}

/** Section Loop + old playback together: whole play/stop, loop
 *  start/stop/remove, switching while playing and stopped,
 *  live tweaks / copy-paste / drag / Stop Vocals inside the
 *  loop, pattern unchanged. */
class SectionLoopComboTest {

    private fun voice(seconds: Double = 2.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * 220 * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    private fun song(): Project {
        val p = Project(bpm = 120.0,
            patterns = mutableListOf(Pattern("P1", 64)),
            blocks = mutableListOf(Block(0, 0)))
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) { t.preset = VocalPreset.CLEAN; t.params = cleanParams() }
        for (s in 0 until 64 step 8)
            p.patterns[0].channels[0].notes.add(
                NoteEvent(s.toDouble(), 1.0, 36, 0.95f))
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = 8.0; p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, 0, 8.0)
        return p
    }

    private fun rms(audio: FloatArray): Double {
        var sum = 0.0; for (f in audio) sum += f.toDouble() * f
        return sqrt(sum / maxOf(1, audio.size))
    }

    @Test
    fun wholePlayStopThenLoopStartStopRemoveSwitching() {
        val p = song()
        val notesBefore = p.patterns[0].channels.map { ch ->
            ch.notes.map { it.startStep } }
        val session = RenderSession(p, mapOf("vox.wav" to voice()))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        // Whole play: playhead travels the whole grid.
        session.seekStep(0.0)
        var peak = 0.0; var travelled = false
        repeat(30) {
            peak = maxOf(peak, rms(session.renderBlock(12000)))
            if (session.playheadStep > 40.0) travelled = true
        }
        assertTrue(peak > 0.01); assertTrue(travelled)
        // Stop (seek + silence check via stopAllNotes path):
        session.stopAllNotes(); session.stopVocalPlaybacks()
        // Loop start while stopped, then play:
        LoopRegion.setFromUiNumbers(p, 9, 16)
        session.seekStep(0.0)
        repeat(20) {
            session.renderBlock(6000)
            assertTrue(session.playheadStep in 8.0..16.0)
        }
        // Stop loop while playing: whole grid resumes.
        p.loopRegionOn = false
        var left = false
        repeat(40) {
            session.renderBlock(12000)
            if (session.playheadStep >= 16.0) left = true
        }
        assertTrue(left)
        // Start loop again while playing (switching modes):
        LoopRegion.setFromUiNumbers(p, 25, 32)
        session.renderBlock(6000)
        assertTrue(session.playheadStep in 24.0..32.0)
        // Remove while playing: cleared, whole song, keeps going.
        p.loopRegionOn = false; p.loopStartStep = 0; p.loopEndStep = 16
        var peak2 = 0.0
        repeat(20) { peak2 = maxOf(peak2, rms(session.renderBlock(12000))) }
        assertTrue(peak2 > 0.003)
        // Pattern never changed by any of it.
        assertEquals(notesBefore,
            p.patterns[0].channels.map { ch -> ch.notes.map { it.startStep } })
    }

    @Test
    fun liveTweaksCopyPasteDragStopVocalsInsideLoop() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        LoopRegion.setFromUiNumbers(p, 9, 24)
        val session = RenderSession(p, mapOf("vox.wav" to voice()))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        val before = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue(rms(before) > 0.01)
        // Live vocal panel tweak inside the loop.
        p.vocalTracks[0].params.distortionAmount = 0.95f
        p.vocalTracks[0].params.monster = 0.9f
        val after = session.renderBlock(SAMPLE_RATE / 2)
        var diff = 0.0
        for (i in before.indices) {
            val d = before[i] - after[i]; diff += d.toDouble() * d
        }
        assertTrue("live tweak heard in loop", sqrt(diff / before.size) > 0.005)
        // Copy/paste inside the region while it loops.
        val rect = GridSelectionRect(0, musicRows, 8, 15)
        val clipboard = GridSelection.capture(p, 0, musicRows, rect)
        val paste = GridSelection.paste(p, 0, musicRows, clipboard, 0, 16)
        assertTrue(paste.message, paste.success)
        // Drag a music block inside the region.
        val note = p.patterns[0].channels[0].notes.first { it.startStep == 16.0 }
        assertTrue(GridDrag.moveMusicBlock(p, 0, 0, note, 1, 20).success)
        // Still looping, still sounding.
        repeat(10) {
            session.renderBlock(6000)
            assertTrue(session.playheadStep in 8.0..24.0)
        }
        // Stop Vocals in loop: music keeps looping.
        session.stopVocalPlaybacks()
        val musicOnly = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue(rms(musicOnly) > 0.003)
        assertTrue(session.playheadStep in 8.0..24.0)
    }
}
