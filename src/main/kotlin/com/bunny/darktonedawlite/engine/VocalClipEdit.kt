package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Voice clip editing (v3.26, Bunny Dec 19 2026): cut clips of a
 * voice, paste just a certain part, take out a certain part,
 * edit a small part only, and drop a part over another part.
 *
 * Everything here is non-destructive. A piece is only ever a
 * placement (start step + length) plus a trim window into the
 * one original recording, its own volume/pan/fades, and — when
 * she asks for it — its own voice-effect stack. The recording
 * file is never cut, moved or rewritten, pattern notes never
 * move, and every operation validates first and changes nothing
 * at all when it cannot be done (plain words say why). The UI
 * pushes a whole-song undo snapshot before a successful edit,
 * so Undo brings the before state back exactly.
 *
 * Positions are grid steps (16ths), the same numbers the grid
 * shows minus one: step 0 here is square 1 on screen. A chosen
 * part is [fromStep, toStep) — from square From to just before
 * square To+1 in screen numbers, which the UI words plainly.
 */
object VocalClipEdit {

    /** Short crossfade for overlay/overwrite joins, in steps. */
    const val DEFAULT_CROSSFADE_STEPS = 0.5

    /** One copied piece: a template clip plus where it sat inside
     *  the copied part. Templates are deep copies; pasting copies
     *  again, so pastes never share settings with each other. */
    class Segment(
        val template: VocalClip,
        val relativeStartSteps: Double,
        val sourceSpeed: Double
    )

    /** A copied part of a voice, ready to paste more than once. */
    class Clipboard(
        val segments: List<Segment>,
        /** Whole chosen length, gaps included. Insert pushes later
         *  voice by this much; overwrite clears this much. */
        val lengthSteps: Double,
        val fromRowName: String
    ) {
        fun isEmpty(): Boolean = segments.isEmpty()
        fun describe(): String =
            "${segments.size} piece(s), ${trimNum(lengthSteps)} steps, from $fromRowName"
    }

    class Result(
        val ok: Boolean,
        val message: String,
        /** The piece to choose next in the UI, when there is one. */
        val clip: VocalClip? = null,
        val clips: List<VocalClip> = emptyList(),
        val clipboard: Clipboard? = null
    )

    private fun fail(message: String) = Result(false, message)
    private fun trimNum(x: Double): String =
        if (x == floor(x)) x.toInt().toString() else String.format("%.1f", x)
    private fun square(step: Double): String = trimNum(step + 1)

    private fun finite(vararg xs: Double): Boolean = xs.all { it.isFinite() }

    private fun trackOf(project: Project, rowIndex: Int): VocalTrack? {
        VocalGridRows.ensure(project)
        return project.vocalTracks.getOrNull(rowIndex)
    }

    private fun speedOf(track: VocalTrack?): Double =
        (track?.speed ?: 1.0).coerceIn(0.5, 1.5)

    private fun place(project: Project, clip: VocalClip, track: VocalTrack, startStep: Double) {
        val spb = project.stepsPerBar.coerceIn(4, 32)
        clip.trackId = track.id
        clip.startBar = floor(startStep / spb).toInt().coerceAtLeast(0)
        clip.startStepOffset = startStep - clip.startBar * spb
    }

    private fun rowClips(project: Project, track: VocalTrack): List<VocalClip> =
        project.vocalClips.filter { it.trackId == track.id }
            .sortedBy { it.startStep(project.stepsPerBar) }

    /** Replace one row's clips with [newClips] in one commit.
     *  Other rows and pattern notes are untouched. */
    private fun commitRow(project: Project, track: VocalTrack, newClips: List<VocalClip>) {
        val others = project.vocalClips.filter { it.trackId != track.id }
        project.vocalClips.clear()
        project.vocalClips.addAll(others)
        project.vocalClips.addAll(newClips.sortedBy { it.startStep(project.stepsPerBar) })
    }

