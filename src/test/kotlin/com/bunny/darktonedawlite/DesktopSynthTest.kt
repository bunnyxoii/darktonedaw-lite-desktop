package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** v2.4.0: 260 free synth sounds, 5-minute Full grid, full-feature pass. */
class DesktopSynthTest {

    @Test fun libraryIs260AcrossCategories() {
        assertEquals(260, SynthPresets.ALL.size)
        val names = SynthPresets.ALL.map { it.name }
        assertEquals(names.size, names.toSet().size)
        for (cat in SynthPresets.CATEGORIES) {
            assertTrue("$cat empty", SynthPresets.ALL.any { it.category == cat })
        }
        val counts = SynthPresets.ALL.groupingBy { it.category }.eachCount()
        assertEquals(28, counts["Bass"]); assertEquals(30, counts["Lead"])
        assertEquals(14, counts["Bells"]); assertEquals(14, counts["Horror"])
        assertEquals(12, counts["Drone"]); assertEquals(12, counts["Choir"])
        // Old sounds preserved.
        for (n in listOf("Factory Reese Bass", "Cathedral Scream Lead",
            "Dark Pad", "Funeral Bell", "Init Synth")) {
            assertTrue(n, names.contains(n))
        }
        assertTrue(SynthBrowser.filter(SynthPresets.ALL, "bell", "All").size >= 14)
        assertTrue(SynthBrowser.filter(SynthPresets.ALL, "", "Horror").size == 14)
        assertEquals("Factory Reese Bass",
            SynthBrowser.neighbor(SynthPresets.ALL, "Init Synth", 1).name)
    }

    @Test fun everyPresetRendersAudibleNotClipping() {
        var silent = 0
        for (patch in SynthPresets.ALL) {
            val song = SynthSong(patch = patch.copy(),
                notes = mutableListOf(SynthNote(60, 0.0, 8.0, 0.9f)),
                bpm = 140.0, lengthSteps = 32)
            val audio = DesktopSynth.renderSong(song, 140.0)
            val peak = audio.maxOfOrNull { abs(it) } ?: 0f
            if (peak < 0.01f) silent++
            assertTrue("${patch.name} peak $peak", peak <= 0.99f)
        }
        assertEquals("silent presets", 0, silent)
    }

    @Test fun chordArpLayersSplitRender() {
        val chord = SynthPresets.byName("Crypt Pad".replace("Crypt", "Dark"))
        assertTrue(DesktopSynth.expandNote(chord, SynthNote(60, 0.0, 16.0)).size >= 3)
        val arp = SynthPresets.byName("Midnight Arp")
        val expanded = DesktopSynth.expandNote(arp, SynthNote(60, 0.0, 16.0))
        assertTrue(expanded.size >= 16)
        assertTrue(expanded.zipWithNext().all { (a, b) -> b.startStep > a.startStep })
        val layered = DesktopSynth.layeredPresets()
        assertTrue(layered.size >= 8)
        val split = layered.first { it.name == "Bass Split Lead" }
        assertTrue(split.layers[0].gainFor(40) > 0f)
        assertEquals(0f, split.layers[0].gainFor(80))
        assertTrue(split.layers[1].gainFor(80) > 0f)
        val song = SynthSong(notes = mutableListOf(
            SynthNote(40, 0.0, 8.0), SynthNote(72, 8.0, 8.0)),
            bpm = 140.0, lengthSteps = 32, layered = split.copy())
        assertTrue(peakOf(DesktopSynth.renderSong(song, 140.0)) > 0.05f)
    }

    @Test fun synthSongSaveLoadRoundTripInProject() {
        val project = DemoProject.create()
        val song = SynthSong("Test Song", SynthPresets.byName("Funeral Bell"),
            mutableListOf(SynthNote(60, 0.0, 4.0), SynthNote(63, 4.0, 4.0)),
            140.0, 32, 0.85f, true, DesktopSynth.layeredPresets()[0].copy(), true)
        project.synthData = SynthIO.encodeSongs(listOf(song))
        val mine = SynthPresets.byName("Glass Lead").apply {
            name = "My Glass"; category = "My Sounds"
        }
        project.synthUserData = SynthIO.encodePatches(listOf(mine))
        val loaded = ProjectIO.load(ProjectIO.save(project))
        val songs = SynthIO.decodeSongs(loaded.synthData)
        assertEquals(1, songs.size)
        assertEquals("Test Song", songs[0].name)
        assertEquals(2, songs[0].notes.size)
        assertNotNull(songs[0].layered)
        assertEquals("My Glass",
            SynthIO.decodePatches(loaded.synthUserData)[0].name)
        // Save -> load -> save identical.
        assertEquals(ProjectIO.save(project), ProjectIO.save(loaded))
    }

