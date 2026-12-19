package com.bunny.darktonedawlite.engine

import kotlin.math.floor

/**
 * Vocal rows on the Pattern grid (v2.4.2).
 *
 * Vocals sit on the grid under the music rows, adjusted like the other
 * sounds: every song has at least [MIN_ROWS] vocal grid lines, each with
 * its own name, volume, pan, preset and vocal adjustment boxes (the
 * track's own preset + params), Mute and Solo. A recorded take is a
 * block on its row: it can be moved, copied, removed, split and trimmed
 * on the grid, exactly the way music blocks are handled, and the
 * original recording is never changed by any of it.
 *
 * The rows ARE the named vocal tracks ([VocalTrack]) the song already
 * had, so old songs keep every track, take and setting they had:
 * [ensure] only ever adds empty rows underneath until there are three.
 * Removing a row takes that row's blocks with it (Undo brings them
 * back); the three starting rows always stay, so there is always
 * somewhere to record. Removing a single block is [removeBlock].
 */
object VocalGridRows {

    /** Vocal grid lines every song starts with. */
    const val MIN_ROWS = 3

    /**
     * Make sure the song has at least [MIN_ROWS] vocal rows, preserving
     * every existing row and take exactly as it was. New rows start
     * from the last row's sound (like adding a track always did), with
     * their own copy of the adjustment boxes, centred pan, unmuted.
     * Safe to call again and again: once there are three, nothing moves.
     */
    fun ensure(project: Project): List<VocalTrack> {
        TrackMix.ensureTracks(project)
        while (project.vocalTracks.size < MIN_ROWS) {
            val last = project.vocalTracks.last()
            val id = (project.vocalTracks.maxOfOrNull { it.id } ?: 0) + 1
            var name = "Vocal ${project.vocalTracks.size + 1}"
            if (project.vocalTracks.any { it.name == name }) name = "Vocal $id"
            project.vocalTracks.add(
                VocalTrack(
                    id = id,
                    name = name,
                    volume = last.volume,
                    pan = 0f,
                    mute = false,
                    solo = false,
                    preset = last.preset,
                    params = last.params.copy(),
                    offsetMs = 0.0,
                    speed = 1.0,
                    effectLayers = last.effectLayers.map { it.copy() }.toMutableList()
                ).also { track ->
                    if (track.effectLayers.isNotEmpty()) {
                        track.preset = track.effectLayers[0].preset
                        track.params = track.effectLayers[0].params
                    }
                }
            )
        }
        return project.vocalTracks
    }

    /** Add one more vocal row under the others. Returns its row number. */
    @JvmOverloads
    fun addRow(project: Project, name: String? = null): Int {
        ensure(project)
        val track = TrackMix.addTrack(project, name)
        return project.vocalTracks.indexOf(track)
    }

    /**
     * Duplicate vocal row [rowIndex]: same name (+" copy"), volume, pan,
     * preset and adjustment boxes, and a copy of every block on the row
     * in the same place. The copy is fully its own — adjusting it never
     * touches the row it came from. Returns the new row number, or -1.
     */
    fun duplicateRow(project: Project, rowIndex: Int): Int {
        ensure(project)
        val source = project.vocalTracks.getOrNull(rowIndex) ?: return -1
        val id = (project.vocalTracks.maxOfOrNull { it.id } ?: 0) + 1
        val copy = source.copy()
        copy.id = id
        copy.name = source.name + " copy"
        project.vocalTracks.add(copy)
        for (clip in project.vocalClips.filter { it.trackId == source.id }) {
            val block = clip.copy()
            block.trackId = id
            project.vocalClips.add(block)
        }
        return project.vocalTracks.size - 1
    }

    /** True when row [rowIndex] may be removed (the starting three stay). */
    fun canRemove(project: Project, rowIndex: Int): Boolean =
        project.vocalTracks.size > MIN_ROWS &&
            rowIndex in project.vocalTracks.indices

    /**
     * Remove vocal row [rowIndex] and the blocks on it. The three
     * starting vocal rows cannot be removed — remove their blocks
     * instead. Returns false (changing nothing) at the floor.
     */
    fun removeRow(project: Project, rowIndex: Int): Boolean {
        ensure(project)
        if (!canRemove(project, rowIndex)) return false
        val track = project.vocalTracks.removeAt(rowIndex)
        project.vocalClips.removeAll { it.trackId == track.id }
        return true
    }

