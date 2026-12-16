package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * v2.4.1 combinations (Bunny: "test combinations of things also to make
 * sure it all works" — the DAWs are amazing, do not mess them up):
 * many rows together with the synth, the 5-minute Full grid, freeze,
 * record/play, vocals + Stop Vocals, adding/removing/duplicating rows
 * while playing and recording, grid-length switching, save/load and
 * MIDI/WAV/stem export, and live keys on high rows — in different
 * orders.
 */
class ComboRowsTest {

    private fun projectWithRows(rows: Int, lengthSteps: Int = 16): Project {
        val project = Project("Combo $rows", 140.0)
        val channels = (0 until rows).map { i ->
            Channel.defaultFor(
                InstrumentId.values()[i % InstrumentId.values().size]
            ).apply {
                name = "Row ${i + 1}"
                notes.add(NoteEvent(0.0, 1.0, instrument.defaultMidi, 0.8f))
                notes.add(NoteEvent(4.0, 1.0, instrument.defaultMidi, 0.8f))
            }
        }.toMutableList()
        project.patterns.clear()
        project.patterns.add(Pattern("Combo", lengthSteps, channels))
        project.blocks.clear()
        project.blocks.add(Block(0, 0))
        return project
    }

    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f

    private fun synthSong(project: Project) {
        val song = SynthSong(
            "Combo Synth", SynthPresets.byName("Factory Reese Bass"),
            mutableListOf(
                SynthNote(36, 0.0, 8.0), SynthNote(39, 8.0, 8.0),
                SynthNote(41, 16.0, 8.0)
            ),
            140.0, 32, 0.9f, true, null, true
        )
        project.synthData = SynthIO.encodeSongs(listOf(song))
    }

    @Test
    fun manyRowsSynthFullGridSaveLoadMidi() {
        val project = projectWithRows(40, lengthSteps = 2800)
        // A note near the end of the 5-minute Full grid, on a high row.
        project.patterns[0].channels[39].notes.add(
            NoteEvent(2796.0, 1.0, 60, 0.9f)
        )
        synthSong(project)
        assertEquals(260, SynthPresets.ALL.size)
        assertEquals(2800, GridLength.fiveMinuteSteps(140.0))

        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(40, loaded.patterns[0].channels.size)
        assertEquals(2800, loaded.patterns[0].lengthSteps)
        assertTrue(
            loaded.patterns[0].channels[39].notes.any { it.startStep == 2796.0 }
        )
        assertEquals(1, SynthIO.decodeSongs(loaded.synthData).size)
        assertEquals(ProjectIO.save(project), ProjectIO.save(loaded))

        // MIDI export carries every row and the late Full-grid note.
        val info = MidiExport.readInfo(MidiExport.exportPattern(loaded, 0))
        assertEquals(41, info.trackCount)
        assertEquals(40 * 2 + 1, info.noteOnCount)
    }

    @Test
    fun gridSwitchingManyRowsKeepsEveryNote() {
        val project = projectWithRows(45)
        val pattern = project.patterns[0]
        pattern.channels[44].notes.add(NoteEvent(2000.0, 1.0, 60, 0.9f))
        val before = pattern.channels.sumOf { it.notes.size }
        // Different orders, there and back.
        for (len in listOf(64, 16, 2800, 32, 16, 64, 2800, 16)) {
            pattern.lengthSteps = len
            assertEquals(before, pattern.channels.sumOf { it.notes.size })
            val session = RenderSession(project)
            session.mode = PlayMode.PATTERN
            session.seekStep(0.0)
            assertTrue(peak(session.renderBlock(4096)) >= 0f)
        }
        assertTrue(pattern.channels[44].notes.any { it.startStep == 2000.0 })
    }

    @Test
    fun freezeHighRowThenExportMix() {
        val project = projectWithRows(40)
        synthSong(project)
        val notesBefore = project.patterns[0].channels[39].notes.size
        // Freeze row 40 to a clip, exactly as the Freeze button does.
        val frozen = Engine.renderStemByIndex(project, 39)
        assertTrue(peak(frozen) > 0.01f)
        val clipAudio = mapOf("Row 40 frozen.wav" to frozen)
        project.audioClips.add(
            AudioClip(
                "Row 40 frozen.wav", "Row 40 (frozen)",
                durationSec = frozen.size / 96000.0
            )
        )
        // The row itself is unchanged, and the mix (grid + synth + clip)
        // still exports.
        assertEquals(notesBefore, project.patterns[0].channels[39].notes.size)
        val mix = Engine.renderProject(
            project, emptyMap(), clipAudio, emptyMap(), emptyMap()
        )
        assertTrue(peak(mix) > 0.05f)
        assertTrue(peak(Engine.renderSynthStem(project)) > 0.03f)
        val wav = WavIO.write(mix)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
    }

    @Test
    fun addDuplicateRemoveRowsWhilePlaying() {
        val project = projectWithRows(30)
        val session = RenderSession(project)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)

        // Add and duplicate mid-playback; playback keeps sounding.
        Rows.addRow(project, InstrumentId.KICK)
        assertEquals(31, project.patterns[0].channels.size)
        assertTrue(peak(session.renderBlock(8192)) >= 0f)
        Rows.duplicateRow(project, 30)
        assertEquals(32, project.patterns[0].channels.size)
        session.seekStep(0.0)
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)

        // Remove the row that is soloed/playing, then keep playing.
        session.soloChannelIndex = 31
        session.seekStep(0.0)
        session.renderBlock(4096)
        assertTrue(Rows.removeRow(project, 31))
        assertEquals(31, project.patterns[0].channels.size)
        session.renderBlock(4096) // must not crash on the stale solo row
        session.soloChannelIndex = null
        session.seekStep(0.0)
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)

        // Remove the first row mid-playback too.
        assertTrue(Rows.removeRow(project, 0))
        session.seekStep(0.0)
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)
    }

    @Test
    fun recordKeysIntoHighRowWhilePlaying() {
        val project = projectWithRows(60)
        val session = RenderSession(project)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        session.renderBlock(4096)

        val record = SimpleRecordSession(
            bpm = 140.0, patternIndex = 0, startChannelIndex = 55,
            tappedAtMs = 0L, countInMs = 0L
        )
        assertTrue(record.noteOn(60, 0.9f, 55, 0L))
        session.liveNoteOn(
            project.patterns[0].channels[55].instrument, 60, 0.9f, 55
        )
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)
        record.noteOff(60, 200L)
        session.liveNoteOff(project.patterns[0].channels[55].instrument, 60)
        assertTrue(record.noteOn(63, 0.9f, 59, 250L))
        record.noteOff(63, 450L)

        val result = SimpleRecord.applyTake(
            project, 0, record.finish(500L), 140.0,
            TakeMode.LAYER, QuantizeStrength.LIGHT, 0.0, "High row take"
        )
        assertNotNull(result)
        assertTrue(project.patterns[0].channels[55].notes.any { it.midi == 60 })
        assertTrue(project.patterns[0].channels[59].notes.any { it.midi == 63 })
        assertTrue(peak(Engine.renderProject(project)) > 0.05f)
    }

    @Test
    fun removeRowWhileRecordingTakeStillLandsSafely() {
        val project = projectWithRows(40)
        val record = SimpleRecordSession(140.0, 0, 39, 0L, 0L)
        record.noteOn(60, 0.9f, 39, 0L)
        record.noteOff(60, 200L)
        record.noteOn(62, 0.9f, 5, 250L)
        record.noteOff(62, 450L)
        // The row being recorded into is removed before Done.
        assertTrue(Rows.removeRow(project, 39))
        val result = SimpleRecord.applyTake(
            project, 0, record.finish(500L), 140.0,
            TakeMode.LAYER, QuantizeStrength.LIGHT, 0.0, "Take"
        )
        // The surviving row's note lands; nothing crashes or corrupts.
        assertNotNull(result)
        assertTrue(project.patterns[0].channels[5].notes.any { it.midi == 62 })
        assertEquals(39, project.patterns[0].channels.size)
    }

    @Test
    fun vocalsAndStopVocalsWithManyRows() {
        val project = projectWithRows(40)
        project.bpm = 120.0
        val track = TrackMix.ensureTracks(project).first()
        track.preset = VocalPreset.CLEAN
        track.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        project.vocalClips.add(
            VocalClip(
                "take.wav", 0, VocalPreset.CLEAN,
                params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f },
                trackId = track.id
            )
        )
        val vocal = FloatArray(SAMPLE_RATE * 4) {
            (sin(2.0 * PI * 220.0 * it / SAMPLE_RATE) * 0.5).toFloat()
        }
        val savedBefore = ProjectIO.save(project)

        val session = RenderSession(project, mapOf("take.wav" to vocal))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        var withVocals = 0f
        repeat(20) { withVocals = maxOf(withVocals, peak(session.renderBlock(4096))) }
        assertTrue(withVocals > 0.05f)

        // Stop Vocals: vocals stop, grid music keeps playing, song unchanged.
        session.stopVocalPlaybacks()
        session.seekStep(0.0)
        var musicOnly = 0f
        repeat(20) { musicOnly = maxOf(musicOnly, peak(session.renderBlock(4096))) }
        assertTrue(musicOnly > 0.01f)
        assertEquals(savedBefore, ProjectIO.save(project))
        assertEquals(40, project.patterns[0].channels.size)
    }

    @Test
    fun saveLoadExportMidiStemsWavManyRowsInDifferentOrders() {
        val project = projectWithRows(35)
        synthSong(project)
        // Export first, then save/load, then export again: same results.
        val midiBefore = MidiExport.exportSong(project)
        val stemBefore = Engine.renderStemByIndex(project, 34)
        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(35, loaded.patterns[0].channels.size)
        assertTrue(midiBefore.contentEquals(MidiExport.exportSong(loaded)))
        val stemAfter = Engine.renderStemByIndex(loaded, 34)
        assertEquals(stemBefore.size, stemAfter.size)
        assertTrue(peak(stemAfter) > 0.01f)
        for (row in listOf(0, 17, 34)) {
            assertTrue(peak(Engine.renderStemByIndex(loaded, row)) > 0.01f)
        }
        val wav = WavIO.write(Engine.renderProject(loaded))
        assertTrue(peak(AudioTools.decodeWavToStereo48k(wav)) > 0.05f)
        assertEquals(36, MidiExport.readInfo(midiBefore).trackCount)
    }

    @Test
    fun liveKeysOnHighRowsSoundAndRelease() {
        // The MIDI-keyboard / computer-keyboard path: liveNoteOn with the
        // chosen row, held, then released — on rows past the old cap.
        val project = projectWithRows(70)
        val session = RenderSession(project)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        for (row in listOf(24, 40, 69)) {
            val inst = project.patterns[0].channels[row].instrument
            session.liveNoteOn(inst, 60, 0.95f, row)
            assertTrue(
                "row ${row + 1} silent",
                peak(session.renderBlock(8192)) > 0.01f
            )
            session.liveNoteOff(inst, 60)
            session.renderBlock(4096)
        }
        // Grid playback still works after the live playing.
        session.seekStep(0.0)
        assertTrue(peak(session.renderBlock(8192)) > 0.01f)
    }

    @Test
    fun removeAddDuplicateAutomationOrderCombo() {
        val project = projectWithRows(30)
        project.automation.add(AutomationLane(20, "volume"))
        assertTrue(Rows.removeRow(project, 5))
        assertEquals(19, project.automation.single().channelIndex)
        Rows.addRow(project, InstrumentId.BASS)
        Rows.duplicateRow(project, project.patterns[0].channels.size - 1)
        assertEquals(31, project.patterns[0].channels.size)
        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(31, loaded.patterns[0].channels.size)
        assertEquals(19, loaded.automation.single().channelIndex)
        assertTrue(peak(Engine.renderProject(loaded)) > 0.05f)
        // And the other order: duplicate, add, remove.
        Rows.duplicateRow(loaded, 30)
        Rows.addRow(loaded, InstrumentId.KICK)
        assertTrue(Rows.removeRow(loaded, 0))
        assertEquals(32, loaded.patterns[0].channels.size)
        assertEquals(18, loaded.automation.single().channelIndex)
        assertTrue(peak(Engine.renderProject(loaded)) > 0.05f)
    }
}