    @Test fun fiveMinuteFullGridAtAllTempos() {
        assertEquals(2400, GridLength.fiveMinuteSteps(120.0))
        assertEquals(2800, GridLength.fiveMinuteSteps(140.0))
        assertEquals(4000, GridLength.fiveMinuteSteps(200.0))
        assertEquals(6000, GridLength.fiveMinuteSteps(300.0))
        assertEquals(2400, GridLength.wholeSongSteps(32, 10, 120.0))
        assertEquals(2800, GridLength.wholeSongSteps(32, 10, 140.0))
        assertEquals(4000, GridLength.wholeSongSteps(32, 10, 200.0))
        assertTrue(GridLength.MAX_STEPS >= 6000)
        // Switching 16/32/64/Full never loses notes.
        val project = DemoProject.create()
        val pat = project.patterns[0]
        val before = pat.channels.sumOf { it.notes.size }
        for (len in listOf(16, 32, 64, GridLength.wholeSongSteps(32, 0, 140.0), 16, 64)) {
            pat.lengthSteps = len
            assertEquals(before, pat.channels.sumOf { it.notes.size })
        }
        assertEquals(64, GridLength.columnsShown(16))
        assertEquals(2800, GridLength.columnsShown(2800))
    }

    @Test fun endToEndSongGridSynthVocalsExport() {
        val project = DemoProject.create()
        project.bpm = 140.0
        // Synth song together with grid.
        val song = SynthSong("E2E Synth", SynthPresets.byName("Factory Reese Bass"),
            mutableListOf(SynthNote(36, 0.0, 8.0), SynthNote(39, 8.0, 8.0),
                SynthNote(41, 16.0, 8.0), SynthNote(36, 24.0, 8.0)),
            140.0, 32, 0.9f, true, null, true)
        project.synthData = SynthIO.encodeSongs(listOf(song))
        val mix = Engine.renderProject(project)
        assertTrue("mix silent", peakOf(mix) > 0.05f)
        assertTrue("mix clips", peakOf(mix) <= 1.0f)
        val synthStem = Engine.renderSynthStem(project)
        assertTrue("synth stem silent", peakOf(synthStem) > 0.03f)
        val musicStem = Engine.renderMusicStem(project)
        assertTrue("music stem silent", peakOf(musicStem) > 0.05f)
        // Without synth the mix differs (synth really included).
        val bare = DemoProject.create(); bare.bpm = 140.0
        val bareMix = Engine.renderProject(bare)
        var diff = 0.0
        for (i in 0 until minOf(mix.size, bareMix.size)) {
            diff += abs(mix[i] - bareMix[i])
        }
        assertTrue("synth not in export", diff > 1.0)
        // MIDI export still works.
        assertTrue(MidiExport.exportSong(project).isNotEmpty())
        // Pattern loop export includes synth, exact length.
        val loop = Engine.renderPatternLoop(project, 0, 4)
        assertTrue(peakOf(loop) > 0.03f)
    }

    @Test fun fullGridEndNoteSoundsOnce() {
        val project = Project(bpm = 200.0)
        val pat = Pattern("Full", GridLength.wholeSongSteps(32, 0, 200.0),
            Channel.defaultChannels())
        project.patterns.clear(); project.patterns.add(pat)
        project.blocks.add(Block(0, 0))
        val kick = pat.channels[0]
        kick.notes.clear()
        kick.notes.add(NoteEvent(3992.0, 4.0, kick.instrument.defaultMidi, 0.95f))
        val session = RenderSession(project)
        session.mode = PlayMode.PATTERN
        session.seekStep(3984.0)
        val sps = session.samplesPerStep()
        val total = (64 * sps).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val block = session.renderBlock(minOf(4096, total - done))
            System.arraycopy(block, 0, out, done * 2, block.size)
            done += block.size / 2
        }
        assertTrue("end note silent", peakOf(out) > 0.02f)
        assertTrue(session.patternFinished || session.playheadStep >= 4000.0)
    }
}