    /** Rename a vocal row. A blank name changes nothing. */
    fun renameRow(project: Project, rowIndex: Int, name: String): Boolean {
        ensure(project)
        val track = project.vocalTracks.getOrNull(rowIndex) ?: return false
        if (name.isBlank()) return false
        track.name = name.trim()
        return true
    }

    /** Blocks on one vocal row, in grid order. */
    fun blocksOn(project: Project, rowIndex: Int): List<VocalClip> {
        val track = project.vocalTracks.getOrNull(rowIndex) ?: return emptyList()
        return project.vocalClips
            .filter { it.trackId == track.id }
            .sortedBy { it.startStep(project.stepsPerBar) }
    }

    /** Put [clip] at an absolute grid step on vocal row [rowIndex]. */
    private fun place(project: Project, clip: VocalClip, rowIndex: Int, startStep: Double): Boolean {
        val track = project.vocalTracks.getOrNull(rowIndex) ?: return false
        if (startStep < 0) return false
        val spb = project.stepsPerBar.coerceIn(4, 32)
        clip.trackId = track.id
        clip.startBar = floor(startStep / spb).toInt()
        clip.startStepOffset = startStep - clip.startBar * spb
        return true
    }

    /** Move a vocal block to another row and/or step. */
    fun moveBlock(
        project: Project, clip: VocalClip, rowIndex: Int, startStep: Double
    ): Boolean {
        ensure(project)
        if (clip !in project.vocalClips) return false
        return place(project, clip, rowIndex, startStep)
    }

    /**
     * Copy a vocal block to another row and/or step (the chorus sung
     * once, placed again later, or doubled onto another row with its
     * own adjustments). Returns the new block, or null.
     */
    fun copyBlock(
        project: Project, clip: VocalClip, rowIndex: Int, startStep: Double
    ): VocalClip? {
        ensure(project)
        val copy = clip.copy()
        if (!place(project, copy, rowIndex, startStep)) return null
        project.vocalClips.add(copy)
        return copy
    }

    /** Remove one vocal block. The recording file itself is kept. */
    fun removeBlock(project: Project, clip: VocalClip): Boolean =
        project.vocalClips.remove(clip)

    /** Seconds one grid step lasts at [bpm] (16th notes). */
    fun secondsPerStep(bpm: Double): Double =
        60.0 / bpm.coerceIn(30.0, 300.0) / 4.0

    /** Block length in steps for a recording of [samples] at 48 kHz. */
    fun durationStepsFor(samples: Int, bpm: Double): Double =
        if (samples <= 0) 0.0
        else samples.toDouble() / SAMPLE_RATE / secondsPerStep(bpm)

    /**
     * Give a block its real length when it does not have one yet (an
     * old take, or one just recorded/imported), from the recording
     * length and its trim. A length already chosen is left alone.
     */
    @JvmOverloads
    fun ensureDuration(clip: VocalClip, audioSamples: Int, bpm: Double, speed: Double = 1.0) {
        if (clip.durationSteps > 0 || audioSamples <= 0) return
        val totalSec = audioSamples.toDouble() / SAMPLE_RATE
        val endSec = if (clip.trimEndSec > clip.trimStartSec) clip.trimEndSec else totalSec
        val audibleSec = maxOf(0.0, endSec - clip.trimStartSec)
        clip.durationSteps = audibleSec / speed.coerceIn(0.5, 1.5) / secondsPerStep(bpm)
    }