    /**
     * A copy of [clip] cut to the overlap with [from, to), placed
     * at its overlap start. Trim moves into the recording by the
     * same amount; original edge fades stay only on original
     * edges, new cut edges start with no fade (callers add a
     * crossfade when a join needs one).
     */
    private fun pieceOf(
        project: Project, clip: VocalClip, track: VocalTrack,
        from: Double, to: Double
    ): VocalClip? {
        val start = clip.startStep(project.stepsPerBar)
        val end = start + clip.durationSteps
        val a = max(start, from)
        val b = min(end, to)
        if (b <= a) return null
        val speed = speedOf(track)
        val secPerStep = VocalGridRows.secondsPerStep(project.bpm) * speed
        val piece = clip.copy()
        piece.trimStartSec = clip.trimStartSec + (a - start) * secPerStep
        piece.trimEndSec = piece.trimStartSec + (b - a) * secPerStep
        piece.durationSteps = b - a
        piece.fadeInSteps = if (a <= start + 1e-9) {
            clip.fadeInSteps.coerceIn(0.0, b - a)
        } else 0.0
        piece.fadeOutSteps = if (b >= end - 1e-9) {
            clip.fadeOutSteps.coerceIn(0.0, b - a)
        } else 0.0
        place(project, piece, track, a)
        return piece
    }

    /** Why a range edit cannot run, or null when it can. A clip
     *  whose length is not known yet (durationSteps 0, an old take
     *  whose audio is not loaded) blocks a range it might overlap,
     *  because guessing its end could cut the wrong voice. */
    private fun rangeProblem(
        project: Project, track: VocalTrack, from: Double, to: Double
    ): String? {
        if (!finite(from, to)) return "Those step numbers are not numbers I can use. Nothing changed."
        if (from < 0 || to <= from) {
            return "Pick a part first: the end square must be after the start square. Nothing changed."
        }
        if (to - from > VocalGridRows.MAX_STEP) return "That part is longer than the whole grid to edit in one go. Nothing changed."
        for (clip in rowClips(project, track)) {
            if (clip.durationSteps > 0) continue
            val start = clip.startStep(project.stepsPerBar)
            if (start < to) {
                return "One block on ${track.name} (${clip.fileName}) does not know its length yet " +
                    "— play the row once or load that voice, then try again. Nothing changed."
            }
        }
        return null
    }

    /** Pieces of the row outside [from, to), optionally shifted
     *  left to close the gap (pieces after the part only). */
    private fun outsidePieces(
        project: Project, track: VocalTrack, from: Double, to: Double,
        closeGap: Boolean, crossfadeSteps: Double
    ): List<VocalClip> {
        val out = mutableListOf<VocalClip>()
        for (clip in rowClips(project, track)) {
            val start = clip.startStep(project.stepsPerBar)
            val end = start + clip.durationSteps
            if (end <= from || start >= to) {
                val copy = clip.copy()
                if (closeGap && start >= to) {
                    place(project, copy, track, start - (to - from))
                }
                out.add(copy)
                continue
            }
            pieceOf(project, clip, track, start, from)?.let { left ->
                if (crossfadeSteps > 0) {
                    left.fadeOutSteps = min(crossfadeSteps, left.durationSteps)
                }
                out.add(left)
            }
            pieceOf(project, clip, track, to, end)?.let { right ->
                if (crossfadeSteps > 0) {
                    right.fadeInSteps = min(crossfadeSteps, right.durationSteps)
                }
                if (closeGap) {
                    place(project, right, track, to - (to - from))
                }
                out.add(right)
            }
        }
        return out
    }

    private fun insidePieces(
        project: Project, track: VocalTrack, from: Double, to: Double
    ): List<VocalClip> =
        rowClips(project, track).mapNotNull { pieceOf(project, it, track, from, to) }

    // ---------------------------------------------------------------
    // Split / cut, trim / crop
    // ---------------------------------------------------------------

