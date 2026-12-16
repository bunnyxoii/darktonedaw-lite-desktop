package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * v2.4.1: grid rows have no limit. A fresh song starts with the ten core
 * rows; add, duplicate and import as many more as you want (the old cap
 * was 24). Removing needs at least one row left. The only bound anywhere
 * is the corrupt-file safety bound on load.
 */
class UncappedRowsTest {

    private fun projectWithRows(rows: Int, patterns: Int = 1): Project {
        val project = Project("Rows $rows", 140.0)
        project.patterns.clear()
        repeat(patterns) { pi ->
            val channels = (0 until rows).map { i ->
                Channel.defaultFor(
                    InstrumentId.values()[i % InstrumentId.values().size]
                ).apply {
                    name = "Row ${i + 1}"
                    notes.add(NoteEvent(0.0, 1.0, instrument.defaultMidi, 0.8f))
                }
            }.toMutableList()
            project.patterns.add(Pattern("Pattern ${pi + 1}", 16, channels))
        }
        project.blocks.clear()
        project.blocks.add(Block(0, 0))
        return project
    }

    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f

    @Test
    fun freshSongStartsWithTenRows() {
        assertEquals(10, DEFAULT_ROW_COUNT)
        assertEquals(10, Pattern().channels.size)
        assertEquals(
            InstrumentId.CORE,
            Pattern().channels.map { it.instrument }
        )
    }

    @Test
    fun addRowsPastTwentyFourWithoutLimit() {
        val project = projectWithRows(10, patterns = 2)
        repeat(60) { i ->
            val idx = Rows.addRow(
                project,
                InstrumentId.values()[i % InstrumentId.values().size]
            )
            assertEquals(10 + i, idx)
        }
        assertEquals(70, project.patterns[0].channels.size)
        assertEquals(70, project.patterns[1].channels.size)
        // Same row number, same sound, in every pattern.
        for (i in 0 until 70) {
            assertEquals(
                project.patterns[0].channels[i].instrument,
                project.patterns[1].channels[i].instrument
            )
        }
    }

    @Test
    fun duplicateRowPastTwentyFourCopiesNotesIndependently() {
        val project = projectWithRows(30, patterns = 2)
        val idx = Rows.duplicateRow(project, 29)
        assertEquals(30, idx)
        assertEquals(31, project.patterns[0].channels.size)
        assertEquals(31, project.patterns[1].channels.size)
        assertEquals(
            project.patterns[0].channels[29].instrument,
            project.patterns[0].channels[30].instrument
        )
        assertEquals(1, project.patterns[0].channels[30].notes.size)
        // A copy, not the same row: editing one leaves the other alone.
        project.patterns[0].channels[30].notes.clear()
        assertEquals(1, project.patterns[0].channels[29].notes.size)
        assertEquals(-1, Rows.duplicateRow(project, 999))
    }

    @Test
    fun removeRowShiftsAutomationAndKeepsLastRow() {
        val project = projectWithRows(40)
        project.automation.add(AutomationLane(5, "volume"))
        project.automation.add(AutomationLane(10, "volume"))
        project.automation.add(AutomationLane(39, "pan"))
        assertTrue(Rows.removeRow(project, 10))
        assertEquals(39, project.patterns[0].channels.size)
        // Lane on the removed row is gone; lanes below shifted up one.
        assertEquals(listOf(5, 38), project.automation.map { it.channelIndex })
        assertFalse(Rows.removeRow(project, 999))
        assertFalse(Rows.removeRow(project, -1))

        val single = projectWithRows(1)
        assertFalse(Rows.canRemove(1))
        assertTrue(Rows.canRemove(2))
        assertFalse(Rows.removeRow(single, 0))
        assertEquals(1, single.patterns[0].channels.size)
    }

    @Test
    fun cpuWarningWarnsButNeverBlocks() {
        assertNull(Rows.cpuWarning(10))
        assertNull(Rows.cpuWarning(63))
        assertTrue(Rows.cpuWarning(64)!!.contains("no limit"))
        assertTrue(Rows.cpuWarning(128)!!.contains("no limit"))
        // Adding still works at and past the warning sizes.
        val project = projectWithRows(128)
        assertEquals(128, Rows.addRow(project, InstrumentId.KICK))
        assertEquals(129, project.patterns[0].channels.size)
    }