    /**
     * Split a vocal block at an absolute grid step inside it. The
     * first piece keeps the start, the second piece starts at the
     * split and plays the rest of the same recording (its trim moves
     * forward), so the two pieces together sound like the whole take.
     * Returns the new second piece, or null when the split point is
     * not inside the block (or its length is not known yet).
     */
    fun splitBlock(project: Project, clip: VocalClip, atStep: Double): VocalClip? {
        ensure(project)
        if (clip !in project.vocalClips || clip.durationSteps <= 0) return null
        val spb = project.stepsPerBar
        val start = clip.startStep(spb)
        val end = start + clip.durationSteps
        if (atStep <= start || atStep >= end) return null
        val track = TrackMix.trackFor(project, clip)
        val speed = (track?.speed ?: 1.0).coerceIn(0.5, 1.5)
        val firstSteps = atStep - start
        val firstSourceSec = firstSteps * secondsPerStep(project.bpm) * speed
        val second = clip.copy()
        val originalTrimEnd = clip.trimEndSec
        val originalTrimStart = clip.trimStartSec
        // First piece: same start, shorter, trim ends at the split.
        // Fades (v3.26): the original fade-in stays on the first
        // piece, the original fade-out moves to the second piece's
        // end, and the new cut edges have no fade (no dip).
        val originalFadeOut = clip.fadeOutSteps
        clip.durationSteps = firstSteps
        clip.trimEndSec = originalTrimStart + firstSourceSec
        clip.fadeOutSteps = 0.0
        clip.fadeInSteps = clip.fadeInSteps.coerceIn(0.0, firstSteps)
        second.fadeInSteps = 0.0
        second.fadeOutSteps = originalFadeOut.coerceIn(0.0, end - atStep)
        // Second piece: starts at the split, plays from there on.
        second.durationSteps = end - atStep
        second.trimStartSec = originalTrimStart + firstSourceSec
        second.trimEndSec = if (originalTrimEnd > second.trimStartSec) {
            originalTrimEnd
        } else {
            second.trimStartSec +
                second.durationSteps * secondsPerStep(project.bpm) * speed
        }
        val rowIndex = project.vocalTracks.indexOfFirst { it.id == clip.trackId }
        if (rowIndex < 0 || !place(project, second, rowIndex, atStep)) return null
        project.vocalClips.add(second)
        return second
    }

    /**
     * Trim a vocal block to a new start step and length: moving the
     * start later skips into the recording, moving it earlier brings
     * trimmed-off start back (never before the recording begins), and
     * the length cuts or extends the end within the recording. The
     * recording itself is never changed. Returns false for a length
     * under one step or a start before the grid begins.
     */
    fun trimBlock(
        project: Project, clip: VocalClip, newStartStep: Double, newDurationSteps: Double
    ): Boolean {
        ensure(project)
        if (clip !in project.vocalClips) return false
        if (newStartStep < 0 || newDurationSteps < 1.0) return false
        val track = TrackMix.trackFor(project, clip)
        val speed = (track?.speed ?: 1.0).coerceIn(0.5, 1.5)
        val start = clip.startStep(project.stepsPerBar)
        val deltaSec = (newStartStep - start) * secondsPerStep(project.bpm) * speed
        var trimStart = clip.trimStartSec + deltaSec
        var actualStart = newStartStep
        if (trimStart < 0) {
            // Cannot bring back more than was trimmed off.
            actualStart += -trimStart / (secondsPerStep(project.bpm) * speed)
            trimStart = 0.0
        }
        val rowIndex = project.vocalTracks.indexOfFirst { it.id == clip.trackId }
        if (rowIndex < 0) return false
        clip.trimStartSec = trimStart
        clip.durationSteps = newDurationSteps
        clip.fadeInSteps = clip.fadeInSteps.coerceIn(0.0, newDurationSteps)
        clip.fadeOutSteps = clip.fadeOutSteps.coerceIn(0.0, newDurationSteps)
        clip.trimEndSec = trimStart +
            newDurationSteps * secondsPerStep(project.bpm) * speed
        return place(project, clip, rowIndex, actualStart)
    }

    /**
     * Land a fresh recording on the chosen vocal row at the playhead
     * (or the chosen grid cell), with its real block length, so it
     * shows on the grid where it was sung. The music pattern is not
     * touched. Returns the row number it landed on.
     */
    fun placeRecording(
        project: Project, clip: VocalClip, rowIndex: Int,
        playheadStep: Double, audioSamples: Int
    ): Int {
        ensure(project)
        val row = rowIndex.coerceIn(0, project.vocalTracks.size - 1)
        place(project, clip, row, maxOf(0.0, playheadStep))
        val track = project.vocalTracks[row]
        clip.preset = track.preset
        clip.ownEffect = false
        clip.params = track.params.copy()
        clip.effectLayers.clear()
        clip.effectLayers.addAll(track.effectLayers.map { it.copy(keepId = true) })
        if (clip.effectLayers.isNotEmpty()) {
            clip.preset = clip.effectLayers[0].preset
            clip.params = clip.effectLayers[0].params
        }
        ensureDuration(clip, audioSamples, project.bpm, track.speed)
        if (clip !in project.vocalClips) project.vocalClips.add(clip)
        return row
    }
}
