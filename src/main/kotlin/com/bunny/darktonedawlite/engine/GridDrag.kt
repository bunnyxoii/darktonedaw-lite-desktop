package com.bunny.darktonedawlite.engine

import kotlin.math.floor

/**
 * Easy drag-and-drop on the Pattern grid (v2.4.3): grab a music
 * block and drop it on another square or another music row, grab a
 * vocal block and drop it on another vocal row (see
 * [VocalGridRows.moveBlock]), or grab a whole highlight and drag
 * the chorus somewhere else. Blocks keep every tweak they had —
 * the same block moves, nothing is re-made. Music never lands on a
 * vocal row and vocals never land on a music row; a drop that
 * cannot land changes nothing at all and says why in plain words.
 *
 * Undo is the app's undo: callers snapshot before a drop and
 * restore on Undo, the same whole-song snapshot every grid edit
 * uses. Safe while playing: the engine reads the song fresh every
 * block, so a moved block sounds where it now sits and playback
 * never stops. The pattern itself only changes by this hand.
 */
object GridDrag {

    /** Outcome of a drop: plain words either way. */
    class Result(val success: Boolean, val message: String)

    /**
     * Move one music block to another square / music row. Dropping
     * on a square that already has a block swaps the two blocks, so
     * nothing is ever lost by a drop. Returns plain words.
     */
    fun moveMusicBlock(
        project: Project, patternIndex: Int,
        fromRow: Int, note: NoteEvent,
        toRow: Int, toStep: Int
    ): Result {
        val pat = project.patterns.getOrNull(patternIndex)
            ?: return Result(false, "There is no pattern to move that block in.")
        val musicRows = pat.channels.size
        if (fromRow !in 0 until musicRows || note !in pat.channels[fromRow].notes) {
            return Result(false, "That block is not on that row any more.")
        }
        if (toRow >= musicRows) {
            return Result(false,
                "Music blocks cannot go on a vocal row. " +
                    "Drop it on a music row, or drag vocal blocks on the vocal rows.")
        }
        if (toRow < 0 || toStep < 0 || toStep >= GridLength.MAX_STEPS) {
            return Result(false, "That drop would fall off the grid — " +
                "the grid ends at step ${GridLength.MAX_STEPS}.")
        }
        val fromStep = floor(Dsp.fin(note.startStep, 0.0)).toInt()
        if (toRow == fromRow && toStep == fromStep) {
            return Result(true, "Block stayed where it was.")
        }
        val target = pat.channels[toRow]
        val occupant = target.notes.firstOrNull {
            it !== note && floor(it.startStep).toInt() == toStep
        }
        pat.channels[fromRow].notes.remove(note)
        if (occupant != null) {
            // Swap: the block that was there takes the old square
            // (and the old row, when rows differ). Both keep tweaks.
            target.notes.remove(occupant)
            occupant.startStep = fromStep.toDouble() +
                (occupant.startStep - floor(occupant.startStep))
            pat.channels[fromRow].notes.add(occupant)
        }
        note.startStep = toStep.toDouble() +
            (note.startStep - floor(note.startStep))
        target.notes.add(note)
        return Result(true,
            if (occupant != null) "Blocks swapped places — both kept their tweaks. Undo (Ctrl+Z) brings them back."
            else "Block moved to step ${toStep + 1}. Undo (Ctrl+Z) brings it back.")
    }