    @Test
    fun saveLoadRoundTripSeventyRows() {
        val project = projectWithRows(70, patterns = 2)
        project.patterns[0].channels[69].volume = 0.33f
        project.automation.add(
            AutomationLane(
                65, "volume",
                mutableListOf(AutoPoint(0.0, 0.5f), AutoPoint(16.0, 1f))
            )
        )
        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(70, loaded.patterns[0].channels.size)
        assertEquals(70, loaded.patterns[1].channels.size)
        assertEquals("Row 70", loaded.patterns[0].channels[69].name)
        assertEquals(0.33f, loaded.patterns[0].channels[69].volume, 0.001f)
        assertEquals(1, loaded.patterns[0].channels[69].notes.size)
        assertEquals(65, loaded.automation.single().channelIndex)
        // Saving the loaded song reproduces the same file.
        assertEquals(ProjectIO.save(project), ProjectIO.save(loaded))
    }

    @Test
    fun oldTwentyFourRowAndTenRowSongsStillLoad() {
        val loaded24 = ProjectIO.load(ProjectIO.save(projectWithRows(24)))
        assertEquals(24, loaded24.patterns[0].channels.size)
        val loaded10 = ProjectIO.load(ProjectIO.save(projectWithRows(10)))
        assertEquals(10, loaded10.patterns[0].channels.size)
    }

    @Test
    fun corruptFileRowBoundIsLoadSafetyOnly() {
        // A damaged file claiming 5000 rows loads bounded, not crashed.
        val channels = (0 until 5000).joinToString(",") {
            "{\"instrument\":\"KICK\",\"notes\":[]}"
        }
        val json = "{\"format\":\"darktonedaw-project\",\"version\":3," +
            "\"name\":\"Corrupt\",\"bpm\":140,\"patterns\":[{\"name\":\"P\"," +
            "\"lengthSteps\":16,\"channels\":[$channels]}],\"blocks\":[]}"
        val loaded = ProjectIO.load(json)
        assertEquals(MAX_CHANNELS_ON_LOAD, loaded.patterns[0].channels.size)
        assertEquals(4096, MAX_CHANNELS_ON_LOAD)
    }

    @Test
    fun renderSixtyFourPlusRowsAndStemByIndex() {
        val project = projectWithRows(70)
        val start = System.nanoTime()
        val audio = Engine.renderProject(project)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        val seconds = audio.size / 2.0 / SAMPLE_RATE
        println(
            "Uncapped 70-row render ${elapsedMs}ms for " +
                "${"%.2f".format(seconds)}s peak=${peak(audio)}"
        )
        assertTrue(peak(audio) > 0.05f)
        assertTrue(peak(audio) < 1.5f)
        // The last row has its own stem, and it sounds.
        val stem = Engine.renderStemByIndex(project, 69)
        assertEquals(audio.size, stem.size)
        assertTrue(peak(stem) > 0.01f)
    }

    @Test
    fun wavExportSeventyRows() {
        val project = projectWithRows(70)
        val wav = WavIO.write(Engine.renderProject(project))
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        val decoded = AudioTools.decodeWavToStereo48k(wav)
        assertTrue(decoded.isNotEmpty())
        assertTrue(peak(decoded) > 0.05f)
    }

    @Test
    fun midiExportEveryRowGetsItsOwnTrack() {
        // 40 melodic rows: more than MIDI's 15 melodic channels, so the
        // channel numbers cycle (never onto drum channel 10) while every
        // row keeps its own track.
        val melodic = InstrumentId.values().filter { !it.isDrum }.take(40)
        assertEquals(40, melodic.size)
        val project = Project("Midi rows", 140.0)
        val channels = melodic.map { inst ->
            Channel.defaultFor(inst).apply {
                notes.add(NoteEvent(0.0, 1.0, 60, 0.8f))
            }
        }.toMutableList()
        project.patterns.clear()
        project.patterns.add(Pattern("P", 16, channels))
        project.blocks.clear(); project.blocks.add(Block(0, 0))

        val info = MidiExport.readInfo(MidiExport.exportSong(project))
        assertEquals(41, info.trackCount) // conductor + 40 rows
        assertEquals(40, info.noteOnCount)
        val patternInfo = MidiExport.readInfo(MidiExport.exportPattern(project, 0))
        assertEquals(41, patternInfo.trackCount)

        val parsed = MidiImport.parse(MidiExport.exportSong(project))
        assertEquals(40, parsed.tracks.size)
        assertTrue(parsed.tracks.none { it.channel == 9 })
    }