    /** Split the chosen block at a grid step inside it (the
     *  playhead or a chosen square). Both pieces keep sounding
     *  like the whole take; move, delete or effect either one. */
    fun splitAt(project: Project, clip: VocalClip, atStep: Double): Result {
        if (clip !in project.vocalClips) {
            return fail("Choose a vocal block first, then split it. Nothing changed.")
        }
        if (!finite(atStep)) return fail("That split point is not a step number. Nothing changed.")
        if (clip.durationSteps <= 0) {
            return fail("That block does not know its length yet — play the row once or load " +
                "that voice, then split. Nothing changed.")
        }
        val start = clip.startStep(project.stepsPerBar)
        val end = start + clip.durationSteps
        if (atStep <= start || atStep >= end) {
            return fail("Split point must be inside the block (squares ${square(start)} to " +
                "${square(end)}). Click a square inside it, or play and split at the playhead. " +
                "Nothing changed.")
        }
        val second = VocalGridRows.splitBlock(project, clip, atStep)
            ?: return fail("That block cannot split there. Nothing changed.")
        return Result(
            true,
            "Cut at square ${square(atStep)}: two pieces now, both playing their own part " +
                "of the same recording. The recording itself is untouched. Undo brings the whole block back.",
            clip = second, clips = listOf(clip, second)
        )
    }

    /** Crop the chosen block to exactly [fromStep, toStep), which
     *  must lie inside it. Trimming start/end a step at a time is
     *  VocalGridRows.trimBlock (already in the UI). */
    fun cropTo(project: Project, clip: VocalClip, fromStep: Double, toStep: Double): Result {
        if (clip !in project.vocalClips) {
            return fail("Choose a vocal block first, then crop it. Nothing changed.")
        }
        if (!finite(fromStep, toStep) || toStep <= fromStep) {
            return fail("Crop needs an end square after the start square. Nothing changed.")
        }
        if (clip.durationSteps <= 0) {
            return fail("That block does not know its length yet — play the row once or load " +
                "that voice, then crop. Nothing changed.")
        }
        val track = TrackMix.trackFor(project, clip)
            ?: return fail("That block's row is missing. Nothing changed.")
        val start = clip.startStep(project.stepsPerBar)
        val end = start + clip.durationSteps
        if (fromStep < start - 1e-9 || toStep > end + 1e-9) {
            return fail("Crop must stay inside the block (squares ${square(start)} to " +
                "${square(end)}). Use Trim Start/End −1 step to bring trimmed voice back. " +
                "Nothing changed.")
        }
        val piece = pieceOf(project, clip, track, fromStep, toStep)
            ?: return fail("There is no voice in that part. Nothing changed.")
        // Keep the same object chosen in the UI: write the piece back.
        clip.trimStartSec = piece.trimStartSec
        clip.trimEndSec = piece.trimEndSec
        clip.durationSteps = piece.durationSteps
        clip.fadeInSteps = piece.fadeInSteps
        clip.fadeOutSteps = piece.fadeOutSteps
        place(project, clip, track, fromStep)
        return Result(
            true,
            "Cropped to squares ${square(fromStep)}–${square(toStep)} " +
                "(${trimNum(toStep - fromStep)} steps). The recording itself is untouched; " +
                "Undo brings the whole block back.",
            clip = clip, clips = listOf(clip)
        )
    }

    // ---------------------------------------------------------------
    // Copy a certain part
    // ---------------------------------------------------------------

    /** Copy just the chosen part of a row (it may span blocks and
     *  gaps). The song does not change; paste it where you want. */
    fun copyPart(project: Project, rowIndex: Int, fromStep: Double, toStep: Double): Result {
        val track = trackOf(project, rowIndex)
            ?: return fail("Choose a vocal row first. Nothing changed.")
        rangeProblem(project, track, fromStep, toStep)?.let { return fail(it) }
        val pieces = insidePieces(project, track, fromStep, toStep)
        if (pieces.isEmpty()) {
            return fail("There is no voice in squares ${square(fromStep)}–${square(toStep)} " +
                "on ${track.name} to copy. Nothing changed.")
        }
        val speed = speedOf(track)
        val segments = pieces.map { piece ->
            Segment(piece, piece.startStep(project.stepsPerBar) - fromStep, speed)
        }
        val clipboard = Clipboard(segments, toStep - fromStep, track.name)
        return Result(
            true,
            "Copied ${clipboard.describe()} (squares ${square(fromStep)}–${square(toStep)}). " +
                "Now pick a paste square and choose Insert, Overwrite, or Overlay.",
            clipboard = clipboard
        )
    }

