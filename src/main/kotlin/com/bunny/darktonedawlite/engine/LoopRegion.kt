package com.bunny.darktonedawlite.engine

/**
 * Loop Region (v2.4.3, Bunny Dec 17 2026): "select 2 numbers at
 * the top and it just replay the part in-between them over and
 * over" — pick a spot on the grid and hear only that part repeat,
 * instead of waiting for the whole song.
 *
 * The two numbers match the grid numbering: steps are counted
 * from 1 in the UI. Inside the engine the region is
 * [loopStartStep, loopEndStep) in 0-based steps, so UI "replay
 * steps 9 to 16" is start 8, end 16. Music and vocals loop
 * together, exactly at the end number, live changes included.
 * Off (the default, and old songs) = whole song / whole grid,
 * exactly as before. Export and stems always render the whole
 * song — the region is a listening setting, never a trap.
 */
object LoopRegion {

    /** Plain-words problem with these numbers, or null if fine. */
    fun problem(startStep: Int, endStep: Int): String? = when {
        startStep < 0 ->
            "The loop start cannot be before step 1."
        endStep <= startStep ->
            "The loop end number must be bigger than the start " +
                "number — pick a start, then a later end."
        else -> null
    }

    /** True when the region is on and the numbers make sense. */
    fun active(project: Project): Boolean =
        project.loopRegionOn &&
            problem(project.loopStartStep, project.loopEndStep) == null

    /** UI words: "steps 9 to 16". */
    fun describe(project: Project): String =
        "steps ${project.loopStartStep + 1} to ${project.loopEndStep}"

    /**
     * Set the region from UI numbers (1-based, both ends
     * included). Returns plain words; a bad pair changes nothing.
     */
    fun setFromUiNumbers(
        project: Project, startNumber: Int, endNumber: Int
    ): String {
        val start = startNumber - 1
        val end = endNumber
        problem(start, end)?.let { return it }
        project.loopStartStep = start
        project.loopEndStep = end
        project.loopRegionOn = true
        return "Looping ${describe(project)} over and over — " +
            "music and vocals together. Whole Song turns it off."
    }
}
