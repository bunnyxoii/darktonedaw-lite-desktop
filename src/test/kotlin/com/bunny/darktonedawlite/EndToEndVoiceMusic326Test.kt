package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Block
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.LoopRegion
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.StudioTools
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalClipEdit
import com.bunny.darktonedawlite.engine.VocalGridRows
import com.bunny.darktonedawlite.engine.VocalMusicMatch
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.VocalStack
import com.bunny.darktonedawlite.engine.WavIO
import com.bunny.darktonedawlite.engine.bakeVocalStack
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
 * End-to-end scenario, the way a song is actually made (v3.26):
 * put a voice in over music, chop it up, copy/paste parts every
 * way, edit one small part with its own effect, play with layers
 * and bake, Vocal Music Match, edit the music, edit the voice
 * again, then render/export, save/load and undo — asserting the
 * song still sounds (finite, non-silent, in the right windows)
 * and nothing moved that should not have moved.
 *
 * 120 BPM throughout the main scenario: one step = 0.125 s.
 */
class EndToEndVoiceMusic326Test {

    // ---------- helpers ----------

    /** A sung take: a different pitch each second, a little
     *  leading silence, harmonics so effects have something to
     *  bite on. [seconds] long at 48 kHz mono. */
    private fun voice(seconds: Int, baseHz: Double = 220.0,
                      leadingSilenceSec: Double = 0.25): FloatArray {
        val out = FloatArray(seconds * 48000)
        val scale = doubleArrayOf(1.0, 1.122, 1.189, 1.335, 1.498, 1.587, 1.782, 2.0)
        for (i in out.indices) {
            val t = i / 48000.0
            if (t < leadingSilenceSec) continue
            val seg = minOf(seconds - 1, t.toInt())
            val hz = baseHz * scale[seg % scale.size]
            val env = 0.75 + 0.25 * sin(2 * PI * 2.0 * t)
            out[i] = ((sin(2 * PI * hz * t) * 0.30 +
                sin(2 * PI * hz * 2 * t) * 0.12 +
                sin(2 * PI * hz * 3 * t) * 0.05) * env).toFloat()
        }
        return out
    }

    private fun tone(seconds: Double, hz: Double, amp: Double = 0.35): FloatArray {
        val out = FloatArray((seconds * 48000).toInt())
        for (i in out.indices) {
            out[i] = (sin(2 * PI * hz * i / 48000.0) * amp +
                sin(2 * PI * hz * 2 * i / 48000.0) * amp * 0.3).toFloat()
        }
        return out
    }