    // ---------------------------------------------------------------
    // Paste: insert / overwrite / overlay
    // ---------------------------------------------------------------

    /** Pasted pieces for [clipboard] landing at [atStep] on
     *  [track]. A different row speed scales the grid length so
     *  the whole copied sound is heard, never cut short. */
    private fun pastedPieces(
        project: Project, track: VocalTrack, clipboard: Clipboard,
        atStep: Double, crossfadeSteps: Double
    ): List<VocalClip> {
        val targetSpeed = speedOf(track)
        return clipboard.segments.map { segment ->
            val scale = segment.sourceSpeed / targetSpeed
            val piece = segment.template.copy()
            piece.durationSteps = segment.template.durationSteps * scale
            if (crossfadeSteps > 0) {
                piece.fadeInSteps = min(crossfadeSteps, piece.durationSteps)
                piece.fadeOutSteps = min(crossfadeSteps, piece.durationSteps)
            } else {
                piece.fadeInSteps = piece.fadeInSteps.coerceIn(0.0, piece.durationSteps)
                piece.fadeOutSteps = piece.fadeOutSteps.coerceIn(0.0, piece.durationSteps)
            }
            place(project, piece, track, atStep + segment.relativeStartSteps * scale)
            piece
        }
    }

    private fun pasteProblem(
        project: Project, rowIndex: Int, clipboard: Clipboard?, atStep: Double,
        crossfadeSteps: Double
    ): Pair<VocalTrack?, String?> {
        val track = trackOf(project, rowIndex)
            ?: return null to "Choose a vocal row to paste onto first. Nothing changed."
        if (clipboard == null || clipboard.isEmpty()) {
            return null to "Copy a part first (Copy This Part), then paste it. Nothing changed."
        }
        if (!finite(atStep, crossfadeSteps) || atStep < 0) {
            return null to "Pick a paste square on the grid (square 1 or later). Nothing changed."
        }
        if (crossfadeSteps < 0 || crossfadeSteps > 16) {
            return null to "Crossfade must be between 0 and 16 steps. Nothing changed."
        }
        // The grid ends at MAX_STEP: pasting past it would make a
        // song no export could ever render, so refuse plainly.
        if (atStep + pastedLength(clipboard, track) > VocalGridRows.MAX_STEP) {
            return null to "That paste square is past the end of the grid " +
                "(square ${VocalGridRows.MAX_STEP.toInt()}). Pick an earlier square. Nothing changed."
        }
        return track to null
    }

    private fun pastedLength(clipboard: Clipboard, track: VocalTrack): Double {
        val scale = (clipboard.segments.firstOrNull()?.sourceSpeed ?: 1.0) / speedOf(track)
        return clipboard.lengthSteps * scale
    }

