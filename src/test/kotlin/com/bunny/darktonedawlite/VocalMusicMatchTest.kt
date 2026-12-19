package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Channel
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalGridRows
import com.bunny.darktonedawlite.engine.VocalMusicMatch
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.VocalStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * v3.25 Vocal Music Match: sync/tone/pitch to the music,
 * non-destructive, everything still adjustable after, pattern
 * notes never move, undo snapshot restores the before state.
 */
class VocalMusicMatchTest {

    /** D minor music: bass D/A, pad D-F-A, bright-ish, wet. */
    private fun dMinorProject(): Project {
        val p = Project()
        p.bpm = 140.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]
        val bass = pat.channels.first { it.instrument == InstrumentId.BASS }
        bass.notes.add(NoteEvent(0.0, 4.0, 38, 0.95f))   // D2
        bass.notes.add(NoteEvent(8.0, 4.0, 45, 0.9f))    // A2
        bass.notes.add(NoteEvent(16.0, 4.0, 38, 0.95f))  // D2
        val pad = pat.channels.first { it.instrument == InstrumentId.PAD }
        pad.shape.tone = 0.4f; pad.reverbSend = 0.6f; pad.delaySend = 0.3f
        for (midi in listOf(62, 65, 69)) {                // D F A
            pad.notes.add(NoteEvent(0.0, 16.0, midi, 0.8f))
            pad.notes.add(NoteEvent(16.0, 16.0, midi, 0.8f))
        }
        val lead = pat.channels.first { it.instrument == InstrumentId.LEAD }
        lead.shape.tone = 0.3f; lead.reverbSend = 0.5f; lead.delaySend = 0.35f
        for ((step, midi) in listOf(0 to 74, 4 to 72, 8 to 69, 12 to 65)) {
            lead.notes.add(NoteEvent(step.toDouble(), 2.0, midi, 0.85f))
        }
        // Drums must not vote on the key.
        val kick = pat.channels.first { it.instrument == InstrumentId.KICK }
        for (s in 0..28 step 4) kick.notes.add(NoteEvent(s.toDouble(), 1.0, 36, 1f))
        return p
    }

    private fun toneWithSilence(silenceSec: Double, toneSec: Double): FloatArray {
        val sr = 48000
        val out = FloatArray(((silenceSec + toneSec) * sr).toInt())
        for (i in (silenceSec * sr).toInt() until out.size) {
            out[i] = (sin(2 * PI * 220 * i / sr) * 0.4).toFloat()
        }
        return out
    }

    @Test fun keyIsReadFromTheMusicNotes() {
        val a = VocalMusicMatch.analyze(dMinorProject())
        assertTrue(a.hasMusic)
        assertEquals(2, a.keyRoot) // D
        assertTrue(a.minor)
        assertEquals("D minor", a.keyName)
        assertTrue("fit ${a.keyFit}", a.keyFit > 0.9)
        assertTrue(a.toneTarget > 0.1f)
        assertTrue(a.spaceTarget >= 0.4f)
    }

    @Test fun matchSyncsPitchToneLevelAndKeepsEverythingAdjustable() {
        val p = dMinorProject()
        val track = p.vocalTracks[0]
        track.volume = 0.3f
        track.speed = 1.02
        val clip = VocalClip("take.wav", 0, VocalPreset.CLASSIC_HELLEKTRO)
        clip.durationSteps = 15.6
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 8.4) // off-grid start
        val audio = toneWithSilence(0.35, 1.0)
        val notesBefore = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.lengthSteps) }
        }

        val r = VocalMusicMatch.apply(p, track, mapOf("take.wav" to audio))

        // Sync: on a whole step, whole-step length, tempo speed,
        // leading silence trimmed (file itself untouched).
        assertEquals(8.0, clip.startStep(p.stepsPerBar), 0.001)
        assertEquals(16.0, clip.durationSteps, 0.001)
        assertEquals(1.0, track.speed, 0.0001)
        assertTrue(r.speedSnapped)
        assertEquals(1, r.silenceTrimmed)
        assertTrue("trim ${clip.trimStartSec}", clip.trimStartSec in 0.25..0.40)
        assertEquals("take.wav", clip.fileName)
        // Pitch: correction on the music's key, formant kept.
        val params = VocalStack.effective(track)[0].params
        assertEquals(2, params.correctionKey)
        assertTrue(params.correctionMinor)
        assertEquals("Minor", params.correctionScale)
        assertTrue(params.correctionStrength >= 0.65f)
        assertTrue(params.formantKeep)
        // Tone/space moved toward the bright, wet music.
        assertTrue("tone ${params.toneEq}", params.toneEq > 0.05f)
        assertTrue("space ${params.space}", params.space > 0.4f)
        assertTrue(params.normalize)
        assertTrue(params.compressionAmount >= 0.3f)
        // Level raised from too-quiet toward the music.
        assertTrue("vol ${track.volume}", track.volume > 0.45f)
        // Message is labelled exactly and promises adjustability.
        assertTrue(r.message.startsWith("Vocal Music Match:"))
        assertTrue(r.message.contains("D minor"))
        assertTrue(r.message.contains("still adjustable"))
        assertTrue(r.message.contains("Undo"))
        // Pattern notes never moved.
        val notesAfter = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.lengthSteps) }
        }
        assertEquals(notesBefore, notesAfter)
        // Still adjustable after: ordinary sliders/fields write fine
        // and survive save/load (the undo snapshot path uses this).
        params.correctionStrength = 0.2f
        params.toneEq = -0.5f
        track.volume = 0.77f
        track.offsetMs = 40.0
        val back = ProjectIO.load(ProjectIO.save(p))
        val backTrack = back.vocalTracks[0]
        assertEquals(0.77f, backTrack.volume, 0.001f)
        assertEquals(40.0, backTrack.offsetMs, 0.001)
        val backParams = VocalStack.effective(backTrack)[0].params
        assertEquals(0.2f, backParams.correctionStrength, 0.001f)
        assertEquals(-0.5f, backParams.toneEq, 0.001f)
        assertEquals(2, backParams.correctionKey)
    }

    @Test fun undoSnapshotRestoresBeforeState() {
        val p = dMinorProject()
        val track = p.vocalTracks[0]
        track.volume = 0.31f
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 4.5)
        val snapshot = ProjectIO.save(p) // what pushUndo() stores
        VocalMusicMatch.apply(p, track, mapOf("take.wav" to toneWithSilence(0.3, 0.5)))
        assertEquals(4.0, clip.startStep(p.stepsPerBar), 0.001) // 4.5 rounds to nearest step
        val restored = ProjectIO.load(snapshot)
        assertEquals(0.31f, restored.vocalTracks[0].volume, 0.001f)
        assertEquals(
            4.5, restored.vocalClips[0].startStep(restored.stepsPerBar), 0.001
        )
        assertEquals(0.0, restored.vocalClips[0].trimStartSec, 0.001)
    }

    @Test fun noMusicNotesStillAlignsAndInventsNoKey() {
        val p = Project(); p.bpm = 120.0
        VocalGridRows.ensure(p)
        val track = p.vocalTracks[0]
        val before = VocalStack.effective(track)[0].params.correctionKey
        val clip = VocalClip("take.wav", 0, VocalPreset.CLEAN)
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 3.6)
        val r = VocalMusicMatch.apply(p, track)
        assertFalse(r.analysis.hasMusic)
        assertEquals(4.0, clip.startStep(p.stepsPerBar), 0.001)
        assertEquals(
            before, VocalStack.effective(track)[0].params.correctionKey
        )
        assertTrue(r.message.contains("no music notes"))
    }

    @Test fun otherRowsAndLayersAreLeftAlone() {
        val p = dMinorProject()
        val lead = p.vocalTracks[0]
        val harmony = p.vocalTracks[1]
        harmony.volume = 0.42f
        VocalStack.ensure(lead)
        VocalStack.addPreset(lead, VocalPreset.ROBOT)
        val layer2Before = lead.effectLayers[1].params.correctionStrength
        VocalMusicMatch.apply(p, lead)
        assertEquals(0.42f, harmony.volume, 0.0001f)
        assertEquals(
            layer2Before, lead.effectLayers[1].params.correctionStrength, 0.0001f
        )
        assertTrue(lead.effectLayers[0].params.correctionStrength >= 0.65f)
    }

    @Test fun leadingSilenceAndRmsAreMeasuredHonestly() {
        assertEquals(
            0.0, VocalMusicMatch.leadingSilenceSec(toneWithSilence(0.0, 0.5)), 0.03
        )
        val s = VocalMusicMatch.leadingSilenceSec(toneWithSilence(0.5, 0.5))
        assertTrue("silence $s", s in 0.42..0.52)
        assertEquals(0.0, VocalMusicMatch.leadingSilenceSec(FloatArray(4800)), 0.001)
        assertTrue(VocalMusicMatch.activeRms(toneWithSilence(0.2, 0.5)) > 0.1)
        assertEquals(0.0, VocalMusicMatch.activeRms(FloatArray(100)), 0.001)
    }
}
