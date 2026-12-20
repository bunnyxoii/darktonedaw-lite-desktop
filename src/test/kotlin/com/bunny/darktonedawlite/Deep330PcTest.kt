package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.DemoProject
import com.bunny.darktonedawlite.engine.MidiExport
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Deep330PcTest {
    @Test fun emptySongAndPatternHaveNoExportableMidiNotes() {
        val p = Project()
        assertEquals(0, MidiExport.exportableSongNotes(p))
        assertEquals(0, MidiExport.exportablePatternNotes(p, 0))
        assertEquals(0, MidiExport.exportablePatternNotes(p, 9999))
    }

    @Test fun pastGridAndNonsenseNotesDoNotCountAsExportable() {
        val p = DemoProject.create()
        val before = MidiExport.exportableSongNotes(p)
        assertTrue(before > 0)
        val ch = p.patterns[0].channels.first()
        ch.notes.add(NoteEvent(startStep = 99999.0, lengthSteps = 1.0, midi = 60))
        ch.notes.add(NoteEvent(startStep = Double.NaN, lengthSteps = 1.0, midi = 60))
        ch.notes.add(NoteEvent(startStep = -4.0, lengthSteps = 1.0, midi = 60))
        assertEquals(before, MidiExport.exportableSongNotes(p))
        val info = MidiExport.readInfo(MidiExport.exportSong(p))
        assertEquals(before, info.noteOnCount)
    }
}
