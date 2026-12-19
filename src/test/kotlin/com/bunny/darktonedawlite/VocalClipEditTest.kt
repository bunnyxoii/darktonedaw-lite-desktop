package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.LoopRegion
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalClipEdit
import com.bunny.darktonedawlite.engine.VocalGridRows
import com.bunny.darktonedawlite.engine.VocalMusicMatch
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.VocalStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v3.26 voice clip editing: cut, copy a certain part, paste
 * insert / overwrite / overlay, take out a part (gap or close),
 * edit a small part with its own effect, crossfade edges and
 * per-piece volume — non-destructive, undoable, old songs exact.
 * 120 BPM throughout: one step = 0.125 s.
 */
class VocalClipEditTest {

    private fun project(): Project {
        val p = Project(); p.bpm = 120.0
        VocalGridRows.ensure(p)
        // A pattern note that must never move.
        p.patterns[0].channels.first { it.instrument == InstrumentId.BASS }
            .notes.add(NoteEvent(0.0, 4.0, 38, 0.95f))
        p.blocks.add(com.bunny.darktonedawlite.engine.Block(0, 0))
        p.blocks.add(com.bunny.darktonedawlite.engine.Block(0, 1))
        return p
    }

    /** One 32-step block at step 0 on row 0, clean, whole take. */
    private fun block(p: Project, row: Int = 0, at: Double = 0.0,
                      steps: Double = 32.0, file: String = "take.wav"): VocalClip {
        val c = VocalClip(file, 0, VocalPreset.CLEAN)
        c.durationSteps = steps
        c.trimEndSec = steps * 0.125
        p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, row, at)
        return c
    }

    private fun row(p: Project, row: Int = 0): List<VocalClip> =
        VocalGridRows.blocksOn(p, row)

    private fun spans(p: Project, row: Int = 0): List<Pair<Double, Double>> =
        row(p, row).map { it.startStep(p.stepsPerBar) to it.durationSteps }

    private fun tone(seconds: Double, hz: Double = 220.0, amp: Double = 0.4): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) out[i] = (sin(2 * PI * hz * i / 48000.0) * amp).toFloat()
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

    @Test fun splitAtPlayheadAndCropKeepTheRecordingWhole() {
        val p = project(); val c = block(p)
        val r = VocalClipEdit.splitAt(p, c, 12.0)
        assertTrue(r.message, r.ok)
        assertEquals(listOf(0.0 to 12.0, 12.0 to 20.0), spans(p))
        // Second piece plays from 12 steps into the same recording.
        assertEquals(1.5, row(p)[1].trimStartSec, 0.001)
        assertEquals(4.0, row(p)[1].trimEndSec, 0.001)
        assertEquals("take.wav", row(p)[1].fileName)
        // Crop the second piece to squares 17..24 (steps 16..24).
        val crop = VocalClipEdit.cropTo(p, row(p)[1], 16.0, 24.0)
        assertTrue(crop.message, crop.ok)
        assertEquals(listOf(0.0 to 12.0, 16.0 to 8.0), spans(p))
        assertEquals(2.0, row(p)[1].trimStartSec, 0.001)
        assertEquals(3.0, row(p)[1].trimEndSec, 0.001)
        // Split outside / crop outside: plain no, nothing changes.
        val before = ProjectIO.save(p)
        assertFalse(VocalClipEdit.splitAt(p, row(p)[0], 12.0).ok)
        assertFalse(VocalClipEdit.cropTo(p, row(p)[0], 0.0, 40.0).ok)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test fun copyCertainPartPasteInsertPushesLaterVoice() {
        val p = project(); block(p); block(p, at = 32.0, steps = 16.0, file = "later.wav")
        val copy = VocalClipEdit.copyPart(p, 0, 8.0, 16.0)
        assertTrue(copy.message, copy.ok)
        assertNotNull(copy.clipboard)
        // Copying changes nothing in the song.
        assertEquals(listOf(0.0 to 32.0, 32.0 to 16.0), spans(p))
        val paste = VocalClipEdit.pasteInsert(p, 0, copy.clipboard, 32.0)
        assertTrue(paste.message, paste.ok)
        // Inserted 8 steps at 32; the later block pushed to 40.
        assertEquals(listOf(0.0 to 32.0, 32.0 to 8.0, 40.0 to 16.0), spans(p))
        // Pasted piece is the copied part of the recording (1s..2s).
        assertEquals(1.0, row(p)[1].trimStartSec, 0.001)
        assertEquals(2.0, row(p)[1].trimEndSec, 0.001)
        // Paste again: independent copy, pushes again.
        val again = VocalClipEdit.pasteInsert(p, 0, copy.clipboard, 32.0)
        assertTrue(again.ok)
        assertEquals(48.0, row(p).last().startStep(p.stepsPerBar), 0.001)
        row(p)[1].volume = 0.11f
        assertTrue(row(p)[2].volume != 0.11f)
    }

    @Test fun insertInsideABlockCutsItAndPushesTheRest() {
        val p = project(); block(p)
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        val paste = VocalClipEdit.pasteInsert(p, 0, copy.clipboard, 16.0)
        assertTrue(paste.message, paste.ok)
        assertEquals(listOf(0.0 to 16.0, 16.0 to 8.0, 24.0 to 16.0), spans(p))
        // The pushed rest still plays the recording from 2s on.
        assertEquals(2.0, row(p)[2].trimStartSec, 0.001)
    }

    @Test fun pasteOverwriteDropsOverAPartAndCrossfades() {
        val p = project(); block(p)
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        val paste = VocalClipEdit.pasteOverwrite(p, 0, copy.clipboard, 12.0)
        assertTrue(paste.message, paste.ok)
        // Underlying cut at both edges: 0..12, pasted 12..20, 20..32.
        assertEquals(listOf(0.0 to 12.0, 12.0 to 8.0, 20.0 to 12.0), spans(p))
        assertEquals(2.5, row(p)[2].trimStartSec, 0.001) // resumes at 20 steps
        // Crossfade edges on all three joins.
        assertEquals(0.5, row(p)[0].fadeOutSteps, 0.001)
        assertEquals(0.5, row(p)[1].fadeInSteps, 0.001)
        assertEquals(0.5, row(p)[1].fadeOutSteps, 0.001)
        assertEquals(0.5, row(p)[2].fadeInSteps, 0.001)
        assertEquals(0.0, row(p)[0].fadeInSteps, 0.001)
    }

    @Test fun pasteOverlayHearsBothWithOwnVolume() {
        val p = project()
        p.vocalTracks[0].preset = VocalPreset.CLEAN
        p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
        block(p, steps = 16.0)
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 16.0)
        val paste = VocalClipEdit.pasteOverlay(p, 0, copy.clipboard, 0.0)
        assertTrue(paste.message, paste.ok)
        // Underneath untouched, overlay on top of it.
        assertEquals(2, row(p).size)
        assertTrue(row(p).all { it.startStep(p.stepsPerBar) == 0.0 && it.durationSteps == 16.0 })
        val overlay = paste.clip!!
        assertEquals(0.5, overlay.fadeInSteps, 0.001)
        VocalClipEdit.setPieceLevels(overlay, 0.5, 0.0, 0.0, 0.0)
        // Export hears both: overlay at half volume over the same
        // tone is clearly louder than one piece alone.
        val audio = mapOf("take.wav" to tone(2.0))
        val both = Engine.renderVocalStem(p, audio, emptyMap(), emptyMap())
        val single = project(); block(single, steps = 16.0)
        single.vocalTracks[0].preset = VocalPreset.CLEAN
        single.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
        val one = Engine.renderVocalStem(single, audio, emptyMap(), emptyMap())
        assertTrue("both ${rms(both, 0.2, 1.8)} one ${rms(one, 0.2, 1.8)}",
            rms(both, 0.2, 1.8) > rms(one, 0.2, 1.8) * 1.25)
    }

    @Test fun deletePartLeaveGapAndCloseGap() {
        val p = project(); block(p)
        val del = VocalClipEdit.deletePart(p, 0, 8.0, 16.0, closeGap = false)
        assertTrue(del.message, del.ok)
        assertEquals(listOf(0.0 to 8.0, 16.0 to 16.0), spans(p))
        assertEquals(2.0, row(p)[1].trimStartSec, 0.001)

        val q = project(); block(q); block(q, at = 32.0, steps = 16.0, file = "later.wav")
        val close = VocalClipEdit.deletePart(q, 0, 8.0, 16.0, closeGap = true)
        assertTrue(close.message, close.ok)
        // 0..8, rest slides to 8..24, later block 32 -> 24.
        assertEquals(listOf(0.0 to 8.0, 8.0 to 16.0, 24.0 to 16.0), spans(q))
        assertEquals(2.0, row(q)[1].trimStartSec, 0.001)
        // Deleting silence is a plain no.
        val before = ProjectIO.save(q)
        assertFalse(VocalClipEdit.deletePart(q, 0, 64.0, 72.0, false).ok)
        assertEquals(before, ProjectIO.save(q))
    }

    @Test fun editSmallPartOnlyGetsItsOwnEffect() {
        val p = project(); block(p)
        val track = p.vocalTracks[0]
        VocalStack.ensure(track)
        val iso = VocalClipEdit.isolatePart(p, 0, 8.0, 16.0)
        assertTrue(iso.message, iso.ok)
        assertEquals(listOf(0.0 to 8.0, 8.0 to 8.0, 16.0 to 16.0), spans(p))
        val piece = iso.clip!!
        assertTrue(piece.ownEffect)
        assertFalse(row(p)[0].ownEffect)
        assertFalse(row(p)[2].ownEffect)
        // Starts from the row sound, then changes alone.
        assertEquals(track.preset, piece.preset)
        VocalStack.replaceLayer(piece, 0, VocalPreset.VOICE_PITCHER_FEMININE,
            VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE))
        piece.effectLayers[0].params.pitchShift = 5.0
        VocalStack.addPreset(piece, VocalPreset.ROBOT)
        assertEquals(2, piece.effectLayers.size)
        // Row edits afterwards do not touch the piece.
        VocalStack.replaceLayer(track, 0, VocalPreset.DEMON_GROWL,
            VocalChain.paramsFor(VocalPreset.DEMON_GROWL))
        VocalStack.syncToClips(p, track)
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, piece.preset)
        assertEquals(5.0, piece.effectLayers[0].params.pitchShift, 0.001)
        assertEquals(VocalPreset.DEMON_GROWL, row(p)[0].effectLayers[0].preset)
        // Vocal Music Match on the row leaves the piece alone too.
        VocalMusicMatch.apply(p, track)
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, piece.preset)
        assertEquals(5.0, piece.effectLayers[0].params.pitchShift, 0.001)
        // Back to the row effect when she asks.
        assertTrue(VocalClipEdit.useRowEffect(piece).ok)
        assertFalse(piece.ownEffect)
    }

    @Test fun ownEffectPieceSoundsDifferentInExport() {
        fun render(ownPitch: Double?): FloatArray {
            val p = project()
            p.vocalTracks[0].preset = VocalPreset.CLEAN
            p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
            block(p, steps = 16.0)
            if (ownPitch != null) {
                val iso = VocalClipEdit.isolatePart(p, 0, 0.0, 16.0)
                val piece = iso.clip!!
                VocalStack.replaceLayer(piece, 0, VocalPreset.CLEAN,
                    VocalChain.paramsFor(VocalPreset.CLEAN))
                piece.effectLayers[0].params.pitchShift = ownPitch
                piece.effectLayers[0].params.words = 0f
                piece.effectLayers[0].params.cluster = 0f
                piece.effectLayers[0].params.monster = 0f
            }
            return Engine.renderVocalStem(
                p, mapOf("take.wav" to tone(2.0)), emptyMap(), emptyMap())
        }
        val plain = render(null)
        val pitched = render(12.0)
        var diff = 0.0
        for (i in plain.indices) { val d = plain[i] - pitched[i]; diff += d * d }
        assertTrue("diff ${sqrt(diff / plain.size)}", sqrt(diff / plain.size) > 0.02)
    }

    @Test fun copySpanningBlocksAndGapsPastesTheShape() {
        val p = project()
        block(p, at = 0.0, steps = 8.0)
        block(p, at = 16.0, steps = 8.0, file = "two.wav")
        val copy = VocalClipEdit.copyPart(p, 0, 4.0, 20.0)
        assertTrue(copy.message, copy.ok)
        assertEquals(2, copy.clipboard!!.segments.size)
        assertEquals(16.0, copy.clipboard!!.lengthSteps, 0.001)
        val paste = VocalClipEdit.pasteOverlay(p, 1, copy.clipboard, 32.0)
        assertTrue(paste.message, paste.ok)
        // Gap shape kept: pieces at 32 (4 steps) and 44 (4 steps).
        assertEquals(listOf(32.0 to 4.0, 44.0 to 4.0), spans(p, 1))
    }

    @Test fun crossfadeGainIsSmoothAndFadesExport() {
        assertEquals(0f, VocalClipEdit.fadeGain(0, 48000, 6000, 6000), 0.001f)
        assertEquals(1f, VocalClipEdit.fadeGain(24000, 48000, 6000, 6000), 0.001f)
        val mid = VocalClipEdit.fadeGain(3000, 48000, 6000, 6000)
        assertTrue(mid in 0.4f..0.6f)
        assertEquals(0f, VocalClipEdit.fadeGain(48000, 48000, 6000, 6000), 0.001f)

        val p = project()
        p.vocalTracks[0].preset = VocalPreset.CLEAN
        p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
        val c = block(p, steps = 16.0)
        VocalClipEdit.crossfadeEdges(c, 8.0) // 1s in, 1s out
        val out = Engine.renderVocalStem(
            p, mapOf("take.wav" to tone(2.0)), emptyMap(), emptyMap())
        assertTrue("start ${rms(out, 0.0, 0.15)} mid ${rms(out, 0.9, 1.1)}",
            rms(out, 0.0, 0.15) < rms(out, 0.9, 1.1) * 0.5)
        assertTrue("end ${rms(out, 1.85, 2.0)}", rms(out, 1.85, 2.0) < rms(out, 0.9, 1.1) * 0.5)
    }

    @Test fun perPieceVolumeAndPanInExport() {
        val p = project()
        p.vocalTracks[0].preset = VocalPreset.CLEAN
        p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
        val c = block(p, steps = 16.0)
        VocalClipEdit.setPieceLevels(c, 0.9, -1.0, 0.0, 0.0) // hard left
        val out = Engine.renderVocalStem(
            p, mapOf("take.wav" to tone(2.0)), emptyMap(), emptyMap())
        var left = 0.0; var right = 0.0
        for (i in 0 until minOf(out.size / 2, 48000)) {
            left += abs(out[i * 2].toDouble()); right += abs(out[i * 2 + 1].toDouble())
        }
        assertTrue("L $left R $right", left > right * 3)
    }

    @Test fun saveLoadRoundTripAndOldSongsUnchanged() {
        val p = project(); block(p)
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        VocalClipEdit.pasteOverlay(p, 0, copy.clipboard, 16.0)
        VocalClipEdit.isolatePart(p, 0, 8.0, 12.0)
        val saved = ProjectIO.save(p)
        assertTrue(saved.contains("\"ownEffect\": true"))
        assertTrue(saved.contains("\"fadeInSteps\""))
        val back = ProjectIO.load(saved)
        assertEquals(p.vocalClips.size, back.vocalClips.size)
        val ownBack = back.vocalClips.first { it.ownEffect }
        assertEquals(8.0, ownBack.startStep(back.stepsPerBar), 0.001)
        assertTrue(back.vocalClips.any { it.fadeInSteps == 0.5 })
        // Re-saving the loaded song is stable.
        assertEquals(saved, ProjectIO.save(back))

        // An old song (no clip-edit fields) loads exact and saves
        // without inventing any clip-edit fields.
        val old = """{"name":"Old","bpm":120,"patterns":[],"blocks":[],
          "vocalTracks":[{"id":1,"name":"Vocal 1","preset":"CLEAN"}],
          "vocalClips":[{"file":"take.wav","bar":1,"preset":"CLEAN","volume":0.9,
            "track":1,"stepOffset":0,"durationSteps":16,"trimStart":0,"trimEnd":2}]}"""
        val oldP = ProjectIO.load(old)
        assertEquals(1, oldP.vocalClips.size)
        assertFalse(oldP.vocalClips[0].ownEffect)
        assertEquals(0.0, oldP.vocalClips[0].fadeInSteps, 0.001)
        val oldSaved = ProjectIO.save(oldP)
        assertFalse(oldSaved.contains("ownEffect"))
        assertFalse(oldSaved.contains("fadeInSteps"))
    }

    @Test fun undoSnapshotRestoresBeforeEveryEdit() {
        val p = project(); block(p)
        val snapshot = ProjectIO.save(p) // what pushUndo() stores
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        VocalClipEdit.pasteOverwrite(p, 0, copy.clipboard, 8.0)
        VocalClipEdit.deletePart(p, 0, 20.0, 24.0, closeGap = true)
        VocalClipEdit.isolatePart(p, 0, 0.0, 4.0)
        assertTrue(p.vocalClips.size > 1)
        val restored = ProjectIO.load(snapshot)
        assertEquals(1, restored.vocalClips.size)
        assertEquals(32.0, restored.vocalClips[0].durationSteps, 0.001)
        assertFalse(restored.vocalClips[0].ownEffect)
    }

    @Test fun badEditsChangeNothingAndSayWhy() {
        val p = project(); block(p)
        val unknown = VocalClip("mystery.wav", 4, VocalPreset.CLEAN)
        p.vocalClips.add(unknown) // durationSteps 0, starts step 64
        val before = ProjectIO.save(p)
        val notesBefore = p.patterns[0].channels.sumOf { it.notes.size }
        assertFalse(VocalClipEdit.copyPart(p, 0, 16.0, 8.0).ok)      // backwards
        assertFalse(VocalClipEdit.copyPart(p, 0, -4.0, 8.0).ok)      // negative
        assertFalse(VocalClipEdit.copyPart(p, 0, 40.0, 48.0).ok)     // silence
        assertFalse(VocalClipEdit.copyPart(p, 9, 0.0, 8.0).ok)       // no row
        assertFalse(VocalClipEdit.pasteInsert(p, 0, null, 0.0).ok)   // no copy
        assertFalse(VocalClipEdit.pasteOverlay(p, 0, null, -1.0).ok)
        assertFalse(VocalClipEdit.deletePart(p, 0, 8.0, 8.0, false).ok)
        assertFalse(VocalClipEdit.isolatePart(p, 0, 40.0, 48.0).ok)
        // Range reaching the unknown-length block refuses plainly.
        val r = VocalClipEdit.deletePart(p, 0, 0.0, 80.0, false)
        assertFalse(r.ok); assertTrue(r.message.contains("does not know its length"))
        assertEquals(before, ProjectIO.save(p))
        assertEquals(notesBefore, p.patterns[0].channels.sumOf { it.notes.size })
    }

    @Test fun combinationsAndSectionLoopStillWork() {
        val p = project(); block(p)
        // Cut, copy a part, overlay it, isolate a small part,
        // delete a part closing the gap — one after another.
        assertTrue(VocalClipEdit.splitAt(p, row(p)[0], 16.0).ok)
        val copy = VocalClipEdit.copyPart(p, 0, 16.0, 24.0)
        assertTrue(VocalClipEdit.pasteOverlay(p, 0, copy.clipboard, 0.0).ok)
        assertTrue(VocalClipEdit.isolatePart(p, 0, 4.0, 8.0).ok)
        assertTrue(VocalClipEdit.deletePart(p, 0, 24.0, 28.0, closeGap = true).ok)
        // Section Loop over the edited voice still renders.
        LoopRegion.setFromUiNumbers(p, 1, 16)
        assertTrue(p.loopRegionOn)
        val out = Engine.renderProject(
            p, mapOf("take.wav" to tone(4.0)), emptyMap(), emptyMap(), emptyMap())
        assertTrue(rms(out, 0.2, 1.5) > 0.01)
        // Pattern note untouched through all of it.
        val bass = p.patterns[0].channels.first { it.instrument == InstrumentId.BASS }
        assertEquals(1, bass.notes.size)
        assertEquals(0.0, bass.notes[0].startStep, 0.001)
    }

    @Test fun stressManyPiecesStayConsistent() {
        val p = project(); block(p, steps = 256.0)
        // 64 splits -> 65 pieces.
        var at = 4.0
        while (at < 256.0) {
            val target = row(p).first {
                val s = it.startStep(p.stepsPerBar)
                at > s && at < s + it.durationSteps
            }
            assertTrue(VocalClipEdit.splitAt(p, target, at).ok)
            at += 4.0
        }
        assertEquals(64, row(p).size)
        // Copy the whole row part and overlay it on row 2, twice.
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 256.0)
        assertTrue(copy.ok)
        assertEquals(64, copy.clipboard!!.segments.size)
        assertTrue(VocalClipEdit.pasteOverlay(p, 1, copy.clipboard, 0.0).ok)
        assertTrue(VocalClipEdit.pasteInsert(p, 1, copy.clipboard, 256.0).ok)
        assertEquals(128, row(p, 1).size)
        // Delete half of row 2 closing the gap.
        assertTrue(VocalClipEdit.deletePart(p, 1, 0.0, 256.0, closeGap = true).ok)
        // Save/load keeps every piece.
        val back = ProjectIO.load(ProjectIO.save(p))
        assertEquals(p.vocalClips.size, back.vocalClips.size)
        // Every piece still points into the one recording.
        assertTrue(back.vocalClips.all { it.fileName == "take.wav" && it.trimStartSec >= 0 })
    }

    @Test fun exportIncludesEditsNotTheDeletedPart() {
        val p = project()
        p.vocalTracks[0].preset = VocalPreset.CLEAN
        p.vocalTracks[0].params = VocalChain.paramsFor(VocalPreset.CLEAN)
        block(p, steps = 32.0) // 4 seconds
        assertTrue(VocalClipEdit.deletePart(p, 0, 8.0, 24.0, closeGap = false).ok)
        val out = Engine.renderVocalStem(
            p, mapOf("take.wav" to tone(4.0)), emptyMap(), emptyMap())
        assertTrue("kept ${rms(out, 0.1, 0.9)}", rms(out, 0.1, 0.9) > 0.05)
        assertTrue("gap ${rms(out, 1.3, 2.7)}", rms(out, 1.3, 2.7) < 0.02)
        assertTrue("kept2 ${rms(out, 3.1, 3.9)}", rms(out, 3.1, 3.9) > 0.05)
    }
}
