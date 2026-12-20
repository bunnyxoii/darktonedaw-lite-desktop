package com.bunny.darktonedawlite.engine

import kotlin.math.floor

/**
 * Highlight, copy, cut, paste, duplicate and delete on the Pattern
 * grid (v2.4.2): one row or many rows at once, music rows and vocal
 * rows together — highlight the chorus and paste it later, repeats
 * and all.
 *
 * Rows are numbered the way the grid shows them: music rows first
 * (0 .. musicRowCount-1), then the vocal rows underneath. A highlight
 * is a rectangle of rows x steps. Copying remembers, for each row,
 * whether it is a music row or a vocal row; pasting checks every row
 * lands on the same kind of row and refuses the whole paste (changing
 * nothing) when music would land on a vocal row or vocals on a music
 * row, or when any part would fall off the grid. Pasting replaces the
 * blocks in the region it lands on, like pasting in a text editor.
 *
 * Undo is the app's undo: callers snapshot the project before a
 * mutating operation ([snapshot]) and restore it on Undo ([restore]),
 * the same whole-song snapshot every other grid edit uses.
 */
class GridSelectionRect(
    rowStart: Int,
    rowEnd: Int,
    stepStart: Int,
    stepEnd: Int
) {
    val rowStart: Int = minOf(rowStart, rowEnd).coerceAtLeast(0)
    val rowEnd: Int = maxOf(rowStart, rowEnd).coerceAtLeast(0)
    val stepStart: Int = minOf(stepStart, stepEnd).coerceAtLeast(0)
    val stepEnd: Int = maxOf(stepStart, stepEnd).coerceAtLeast(0)

    val rowCount: Int get() = rowEnd - rowStart + 1
    val stepCount: Int get() = stepEnd - stepStart + 1

    fun contains(row: Int, step: Int): Boolean =
        row in rowStart..rowEnd && step in stepStart..stepEnd

    override fun equals(other: Any?): Boolean =
        other is GridSelectionRect && rowStart == other.rowStart &&
            rowEnd == other.rowEnd && stepStart == other.stepStart &&
            stepEnd == other.stepEnd

    override fun hashCode(): Int =
        ((rowStart * 31 + rowEnd) * 31 + stepStart) * 31 + stepEnd

    /** True when the highlight covers music rows and vocal rows both. */
    fun isMixed(musicRowCount: Int): Boolean =
        rowStart < musicRowCount && rowEnd >= musicRowCount
}

/** One copied row: its kind, and its blocks relative to the highlight. */
class GridClipboardRow(
    val vocal: Boolean,
    val notes: List<NoteEvent> = emptyList(),
    val clips: List<VocalClip> = emptyList()
) {
    val blockCount: Int get() = notes.size + clips.size
}

/** What Copy/Cut picked up: rows in order, and how wide it was. */
class GridClipboard(
    val rows: List<GridClipboardRow>,
    val widthSteps: Int
) {
    val rowCount: Int get() = rows.size
    val blockCount: Int get() = rows.sumOf { it.blockCount }
    val isEmpty: Boolean get() = blockCount == 0
    fun describe(): String =
        "$blockCount block${if (blockCount == 1) "" else "s"} on " +
            "$rowCount row${if (rowCount == 1) "" else "s"} ($widthSteps steps wide)"
}

/** Outcome of a paste/duplicate: plain words either way. */
class GridPasteResult(
    val success: Boolean,
    val message: String,
    val notesPasted: Int = 0,
    val clipsPasted: Int = 0
)

object GridSelection {

    /** Whole-song snapshot for Undo, the same one grid edits use. */
    fun snapshot(project: Project): String = ProjectIO.save(project)

    /** Bring a snapshot back (Undo). */
    fun restore(json: String): Project = ProjectIO.load(json)

    private fun pattern(project: Project, patternIndex: Int): Pattern? =
        project.patterns.getOrNull(patternIndex)

