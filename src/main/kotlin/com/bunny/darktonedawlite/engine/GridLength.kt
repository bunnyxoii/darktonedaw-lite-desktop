package com.bunny.darktonedawlite.engine

import kotlin.math.ceil

/**
 * Grid (pattern) length, in 16th-note steps. Pure, unit-tested.
 *
 * A new grid is 32 steps — 2 bars of 4/4 — so a vocal phrase and the
 * grid music loop together evenly instead of the grid restarting
 * halfway through the phrase. The plain choices are 16 steps (1 bar),
 * 32 steps (2 bars) and 64 steps (4 bars).
 *
 * Old songs are preserved exactly: a saved 16-step pattern stays
 * 16 steps (it is never silently lengthened), and 32/64 stay as saved.
 * Only an odd length that is none of the choices (from an import or a
 * hand-edited file) is rounded UP to the next choice, so no note that
 * was inside the grid falls outside it and the loop stays musically
 * even. Notes past a shortened grid are kept in the song; they just
 * do not play until the grid is made longer again.
 */
object GridLength {

    /** Steps in a brand-new grid: 2 bars of 4/4. */
    const val DEFAULT_STEPS = 32

    /** The plain choices, shortest first. */
    val CHOICES: List<Int> = listOf(16, 32, 64)

    /** Bars of 4/4 in [steps] (16 steps = 1 bar). */
    fun bars(steps: Int): Int {
        val s = steps.coerceIn(1, MAX_STEPS)
        return maxOf(1, (s + STEPS_PER_BAR - 1) / STEPS_PER_BAR)
    }

    /** Plain label, e.g. "32 steps (2 bars)" / Full whole song. */
    fun label(steps: Int): String {
        val b = bars(steps)
        return if (isFull(steps)) {
            "Full — whole song, no loop ($steps steps, $b bars)"
        } else {
            "$steps steps ($b ${if (b == 1) "bar" else "bars"})"
        }
    }

    /** Full = longer than 64: whole-song grid, plays through, no loop. */
    fun isFull(steps: Int): Boolean = steps > 64

    /** Longest grid we build (512 bars — a 5-minute song even at
     *  300 BPM is 6000 steps, so this always fits). */
    const val MAX_STEPS = 8192

    /** Steps in 5 minutes of 16ths at [bpm] (120=2400, 140=2800,
     *  200=4000, 300=6000), rounded up to whole bars. */
    fun fiveMinuteSteps(bpm: Double): Int {
        val steps = ceil(300.0 * Dsp.fin(bpm, 140.0)
            .coerceIn(30.0, 300.0) / 60.0 * 4.0).toInt()
        return ((steps + STEPS_PER_BAR - 1) / STEPS_PER_BAR) * STEPS_PER_BAR
    }

    /**
     * How long Full is for this song: long enough for a whole
     * 5-minute song at [bpm] (5 min of 16th steps), the song's
     * bars, and every note already in the pattern, with a bar of
     * headroom — rounded up to whole bars, capped at [MAX_STEPS].
     */
    fun wholeSongSteps(
        songSteps: Int, furthestNoteStep: Int, bpm: Double = 120.0
    ): Int {
        val need = maxOf(128, fiveMinuteSteps(bpm),
            songSteps.coerceIn(0, MAX_STEPS),
            (furthestNoteStep.toLong() + 17L)
                .coerceIn(0L, MAX_STEPS.toLong()).toInt())
        val rounded = ((need + STEPS_PER_BAR - 1) / STEPS_PER_BAR) * STEPS_PER_BAR
        return rounded.coerceAtMost(MAX_STEPS)
    }

    /**
     * The length a loaded/imported grid actually loops at: choices are
     * preserved exactly (old 16-step songs stay 16), anything else
     * rounds up to the next choice so the loop is even and no inside
     * note is cut off.
     */
    fun normalize(steps: Int): Int = when {
        steps <= 16 -> 16
        steps <= 32 -> 32
        steps <= 64 -> 64
        // Full whole-song lengths are preserved (rounded to bars).
        else -> minOf(
            MAX_STEPS,
            (((steps.toLong() + STEPS_PER_BAR - 1) / STEPS_PER_BAR) *
                STEPS_PER_BAR).coerceAtMost(MAX_STEPS.toLong()).toInt()
        )
    }

    /**
     * How long Play Vocals on the grid loops before vocals and grid
     * start together again: at least one whole grid, and if the
     * vocals run longer than the grid, the grid repeats under them
     * and the whole thing rounds up to a whole number of grids, so
     * neither side ever restarts mid-phrase. [vocalExtentSteps] is
     * where the last vocal ends, in steps from where the first
     * vocal starts (0 or less = no vocals, just the grid).
     */
    /** Minimum full-size grid shown: all 64 squares. */
    const val FULL_STEPS = 64

    /**
     * How many step columns the grid SHOWS: always full size —
     * at least all 64 squares, and for Full the whole-song length
     * itself, so the grid is long enough for the whole song. The
     * 16/32/64 switch only chooses where the music starts over
     * (marked on the grid); Full never starts over, it plays the
     * whole grid through and stops. Squares past a 16/32/64 loop
     * point are dimmed but still editable. (Bunny, Dec 13.)
     */
    fun columnsShown(steps: Int): Int = maxOf(FULL_STEPS, normalize(steps))

    /** Where the music starts over (Full: at its whole-song end). */
    fun loopSteps(steps: Int): Int = normalize(steps)

    /** On-screen grid width at a fixed [cellWidth] per step. */
    fun widthUnits(steps: Int, cellWidth: Int): Int =
        (columnsShown(steps).toLong() *
            cellWidth.coerceIn(1, 512).toLong())
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    fun vocalLoopSteps(patternSteps: Int, vocalExtentSteps: Double): Int {
        val grid = normalize(patternSteps)
        if (isFull(patternSteps)) return grid // whole song, no loop
        val extent = Dsp.fin(vocalExtentSteps, 0.0)
            .coerceIn(0.0, MAX_STEPS.toDouble())
        if (extent <= grid) return grid
        return (ceil(extent / grid) * grid).toInt()
            .coerceAtMost(MAX_STEPS)
    }
}