    @Test
    fun midiImportGrowsRowsPastTwentyFour() {
        val source = projectWithRows(40)
        // Give every source row a distinct instrument so the import maps
        // to 40 distinct sounds.
        val distinct = InstrumentId.values().take(40)
        source.patterns[0].channels.forEachIndexed { i, ch ->
            ch.instrument = distinct[i]
        }
        val parsed = MidiImport.parse(MidiExport.exportSong(source))
        assertEquals(40, parsed.tracks.size)
        val mapping = parsed.tracks.associate { track ->
            track.index to distinct[track.index]
        }

        val target = projectWithRows(10, patterns = 2)
        MidiImport.applyToProject(
            target, parsed, mapping,
            destination = MidiImport.Destination.CURRENT_PATTERN
        )
        assertTrue(
            "imported rows: ${target.patterns[0].channels.size}",
            target.patterns[0].channels.size >= 40
        )
        // Other patterns padded so row numbers stay in step.
        assertEquals(
            target.patterns[0].channels.size,
            target.patterns[1].channels.size
        )
        for (i in target.patterns[0].channels.indices) {
            assertEquals(
                target.patterns[0].channels[i].instrument,
                target.patterns[1].channels[i].instrument
            )
        }
    }

    @Test
    fun midiImportNewPatternsChunksShareRowList() {
        // Notes for an extra instrument only in the second 64-step chunk;
        // both chunk patterns must still share one row list.
        val project = Project("Chunk rows", 140.0)
        val channels = Channel.defaultChannels()
        val extra = Channel.defaultFor(InstrumentId.values()[50])
        extra.notes.add(NoteEvent(70.0, 1.0, 60, 0.8f))
        channels.add(extra)
        // Pad past the old 24 cap with distinct sounds too.
        for (i in 51 until 80) {
            channels.add(Channel.defaultFor(InstrumentId.values()[i]))
        }
        project.patterns.clear()
        project.patterns.add(Pattern("Long", 128, channels))
        project.blocks.clear(); project.blocks.add(Block(0, 0))
        assertEquals(40, channels.size)

        val parsed = MidiImport.parse(MidiExport.exportSong(project))
        val mapping = parsed.tracks.associate { track ->
            track.index to InstrumentId.values()[50]
        }
        val target = Project("Target", 140.0)
        target.patterns.clear(); target.blocks.clear()
        MidiImport.applyToProject(
            target, parsed, mapping,
            destination = MidiImport.Destination.NEW_PATTERNS
        )
        assertTrue(target.patterns.size >= 2)
        val first = target.patterns.first().channels.map { it.instrument }
        for (pattern in target.patterns) {
            assertEquals(first, pattern.channels.map { it.instrument })
        }
    }

    @Test
    fun chopPatternAddsRowForNewSound() {
        val mono = FloatArray(SAMPLE_RATE) { i ->
            if (i % 3000 == 0) 0.9f else 0.01f
        }
        val nonCore = InstrumentId.values().first { it !in InstrumentId.CORE }
        val pattern = AudioTools.chopPattern("Chopped", nonCore, mono, 16)
        assertEquals(11, pattern.channels.size)
        assertEquals(nonCore, pattern.channels.last().instrument)
        assertEquals(16, pattern.channels.last().notes.size)
    }

    @Test
    fun automationStepInputAndChordWorkOnHighRows() {
        val project = projectWithRows(70)
        // Automation lane silencing row 41 changes the render.
        val plain = Engine.renderProject(project)
        project.automation.add(
            AutomationLane(
                40, "volume",
                mutableListOf(AutoPoint(0.0, 0f), AutoPoint(64.0, 0f))
            )
        )
        val automated = Engine.renderProject(project)
        assertFalse(plain.contentEquals(automated))

        // Step input writes on row 51 and wraps within 70 rows.
        val pattern = project.patterns[0]
        val state = StepInputState(StepInputMode.ROW, channelIndex = 50, step = 0)
        assertTrue(state.writeKey(pattern, 60, 0.9f))
        assertTrue(pattern.channels[50].notes.any { it.midi == 60 })

        // Chord stamp on row 61.
        val before = pattern.channels[60].notes.size
        val written = StudioTools.chordStamp(
            pattern, 60, 4, 60, listOf(0, 3, 7), 0.85f
        )
        assertEquals(3, written)
        assertEquals(before + 3, pattern.channels[60].notes.size)
    }
}