    /**
     * Pick up everything in the highlight without changing the song.
     * Music blocks whose start is in the highlight, and vocal blocks
     * that overlap it, are copied (deep copies: later edits to the
     * song never change what was copied, and the other way round).
     */
    fun capture(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect
    ): GridClipboard {
        VocalGridRows.ensure(project)
        val pat = pattern(project, patternIndex)
        val rows = ArrayList<GridClipboardRow>()
        for (row in rect.rowStart..rect.rowEnd) {
            if (row < musicRowCount) {
                val channel = pat?.channels?.getOrNull(row)
                val notes = channel?.notes
                    ?.filter { floor(it.startStep).toInt() in rect.stepStart..rect.stepEnd }
                    ?.map { note ->
                        note.copy().also { it.startStep -= rect.stepStart }
                    }
                    ?: emptyList()
                rows.add(GridClipboardRow(vocal = false, notes = notes))
            } else {
                val vocalRow = row - musicRowCount
                val track = project.vocalTracks.getOrNull(vocalRow)
                val clips = if (track == null) emptyList() else project.vocalClips
                    .filter { it.trackId == track.id }
                    .filter { clip ->
                        val start = clip.startStep(project.stepsPerBar)
                        val end = clip.endStep(project.stepsPerBar)
                        end > rect.stepStart && start < rect.stepEnd + 1
                    }
                    .map { clip ->
                        clip.copy().also { copy ->
                            val rel = clip.startStep(project.stepsPerBar) - rect.stepStart
                            copy.startBar = 0
                            copy.startStepOffset = rel
                        }
                    }
                rows.add(GridClipboardRow(vocal = true, clips = clips))
            }
        }
        return GridClipboard(rows, rect.stepCount)
    }

    /**
     * Delete everything in the highlight (music blocks starting in it,
     * vocal blocks overlapping it). Returns blocks removed.
     */
    fun deleteSelection(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect
    ): Int {
        VocalGridRows.ensure(project)
        val pat = pattern(project, patternIndex)
        var removed = 0
        for (row in rect.rowStart..rect.rowEnd) {
            if (row < musicRowCount) {
                val channel = pat?.channels?.getOrNull(row) ?: continue
                val before = channel.notes.size
                channel.notes.removeAll {
                    floor(it.startStep).toInt() in rect.stepStart..rect.stepEnd
                }
                removed += before - channel.notes.size
            } else {
                val track = project.vocalTracks.getOrNull(row - musicRowCount)
                    ?: continue
                val before = project.vocalClips.size
                project.vocalClips.removeAll { clip ->
                    clip.trackId == track.id &&
                        clip.endStep(project.stepsPerBar) > rect.stepStart &&
                        clip.startStep(project.stepsPerBar) < rect.stepEnd + 1
                }
                removed += before - project.vocalClips.size
            }
        }
        return removed
    }

    /** Copy then delete: what Cut picks up, and the song without it. */
    fun cut(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect
    ): GridClipboard {
        val clipboard = capture(project, patternIndex, musicRowCount, rect)
        deleteSelection(project, patternIndex, musicRowCount, rect)
        return clipboard
    }

    /**
     * Why a paste cannot land there, in plain words, or null when it
     * can. Checks every row's kind and that nothing falls off the
     * grid, for every repeat, before anything is changed.
     */
    fun pasteProblem(
        project: Project, patternIndex: Int, musicRowCount: Int,
        clipboard: GridClipboard, targetRow: Int, targetStep: Int,
        repeat: Int = 1
    ): String? {
        if (clipboard.isEmpty) return "Nothing copied yet — highlight some blocks and Copy first."
        if (repeat < 1) return "Paste repeat needs to be at least 1."
        if (targetStep < 0) return "That paste would start before the grid begins."
        // The grid ends at MAX_STEPS squares: a huge target/repeat
        // used to wrap past Int.MAX_VALUE and paste at a negative
        // step, or loop millions of times (deep 3.28).
        val pasteEnd = targetStep.toLong() +
            repeat.toLong() * clipboard.widthSteps.coerceAtLeast(1).toLong()
        if (pasteEnd > GridLength.MAX_STEPS) {
            return "That paste would run past the end of the grid " +
                "(square ${GridLength.MAX_STEPS}). Pick an earlier square " +
                "or fewer repeats. Nothing changed."
        }
        val pat = pattern(project, patternIndex)
            ?: return "There is no pattern to paste into."
        val totalRows = musicRowCount + project.vocalTracks.size
        for ((i, row) in clipboard.rows.withIndex()) {
            val target = targetRow + i
            if (target < 0 || target >= totalRows) {
                return "That paste would fall off the bottom of the grid — " +
                    "choose a higher row, or add more rows first."
            }
            val targetVocal = target >= musicRowCount
            if (row.vocal && !targetVocal) {
                return "Vocals cannot paste onto a music row. " +
                    "Choose a vocal row for the vocal part."
            }
            if (!row.vocal && targetVocal) {
                return "Music blocks cannot paste onto a vocal row. " +
                    "Choose a music row for the music part."
            }
            if (!row.vocal && target >= pat.channels.size) {
                return "That music row is not in this pattern."
            }
            for (clip in row.clips) {
                if (targetStep + clip.startStepOffset < 0) {
                    return "That vocal block starts before the highlight, " +
                        "so it would fall off the start of the grid here."
                }
            }
        }
        return null
    }