    /**
     * Copy one music block to another square / music row (drag
     * with COPY on): the original stays, the copy keeps every
     * tweak. Dropping on an occupied square replaces that block,
     * like pasting. Music never lands on a vocal row.
     */
    fun copyMusicBlock(
        project: Project, patternIndex: Int,
        fromRow: Int, note: NoteEvent,
        toRow: Int, toStep: Int
    ): Result {
        val pat = project.patterns.getOrNull(patternIndex)
            ?: return Result(false, "There is no pattern to copy that block in.")
        val musicRows = pat.channels.size
        if (fromRow !in 0 until musicRows || note !in pat.channels[fromRow].notes) {
            return Result(false, "That block is not on that row any more.")
        }
        if (toRow >= musicRows) {
            return Result(false,
                "Music blocks cannot go on a vocal row. " +
                    "Drop it on a music row, or drag vocal blocks on the vocal rows.")
        }
        if (toRow < 0 || toStep < 0 || toStep >= GridLength.MAX_STEPS) {
            return Result(false, "That drop would fall off the grid — " +
                "the grid ends at step ${GridLength.MAX_STEPS}.")
        }
        val target = pat.channels[toRow]
        target.notes.removeAll {
            it !== note && floor(it.startStep).toInt() == toStep
        }
        val copy = note.copy()
        copy.startStep = toStep.toDouble() +
            (note.startStep - floor(note.startStep))
        target.notes.add(copy)
        return Result(true,
            "Block copied to step ${toStep + 1} — original stayed. Undo (Ctrl+Z) undoes it.")
    }

    /**
     * Copy a whole highlight by [dRow]/[dStep] (drag with COPY
     * on): originals stay, copies land with paste semantics
     * (landing region replaced). Same plain-words refusals as
     * [moveHighlight]; a refused copy changes nothing.
     */
    fun copyHighlight(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect, dRow: Int, dStep: Int
    ): Result {
        highlightProblem(project, patternIndex, musicRowCount, rect, dRow, dStep)
            ?.let { return Result(false, it) }
        val clipboard = GridSelection.capture(
            project, patternIndex, musicRowCount, rect)
        if (clipboard.isEmpty) {
            return Result(false, "That highlight has no blocks in it — nothing to copy.")
        }
        val paste = GridSelection.paste(
            project, patternIndex, musicRowCount, clipboard,
            rect.rowStart + dRow, rect.stepStart + dStep)
        return Result(paste.success,
            if (paste.success) "Highlight copied — originals stayed. Undo (Ctrl+Z) undoes it."
            else paste.message)
    }

    /**
     * Why a highlight cannot be dragged there, in plain words, or
     * null when it can. Music parts must stay on music rows and
     * vocal parts on vocal rows; nothing may fall off the grid.
     */
    fun highlightProblem(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect, dRow: Int, dStep: Int
    ): String? {
        VocalGridRows.ensure(project)
        val pat = project.patterns.getOrNull(patternIndex)
            ?: return "There is no pattern to move that highlight in."
        val totalRows = musicRowCount + project.vocalTracks.size
        // Long maths: huge typed/dragged numbers must refuse, not wrap.
        if (rect.stepStart.toLong() + dStep < 0L) {
            return "That would drag blocks off the start of the grid."
        }
        if (rect.stepEnd.toLong() + dStep >= GridLength.MAX_STEPS) {
            return "That would drag blocks off the end of the grid — " +
                "the grid ends at step ${GridLength.MAX_STEPS}."
        }
        if (rect.rowStart < 0 || rect.rowEnd < rect.rowStart ||
            rect.rowEnd - rect.rowStart > 4096) {
            return "That highlight does not fit on the grid."
        }
        for (row in rect.rowStart..rect.rowEnd) {
            val destLong = row.toLong() + dRow
            if (destLong < 0L || destLong >= totalRows) {
                return "That would drag blocks off the grid — " +
                    "drop the highlight higher, or add more rows first."
            }
            val dest = destLong.toInt()
            if (dest < 0 || dest >= totalRows) {
                return "That would drag blocks off the grid — " +
                    "drop the highlight higher, or add more rows first."
            }
            val wasVocal = row >= musicRowCount
            val destVocal = dest >= musicRowCount
            if (wasVocal && !destVocal) {
                return "Vocals cannot move onto a music row. " +
                    "Drag the highlight so the vocal part stays on vocal rows."
            }
            if (!wasVocal && destVocal) {
                return "Music blocks cannot move onto a vocal row. " +
                    "Drag the highlight so the music part stays on music rows."
            }
            if (!wasVocal && dest >= pat.channels.size) {
                return "That music row is not in this pattern."
            }
        }
        return null
    }