    /** RMS of interleaved stereo between two times. */
    private fun rms(a: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * 48000).toInt() * 2
        val to = minOf(a.size, (toSec * 48000).toInt() * 2)
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += a[i].toDouble() * a[i]
        return sqrt(sum / (to - from))
    }

    private fun assertFiniteNonSilent(name: String, a: FloatArray, minRms: Double = 0.005) {
        assertTrue("$name is empty", a.isNotEmpty())
        var peak = 0f
        for (s in a) {
            assertTrue("$name has a non-finite sample", s.isFinite())
            if (abs(s) > peak) peak = abs(s)
        }
        assertTrue("$name peak $peak", peak > 0.02f)
        assertTrue("$name rms ${rms(a, 0.0, a.size / 96000.0)}",
            rms(a, 0.0, a.size / 96000.0) > minRms)
    }

    private fun row(p: Project, row: Int = 0): List<VocalClip> =
        VocalGridRows.blocksOn(p, row)

    private fun spans(p: Project, row: Int = 0): List<Pair<Double, Double>> =
        row(p, row).map { it.startStep(p.stepsPerBar) to it.durationSteps }
            .sortedWith(compareBy({ it.first }, { it.second }))

    private fun pieceAt(p: Project, row: Int, start: Double, dur: Double): VocalClip =
        row(p, row).first {
            abs(it.startStep(p.stepsPerBar) - start) < 0.001 &&
                abs(it.durationSteps - dur) < 0.001
        }

    private fun musicNotes(p: Project): List<List<Triple<Double, Int, Double>>> =
        p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.lengthSteps) }
        }

    /** D-minor music on a 32-step pattern, placed for 8 bars. */
    private fun songWithMusic(): Project {
        val p = Project()
        p.name = "E2E voice and music"
        p.bpm = 120.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]
        val kick = pat.channels.first { it.instrument == InstrumentId.KICK }
        for (s in 0..28 step 4) kick.notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        val hat = pat.channels.first { it.instrument == InstrumentId.HAT }
        for (s in 2..30 step 4) hat.notes.add(NoteEvent(s.toDouble(), 1.0, 42, 0.6f))
        val bass = pat.channels.first { it.instrument == InstrumentId.BASS }
        bass.notes.add(NoteEvent(0.0, 4.0, 38, 0.95f))   // D2
        bass.notes.add(NoteEvent(8.0, 4.0, 45, 0.9f))    // A2
        bass.notes.add(NoteEvent(16.0, 4.0, 38, 0.95f))
        bass.notes.add(NoteEvent(24.0, 4.0, 41, 0.9f))   // F2
        val pad = pat.channels.first { it.instrument == InstrumentId.PAD }
        pad.shape.tone = 0.4f; pad.reverbSend = 0.6f; pad.delaySend = 0.3f
        for (midi in listOf(62, 65, 69)) {                // D F A
            pad.notes.add(NoteEvent(0.0, 16.0, midi, 0.8f))
            pad.notes.add(NoteEvent(16.0, 16.0, midi, 0.8f))
        }
        val lead = pat.channels.first { it.instrument == InstrumentId.LEAD }
        lead.shape.tone = 0.3f; lead.reverbSend = 0.5f; lead.delaySend = 0.35f
        for ((step, midi) in listOf(0 to 74, 4 to 72, 8 to 69, 12 to 65,
                                    16 to 74, 20 to 72, 24 to 69, 28 to 65)) {
            lead.notes.add(NoteEvent(step.toDouble(), 2.0, midi, 0.85f))
        }
        for (bar in listOf(0, 2, 4, 6)) p.blocks.add(Block(0, bar))
        // Both vocal rows start clean so windows are predictable.
        for (t in p.vocalTracks) {
            t.preset = VocalPreset.CLEAN
            t.params = VocalChain.paramsFor(VocalPreset.CLEAN)
            t.effectLayers.clear()
            VocalStack.ensure(t)
        }
        return p
    }

    // ---------- the main scenario ----------

    @Test fun voiceInChopModifyMatchEditMusicEditVoiceAgainExport() {
        var p = songWithMusic()
        val take = voice(8)                       // 64 steps at 120 BPM
        val takeBefore = take.copyOf()
        val harmony = voice(4, baseHz = 330.0, leadingSilenceSec = 0.0)
        val audio = mutableMapOf("take.wav" to take, "harmony.wav" to harmony)
        val undoStack = mutableListOf<String>()
        fun pushUndo() { undoStack.add(ProjectIO.save(p)) }

        // -- 1. Voice in, over the music grid.
        val leadClip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        assertEquals(0, VocalGridRows.placeRecording(p, leadClip, 0, 0.0, take.size))
        assertEquals(64.0, leadClip.durationSteps, 0.001)
        val harmClip = VocalClip("harmony.wav", 0, VocalPreset.CLEAN)
        assertEquals(1, VocalGridRows.placeRecording(p, harmClip, 1, 64.0, harmony.size))
        assertEquals(listOf(0.0 to 64.0), spans(p, 0))
        assertEquals(listOf(64.0 to 32.0), spans(p, 1))
        val notesAtStart = musicNotes(p)

        // Play with music: pattern loop and full render both sound,
        // voice is in the first half, harmony in the second.
        val loop = Engine.renderPatternLoop(p, 0, 2, audio)
        assertFiniteNonSilent("pattern loop", loop)
        val early = Engine.renderVocalStem(p, audio)
        assertFiniteNonSilent("early vocal stem", early)
        assertTrue("lead voice 1-2s ${rms(early, 1.0, 2.0)}", rms(early, 1.0, 2.0) > 0.02)
        assertTrue("harmony 9-10s ${rms(early, 9.0, 10.0)}", rms(early, 9.0, 10.0) > 0.02)

        // -- 2. Chop it up: split, split again.
        pushUndo()
        assertTrue(VocalClipEdit.splitAt(p, pieceAt(p, 0, 0.0, 64.0), 16.0).ok)
        assertTrue(VocalClipEdit.splitAt(p, pieceAt(p, 0, 16.0, 48.0), 32.0).ok)
        assertEquals(listOf(0.0 to 16.0, 16.0 to 16.0, 32.0 to 32.0), spans(p, 0))
        assertEquals(2.0, pieceAt(p, 0, 16.0, 16.0).trimStartSec, 0.001)
        assertEquals(4.0, pieceAt(p, 0, 32.0, 32.0).trimStartSec, 0.001)

        // -- 3. Trim a step at a time and bring voice back.
        // Trim start later: end square stays, piece shortens.
        val mid = pieceAt(p, 0, 16.0, 16.0)
        assertTrue(VocalGridRows.trimBlock(p, mid, 18.0, 14.0))
        assertEquals(32.0, mid.startStep(p.stepsPerBar) + mid.durationSteps, 0.001)
        assertEquals(2.25, mid.trimStartSec, 0.001)
        assertTrue(VocalGridRows.trimBlock(p, mid, 16.0, 16.0)) // bring it back
        assertEquals(2.0, mid.trimStartSec, 0.001)
        // Trim end shorter, then longer again (voice comes back).
        val tail = pieceAt(p, 0, 32.0, 32.0)
        assertTrue(VocalGridRows.trimBlock(p, tail, 32.0, 28.0))
        assertEquals(7.5, tail.trimEndSec, 0.001)
        assertTrue(VocalGridRows.trimBlock(p, tail, 32.0, 32.0))
        assertEquals(8.0, tail.trimEndSec, 0.001)

        // -- 4. Crop the tail piece to squares 37..60.
        assertTrue(VocalClipEdit.cropTo(p, pieceAt(p, 0, 32.0, 32.0), 36.0, 60.0).ok)
        assertEquals(listOf(0.0 to 16.0, 16.0 to 16.0, 36.0 to 24.0), spans(p, 0))
        assertEquals(4.5, pieceAt(p, 0, 36.0, 24.0).trimStartSec, 0.001)
        assertEquals(7.5, pieceAt(p, 0, 36.0, 24.0).trimEndSec, 0.001)

        // -- 5. Copy just a certain part (spans two pieces).
        val copy = VocalClipEdit.copyPart(p, 0, 8.0, 24.0)
        assertTrue(copy.message, copy.ok)
        assertNotNull(copy.clipboard)
        assertEquals(2, copy.clipboard!!.segments.size)
        assertEquals(16.0, copy.clipboard!!.lengthSteps, 0.001)
        assertEquals(listOf(0.0 to 16.0, 16.0 to 16.0, 36.0 to 24.0), spans(p, 0))

        // -- 6. Paste INSERT on the harmony row pushes harmony later,
        //       then take that part out closing the gap: harmony back.
        pushUndo()
        val ins = VocalClipEdit.pasteInsert(p, 1, copy.clipboard, 64.0)
        assertTrue(ins.message, ins.ok)
        assertEquals(listOf(64.0 to 8.0, 72.0 to 8.0, 80.0 to 32.0), spans(p, 1))
        assertEquals(1.0, pieceAt(p, 1, 64.0, 8.0).trimStartSec, 0.001)
        assertTrue(VocalClipEdit.deletePart(p, 1, 64.0, 80.0, closeGap = true).ok)
        assertEquals(listOf(64.0 to 32.0), spans(p, 1))

        // -- 7. Paste OVERWRITE over the cropped tail, crossfaded.
        val over = VocalClipEdit.pasteOverwrite(p, 0, copy.clipboard, 36.0, 1.0)
        assertTrue(over.message, over.ok)
        assertEquals(
            listOf(0.0 to 16.0, 16.0 to 16.0, 36.0 to 8.0, 44.0 to 8.0, 52.0 to 8.0),
            spans(p, 0))
        assertEquals(6.5, pieceAt(p, 0, 52.0, 8.0).trimStartSec, 0.001)
        assertEquals(1.0, pieceAt(p, 0, 36.0, 8.0).fadeInSteps, 0.001)
        assertEquals(1.0, pieceAt(p, 0, 52.0, 8.0).fadeInSteps, 0.001)

        // -- 8. Paste OVERLAY: hear both, own volume/pan, under untouched.
        val smallCopy = VocalClipEdit.copyPart(p, 0, 0.0, 8.0)
        assertTrue(smallCopy.ok)
        val underBefore = pieceAt(p, 0, 16.0, 16.0)
        val underTrim = underBefore.trimStartSec to underBefore.trimEndSec
        val overlay = VocalClipEdit.pasteOverlay(p, 0, smallCopy.clipboard, 16.0, 0.5)
        assertTrue(overlay.message, overlay.ok)
        val overlayPiece = overlay.clip!!
        assertTrue(VocalClipEdit.setPieceLevels(overlayPiece, 0.45, -0.4, 0.5, 0.5).ok)
        assertEquals(0.45f, overlayPiece.volume, 0.001f)
        assertEquals(-0.4f, overlayPiece.pan, 0.001f)
        val underAfter = row(p, 0).first {
            it.startStep(p.stepsPerBar) == 16.0 && it.durationSteps == 16.0
        }
        assertEquals(underTrim, underAfter.trimStartSec to underAfter.trimEndSec)

        // -- 9. Take out a part leaving a gap, then a part closing it.
        assertTrue(VocalClipEdit.deletePart(p, 0, 52.0, 56.0, closeGap = false).ok)
        assertTrue(spans(p, 0).contains(56.0 to 4.0))
        assertTrue(VocalClipEdit.deletePart(p, 0, 24.0, 32.0, closeGap = true).ok)
        assertEquals(
            listOf(0.0 to 16.0, 16.0 to 8.0, 16.0 to 8.0,
                   28.0 to 8.0, 36.0 to 8.0, 48.0 to 4.0),
            spans(p, 0))
        // Music never moved through any voice edit.
        assertEquals(notesAtStart, musicNotes(p))

        // -- 10. Edit a small part only: its own effect.
        pushUndo()
        val iso = VocalClipEdit.isolatePart(p, 0, 28.0, 36.0)
        assertTrue(iso.message, iso.ok)
        val own = iso.clip!!
        assertTrue(own.ownEffect)
        assertTrue(VocalStack.replaceLayer(own, 0,
            VocalPreset.VOICE_PITCHER_FEMININE,
            VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE)))
        val q = own.effectLayers[0].params
        q.pitchShift = 6.0; q.formantShift = 4.0; q.breathiness = 0.5f
        q.voicePitcherMix = 0.8f; q.correctionStrength = 0.3f; q.toneEq = 0.2f
        // Voice Pitcher as another layer, then a robot layer on top.
        assertTrue(VocalStack.addPreset(own, VocalPreset.VOICE_PITCHER_HELLEKTRO) >= 0)
        assertTrue(VocalStack.addPreset(own, VocalPreset.ROBOT) >= 0)
        assertEquals(3, own.effectLayers.size)
        // Bypass / reorder / unbypass the top layer.
        assertTrue(VocalStack.setBypass(own, 2, true))
        assertTrue(own.effectLayers[2].bypass)
        assertTrue(VocalStack.setBypass(own, 2, false))
        VocalStack.move(own, 2, -1); VocalStack.move(own, 1, 1)
        assertEquals(VocalPreset.ROBOT, own.effectLayers[2].preset)
        // Its own volume / pan / fades / crossfade edges.
        assertTrue(VocalClipEdit.crossfadeEdges(own, 1.0).ok)
        assertTrue(VocalClipEdit.setPieceLevels(own, 0.7, 0.35, 1.0, 1.0).ok)

        // -- 11. Row layers: add, bypass, remove; row edit must not
        //        touch the own-effect piece.
        val track0 = p.vocalTracks[0]
        assertTrue(VocalStack.addPreset(track0, VocalPreset.CHOIR) >= 0)
        assertEquals(2, track0.effectLayers.size)
        assertTrue(VocalStack.setBypass(track0, 1, true))
        assertTrue(VocalStack.remove(track0, 1))
        assertEquals(1, track0.effectLayers.size)
        assertTrue(VocalStack.replaceLayer(track0, 0, VocalPreset.DEMON_GROWL,
            VocalChain.paramsFor(VocalPreset.DEMON_GROWL)))
        VocalStack.syncToClips(p, track0)
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, own.preset)
        assertEquals(6.0, own.effectLayers[0].params.pitchShift, 0.001)
        assertEquals(VocalPreset.DEMON_GROWL,
            pieceAt(p, 0, 0.0, 16.0).effectLayers[0].preset)
        // Back to clean for the rest of the song.
        assertTrue(VocalStack.replaceLayer(track0, 0, VocalPreset.CLEAN,
            VocalChain.paramsFor(VocalPreset.CLEAN)))
        VocalStack.syncToClips(p, track0)
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, own.preset)

        // -- 12. Bake the own-effect piece: new copy, original kept.
        val pieceAudio = run {
            val from = (own.trimStartSec * 48000).toInt()
            val to = (own.trimEndSec * 48000).toInt()
            val slice = take.copyOfRange(from, to)
            val fadeIn = (own.fadeInSteps * 6000).toInt()   // 0.125 s/step
            val fadeOut = (own.fadeOutSteps * 6000).toInt()
            for (i in slice.indices) {
                slice[i] *= VocalClipEdit.fadeGain(i, slice.size, fadeIn, fadeOut)
            }
            slice
        }
        val baked = bakeVocalStack(pieceAudio, VocalStack.effective(own), p.bpm, 48000)
        assertFiniteNonSilent("baked piece", baked)
        assertTrue("bake has a tail", baked.size / 2 > pieceAudio.size)
        // Original recording untouched by every edit and the bake.
        assertTrue(take.contentEquals(takeBefore))
        // Baked copy lands on its own new row later in the song,
        // one Clean layer (the stack is IN the copy now).
        val mono = FloatArray(baked.size / 2) { (baked[it * 2] + baked[it * 2 + 1]) / 2f }
        audio["baked.wav"] = mono
        val bakedRow = VocalGridRows.addRow(p, "Baked piece")
        val bakedTrack = p.vocalTracks[bakedRow]
        bakedTrack.effectLayers.clear()
        bakedTrack.effectLayers.add(
            com.bunny.darktonedawlite.engine.VocalEffectLayer.fromPreset(VocalPreset.CLEAN))
        bakedTrack.preset = VocalPreset.CLEAN
        bakedTrack.params = bakedTrack.effectLayers[0].params
        val bakedClip = VocalClip("baked.wav", 0, VocalPreset.CLEAN)
        bakedClip.effectLayers.add(
            com.bunny.darktonedawlite.engine.VocalEffectLayer.fromPreset(VocalPreset.CLEAN))
        bakedClip.params = bakedClip.effectLayers[0].params
        assertEquals(bakedRow,
            VocalGridRows.placeRecording(p, bakedClip, bakedRow, 80.0, mono.size))
        assertEquals(80.0, bakedClip.startStep(p.stepsPerBar), 0.001)
        assertTrue("own piece still there", row(p, 0).any { it.ownEffect })

        // -- 13. Vocal Music Match on the lead row. She had nudged
        //        the row speed to 102%; Match snaps it to tempo.
        p.vocalTracks[0].speed = 1.02
        val spansBeforeMatch = spans(p, 0)
        val trimsBeforeMatch = row(p, 0).map { it.trimStartSec to it.trimEndSec }
        val ownBefore = Triple(own.startStep(p.stepsPerBar), own.durationSteps,
            own.trimStartSec to own.trimEndSec)
        pushUndo()
        val match = VocalMusicMatch.apply(p, p.vocalTracks[0], audio)
        assertTrue(match.message, match.analysis.hasMusic)
        assertEquals("D minor", match.analysis.keyName)
        assertTrue(match.speedSnapped)
        assertEquals(1.0, p.vocalTracks[0].speed, 0.0001)
        val rowParams = VocalStack.effective(p.vocalTracks[0])[0].params
        assertEquals(2, rowParams.correctionKey)
        assertTrue(rowParams.correctionMinor)
        assertTrue(rowParams.correctionStrength >= 0.65f)
        assertTrue(rowParams.formantKeep)
        // Chopped pieces keep their places and their trim windows:
        // Match must not re-trim leading silence into a chopped
        // piece or move the own-effect piece.
        assertEquals(spansBeforeMatch, spans(p, 0))
        assertEquals(trimsBeforeMatch,
            row(p, 0).map { it.trimStartSec to it.trimEndSec })
        val ownAfter = row(p, 0).first { it.ownEffect }
        assertEquals(ownBefore, Triple(ownAfter.startStep(p.stepsPerBar),
            ownAfter.durationSteps, ownAfter.trimStartSec to ownAfter.trimEndSec))
        assertEquals(VocalPreset.VOICE_PITCHER_FEMININE, ownAfter.preset)
        assertEquals(6.0, ownAfter.effectLayers[0].params.pitchShift, 0.001)
        assertEquals(notesAtStart, musicNotes(p))

        // -- 14. Edit the music: add a lead note, drop a hat,
        //        move a bass note, shape rows. Voice must not move.
        val spansBeforeMusicEdit = spans(p, 0)
        val pat = p.patterns[0]
        pat.channels.first { it.instrument == InstrumentId.LEAD }
            .notes.add(NoteEvent(30.0, 2.0, 74, 0.9f))
        val hatCh = pat.channels.first { it.instrument == InstrumentId.HAT }
        hatCh.notes.removeAll { it.startStep == 2.0 }
        val bassCh = pat.channels.first { it.instrument == InstrumentId.BASS }
        bassCh.notes.first { it.startStep == 24.0 }.midi = 43   // G2
        bassCh.volume = 0.75f
        pat.channels.first { it.instrument == InstrumentId.PAD }.volume = 0.45f
        assertEquals(spansBeforeMusicEdit, spans(p, 0))
        val musicStem = Engine.renderMusicStem(p, audio)
        assertFiniteNonSilent("music stem after edit", musicStem)

        // -- 15. Edit voice + music again: copy the own-effect part
        //        and overlay it later; split the first piece;
        //        one more music note. Then undo that voice edit.
        val ownCopy = VocalClipEdit.copyPart(p, 0, 28.0, 36.0)
        assertTrue(ownCopy.ok)
        pushUndo()
        val over2 = VocalClipEdit.pasteOverlay(p, 0, ownCopy.clipboard, 48.0, 0.5)
        assertTrue(over2.message, over2.ok)
        assertTrue("overlay keeps own effect", over2.clip!!.ownEffect)
        assertTrue(VocalClipEdit.setPieceLevels(over2.clip!!, 0.5, 0.2, 0.5, 0.5).ok)
        val afterEditSave = ProjectIO.save(p)
        // Undo brings the before state back exactly...
        val undone = ProjectIO.load(undoStack.last())
        assertEquals(spansBeforeMusicEdit, spans(undone, 0))
        assertFalse(spans(undone, 0).contains(48.0 to 8.0) &&
            row(undone, 0).count { it.ownEffect } > 1)
        // ...and redo (reloading the after state) restores the edit.
        p = ProjectIO.load(afterEditSave)
        assertEquals(2, row(p, 0).count { it.ownEffect })
        assertTrue(VocalClipEdit.splitAt(p, pieceAt(p, 0, 0.0, 16.0), 8.0).ok)
        p.patterns[0].channels.first { it.instrument == InstrumentId.LEAD }
            .notes.add(NoteEvent(14.0, 2.0, 69, 0.8f))

        // Section Loop on, then off: export still whole song.
        LoopRegion.setFromUiNumbers(p, 1, 32)
        assertTrue(p.loopRegionOn)

        // -- 16. Render / export everything, windows checked.
        val mix = Engine.renderProject(p, audio)
        assertFiniteNonSilent("full mix", mix)
        // 8 bars at 120 BPM = 16 s + 2 s tail, stereo.
        assertEquals(18 * 48000 * 2, mix.size)
        assertTrue("mix voice+music 1-2s ${rms(mix, 1.0, 2.0)}", rms(mix, 1.0, 2.0) > 0.02)
        assertTrue("mix own-effect piece 3.6-4.4s ${rms(mix, 3.6, 4.4)}",
            rms(mix, 3.6, 4.4) > 0.02)
        assertTrue("mix harmony+baked 12-13s ${rms(mix, 12.0, 13.0)}",
            rms(mix, 12.0, 13.0) > 0.02)

        val vocalStem = Engine.renderVocalStem(p, audio)
        assertFiniteNonSilent("vocal stem", vocalStem)
        assertEquals(mix.size, vocalStem.size)
        assertTrue("vocal stem lead ${rms(vocalStem, 1.0, 2.0)}",
            rms(vocalStem, 1.0, 2.0) > 0.02)
        // The gap left at steps 44..48 (5.5..6.0 s) carries only
        // the delay/reverb tail of the piece before it (Match
        // blended space up to the music), so it is quieter than
        // the singing either side, not dry deleted voice. The
        // dry-gap proof with a clean row is VocalClipEditTest's
        // exportIncludesEditsNotTheDeletedPart (gap RMS < 0.02).
        assertTrue("vocal gap ${rms(vocalStem, 5.6, 5.95)} vs sing ${rms(vocalStem, 4.6, 5.3)}",
            rms(vocalStem, 5.6, 5.95) < rms(vocalStem, 4.6, 5.3) * 0.85)

        val trackStem = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id, audio)
        assertFiniteNonSilent("lead track stem", trackStem)
        val musicOnly = Engine.renderMusicStem(p, audio)
        assertFiniteNonSilent("music stem", musicOnly)

        // Master + WAV export round-trip, as Export Mix WAV does.
        val mastered = StudioTools.master(mix, 48000, p.masterPreset,
            p.exportNormalize, p.exportFadeOut)
        assertFiniteNonSilent("mastered mix", mastered.audio)
        var peak = 0f
        for (s in mastered.audio) if (abs(s) > peak) peak = abs(s)
        assertTrue("mastered peak $peak", peak <= 1.0f)
        val wavBytes = WavIO.write(mastered.audio)
        assertEquals(44 + mastered.audio.size * 2, wavBytes.size)
        val wavBack = WavIO.readFull(wavBytes)
        assertEquals(48000, wavBack.sampleRate)
        assertEquals(2, wavBack.channels)
        assertEquals(mastered.audio.size, wavBack.samples.size)
        assertFiniteNonSilent("exported wav", wavBack.samples)

        // -- 17. Save / load: everything survives, re-save stable.
        p.loopRegionOn = false
        val saved = ProjectIO.save(p)
        val back = ProjectIO.load(saved)
        assertEquals(saved, ProjectIO.save(back))
        assertEquals(p.vocalClips.size, back.vocalClips.size)
        assertEquals(2, row(back, 0).count { it.ownEffect })
        assertTrue(row(back, 0).any {
            it.ownEffect && it.effectLayers.size == 3 &&
                it.effectLayers[0].params.pitchShift == 6.0
        })
        assertTrue(back.vocalTracks.any { it.name == "Baked piece" })
        assertTrue(musicNotes(back)[pat.channels.indexOfFirst {
            it.instrument == InstrumentId.LEAD }].any { it.first == 30.0 })
        // The loaded song renders the same shape of sound.
        val backMix = Engine.renderProject(back, audio)
        assertFiniteNonSilent("reloaded mix", backMix)
        assertEquals(mix.size, backMix.size)
        assertTrue(abs(rms(backMix, 1.0, 2.0) - rms(mix, 1.0, 2.0)) < 0.05)
        // And the original recording is still byte-for-byte itself.
        assertTrue(take.contentEquals(takeBefore))
    }

    // ---------- Match must not disturb chopped / own pieces ----------

    @Test fun vocalMusicMatchLeavesChoppedAndOwnPiecesAlone() {
        val p = songWithMusic()
        val take = voice(4) // 0.25 s leading silence, 32 steps
        val audio = mapOf("take.wav" to take)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        // Chop first, isolate a small part, THEN Match — her order.
        assertTrue(VocalClipEdit.splitAt(p, pieceAt(p, 0, 0.0, 32.0), 16.0).ok)
        val iso = VocalClipEdit.isolatePart(p, 0, 16.0, 24.0)
        assertTrue(iso.ok)
        val before = row(p, 0).map {
            listOf(it.startStep(p.stepsPerBar), it.durationSteps,
                it.trimStartSec, it.trimEndSec)
        }
        val r = VocalMusicMatch.apply(p, p.vocalTracks[0], audio)
        assertTrue(r.message, r.analysis.hasMusic)
        val after = row(p, 0).map {
            listOf(it.startStep(p.stepsPerBar), it.durationSteps,
                it.trimStartSec, it.trimEndSec)
        }
        assertEquals("Match moved/trimmed chopped pieces", before, after)
        assertEquals(0, r.silenceTrimmed)
    }

    @Test fun vocalMusicMatchStillTrimsWholeTakeSilence() {
        // The 3.25 behaviour for one whole unchopped take stays.
        val p = songWithMusic()
        val take = voice(4)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val r = VocalMusicMatch.apply(p, p.vocalTracks[0],
            mapOf("take.wav" to take))
        assertEquals(1, r.silenceTrimmed)
        assertTrue("trim ${clip.trimStartSec}", clip.trimStartSec in 0.10..0.30)
    }

    @Test fun useRowEffectAgainReversesOwnEffect() {
        val p = songWithMusic()
        val take = tone(4.0, 220.0)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val iso = VocalClipEdit.isolatePart(p, 0, 8.0, 16.0)
        assertTrue(iso.message, iso.ok)
        val own = iso.clip!!
        assertTrue(own.ownEffect)
        assertTrue(VocalClipEdit.setPieceLevels(own, 0.6, 0.25, 0.5, 0.5).ok)
        assertTrue(VocalClipEdit.useRowEffect(own).ok)
        assertFalse(own.ownEffect)
        // Volume/pan/fades stay, as the button promises.
        assertEquals(0.6f, own.volume, 0.001f)
        assertEquals(0.25f, own.pan, 0.001f)
        assertEquals(0.5, own.fadeInSteps, 0.001)
        // Row edits reach it again after the reversal.
        assertTrue(VocalStack.replaceLayer(p.vocalTracks[0], 0,
            VocalPreset.ROBOT, VocalChain.paramsFor(VocalPreset.ROBOT)))
        VocalStack.syncToClips(p, p.vocalTracks[0])
        assertEquals(VocalPreset.ROBOT, own.effectLayers[0].preset)
        val out = Engine.renderVocalStem(p, mapOf("take.wav" to take))
        assertFiniteNonSilent("row-effect-again stem", out)
    }

    // ---------- trim semantics ----------

    @Test fun trimStartKeepsEndSquareAndCannotPassRecordingStart() {
        val p = songWithMusic()
        val take = tone(4.0, 220.0)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 16.0, take.size)
        assertEquals(32.0, clip.durationSteps, 0.001)
        // Trim start +1 (duration -1): end square 48 stays.
        assertTrue(VocalGridRows.trimBlock(p, clip, 17.0, 31.0))
        assertEquals(48.0, clip.startStep(p.stepsPerBar) + clip.durationSteps, 0.001)
        assertEquals(0.125, clip.trimStartSec, 0.001)
        // Bring it back: start 16, duration 32, end still 48.
        assertTrue(VocalGridRows.trimBlock(p, clip, 16.0, 32.0))
        assertEquals(0.0, clip.trimStartSec, 0.001)
        assertEquals(48.0, clip.startStep(p.stepsPerBar) + clip.durationSteps, 0.001)
    }

    // ---------- edge cases: refused edits change nothing ----------

    @Test fun edgeCasesRefusePlainlyAndChangeNothing() {
        val p = songWithMusic()
        val take = tone(4.0, 220.0)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        val unknown = VocalClip("mystery.wav", 8, VocalPreset.CLEAN)
        unknown.trackId = p.vocalTracks[0].id
        p.vocalClips.add(unknown) // durationSteps 0
        val before = ProjectIO.save(p)
        val notesBefore = musicNotes(p)

        assertFalse(VocalClipEdit.copyPart(p, 0, 16.0, 8.0).ok)       // backwards
        assertFalse(VocalClipEdit.copyPart(p, 0, -1.0, 8.0).ok)       // negative
        assertFalse(VocalClipEdit.copyPart(p, 0, Double.NaN, 8.0).ok)
        assertFalse(VocalClipEdit.copyPart(p, 0, 0.0, Double.POSITIVE_INFINITY).ok)
        assertFalse(VocalClipEdit.copyPart(p, 0, 40.0, 48.0).ok)      // silence
        assertFalse(VocalClipEdit.copyPart(p, 99, 0.0, 8.0).ok)       // no row
        assertFalse(VocalClipEdit.pasteInsert(p, 0, null, 0.0).ok)    // no copy
        assertFalse(VocalClipEdit.pasteOverwrite(p, 0, null, 0.0).ok)
        assertFalse(VocalClipEdit.pasteOverlay(p, 0, null, -4.0).ok)
        assertFalse(VocalClipEdit.deletePart(p, 0, 8.0, 8.0, false).ok)
        assertFalse(VocalClipEdit.deletePart(p, 0, 40.0, 48.0, true).ok)
        assertFalse(VocalClipEdit.isolatePart(p, 0, 40.0, 48.0).ok)
        assertFalse(VocalClipEdit.splitAt(p, clip, 0.0).ok)           // edge
        assertFalse(VocalClipEdit.splitAt(p, clip, 32.0).ok)          // edge
        assertFalse(VocalClipEdit.splitAt(p, clip, Double.NaN).ok)
        assertFalse(VocalClipEdit.cropTo(p, clip, -4.0, 16.0).ok)
        assertFalse(VocalClipEdit.cropTo(p, clip, 0.0, 64.0).ok)
        assertFalse(VocalClipEdit.useRowEffect(clip).ok)              // already row
        assertFalse(VocalClipEdit.setPieceLevels(clip, Double.NaN, 0.0, 0.0, 0.0).ok)
        assertFalse(VocalClipEdit.crossfadeEdges(clip, 99.0).ok)
        assertFalse(VocalClipEdit.crossfadeEdges(clip, -1.0).ok)
        // Range reaching the unknown-length block refuses.
        assertFalse(VocalClipEdit.deletePart(p, 0, 0.0, 200.0, false).ok)

        assertEquals(before, ProjectIO.save(p))
        assertEquals(notesBefore, musicNotes(p))

        // Clamps: volume/pan/fades cannot leave their ranges.
        assertTrue(VocalClipEdit.setPieceLevels(clip, 99.0, -99.0, 99.0, -5.0).ok)
        assertEquals(1.5f, clip.volume, 0.001f)
        assertEquals(-1f, clip.pan, 0.001f)
        assertEquals(32.0, clip.fadeInSteps, 0.001)
        assertEquals(0.0, clip.fadeOutSteps, 0.001)
        assertTrue(VocalClipEdit.setPieceLevels(clip, 0.9, 0.0, 0.0, 0.0).ok)

        // A one-step piece can be isolated, copied, overlaid, deleted.
        val one = VocalClipEdit.isolatePart(p, 0, 8.0, 9.0)
        assertTrue(one.message, one.ok)
        assertEquals(1.0, one.clip!!.durationSteps, 0.001)
        val oneCopy = VocalClipEdit.copyPart(p, 0, 8.0, 9.0)
        assertTrue(oneCopy.ok)
        assertTrue(VocalClipEdit.pasteOverlay(p, 0, oneCopy.clipboard, 8.0, 4.0).ok)
        // Crossfade capped at the piece length.
        assertTrue(row(p, 0).filter { it.durationSteps == 1.0 }
            .all { it.fadeInSteps <= 1.0 && it.fadeOutSteps <= 1.0 })
        assertTrue(VocalClipEdit.deletePart(p, 0, 8.0, 9.0, closeGap = false).ok)

        // Far-away paste still works and lengthens the song.
        val far = VocalClipEdit.pasteOverlay(p, 0, oneCopy.clipboard, 512.0, 0.0)
        assertTrue(far.message, far.ok)
        assertTrue(p.songLengthBars() >= 33)
        assertTrue(VocalGridRows.removeBlock(p, far.clip!!))

        // Missing audio file: renders music, no crash, voice silent.
        val noAudio = Engine.renderProject(p, emptyMap())
        assertFiniteNonSilent("mix with missing vocal file", noAudio)
        // Silent voice: finite, no NaN blow-up.
        val silent = Engine.renderVocalStem(p,
            mapOf("take.wav" to FloatArray(48000 * 4)))
        for (s in silent) assertTrue(s.isFinite())
        // Empty project renders finite silence, no crash.
        val empty = Engine.renderProject(Project(), emptyMap())
        for (s in empty) assertTrue(s.isFinite())
    }

    @Test fun pasteOntoDifferentSpeedRowKeepsWholeSound() {
        val p = songWithMusic()
        val take = tone(2.0, 220.0)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size) // 16 steps
        p.vocalTracks[1].speed = 0.5 // half speed: twice the grid length
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 16.0)
        assertTrue(copy.ok)
        val paste = VocalClipEdit.pasteOverlay(p, 1, copy.clipboard, 32.0, 0.0)
        assertTrue(paste.message, paste.ok)
        assertEquals(32.0, paste.clip!!.durationSteps, 0.001)
        assertEquals(0.0, paste.clip!!.trimStartSec, 0.001)
        assertEquals(2.0, paste.clip!!.trimEndSec, 0.001)
    }

    @Test fun layerCeilingAndBakeBypass() {
        val p = songWithMusic()
        val track = p.vocalTracks[0]
        var added = 0
        while (VocalStack.addPreset(track, VocalPreset.ROBOT) >= 0) added++
        assertEquals(VocalStack.MAX_LAYERS, track.effectLayers.size)
        assertTrue(added > 0)
        // Baking with every layer bypassed gives the dry voice back
        // (plus tail room), finite and non-silent.
        for (i in track.effectLayers.indices) VocalStack.setBypass(track, i, true)
        val dry = tone(1.0, 220.0)
        val baked = bakeVocalStack(dry, VocalStack.effective(track), 120.0, 48000)
        assertFiniteNonSilent("all-bypass bake", baked)
        var diff = 0.0
        for (i in dry.indices) {
            val d = baked[i * 2] - dry[i]
            diff += d * d
        }
        assertTrue("bypass bake differs from dry by ${sqrt(diff / dry.size)}",
            sqrt(diff / dry.size) < 0.05)
    }

    // ---------- stress: long, complex, many pieces ----------

    @Test fun stressLongComplexSongStaysConsistentAndRenders() {
        val p = Project()
        p.name = "Stress"
        p.bpm = 240.0 // step = 0.0625 s; 256 steps = 16 s
        VocalGridRows.ensure(p)
        // Dense music: every row, notes across a 64-step pattern.
        p.patterns[0].lengthSteps = 64
        var noteCount = 0
        for ((ci, ch) in p.patterns[0].channels.withIndex()) {
            for (s in 0 until 64 step 2) {
                ch.notes.add(NoteEvent(s.toDouble(), 2.0,
                    36 + ((ci * 7 + s) % 36), 0.7f))
                noteCount++
            }
        }
        assertTrue(noteCount >= 300)
        for (bar in listOf(0, 4, 8, 12)) p.blocks.add(Block(0, bar))
        for (t in p.vocalTracks) {
            t.preset = VocalPreset.CLEAN
            t.params = VocalChain.paramsFor(VocalPreset.CLEAN)
            t.effectLayers.clear(); VocalStack.ensure(t)
        }
        // 16-second take = 256 steps at 240 BPM.
        val take = voice(16, leadingSilenceSec = 0.0)
        val audio = mutableMapOf("take.wav" to take)
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        VocalGridRows.placeRecording(p, clip, 0, 0.0, take.size)
        assertEquals(256.0, clip.durationSteps, 0.01)

        // Chop into 2-step pieces: 127 splits, 128 pieces.
        var at = 2.0
        while (at < 256.0) {
            val target = row(p, 0).first {
                val s = it.startStep(p.stepsPerBar)
                at > s && at < s + it.durationSteps
            }
            assertTrue("split at $at", VocalClipEdit.splitAt(p, target, at).ok)
            at += 2.0
        }
        assertEquals(128, row(p, 0).size)
        // Give every 16th piece its own effect.
        var ownCount = 0
        for (start in 0 until 256 step 32) {
            val iso = VocalClipEdit.isolatePart(
                p, 0, start.toDouble(), start + 2.0)
            assertTrue(iso.message, iso.ok)
            ownCount++
        }
        assertEquals(8, row(p, 0).count { it.ownEffect })
        // Copy the whole chopped row and overlay it on row 2.
        val copy = VocalClipEdit.copyPart(p, 0, 0.0, 256.0)
        assertTrue(copy.message, copy.ok)
        assertTrue(VocalClipEdit.pasteOverlay(p, 1, copy.clipboard, 0.0, 0.5).ok)
        assertEquals(128, row(p, 1).size)
        // Delete half of row 2 closing the gap; insert the copy back.
        assertTrue(VocalClipEdit.deletePart(p, 1, 0.0, 128.0, closeGap = true).ok)
        assertEquals(64, row(p, 1).size)
        assertTrue(VocalClipEdit.pasteInsert(p, 1, copy.clipboard, 128.0).ok)
        // Match on the chopped row: pieces must not move.
        val spansBefore = spans(p, 0)
        val trimsBefore = row(p, 0).map { it.trimStartSec to it.trimEndSec }
        VocalMusicMatch.apply(p, p.vocalTracks[0], audio)
        assertEquals(spansBefore, spans(p, 0))
        assertEquals(trimsBefore, row(p, 0).map { it.trimStartSec to it.trimEndSec })
        assertEquals(8, row(p, 0).count { it.ownEffect })
        // Save/load keeps every piece.
        val saved = ProjectIO.save(p)
        val back = ProjectIO.load(saved)
        assertEquals(p.vocalClips.size, back.vocalClips.size)
        assertEquals(saved, ProjectIO.save(back))
        // Full render: finite, non-silent, right length.
        val mix = Engine.renderProject(p, audio)
        assertFiniteNonSilent("stress mix", mix)
        val vocal = Engine.renderVocalStem(p, audio)
        assertFiniteNonSilent("stress vocal stem", vocal)
        assertTrue("stress vocal early ${rms(vocal, 1.0, 3.0)}",
            rms(vocal, 1.0, 3.0) > 0.01)
        assertTrue(take.all { it.isFinite() })
    }
}