    /**
     * Paste at a row/step, [repeat] times side by side (the chorus
     * again and again). The whole paste is checked first: a mismatch
     * changes nothing at all. Blocks already in the landing region
     * are replaced. Safe while playing: the engine reads the song
     * fresh every block, so pasted blocks sound as the playhead
     * reaches them and playback never stops.
     */
    @JvmOverloads
    fun paste(
        project: Project, patternIndex: Int, musicRowCount: Int,
        clipboard: GridClipboard, targetRow: Int, targetStep: Int,
        repeat: Int = 1
    ): GridPasteResult {
        VocalGridRows.ensure(project)
        pasteProblem(project, patternIndex, musicRowCount, clipboard,
            targetRow, targetStep, repeat)?.let {
            return GridPasteResult(false, it)
        }
        val pat = pattern(project, patternIndex)!!
        var notesPasted = 0
        var clipsPasted = 0
        for (r in 0 until repeat) {
            val baseStep = targetStep + r * clipboard.widthSteps
            for ((i, row) in clipboard.rows.withIndex()) {
                val target = targetRow + i
                if (!row.vocal) {
                    val channel = pat.channels[target]
                    channel.notes.removeAll {
                        floor(it.startStep).toInt() in
                            baseStep until baseStep + clipboard.widthSteps
                    }
                    for (note in row.notes) {
                        channel.notes.add(
                            note.copy().also { it.startStep += baseStep }
                        )
                        notesPasted++
                    }
                } else {
                    val track = project.vocalTracks[target - musicRowCount]
                    project.vocalClips.removeAll { clip ->
                        clip.trackId == track.id &&
                            clip.startStep(project.stepsPerBar) >= baseStep &&
                            clip.startStep(project.stepsPerBar) <
                            baseStep + clipboard.widthSteps
                    }
                    for (clip in row.clips) {
                        val copy = clip.copy()
                        val start = baseStep + clip.startStepOffset
                        val spb = project.stepsPerBar.coerceIn(4, 32)
                        copy.trackId = track.id
                        copy.startBar = floor(start / spb).toInt()
                        copy.startStepOffset = start - copy.startBar * spb
                        project.vocalClips.add(copy)
                        clipsPasted++
                    }
                }
            }
        }
        val what = when {
            notesPasted > 0 && clipsPasted > 0 ->
                "$notesPasted music block${if (notesPasted == 1) "" else "s"} and " +
                    "$clipsPasted vocal block${if (clipsPasted == 1) "" else "s"}"
            clipsPasted > 0 ->
                "$clipsPasted vocal block${if (clipsPasted == 1) "" else "s"}"
            else -> "$notesPasted music block${if (notesPasted == 1) "" else "s"}"
        }
        return GridPasteResult(
            true,
            "Pasted $what at step ${targetStep + 1}" +
                if (repeat > 1) ", $repeat times." else ".",
            notesPasted, clipsPasted
        )
    }

    /**
     * Duplicate the highlight straight after itself, same rows (the
     * chorus again, right after the chorus). The original stays.
     */
    fun duplicateSelection(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect
    ): GridPasteResult {
        val clipboard = capture(project, patternIndex, musicRowCount, rect)
        if (clipboard.isEmpty) {
            return GridPasteResult(false, "Nothing highlighted to duplicate.")
        }
        return paste(
            project, patternIndex, musicRowCount, clipboard,
            rect.rowStart, rect.stepEnd + 1
        )
    }
}