    /**
     * Drag a whole highlight by [dRow] rows and [dStep] steps:
     * every music block starting inside it and every vocal block
     * overlapping it moves together, keeping all tweaks. Blocks
     * already sitting where the highlight lands (and not part of
     * the move) are replaced, like pasting. A drop that cannot
     * land changes nothing.
     */
    fun moveHighlight(
        project: Project, patternIndex: Int, musicRowCount: Int,
        rect: GridSelectionRect, dRow: Int, dStep: Int
    ): Result {
        if (dRow == 0 && dStep == 0) {
            return Result(true, "Highlight stayed where it was.")
        }
        highlightProblem(project, patternIndex, musicRowCount, rect, dRow, dStep)
            ?.let { return Result(false, it) }
        val pat = project.patterns[patternIndex]
        val spb = project.stepsPerBar.coerceIn(4, 32)

        // Collect the moving blocks first, so landing cleanup can
        // never remove a block that is part of the move.
        val movingNotes = ArrayList<Triple<Int, NoteEvent, Int>>() // fromRow, note, destRow
        val movingClips = ArrayList<Pair<VocalClip, Int>>()        // clip, destVocalRow
        for (row in rect.rowStart..rect.rowEnd) {
            if (row < musicRowCount) {
                val channel = pat.channels.getOrNull(row) ?: continue
                for (note in channel.notes) {
                    if (floor(note.startStep).toInt() in rect.stepStart..rect.stepEnd) {
                        movingNotes.add(Triple(row, note, row + dRow))
                    }
                }
            } else {
                val track = project.vocalTracks.getOrNull(row - musicRowCount)
                    ?: continue
                for (clip in project.vocalClips) {
                    if (clip.trackId == track.id &&
                        clip.endStep(project.stepsPerBar) > rect.stepStart &&
                        clip.startStep(project.stepsPerBar) < rect.stepEnd + 1
                    ) {
                        movingClips.add(clip to (row + dRow - musicRowCount))
                    }
                }
            }
        }
        if (movingNotes.isEmpty() && movingClips.isEmpty()) {
            return Result(false, "That highlight has no blocks in it — nothing to drag.")
        }
        val movingNoteSet = movingNotes.map { it.second }.toSet()
        val movingClipSet = movingClips.map { it.first }.toSet()

        // Landing region replaces blocks that are not moving.
        val landStepStart = rect.stepStart + dStep
        val landStepEnd = rect.stepEnd + dStep
        for (row in rect.rowStart..rect.rowEnd) {
            val dest = row + dRow
            if (dest < musicRowCount) {
                pat.channels[dest].notes.removeAll { note ->
                    note !in movingNoteSet &&
                        floor(note.startStep).toInt() in landStepStart..landStepEnd
                }
            } else {
                val track = project.vocalTracks[dest - musicRowCount]
                project.vocalClips.removeAll { clip ->
                    clip !in movingClipSet && clip.trackId == track.id &&
                        clip.startStep(project.stepsPerBar) >= landStepStart &&
                        clip.startStep(project.stepsPerBar) < landStepEnd + 1
                }
            }
        }

        // Move: same objects, tweaks and all.
        for ((fromRow, note, destRow) in movingNotes) {
            pat.channels[fromRow].notes.remove(note)
            note.startStep += dStep
            pat.channels[destRow].notes.add(note)
        }
        for ((clip, destVocalRow) in movingClips) {
            val start = clip.startStep(project.stepsPerBar) + dStep
            clip.trackId = project.vocalTracks[destVocalRow].id
            clip.startBar = floor(start / spb).toInt()
            clip.startStepOffset = start - clip.startBar * spb
        }
        val what = when {
            movingNotes.isNotEmpty() && movingClips.isNotEmpty() ->
                "${movingNotes.size} music blocks and ${movingClips.size} vocal blocks"
            movingClips.isNotEmpty() -> "${movingClips.size} vocal blocks"
            else -> "${movingNotes.size} music blocks"
        }
        return Result(true, "Moved $what. Undo (Ctrl+Z) brings them back.")
    }
}
