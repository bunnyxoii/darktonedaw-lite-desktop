package com.bunny.darktonedawlite.engine

import java.util.Base64

/**
 * Your folders (v3.23): Songs, Projects, Vocals and Exports each
 * remember their own folder. Every save/load picker opens in the
 * folder chosen for that kind of file, or where that kind was
 * last saved/loaded from (recent), or — plain fallback, never an
 * error — the default folder when nothing is chosen yet or the
 * remembered folder is gone (drive unplugged, folder deleted).
 *
 * Pure logic, no file access: the caller says which folders
 * exist. Paths are stored base64-encoded so spaces, "=" signs
 * and any other characters in a folder name survive a roundtrip.
 */
enum class FolderKind(val key: String, val label: String, val defaultSub: String) {
    SONG("song", "Songs", "songs"),
    PROJECT("project", "Projects", "projects"),
    VOCALS("vocals", "Vocals", "vocals"),
    EXPORTS("exports", "Exports", "exports");

    companion object {
        fun fromKey(key: String): FolderKind? = values().firstOrNull { it.key == key }
    }
}

data class FolderPrefs(
    val chosen: Map<FolderKind, String> = emptyMap(),
    val recentFolders: Map<FolderKind, List<String>> = emptyMap(),
    val recentFiles: Map<FolderKind, List<String>> = emptyMap()
) {
    companion object {
        const val MAX_RECENT = 10

        fun encode(p: FolderPrefs): String {
            val sb = StringBuilder()
            sb.append("darktone-folders v1\n")
            for ((k, v) in p.chosen) if (v.isNotBlank())
                sb.append("chosen ").append(k.key).append(' ').append(enc(v)).append('\n')
            for ((k, vs) in p.recentFolders) for (v in vs) if (v.isNotBlank())
                sb.append("recent-folder ").append(k.key).append(' ').append(enc(v)).append('\n')
            for ((k, vs) in p.recentFiles) for (v in vs) if (v.isNotBlank())
                sb.append("recent-file ").append(k.key).append(' ').append(enc(v)).append('\n')
            return sb.toString()
        }

        /** Forgiving: unknown or broken lines are skipped, never a crash. */
        fun decode(text: String): FolderPrefs {
            val chosen = LinkedHashMap<FolderKind, String>()
            val folders = LinkedHashMap<FolderKind, MutableList<String>>()
            val files = LinkedHashMap<FolderKind, MutableList<String>>()
            for (raw in text.lineSequence()) {
                val parts = raw.trim().split(' ')
                if (parts.size != 3) continue
                val kind = FolderKind.fromKey(parts[1]) ?: continue
                val value = try {
                    String(Base64.getUrlDecoder().decode(parts[2]), Charsets.UTF_8)
                } catch (e: Exception) { continue }
                if (value.isBlank()) continue
                when (parts[0]) {
                    "chosen" -> chosen[kind] = value
                    "recent-folder" -> folders.getOrPut(kind) { mutableListOf() }
                        .also { if (value !in it && it.size < MAX_RECENT) it.add(value) }
                    "recent-file" -> files.getOrPut(kind) { mutableListOf() }
                        .also { if (value !in it && it.size < MAX_RECENT) it.add(value) }
                }
            }
            return FolderPrefs(chosen, folders, files)
        }

        private fun enc(v: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(v.toByteArray(Charsets.UTF_8))

        /** A plain safe file name from a song/clip name + extension. */
        fun safeFileName(name: String, ext: String): String {
            val clean = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), " ")
                .replace(Regex("\\s+"), " ").trim().trim('.')
            val base = if (clean.isBlank()) "My Song" else clean
            val e = ext.trim().trimStart('.')
            val full = if (e.isEmpty() ||
                base.lowercase().endsWith("." + e.lowercase())) base
                else "$base.$e"
            // Filesystems cap names at 255 bytes; a 500-letter song
            // name must still save (deep 3.28). Keep the extension
            // and never split a surrogate pair.
            if (full.toByteArray(Charsets.UTF_8).size <= 200) return full
            val suffix = if (e.isEmpty() || full == base) "" else ".$e"
            var keep = base
            while (keep.isNotEmpty() &&
                (keep + suffix).toByteArray(Charsets.UTF_8).size > 200) {
                keep = keep.dropLast(1)
            }
            if (keep.isNotEmpty() && keep.last().isHighSurrogate())
                keep = keep.dropLast(1)
            return (if (keep.isBlank()) "My Song" else keep.trim()) + suffix
        }
    }

    fun chosenFolder(kind: FolderKind): String? = chosen[kind]?.takeIf { it.isNotBlank() }

    fun withChosen(kind: FolderKind, folder: String?): FolderPrefs {
        val next = LinkedHashMap(chosen)
        if (folder.isNullOrBlank()) next.remove(kind) else next[kind] = folder
        return copy(chosen = next)
    }

    /** Remember a file that was just saved or loaded: it goes to
     *  the front of Recent, and its folder becomes the most
     *  recent folder for that kind. Other kinds are untouched. */
    fun withRecentFile(kind: FolderKind, filePath: String): FolderPrefs {
        if (filePath.isBlank()) return this
        val files = LinkedHashMap(recentFiles)
        files[kind] = (listOf(filePath) + (recentFiles[kind] ?: emptyList())
            .filter { it != filePath }).take(MAX_RECENT)
        val parent = parentOf(filePath)
        val folders = LinkedHashMap(recentFolders)
        if (parent != null) folders[kind] = (listOf(parent) +
            (recentFolders[kind] ?: emptyList()).filter { it != parent }).take(MAX_RECENT)
        return copy(recentFolders = folders, recentFiles = files)
    }

    fun withoutRecentFile(kind: FolderKind, filePath: String): FolderPrefs {
        val files = LinkedHashMap(recentFiles)
        files[kind] = (recentFiles[kind] ?: emptyList()).filter { it != filePath }
        return copy(recentFiles = files)
    }

    /**
     * Where a picker for [kind] opens: the chosen folder if it is
     * still there, else the most recent folder for that kind that
     * is still there, else [defaultFolder] (the plain fallback).
     */
    fun startFolder(kind: FolderKind, defaultFolder: String,
                    exists: (String) -> Boolean): String {
        chosenFolder(kind)?.let { if (exists(it)) return it }
        for (f in recentFolders[kind] ?: emptyList()) if (exists(f)) return f
        return defaultFolder
    }

    /** True when a folder was chosen/remembered but is gone now,
     *  so the picker had to fall back — say so in plain words. */
    fun fellBack(kind: FolderKind, defaultFolder: String,
                 exists: (String) -> Boolean): Boolean {
        val remembered = listOfNotNull(chosenFolder(kind)) + (recentFolders[kind] ?: emptyList())
        if (remembered.isEmpty()) return false
        return startFolder(kind, defaultFolder, exists) == defaultFolder &&
            remembered.none { exists(it) }
    }

    private fun parentOf(path: String): String? {
        val cut = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        return if (cut > 0) path.substring(0, cut) else null
    }
}
