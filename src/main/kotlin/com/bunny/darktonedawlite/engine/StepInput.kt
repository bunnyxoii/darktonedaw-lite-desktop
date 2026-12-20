package com.bunny.darktonedawlite.engine

import kotlin.math.floor

/**
 * Step input: select a block / row / column, then play keys and the blocks
 * fill in. Pure logic (no Android) so it is unit-tested exactly.
 *
 * - BLOCK: one block. Keys write there; advance moves to the next block
 *   along the row.
 * - ROW: one channel across steps. Keys fill step by step along the row.
 * - COLUMN: one step across channels. Keys fill down the column (chord
 *   stacks / hits), one channel per key press.
 * Chords: several keys held at once write into the same block (BLOCK/ROW)
 * or the same column step on successive channels is NOT a chord; in COLUMN
 * mode each key goes to the next channel down.
 */
enum class StepInputMode(val displayName: String) {
    BLOCK("Block"), ROW("Row"), COLUMN("Column")
}

class StepInputState(
    var mode: StepInputMode = StepInputMode.BLOCK,
    var channelIndex: Int = 0,
    var step: Int = 0,
    var advance: Boolean = true,
    /** +1 forward, -1 backward. */
    var direction: Int = 1,
    var wrap: Boolean = true
) {
    /** Write one key press. Returns true if a note was written. */
    fun writeKey(
        pattern: Pattern, midi: Int, velocity: Float,
        chord: Boolean = false
    ): Boolean {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return false
        if (step !in 0 until GridLength.columnsShown(pattern.lengthSteps)) return false
        // Replace same pitch at same step; other pitches stay (chords).
        val safeMidi = midi.coerceIn(0, 127)
        channel.notes.removeAll {
            it.midi == safeMidi && floor(it.startStep).toInt() == step
        }
        channel.notes.add(
            NoteEvent(
                step.toDouble(),
                channel.instrument.defaultLengthSteps,
                safeMidi,
                Dsp.fin(velocity, 0.9f).coerceIn(0.05f, 1.5f)
            )
        )
        if (advance && !chord) advanceSelection(pattern)
        return true
    }

    /** Move selection one place in the current mode/direction. */
    fun advanceSelection(pattern: Pattern) {
        when (mode) {
            StepInputMode.BLOCK, StepInputMode.ROW -> {
                // Advance within the loop in 16/32/64, across the
                // whole grid in Full (whole 3-minute song), and
                // across the full grid when writing past the loop.
                val shown = if (
                    GridLength.isFull(pattern.lengthSteps) ||
                    step >= pattern.lengthSteps
                ) {
                    GridLength.columnsShown(pattern.lengthSteps)
                } else {
                    pattern.lengthSteps
                }
                var next = step + direction
                if (next >= shown) {
                    next = if (wrap) 0 else shown - 1
                }
                if (next < 0) {
                    next = if (wrap) shown - 1 else 0
                }
                step = next
            }
            StepInputMode.COLUMN -> {
                var next = channelIndex + direction
                if (next >= pattern.channels.size) {
                    next = if (wrap) 0 else pattern.channels.size - 1
                }
                if (next < 0) {
                    next = if (wrap) pattern.channels.size - 1 else 0
                }
                channelIndex = next
            }
        }
    }

    /** Rest / skip: move on without writing. */
    fun rest(pattern: Pattern) = advanceSelection(pattern)

    /** Back: move selection back one place. */
    fun back(pattern: Pattern) {
        val saved = direction
        direction = -direction
        advanceSelection(pattern)
        direction = saved
    }

    /** Erase notes in the selected block (BLOCK/ROW) or cell (COLUMN). */
    fun eraseSelected(pattern: Pattern): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val before = channel.notes.size
        channel.notes.removeAll { floor(it.startStep).toInt() == step }
        return before - channel.notes.size
    }

    /** Erase the whole selected row. Returns notes removed. */
    fun eraseRow(pattern: Pattern): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val count = channel.notes.size
        channel.notes.clear()
        return count
    }

    /** Erase the whole selected column (every channel at this step). */
    fun eraseColumn(pattern: Pattern): Int {
        var count = 0
        for (channel in pattern.channels) {
            val before = channel.notes.size
            channel.notes.removeAll { floor(it.startStep).toInt() == step }
            count += before - channel.notes.size
        }
        return count
    }

    /** Fill the selected row with one note on every step. */
    fun fillRow(pattern: Pattern, midiIn: Int, velocityIn: Float = 0.9f): Int {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return 0
        val midi = midiIn.coerceIn(0, 127)
        val velocity = Dsp.fin(velocityIn, 0.9f).coerceIn(0.05f, 1.5f)
        var written = 0
        for (s in 0 until pattern.lengthSteps.coerceIn(1, GridLength.MAX_STEPS)) {
            channel.notes.removeAll {
                it.midi == midi && floor(it.startStep).toInt() == s
            }
            channel.notes.add(
                NoteEvent(s.toDouble(), channel.instrument.defaultLengthSteps, midi, velocity)
            )
            written++
        }
        return written
    }

    /** Fill the selected column: same note on every channel at this step. */
    fun fillColumn(pattern: Pattern, midiIn: Int, velocityIn: Float = 0.9f): Int {
        if (step !in 0 until GridLength.columnsShown(pattern.lengthSteps)) return 0
        val midi = midiIn.coerceIn(0, 127)
        val velocity = Dsp.fin(velocityIn, 0.9f).coerceIn(0.05f, 1.5f)
        var written = 0
        for (channel in pattern.channels) {
            channel.notes.removeAll {
                it.midi == midi && floor(it.startStep).toInt() == step
            }
            channel.notes.add(
                NoteEvent(step.toDouble(), channel.instrument.defaultLengthSteps, midi, velocity)
            )
            written++
        }
        return written
    }
}