    /** Paste INSERT: later voice on the row pushes later to make
     *  room. A block spanning the paste point is cut there and
     *  its second piece pushes with the rest. Music never moves. */
    fun pasteInsert(
        project: Project, rowIndex: Int, clipboard: Clipboard?, atStep: Double
    ): Result {
        val (track, problem) = pasteProblem(project, rowIndex, clipboard, atStep, 0.0)
        if (problem != null || track == null || clipboard == null) {
            return fail(problem ?: "Nothing to paste. Nothing changed.")
        }
        // A spanning block of unknown length cannot be cut safely.
        for (clip in rowClips(project, track)) {
            val start = clip.startStep(project.stepsPerBar)
            if (clip.durationSteps <= 0 && start < atStep) {
                return fail("One block on ${track.name} (${clip.fileName}) does not know its " +
                    "length yet — play the row once or load that voice, then paste. Nothing changed.")
            }
        }
        val length = pastedLength(clipboard, track)
        val kept = mutableListOf<VocalClip>()
        for (clip in rowClips(project, track)) {
            val start = clip.startStep(project.stepsPerBar)
            val end = start + clip.durationSteps
            when {
                end <= atStep -> kept.add(clip.copy())
                start >= atStep -> {
                    val copy = clip.copy()
                    place(project, copy, track, start + length)
                    kept.add(copy)
                }
                else -> {
                    pieceOf(project, clip, track, start, atStep)?.let { kept.add(it) }
                    pieceOf(project, clip, track, atStep, end)?.let { right ->
                        place(project, right, track, atStep + length)
                        kept.add(right)
                    }
                }
            }
        }
        val pasted = pastedPieces(project, track, clipboard, atStep, 0.0)
        commitRow(project, track, kept + pasted)
        return Result(
            true,
            "Pasted ${clipboard.describe()} at square ${square(atStep)} on ${track.name}, " +
                "pushing later voice ${trimNum(length)} steps later. Music did not move. Undo undoes the paste.",
            clip = pasted.firstOrNull(), clips = pasted
        )
    }

    /** Paste OVERWRITE (drop over a part): the voice under the
     *  pasted part is taken out — blocks spanning the edges are
     *  cut there — and the pasted part plays instead, with a
     *  short crossfade at both joins. */
    @JvmOverloads
    fun pasteOverwrite(
        project: Project, rowIndex: Int, clipboard: Clipboard?, atStep: Double,
        crossfadeSteps: Double = DEFAULT_CROSSFADE_STEPS
    ): Result {
        val (track, problem) = pasteProblem(project, rowIndex, clipboard, atStep, crossfadeSteps)
        if (problem != null || track == null || clipboard == null) {
            return fail(problem ?: "Nothing to paste. Nothing changed.")
        }
        val length = pastedLength(clipboard, track)
        rangeProblem(project, track, atStep, atStep + length)?.let { return fail(it) }
        val kept = outsidePieces(project, track, atStep, atStep + length, false, crossfadeSteps)
        val pasted = pastedPieces(project, track, clipboard, atStep, crossfadeSteps)
        commitRow(project, track, kept + pasted)
        return Result(
            true,
            "Dropped ${clipboard.describe()} over squares ${square(atStep)}–" +
                "${square(atStep + length)} on ${track.name}: the voice under it is replaced, " +
                "edges crossfade ${trimNum(crossfadeSteps)} steps. Undo brings the old voice back.",
            clip = pasted.firstOrNull(), clips = pasted
        )
    }

    /** Paste OVERLAY (drop a part over a part, hear both): the
     *  voice underneath keeps playing and the pasted part plays
     *  on top of it, crossfaded at its edges, with its own
     *  volume/pan. Nothing underneath is cut or moved. */
    @JvmOverloads
    fun pasteOverlay(
        project: Project, rowIndex: Int, clipboard: Clipboard?, atStep: Double,
        crossfadeSteps: Double = DEFAULT_CROSSFADE_STEPS
    ): Result {
        val (track, problem) = pasteProblem(project, rowIndex, clipboard, atStep, crossfadeSteps)
        if (problem != null || track == null || clipboard == null) {
            return fail(problem ?: "Nothing to paste. Nothing changed.")
        }
        val pasted = pastedPieces(project, track, clipboard, atStep, crossfadeSteps)
        commitRow(project, track, rowClips(project, track).map { it.copy() } + pasted)
        return Result(
            true,
            "Dropped ${clipboard.describe()} over square ${square(atStep)} on ${track.name} " +
                "as an overlay: you hear BOTH voices together. Set this piece's own volume " +
                "below; edges crossfade ${trimNum(crossfadeSteps)} steps. Undo removes the overlay.",
            clip = pasted.firstOrNull(), clips = pasted
        )
    }

