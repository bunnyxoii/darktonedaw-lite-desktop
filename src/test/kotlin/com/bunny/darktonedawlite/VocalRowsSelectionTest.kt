package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v2.4.2: vocal rows on the Pattern grid (at least three vocal grid
 * lines under the music rows, each adjusted like the other sounds)
 * and highlight/copy/cut/paste/duplicate/delete over one or many
 * rows, music and vocal together.
 */
class VocalRowsSelectionTest {

    private fun voice(seconds: Double = 1.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    /** 120 BPM (step = 0.125 s, bar = 2 s), 64-step pattern, 3 vocal rows. */
    private fun song(): Project {
        val pattern = Pattern("P1", 64)
        val project = Project(
            bpm = 120.0,
            patterns = mutableListOf(pattern),
            blocks = mutableListOf(Block(0, 0), Block(0, 4))
        )
        VocalGridRows.ensure(project)
        for (track in project.vocalTracks) {
            track.preset = VocalPreset.CLEAN
            track.params = cleanParams()
        }
        return project
    }

    private fun clip(
        project: Project, row: Int, startStep: Double, durationSteps: Double,
        file: String = "vox.wav"
    ): VocalClip {
        val c = VocalClip(file, 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = durationSteps
        VocalGridRows.moveBlock(project, c.also { project.vocalClips.add(it) },
            row, startStep)
        return c
    }

    private fun rms(audio: FloatArray, fromSec: Double, toSec: Double,
                    channel: Int = -1): Double {
        val from = (fromSec * SAMPLE_RATE).toInt() * 2
        val to = minOf(audio.size, (toSec * SAMPLE_RATE).toInt() * 2)
        var sum = 0.0; var n = 0
        var i = from
        while (i < to) {
            if (channel < 0 || i % 2 == channel) { sum += audio[i].toDouble() * audio[i]; n++ }
            i++
        }
        return sqrt(sum / maxOf(1, n))
    }

    // ---------- migration: old songs keep everything, rows grow to 3 ----------

    @Test
    fun oldSongWithNoVocalTracksGrowsThreeRowsAndKeepsTake() {
        val p = Project(bpm = 120.0)
        p.vocalClips.add(VocalClip("old.wav", 2, VocalPreset.ROBOT, 0.7f))
        val oldJson = ProjectIO.save(p)
            .replace(Regex("\"vocalTracks\": \\[.*?\\],\\n  \"vocalClips\""),
                "\"vocalClips\"")
            .replace(Regex(", \"stepOffset\": [0-9.]+"), "")
            .replace(Regex(", \"durationSteps\": [0-9.]+"), "")
            .replace(Regex(", \"trimStart\": [0-9.]+"), "")
            .replace(Regex(", \"trimEnd\": -?[0-9.]+"), "")
        val loaded = ProjectIO.load(oldJson)
        assertEquals(1, loaded.vocalTracks.size)
        assertEquals(0.0, loaded.vocalClips[0].startStepOffset, 0.0)
        assertEquals(0.0, loaded.vocalClips[0].durationSteps, 0.0)
        assertEquals(0.0, loaded.vocalClips[0].trimStartSec, 0.0)
        assertEquals(-1.0, loaded.vocalClips[0].trimEndSec, 0.0)
        VocalGridRows.ensure(loaded)
        assertEquals(3, loaded.vocalTracks.size)
        assertEquals(listOf("Vocal 1", "Vocal 2", "Vocal 3"),
            loaded.vocalTracks.map { it.name })
        // The old take is untouched, on the first row, at its old bar.
        assertEquals(1, loaded.vocalClips.size)
        assertEquals(loaded.vocalTracks[0].id, loaded.vocalClips[0].trackId)
        assertEquals(2, loaded.vocalClips[0].startBar)
        assertEquals(VocalPreset.ROBOT, loaded.vocalClips[0].preset)
        assertEquals(0.7f, loaded.vocalClips[0].volume)
        // Idempotent, and the migrated song round-trips exactly.
        VocalGridRows.ensure(loaded)
        assertEquals(3, loaded.vocalTracks.size)
        assertEquals(ProjectIO.save(loaded),
            ProjectIO.save(ProjectIO.load(ProjectIO.save(loaded))))
    }

    @Test
    fun existingRowsPreservedExactlyWhenGrowingToThree() {
        val p = song()
        p.vocalTracks.removeAt(2); p.vocalTracks.removeAt(1)
        val lead = p.vocalTracks[0]
        lead.name = "Lead scream"; lead.volume = 0.66f; lead.pan = -0.4f
        lead.preset = VocalPreset.HIGH_TERROR_SCREAM
        lead.params = VocalChain.paramsFor(VocalPreset.HIGH_TERROR_SCREAM)
        lead.params.pitchShift = 5.0
        clip(p, 0, 4.0, 16.0)
        VocalGridRows.ensure(p)
        assertEquals(3, p.vocalTracks.size)
        assertEquals("Lead scream", p.vocalTracks[0].name)
        assertEquals(0.66f, p.vocalTracks[0].volume)
        assertEquals(-0.4f, p.vocalTracks[0].pan)
        assertEquals(VocalPreset.HIGH_TERROR_SCREAM, p.vocalTracks[0].preset)
        assertEquals(5.0, p.vocalTracks[0].params.pitchShift, 0.0)
        assertEquals(1, p.vocalClips.size)
        assertEquals(4.0, p.vocalClips[0].startStep(p.stepsPerBar), 0.0)
        // New rows copy the sound but own their adjustment boxes.
        p.vocalTracks[1].params.pitchShift = -3.0
        assertEquals(5.0, p.vocalTracks[0].params.pitchShift, 0.0)
        assertEquals(0f, p.vocalTracks[1].pan)
        assertFalse(p.vocalTracks[1].mute)
    }

    @Test
    fun moreThanThreeRowsAreNeverTrimmed() {
        val p = song()
        VocalGridRows.addRow(p, "Harmony")
        VocalGridRows.addRow(p, "Ad-libs")
        assertEquals(5, p.vocalTracks.size)
        VocalGridRows.ensure(p)
        assertEquals(5, p.vocalTracks.size)
        assertEquals("Ad-libs", p.vocalTracks[4].name)
    }

    // ---------- vocal row CRUD ----------

    @Test
    fun addDuplicateRenameRemoveVocalRows() {
        val p = song()
        clip(p, 0, 0.0, 16.0)
        val added = VocalGridRows.addRow(p)
        assertEquals(3, added)
        assertEquals(4, p.vocalTracks.size)
        // Duplicate copies settings and blocks, fully independent.
        p.vocalTracks[0].params.pitchShift = 2.0
        val dup = VocalGridRows.duplicateRow(p, 0)
        assertEquals(4, dup)
        assertEquals("Vocal 1 copy", p.vocalTracks[dup].name)
        assertEquals(1, VocalGridRows.blocksOn(p, dup).size)
        assertEquals(0.0,
            VocalGridRows.blocksOn(p, dup)[0].startStep(p.stepsPerBar), 0.0)
        p.vocalTracks[dup].params.pitchShift = -7.0
        p.vocalTracks[dup].volume = 0.2f
        assertEquals(2.0, p.vocalTracks[0].params.pitchShift, 0.0)
        assertEquals(0.9f, p.vocalTracks[0].volume)
        // Rename, blank refused.
        assertTrue(VocalGridRows.renameRow(p, dup, "Double"))
        assertEquals("Double", p.vocalTracks[dup].name)
        assertFalse(VocalGridRows.renameRow(p, dup, "  "))
        assertEquals("Double", p.vocalTracks[dup].name)
        // Remove takes the row's blocks with it, down to the three.
        assertTrue(VocalGridRows.removeRow(p, dup))
        assertEquals(4, p.vocalTracks.size)
        assertEquals(1, p.vocalClips.size)
        assertTrue(VocalGridRows.removeRow(p, 3))
        assertEquals(3, p.vocalTracks.size)
        // The three starting rows stay; blocks are removed instead.
        assertFalse(VocalGridRows.canRemove(p, 0))
        assertFalse(VocalGridRows.removeRow(p, 0))
        assertEquals(3, p.vocalTracks.size)
        assertEquals(1, p.vocalClips.size)
    }

    // ---------- vocal blocks: move/copy/remove/split/trim ----------

    @Test
    fun moveCopyRemoveBlocksAcrossRowsAndSteps() {
        val p = song()
        val c = clip(p, 0, 4.0, 16.0)
        assertTrue(VocalGridRows.moveBlock(p, c, 2, 36.0))
        assertEquals(p.vocalTracks[2].id, c.trackId)
        assertEquals(2, c.startBar)
        assertEquals(4.0, c.startStepOffset, 0.0)
        assertEquals(36.0, c.startStep(p.stepsPerBar), 0.0)
        assertFalse(VocalGridRows.moveBlock(p, c, 2, -1.0))
        assertFalse(VocalGridRows.moveBlock(p, c, 99, 0.0))
        val copy = VocalGridRows.copyBlock(p, c, 1, 52.0)!!
        assertEquals(2, p.vocalClips.size)
        assertEquals(p.vocalTracks[1].id, copy.trackId)
        assertEquals(52.0, copy.startStep(p.stepsPerBar), 0.0)
        copy.volume = 0.3f
        assertEquals(0.9f, c.volume)
        assertTrue(VocalGridRows.removeBlock(p, copy))
        assertEquals(1, p.vocalClips.size)
        assertFalse(VocalGridRows.removeBlock(p, copy))
    }

    @Test
    fun splitBlockPiecesPlayTheirOwnPartOfTheRecording() {
        val p = song()
        // 2 s take = 16 steps at 120 BPM, split halfway at step 8.
        val c = clip(p, 0, 0.0, 16.0)
        val second = VocalGridRows.splitBlock(p, c, 8.0)!!
        assertEquals(2, p.vocalClips.size)
        assertEquals(8.0, c.durationSteps, 0.0)
        assertEquals(0.0, c.trimStartSec, 0.0)
        assertEquals(1.0, c.trimEndSec, 0.001)
        assertEquals(8.0, second.startStep(p.stepsPerBar), 0.0)
        assertEquals(8.0, second.durationSteps, 0.0)
        assertEquals(1.0, second.trimStartSec, 0.001)
        assertEquals(2.0, second.trimEndSec, 0.001)
        // Split outside the block, or at its edges, changes nothing.
        assertNull(VocalGridRows.splitBlock(p, c, 0.0))
        assertNull(VocalGridRows.splitBlock(p, c, 8.0))
        assertNull(VocalGridRows.splitBlock(p, c, 40.0))
        assertEquals(2, p.vocalClips.size)
        // Both halves sound, back to back, in the vocal stem.
        p.musicMute = true
        val stem = Engine.renderVocalStem(p, mapOf("vox.wav" to voice(2.0)))
        assertTrue("first half sounds", rms(stem, 0.1, 0.9) > 0.01)
        assertTrue("second half sounds", rms(stem, 1.1, 1.9) > 0.01)
    }

    @Test
    fun trimBlockStartAndLengthMoveTrimIntoRecording() {
        val p = song()
        val c = clip(p, 1, 16.0, 16.0)
        // Start 4 steps later, half as long: skips 0.5 s into the take.
        assertTrue(VocalGridRows.trimBlock(p, c, 20.0, 8.0))
        assertEquals(20.0, c.startStep(p.stepsPerBar), 0.0)
        assertEquals(8.0, c.durationSteps, 0.0)
        assertEquals(0.5, c.trimStartSec, 0.001)
        assertEquals(1.5, c.trimEndSec, 0.001)
        // Bring the start back: trimmed-off beginning returns.
        assertTrue(VocalGridRows.trimBlock(p, c, 16.0, 16.0))
        assertEquals(0.0, c.trimStartSec, 0.001)
        assertEquals(2.0, c.trimEndSec, 0.001)
        // Cannot bring back more than was trimmed, or go under a step.
        assertTrue(VocalGridRows.trimBlock(p, c, 8.0, 16.0))
        assertEquals(16.0, c.startStep(p.stepsPerBar), 0.0)
        assertEquals(0.0, c.trimStartSec, 0.001)
        assertFalse(VocalGridRows.trimBlock(p, c, 16.0, 0.5))
        assertFalse(VocalGridRows.trimBlock(p, c, -4.0, 8.0))
    }

    @Test
    fun blockPlacementSurvivesSaveLoadExactly() {
        val p = song()
        val c = clip(p, 2, 37.0, 12.0)
        c.trimStartSec = 0.25; c.trimEndSec = 1.75
        val saved = ProjectIO.save(p)
        val loaded = ProjectIO.load(saved)
        assertEquals(3, loaded.vocalTracks.size)
        val lc = loaded.vocalClips[0]
        assertEquals(2, lc.startBar)
        assertEquals(5.0, lc.startStepOffset, 0.0)
        assertEquals(37.0, lc.startStep(loaded.stepsPerBar), 0.0)
        assertEquals(12.0, lc.durationSteps, 0.0)
        assertEquals(0.25, lc.trimStartSec, 0.0)
        assertEquals(1.75, lc.trimEndSec, 0.0)
        assertEquals(p.vocalTracks[2].id, lc.trackId)
        assertEquals(saved, ProjectIO.save(loaded))
    }

    // ---------- engine: offset, trim, length everywhere ----------

    @Test
    fun vocalBlockSoundsAtItsGridStepInMixStemAndExport() {
        val p = song()
        p.musicMute = true
        // Step 20 at 120 BPM = 2.5 s in. 8 steps = 1 s long.
        clip(p, 0, 20.0, 8.0)
        val audio = mapOf("vox.wav" to voice(2.0))
        val mix = Engine.renderProject(p, audio)
        assertTrue("silent before its step", rms(mix, 0.1, 2.3) < 0.001)
        assertTrue("sounds at its step", rms(mix, 2.6, 3.4) > 0.01)
        assertTrue("cut at its block length", rms(mix, 3.8, 4.6) < 0.01)
        val stem = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id, audio)
        assertTrue("stem silent before", rms(stem, 0.1, 2.3) < 0.001)
        assertTrue("stem sounds at step", rms(stem, 2.6, 3.4) > 0.01)
        // WAV export bytes carry the same placement.
        val wav = WavIO.write(mix)
        val back = WavIO.readStereo(wav)
        assertTrue(rms(back, 0.1, 2.3) < 0.001)
        assertTrue(rms(back, 2.6, 3.4) > 0.01)
        // Seeking into the middle of the block starts mid-block.
        val session = RenderSession(p, audio)
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(24.0)
        val chunk = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("seek mid-block sounds", rms(chunk, 0.0, 0.45) > 0.01)
    }

    @Test
    fun trimSkipsIntoRecordingAndDurationCuts() {
        val p = song()
        p.musicMute = true
        // Recording: loud first second, silent second second.
        val take = FloatArray(SAMPLE_RATE * 2) { i ->
            if (i < SAMPLE_RATE) (sin(2.0 * PI * 220.0 * i / SAMPLE_RATE) * 0.5).toFloat()
            else 0f
        }
        val c = clip(p, 0, 0.0, 16.0)
        c.trimStartSec = 1.0; c.trimEndSec = 2.0
        val trimmed = Engine.renderProject(p, mapOf("vox.wav" to take))
        assertTrue("trimmed to the silent half", rms(trimmed, 0.1, 0.9) < 0.001)
        c.trimStartSec = 0.0; c.trimEndSec = -1.0; c.durationSteps = 4.0
        val cut = Engine.renderProject(p, mapOf("vox.wav" to take))
        assertTrue("sounds for its 4 steps", rms(cut, 0.05, 0.45) > 0.01)
        assertTrue("silent after the cut", rms(cut, 0.8, 1.6) < 0.01)
    }

    @Test
    fun perRowAdjustmentsAreEachRowsOwn() {
        val p = song()
        p.musicMute = true
        clip(p, 0, 0.0, 8.0)
        clip(p, 1, 0.0, 8.0)
        // Row 1 hard left and quiet, row 2 hard right and loud,
        // different presets/pitch: each row shaped separately.
        p.vocalTracks[0].pan = -1f; p.vocalTracks[0].volume = 0.4f
        p.vocalTracks[0].preset = VocalPreset.CLEAN
        p.vocalTracks[1].pan = 1f; p.vocalTracks[1].volume = 1.0f
        p.vocalTracks[1].preset = VocalPreset.ROBOT
        p.vocalTracks[1].params = VocalChain.paramsFor(VocalPreset.ROBOT)
        p.vocalTracks[1].params.pitchShift = -5.0
        p.vocalTracks[1].params.toneEq = 0.5f
        p.vocalTracks[1].params.distortionAmount = 0.6f
        p.vocalTracks[1].params.space = 0.8f
        val audio = mapOf("vox.wav" to voice(1.0))
        val left = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id, audio)
        assertTrue("row 1 in the left ear",
            rms(left, 0.1, 0.9, 0) > rms(left, 0.1, 0.9, 1) * 3)
        val right = Engine.renderVocalTrackStem(p, p.vocalTracks[1].id, audio)
        assertTrue("row 2 in the right ear",
            rms(right, 0.1, 0.9, 1) > rms(right, 0.1, 0.9, 0) * 3)
        assertTrue("row 2 louder than row 1",
            rms(right, 0.1, 0.9) > rms(left, 0.1, 0.9))
        // Adjusting row 2 never touches row 1's boxes.
        p.vocalTracks[1].params.pitchShift = 7.0
        assertEquals(0.0, p.vocalTracks[0].params.pitchShift, 0.0)
        assertEquals(VocalPreset.CLEAN, p.vocalTracks[0].preset)
        // Mute/Solo per row.
        p.vocalTracks[0].mute = true
        assertFalse(TrackMix.clipAudible(p, p.vocalClips[0]))
        assertTrue(TrackMix.clipAudible(p, p.vocalClips[1]))
        p.vocalTracks[0].mute = false; p.vocalTracks[0].solo = true
        assertTrue(TrackMix.clipAudible(p, p.vocalClips[0]))
        assertFalse(TrackMix.clipAudible(p, p.vocalClips[1]))
    }

