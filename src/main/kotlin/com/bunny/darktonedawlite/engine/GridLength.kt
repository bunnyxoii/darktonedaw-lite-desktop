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
    fun bars(steps: Int): Int = maxOf(1, (steps + STEPS_PER_BAR - 1) / STEPS_PER_BAR)

    /** Plain label, e.g. "32 steps (2 bars)". */
    fun label(steps: Int): String {
        val b = bars(steps)
        return "$steps steps ($b ${if (b == 1) "bar" else "bars"})"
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
        else -> 64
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
    fun vocalLoopSteps(patternSteps: Int, vocalExtentSteps: Double): Int {
        val grid = normalize(patternSteps)
        if (vocalExtentSteps <= grid) return grid
        return (ceil(vocalExtentSteps / grid) * grid).toInt()
    }
}
