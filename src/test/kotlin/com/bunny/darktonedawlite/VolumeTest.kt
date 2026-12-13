package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Block
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.1: every sound has its own volume. Channel volume (rack row /
 * Shape Sound / Mixer all move the same value) and per-block volume
 * (note velocity) must scale the rendered sound numerically, stay
 * independent per channel, and survive save/restore + export render.
 */
class VolumeTest {

    private fun kickProject(channelVolume: Float, blockVelocity: Float): Project {
        val project = Project(bpm = 140.0)
        val kick = project.patterns[0].channel(InstrumentId.KICK)
        kick.volume = channelVolume
        kick.reverbSend = 0f; kick.delaySend = 0f; kick.chorusSend = 0f
        kick.notes.add(NoteEvent(0.0, 1.0, 36, blockVelocity))
        kick.notes.add(NoteEvent(4.0, 1.0, 36, blockVelocity))
        kick.notes.add(NoteEvent(8.0, 1.0, 36, blockVelocity))
        kick.notes.add(NoteEvent(12.0, 1.0, 36, blockVelocity))
        project.blocks.add(Block(0, 0))
        return project
    }

    private fun kickStemRms(channelVolume: Float, blockVelocity: Float): Double {
        // Stem render bypasses master volume/compressor, so this is the
        // channel's own numeric scaling (the full mix then compresses
        // the ratio, as a master chain should).
        val project = kickProject(channelVolume, blockVelocity)
        val kickIndex = project.patterns[0].channels
            .indexOfFirst { it.instrument == InstrumentId.KICK }
        return rmsOf(Engine.renderStemByIndex(project, kickIndex))
    }

    @Test
    fun channelVolumeScalesRenderedLoudness() {
        val quiet = kickStemRms(0.2f, 0.9f)
        val loud = kickStemRms(0.8f, 0.9f)
        assertTrue("quiet kick silent rms=$quiet", quiet > 0.001)
        val ratio = loud / quiet
        assertTrue("0.8 vs 0.2 volume should be ~4x, was ${ratio}x", ratio in 3.0..5.0)
    }

    @Test
    fun zeroChannelVolumeIsSilent() {
        val silent = rmsOf(Engine.renderPatternLoop(kickProject(0f, 0.9f), 0, 1))
        assertTrue("volume 0 still audible rms=$silent", silent < 0.0005)
    }

    @Test
    fun perBlockVolumeScalesThatBlock() {
        val quiet = kickStemRms(0.85f, 0.25f)
        val loud = kickStemRms(0.85f, 1.0f)
        assertTrue("quiet block silent rms=$quiet", quiet > 0.001)
        val ratio = loud / quiet
        assertTrue("velocity 1.0 vs 0.25 should be ~4x, was ${ratio}x", ratio in 3.0..5.0)
    }

    @Test
    fun channelVolumesAreIndependent() {
        fun twoChannelProject(kickVolume: Float): Project {
            val project = kickProject(kickVolume, 0.9f)
            val snare = project.patterns[0].channel(InstrumentId.SNARE)
            snare.volume = 0.7f
            snare.reverbSend = 0f; snare.delaySend = 0f; snare.chorusSend = 0f
            snare.notes.add(NoteEvent(4.0, 1.0, 38, 0.9f))
            snare.notes.add(NoteEvent(12.0, 1.0, 38, 0.9f))
            return project
        }
        val snareIndex = twoChannelProject(0.2f).patterns[0].channels
            .indexOfFirst { it.instrument == InstrumentId.SNARE }
        val snareWithQuietKick = rmsOf(
            Engine.renderStemByIndex(twoChannelProject(0.1f), snareIndex)
        )
        val snareWithLoudKick = rmsOf(
            Engine.renderStemByIndex(twoChannelProject(1.0f), snareIndex)
        )
        assertTrue("snare stem silent", snareWithQuietKick > 0.001)
        assertEquals(
            "changing kick volume changed the snare",
            snareWithQuietKick, snareWithLoudKick, snareWithQuietKick * 0.01
        )
    }

    @Test
    fun volumesSurviveSaveRestoreAndExportRender() {
        val project = kickProject(0.37f, 0.42f)
        val loaded = ProjectIO.load(ProjectIO.save(project))
        val kick = loaded.patterns[0].channel(InstrumentId.KICK)
        assertEquals(0.37f, kick.volume, 0.001f)
        assertEquals(0.42f, kick.notes[0].velocity, 0.001f)
        // Export render of the restored project matches the original.
        val originalRms = rmsOf(Engine.renderProject(project))
        val loadedRms = rmsOf(Engine.renderProject(loaded))
        assertEquals(originalRms, loadedRms, originalRms * 0.01)
    }
}