    // ---------------------------------------------------------------
    // Take out a part
    // ---------------------------------------------------------------

    /** Delete just the chosen part of a row. Leave a gap, or
     *  close the gap so later voice slides earlier. Blocks
     *  spanning the edges are cut there; music never moves. */
    fun deletePart(
        project: Project, rowIndex: Int, fromStep: Double, toStep: Double,
        closeGap: Boolean
    ): Result {
        val track = trackOf(project, rowIndex)
            ?: return fail("Choose a vocal row first. Nothing changed.")
        rangeProblem(project, track, fromStep, toStep)?.let { return fail(it) }
        if (insidePieces(project, track, fromStep, toStep).isEmpty()) {
            return fail("There is no voice in squares ${square(fromStep)}–${square(toStep)} " +
                "on ${track.name} to take out. Nothing changed.")
        }
        val kept = outsidePieces(project, track, fromStep, toStep, closeGap, 0.0)
        commitRow(project, track, kept)
        return Result(
            true,
            if (closeGap) {
                "Took out squares ${square(fromStep)}–${square(toStep)} on ${track.name} and " +
                    "closed the gap: later voice slid ${trimNum(toStep - fromStep)} steps earlier. " +
                    "Music did not move. Undo brings it back."
            } else {
                "Took out squares ${square(fromStep)}–${square(toStep)} on ${track.name}, " +
                    "leaving a gap. The recording itself is untouched. Undo brings it back."
            },
            clips = kept
        )
    }

    // ---------------------------------------------------------------
    // Edit a small part only: its own clip + own effect
    // ---------------------------------------------------------------

    /**
     * Make the chosen part its own piece(s) with its OWN voice
     * effect: the part is cut out at both edges (sound unchanged
     * at the cuts), starts from the row's current sound, and
     * from then on its preset / Voice Pitcher / pitch / layers
     * are its alone — row edits and Vocal Music Match leave it
     * alone, and the rest of the row is unchanged.
     */
    fun isolatePart(
        project: Project, rowIndex: Int, fromStep: Double, toStep: Double
    ): Result {
        val track = trackOf(project, rowIndex)
            ?: return fail("Choose a vocal row first. Nothing changed.")
        rangeProblem(project, track, fromStep, toStep)?.let { return fail(it) }
        val inside = insidePieces(project, track, fromStep, toStep)
        if (inside.isEmpty()) {
            return fail("There is no voice in squares ${square(fromStep)}–${square(toStep)} " +
                "on ${track.name} to edit. Nothing changed.")
        }
        for (piece in inside) giveOwnEffect(project, piece, track)
        val kept = outsidePieces(project, track, fromStep, toStep, false, 0.0)
        commitRow(project, track, kept + inside)
        return Result(
            true,
            "Squares ${square(fromStep)}–${square(toStep)} on ${track.name} are now their own " +
                "piece with their own voice effect, starting from the row's sound. Change its " +
                "preset, Voice Pitcher, pitch, volume or fades below — the rest of the row " +
                "stays exactly as it was. Undo undoes this.",
            clip = inside.firstOrNull(), clips = inside
        )
    }

    /** Give one piece its own effect stack, copied from the row
     *  so it sounds the same until she changes it. A piece that
     *  already has its own effect keeps it. */
    fun giveOwnEffect(project: Project, clip: VocalClip, track: VocalTrack? = null) {
        if (clip.ownEffect && clip.effectLayers.isNotEmpty()) return
        val row = track ?: TrackMix.trackFor(project, clip)
        val layers = if (row != null) {
            VocalStack.effective(row).map { it.copy() }
        } else {
            VocalStack.effective(clip).map { it.copy() }
        }
        clip.effectLayers.clear()
        clip.effectLayers.addAll(layers)
        clip.preset = layers[0].preset
        clip.params = layers[0].params
        clip.ownEffect = true
    }