    @Test
    fun recordingLandsOnChosenRowAtPlayheadPatternUnchanged() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        val patternBefore = ProjectIO.save(p)
        val take = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        val row = VocalGridRows.placeRecording(p, take, 2, 40.0, SAMPLE_RATE)
        assertEquals(2, row)
        assertEquals(p.vocalTracks[2].id, take.trackId)
        assertEquals(40.0, take.startStep(p.stepsPerBar), 0.0)
        assertEquals(8.0, take.durationSteps, 0.01)
        assertEquals(1, p.vocalClips.size)
        // Music pattern byte-identical apart from the new vocal block.
        val after = ProjectIO.load(ProjectIO.save(p))
        val before = ProjectIO.load(patternBefore)
        assertEquals(
            before.patterns[0].channels.map { it.notes.size },
            after.patterns[0].channels.map { it.notes.size })
        assertEquals(36, after.patterns[0].channels[0].notes[0].midi)
    }

    // ---------- highlight / copy / cut / paste / duplicate / delete ----------

    /** Chorus: 3 music rows + 1 vocal row, steps 16..31. */
    private fun chorusSong(): Project {
        val p = song()
        val pat = p.patterns[0]
        for (row in 0..2) {
            for (step in listOf(16, 20, 24, 28)) {
                pat.channels[row].notes.add(
                    NoteEvent(step.toDouble(), 1.0, 36 + row * 7, 0.9f))
            }
        }
        pat.channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f)) // verse
        clip(p, 0, 16.0, 16.0)
        return p
    }

    @Test
    fun highlightCopyPasteChorusManyRowsWithRepeat() {
        val p = chorusSong()
        val musicRows = p.patterns[0].channels.size
        // Rows 0..2 music + first vocal row (unified row musicRows).
        val rect = GridSelectionRect(0, musicRows, 16, 31)
        assertTrue(rect.isMixed(musicRows))
        val clipboard = GridSelection.capture(p, 0, musicRows, rect)
        assertEquals(13, clipboard.blockCount) // 12 notes + 1 vocal
        assertEquals(16, clipboard.widthSteps)
        // Paste the chorus twice more, later in the song.
        val result = GridSelection.paste(p, 0, musicRows, clipboard,
            0, 64, repeat = 2)
        assertTrue(result.message, result.success)
        assertEquals(24, result.notesPasted)
        assertEquals(2, result.clipsPasted)
        val pat = p.patterns[0]
        assertEquals(listOf(64, 68, 72, 76),
            pat.channels[0].notes.map { it.startStep.toInt() }
                .filter { it in 64..79 }.sorted())
        assertEquals(listOf(80, 84, 88, 92),
            pat.channels[0].notes.map { it.startStep.toInt() }
                .filter { it in 80..95 }.sorted())
        assertEquals(listOf(16.0, 64.0, 80.0),
            p.vocalClips.map { it.startStep(p.stepsPerBar) }.sorted())
        // Original chorus untouched, verse untouched.
        assertTrue(pat.channels[0].notes.any { it.startStep == 0.0 })
        assertEquals(4, pat.channels[1].notes.count { it.startStep in 16.0..31.0 })
    }

    @Test
    fun vocalOnlySelectionCopiesToAnotherVocalRow() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        clip(p, 0, 0.0, 16.0)
        clip(p, 0, 32.0, 8.0)
        val rect = GridSelectionRect(musicRows, musicRows, 0, 15)
        val clipboard = GridSelection.capture(p, 0, musicRows, rect)
        assertEquals(1, clipboard.blockCount)
        assertTrue(clipboard.rows[0].vocal)
        val result = GridSelection.paste(p, 0, musicRows, clipboard,
            musicRows + 2, 48)
        assertTrue(result.message, result.success)
        assertEquals(3, p.vocalClips.size)
        val pasted = p.vocalClips.last()
        assertEquals(p.vocalTracks[2].id, pasted.trackId)
        assertEquals(48.0, pasted.startStep(p.stepsPerBar), 0.0)
        assertEquals(16.0, pasted.durationSteps, 0.0)
        // Clipboard is independent: editing the original changes nothing pasted.
        p.vocalClips[0].volume = 0.1f
        assertEquals(0.9f, pasted.volume)
    }

    @Test
    fun pasteTypeMismatchRefusedAndNothingChanges() {
        val p = chorusSong()
        val musicRows = p.patterns[0].channels.size
        val before = ProjectIO.save(p)
        // Vocal row copied, pasted onto a music row: refused.
        val vocalClip = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(musicRows, musicRows, 16, 31))
        val bad1 = GridSelection.paste(p, 0, musicRows, vocalClip, 0, 64)
        assertFalse(bad1.success)
        assertTrue(bad1.message.contains("music row"))
        // Music rows copied, pasted onto vocal rows: refused.
        val musicClip = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(0, 2, 16, 31))
        val bad2 = GridSelection.paste(p, 0, musicRows, musicClip,
            musicRows, 64)
        assertFalse(bad2.success)
        assertTrue(bad2.message.contains("vocal row"))
        // Mixed highlight shifted by one row: also refused whole.
        val mixed = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(0, musicRows, 16, 31))
        val bad3 = GridSelection.paste(p, 0, musicRows, mixed, 1, 64)
        assertFalse(bad3.success)
        // Off the bottom of the grid: refused, no partial paste.
        val bad4 = GridSelection.paste(p, 0, musicRows, mixed,
            musicRows + 1, 64)
        assertFalse(bad4.success)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test
    fun cutDeleteDuplicateSelectionAndUndo() {
        val p = chorusSong()
        val musicRows = p.patterns[0].channels.size
        val rect = GridSelectionRect(0, musicRows, 16, 31)
        // Duplicate: chorus again right after itself.
        val snapshot = GridSelection.snapshot(p)
        val dup = GridSelection.duplicateSelection(p, 0, musicRows, rect)
        assertTrue(dup.message, dup.success)
        assertEquals(listOf(16.0, 32.0),
            p.vocalClips.map { it.startStep(p.stepsPerBar) }.sorted())
        assertEquals(4, p.patterns[0].channels[0].notes
            .count { it.startStep in 32.0..47.0 })
        // Undo restores the exact song from before.
        val restored = GridSelection.restore(snapshot)
        assertEquals(snapshot, ProjectIO.save(restored))
        assertEquals(1, restored.vocalClips.size)
        // Cut picks it up and removes it; paste puts it back later.
        val clipboard = GridSelection.cut(p, 0, musicRows, rect)
        assertEquals(13, clipboard.blockCount)
        assertEquals(0, p.patterns[0].channels[0].notes
            .count { it.startStep in 16.0..31.0 })
        assertEquals(1, p.vocalClips.size) // the duplicate at 32 stays
        val back = GridSelection.paste(p, 0, musicRows, clipboard, 0, 96)
        assertTrue(back.message, back.success)
        assertEquals(listOf(32.0, 96.0),
            p.vocalClips.map { it.startStep(p.stepsPerBar) }.sorted())
        // Delete selection removes without copying.
        val removed = GridSelection.deleteSelection(p, 0, musicRows,
            GridSelectionRect(0, musicRows, 96, 111))
        assertEquals(13, removed)
        assertEquals(1, p.vocalClips.size)
        // Empty highlight: plain refusal, nothing changes.
        val empty = GridSelection.duplicateSelection(p, 0, musicRows,
            GridSelectionRect(0, 0, 200, 215))
        assertFalse(empty.success)
    }

    @Test
    fun pasteReplacesBlocksInLandingRegion() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[0].notes.add(NoteEvent(16.0, 1.0, 50, 0.9f))
        p.patterns[0].channels[0].notes.add(NoteEvent(20.0, 1.0, 51, 0.9f))
        val clipboard = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(0, 0, 0, 15))
        val result = GridSelection.paste(p, 0, musicRows, clipboard, 0, 16)
        assertTrue(result.message, result.success)
        val steps = p.patterns[0].channels[0].notes
            .map { it.startStep.toInt() to it.midi }.sortedBy { it.first }
        assertEquals(listOf(0 to 36, 16 to 36), steps)
    }

    @Test
    fun oneRowOneStepSelection() {
        val p = song()
        val musicRows = p.patterns[0].channels.size
        p.patterns[0].channels[5].notes.add(NoteEvent(8.0, 2.0, 38, 0.9f))
        val clipboard = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(5, 5, 8, 8))
        assertEquals(1, clipboard.blockCount)
        val result = GridSelection.paste(p, 0, musicRows, clipboard, 5, 24,
            repeat = 4)
        assertTrue(result.message, result.success)
        assertEquals(listOf(8, 24, 25, 26, 27),
            p.patterns[0].channels[5].notes.map { it.startStep.toInt() }.sorted())
    }
}
