package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FolderPrefsTest {
    private val existsIn = { set: Set<String> -> { p: String -> p in set } }

    @Test fun eachKindRemembersItsOwnFolder() {
        var p = FolderPrefs()
        p = p.withChosen(FolderKind.SONG, "/music/songs")
        p = p.withChosen(FolderKind.PROJECT, "/music/projects")
        p = p.withChosen(FolderKind.VOCALS, "/music/vox")
        p = p.withChosen(FolderKind.EXPORTS, "/music/out")
        val all = existsIn(setOf("/music/songs", "/music/projects", "/music/vox", "/music/out"))
        assertEquals("/music/songs", p.startFolder(FolderKind.SONG, "/def/songs", all))
        assertEquals("/music/projects", p.startFolder(FolderKind.PROJECT, "/def/projects", all))
        assertEquals("/music/vox", p.startFolder(FolderKind.VOCALS, "/def/vocals", all))
        assertEquals("/music/out", p.startFolder(FolderKind.EXPORTS, "/def/exports", all))
        // Clearing one kind leaves the others alone.
        val cleared = p.withChosen(FolderKind.VOCALS, null)
        assertNull(cleared.chosenFolder(FolderKind.VOCALS))
        assertEquals("/music/songs", cleared.chosenFolder(FolderKind.SONG))
    }

    @Test fun plainFallbackWhenNothingChosenOrFolderGone() {
        val none = existsIn(emptySet())
        // Nothing chosen yet: default, and that is not a "fallback" to warn about.
        val fresh = FolderPrefs()
        assertEquals("/def/songs", fresh.startFolder(FolderKind.SONG, "/def/songs", none))
        assertFalse(fresh.fellBack(FolderKind.SONG, "/def/songs", none))
        // Chosen folder deleted / drive unplugged: default, plainly flagged.
        val gone = FolderPrefs().withChosen(FolderKind.EXPORTS, "/gone/out")
        assertEquals("/def/exports", gone.startFolder(FolderKind.EXPORTS, "/def/exports", none))
        assertTrue(gone.fellBack(FolderKind.EXPORTS, "/def/exports", none))
    }

    @Test fun recentFolderIsUsedWhenChosenIsGone() {
        var p = FolderPrefs().withChosen(FolderKind.SONG, "/gone/songs")
        p = p.withRecentFile(FolderKind.SONG, "/music/recent/My Song.json")
        val exists = existsIn(setOf("/music/recent"))
        assertEquals("/music/recent", p.startFolder(FolderKind.SONG, "/def/songs", exists))
        assertFalse(p.fellBack(FolderKind.SONG, "/def/songs", exists))
        // Chosen folder back again: it wins over recent.
        val both = existsIn(setOf("/gone/songs", "/music/recent"))
        assertEquals("/gone/songs", p.startFolder(FolderKind.SONG, "/def/songs", both))
    }

    @Test fun loadPickerRemembersRecentFilesPerKind() {
        var p = FolderPrefs()
        p = p.withRecentFile(FolderKind.SONG, "/a/one.json")
        p = p.withRecentFile(FolderKind.SONG, "/b/two.json")
        p = p.withRecentFile(FolderKind.VOCALS, "/vox/take.wav")
        // Most recent first; kinds stay separate.
        assertEquals(listOf("/b/two.json", "/a/one.json"), p.recentFiles[FolderKind.SONG])
        assertEquals(listOf("/vox/take.wav"), p.recentFiles[FolderKind.VOCALS])
        assertEquals("/b", (p.recentFolders[FolderKind.SONG] ?: emptyList()).first())
        // Loading the same file again moves it to the front, no duplicate.
        p = p.withRecentFile(FolderKind.SONG, "/a/one.json")
        assertEquals(listOf("/a/one.json", "/b/two.json"), p.recentFiles[FolderKind.SONG])
        // Capped, oldest drops off.
        for (i in 0 until 15) p = p.withRecentFile(FolderKind.EXPORTS, "/out/$i.wav")
        assertEquals(FolderPrefs.MAX_RECENT, (p.recentFiles[FolderKind.EXPORTS] ?: emptyList()).size)
        assertEquals("/out/14.wav", (p.recentFiles[FolderKind.EXPORTS] ?: emptyList()).first())
        // Removing a missing recent file.
        p = p.withoutRecentFile(FolderKind.SONG, "/a/one.json")
        assertEquals(listOf("/b/two.json"), p.recentFiles[FolderKind.SONG])
        // Windows-style paths remember their folder too.
        val win = FolderPrefs().withRecentFile(FolderKind.PROJECT, "C:\\Music\\Projects\\bundle.zip")
        assertEquals("C:\\Music\\Projects", (win.recentFolders[FolderKind.PROJECT] ?: emptyList()).first())
    }

    @Test fun encodeDecodeRoundtripWithAwkwardPaths() {
        var p = FolderPrefs()
        p = p.withChosen(FolderKind.SONG, "/home/bunny/My Songs = best (2026)/ünïcode ♪")
        p = p.withChosen(FolderKind.VOCALS, "D:\\Vocals & Takes")
        p = p.withRecentFile(FolderKind.SONG, "/home/bunny/My Songs = best (2026)/ünïcode ♪/God is a Fascist.json")
        p = p.withRecentFile(FolderKind.EXPORTS, "/out/mix (final FINAL).wav")
        val back = FolderPrefs.decode(FolderPrefs.encode(p))
        assertEquals(p.chosen, back.chosen)
        assertEquals(p.recentFiles, back.recentFiles)
        assertEquals(p.recentFolders, back.recentFolders)
        // Broken/old content never crashes: it just starts plain.
        assertEquals(FolderPrefs(), FolderPrefs.decode(""))
        assertEquals(FolderPrefs(), FolderPrefs.decode("garbage\nchosen nope !!!\nrecent-file song not-base64!!"))
    }

    @Test fun safeFileNames() {
        assertEquals("My Song.json", FolderPrefs.safeFileName("My Song", "json"))
        assertEquals("My Song.json", FolderPrefs.safeFileName("My Song.json", ".json"))
        assertEquals("a b c.wav", FolderPrefs.safeFileName("a/b:c", "wav"))
        assertEquals("My Song.zip", FolderPrefs.safeFileName("   ", "zip"))
        assertEquals("My Song", FolderPrefs.safeFileName("", ""))
    }

    @Test fun songFileRoundtripThroughChosenFolder() {
        // Save a song into the chosen Songs folder and load it back,
        // exactly like Save Project / Open Project do.
        val dir = Files.createTempDirectory("darktone-songs").toFile()
        try {
            val prefs = FolderPrefs().withChosen(FolderKind.SONG, dir.absolutePath)
            val start = prefs.startFolder(FolderKind.SONG, "/def/songs") { File(it).isDirectory }
            assertEquals(dir.absolutePath, start)
            val project = DemoProject.create()
            project.name = "Folder Roundtrip"
            val file = File(start, FolderPrefs.safeFileName(project.name, "json"))
            file.writeText(ProjectIO.save(project))
            val loaded = ProjectIO.load(file.readText())
            assertEquals("Folder Roundtrip", loaded.name)
            assertEquals(project.patterns.size, loaded.patterns.size)
            // And the load is remembered for next time.
            val remembered = FolderPrefs.decode(FolderPrefs.encode(
                prefs.withRecentFile(FolderKind.SONG, file.absolutePath)))
            assertEquals(listOf(file.absolutePath), remembered.recentFiles[FolderKind.SONG])
        } finally {
            dir.deleteRecursively()
        }
    }
}