    /** Put a piece back on the row's effect (its own effect is
     *  kept in the piece, just not heard, until given again —
     *  no: plainly, it follows the row from now on). */
    fun useRowEffect(clip: VocalClip): Result {
        if (!clip.ownEffect) {
            return fail("That piece already follows the row's effect. Nothing changed.")
        }
        clip.ownEffect = false
        return Result(
            true,
            "That piece follows the row's voice effect again. Its own volume, pan and fades stay.",
            clip = clip, clips = listOf(clip)
        )
    }

    // ---------------------------------------------------------------
    // Per-piece volume / pan / fades / crossfade
    // ---------------------------------------------------------------

    fun setPieceLevels(
        clip: VocalClip, volume: Double, pan: Double,
        fadeInSteps: Double, fadeOutSteps: Double
    ): Result {
        if (!finite(volume, pan, fadeInSteps, fadeOutSteps)) {
            return fail("Those numbers are not numbers I can use. Nothing changed.")
        }
        clip.volume = volume.toFloat().coerceIn(0f, 1.5f)
        clip.pan = pan.toFloat().coerceIn(-1f, 1f)
        val cap = if (clip.durationSteps > 0) clip.durationSteps else 64.0
        clip.fadeInSteps = fadeInSteps.coerceIn(0.0, cap)
        clip.fadeOutSteps = fadeOutSteps.coerceIn(0.0, cap)
        return Result(
            true,
            "This piece: volume ${String.format("%.2f", clip.volume)}, " +
                "fade in ${trimNum(clip.fadeInSteps)} steps, fade out " +
                "${trimNum(clip.fadeOutSteps)} steps. Other pieces unchanged.",
            clip = clip, clips = listOf(clip)
        )
    }

    /** Crossfade both edges of one piece (overlay joins). */
    fun crossfadeEdges(clip: VocalClip, steps: Double): Result {
        if (!finite(steps) || steps < 0 || steps > 16) {
            return fail("Crossfade must be between 0 and 16 steps. Nothing changed.")
        }
        val cap = if (clip.durationSteps > 0) clip.durationSteps else steps
        clip.fadeInSteps = min(steps, cap)
        clip.fadeOutSteps = min(steps, cap)
        return Result(
            true,
            "Edges crossfade ${trimNum(clip.fadeInSteps)} steps in and out, so joins do not click.",
            clip = clip, clips = listOf(clip)
        )
    }

    /** Fade gain at a sample position inside a piece: smooth
     *  (raised-cosine) in/out, 1 in the middle, 0 outside. The
     *  renderer multiplies the piece's input by this, so an
     *  overlay crossfades against the voice under it and the
     *  effect tail still rings after the piece ends. */
    fun fadeGain(posSamples: Int, blockSamples: Int, fadeInSamples: Int, fadeOutSamples: Int): Float {
        if (posSamples < 0 || posSamples >= blockSamples || blockSamples <= 0) return 0f
        var gain = 1.0
        if (fadeInSamples > 0 && posSamples < fadeInSamples) {
            val t = posSamples.toDouble() / fadeInSamples
            gain = min(gain, 0.5 - 0.5 * kotlin.math.cos(Math.PI * t))
        }
        if (fadeOutSamples > 0 && posSamples >= blockSamples - fadeOutSamples) {
            val t = (blockSamples - posSamples).toDouble() / fadeOutSamples
            gain = min(gain, 0.5 - 0.5 * kotlin.math.cos(Math.PI * t.coerceIn(0.0, 1.0)))
        }
        return gain.toFloat().coerceIn(0f, 1f)
    }

    /** True when two pieces on a row overlap (an overlay). */
    fun overlaps(a: VocalClip, b: VocalClip, stepsPerBar: Int): Boolean {
        if (a.trackId != b.trackId) return false
        val aStart = a.startStep(stepsPerBar)
        val bStart = b.startStep(stepsPerBar)
        return aStart < bStart + b.durationSteps && bStart < aStart + a.durationSteps &&
            abs(aStart - bStart) >= 0.0
    }
}
