package com.bunny.darktonedawlite.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Touch rules for highlighting blocks on the grid (v3.21).
 *
 * Bunny's report: while highlighting blocks to copy, she could not
 * drag the rest of the screen with her finger — the touchscreen
 * must move the screen AND highlight blocks. So the rules are now
 * plain and always the same:
 *
 * - "Select blocks" OFF: one finger drags/scrolls the grid as
 *   normal, taps edit squares as normal.
 * - "Select blocks" ON: one finger drag highlights squares, and
 *   holding the finger near any edge of the screen auto-scrolls
 *   the grid that way (faster the closer to the edge, both
 *   sideways and up/down at once) while the highlight keeps
 *   growing across everything that scrolls past — she can capture
 *   as much of the whole grid as she wants in one drag.
 * - Two fingers ALWAYS pan/scroll the grid, even with Select on,
 *   and panning never creates or changes the highlight.
 * - Highlighting by typed numbers (start/end square, or start/end
 *   bar, plus first/last row) makes exactly the same highlight as
 *   dragging, so Copy/Cut/Paste/Duplicate/Delete work the same.
 *
 * Desktop: mouse or touchscreen-laptop finger — same rules, plus
 * middle-button drag pans the grid. All of the maths lives here,
 * pure and unit-tested; the grid view only feeds it pointer
 * positions and applies the answers.
 */
object TouchSelect {

    /** What a touch on the grid means right now. */
    enum class Route {
        /** One finger highlights squares (Select blocks is ON). */
        SELECT,

        /** Two fingers pan/scroll the grid; highlight untouched. */
        TWO_FINGER_PAN,

        /** Normal: one finger scrolls, taps edit squares. */
        NORMAL
    }

    /**
     * Route a touch by finger count first: two or more fingers
     * always pan, whatever mode is on, so she can always move the
     * screen. One finger highlights only when Select is ON.
     */
    fun route(
        selectMode: Boolean,
        pointerCount: Int,
        dragMode: Boolean = false,
        pasteTapMode: Boolean = false
    ): Route = when {
        pointerCount >= 2 -> Route.TWO_FINGER_PAN
        selectMode && !pasteTapMode -> Route.SELECT
        else -> Route.NORMAL
    }

    /** How far to scroll the grid this tick, in pixels. */
    data class EdgeScroll(val dx: Int, val dy: Int) {
        val isZero: Boolean get() = dx == 0 && dy == 0
    }

    /**
     * Edge auto-scroll for a finger at ([fingerX], [fingerY]) in
     * grid coordinates, with the part of the grid on screen being
     * [visibleLeft]..[visibleRight] x [visibleTop]..[visibleBottom].
     *
     * Inside the middle: no scroll. Within [edgeZonePx] of an edge:
     * scroll that way, faster the closer the finger is to (or past)
     * the edge, up to [maxStepPx] per tick. Both axes at once, so
     * a corner scrolls diagonally. Positive dx scrolls the view
     * right (later squares come into view), positive dy scrolls
     * down (lower rows come into view).
     */
    fun edgeScroll(
        fingerX: Float, fingerY: Float,
        visibleLeft: Float, visibleTop: Float,
        visibleRight: Float, visibleBottom: Float,
        edgeZonePx: Float, maxStepPx: Float
    ): EdgeScroll {
        if (!fingerX.isFinite() || !fingerY.isFinite() ||
            edgeZonePx <= 0f || maxStepPx <= 0f ||
            !edgeZonePx.isFinite() || !maxStepPx.isFinite())
            return EdgeScroll(0, 0)
        fun axis(finger: Float, low: Float, high: Float): Int {
            // A visible span narrower than two edge zones would
            // fight itself; shrink the zone to fit.
            val zone = min(edgeZonePx, (high - low) / 2f)
            if (zone <= 0f) return 0
            val intoLow = (low + zone - finger) / zone
            val intoHigh = (finger - (high - zone)) / zone
            val strength = when {
                intoLow > 0f && intoLow >= intoHigh ->
                    -intoLow.coerceAtMost(1f)
                intoHigh > 0f -> intoHigh.coerceAtMost(1f)
                else -> 0f
            }
            if (strength == 0f) return 0
            val px = strength * maxStepPx
            // Never round a real edge touch down to no movement.
            return if (abs(px) < 1f) {
                if (px < 0f) -1 else 1
            } else {
                px.toInt()
            }
        }
        return EdgeScroll(
            axis(fingerX, visibleLeft, visibleRight),
            axis(fingerY, visibleTop, visibleBottom)
        )
    }

    /** Clamp a scroll position to 0..[maxScroll]. */
    fun clampScroll(position: Int, maxScroll: Int): Int =
        position.coerceIn(0, max(0, maxScroll))

    /**
     * The scroll position for a two-finger pan: fingers started at
     * ([startMidX], [startMidY]) with the grid scrolled to
     * ([startScrollX], [startScrollY]); fingers are now at
     * ([midX], [midY]). Dragging fingers right/down pulls the grid
     * with them, so the scroll position moves the other way.
     * Clamped to the grid's real ends.
     */
    fun panTarget(
        startScrollX: Int, startScrollY: Int,
        startMidX: Float, startMidY: Float,
        midX: Float, midY: Float,
        maxScrollX: Int, maxScrollY: Int
    ): Pair<Int, Int> {
        fun axis(start: Int, from: Float, to: Float, maxScroll: Int): Int {
            val delta = to - from
            if (!delta.isFinite()) return clampScroll(start, maxScroll)
            val moved = start.toLong() - delta.toLong()
            return clampScroll(
                moved.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
                maxScroll)
        }
        return Pair(
            axis(startScrollX, startMidX, midX, maxScrollX),
            axis(startScrollY, startMidY, midY, maxScrollY))
    }

    /**
     * The square under a finger, clamped onto the grid so a finger
     * dragged past the last square/row (or above the numbers)
     * still extends the highlight to the very edge instead of
     * losing it. Returns (row, step), both 0-based.
     */
    fun cellClamped(
        x: Float, y: Float,
        cellWidthPx: Float, cellHeightPx: Float, headerPx: Float,
        shownSteps: Int, totalRows: Int
    ): Pair<Int, Int>? {
        if (shownSteps <= 0 || totalRows <= 0 ||
            cellWidthPx <= 0f || cellHeightPx <= 0f) return null
        val step = floor((x / cellWidthPx).toDouble()).toInt()
            .coerceIn(0, shownSteps - 1)
        val row = floor(((y - headerPx) / cellHeightPx).toDouble()).toInt()
            .coerceIn(0, totalRows - 1)
        return row to step
    }

    /** Result of highlighting by typed numbers. */
    data class ManualResult(
        val selection: GridSelectionRect?,
        /** Plain-words problem, or null when it worked. */
        val problem: String?,
        /** Plain-words note when numbers were fixed up (clamped). */
        val note: String? = null
    )

    /**
     * Highlight by square numbers: [startText] and [endText] are
     * the numbers at the top of the grid (1 = first square),
     * [firstRowText]/[lastRowText] are row numbers (1 = top row;
     * blank = all rows). Either way round works (end before start
     * is swapped), numbers past the grid are pulled back to the
     * edge and said plainly, and the highlight is exactly those
     * squares — the same highlight dragging makes.
     */
    fun manualBySquares(
        startText: String, endText: String,
        firstRowText: String, lastRowText: String,
        totalRows: Int, shownSteps: Int
    ): ManualResult {
        val start = parseNumber(startText)
            ?: return ManualResult(
                null,
                "Type a start square number first — the numbers " +
                    "at the top of the grid, like 1 or 17."
            )
        val end = parseNumber(endText)
            ?: return ManualResult(
                null,
                "Type an end square number too — the last square " +
                    "you want highlighted."
            )
        return manualRange(start, end, firstRowText, lastRowText,
            totalRows, shownSteps, "square")
    }

    /**
     * Highlight whole bars: bar 1 is squares 1..[stepsPerBar],
     * bar 2 the next [stepsPerBar], and so on. [startBarText] to
     * [endBarText] inclusive, either way round, clamped to the
     * grid, with the same row range as [manualBySquares].
     */
    fun manualByBars(
        startBarText: String, endBarText: String,
        firstRowText: String, lastRowText: String,
        totalRows: Int, shownSteps: Int, stepsPerBar: Int
    ): ManualResult {
        val startBar = parseNumber(startBarText)
            ?: return ManualResult(
                null,
                "Type a start bar number first — bar 1 is the " +
                    "first squares of the song."
            )
        val endBar = parseNumber(endBarText)
            ?: return ManualResult(
                null,
                "Type an end bar number too — the last whole bar " +
                    "you want highlighted."
            )
        val spb = stepsPerBar.coerceIn(4, 32)
        val firstBar = min(startBar, endBar)
        val lastBar = max(startBar, endBar)
        // Long maths, clamped to just past the grid: a typed bar
        // like 99999999 used to overflow Int and wrap the
        // highlight back to the start of the song (deep 3.28).
        val cap = shownSteps.toLong() + 1L
        val startSquare = ((firstBar.toLong() - 1L) * spb + 1L)
            .coerceIn(-cap, cap).toInt()
        val endSquare = (lastBar.toLong() * spb)
            .coerceIn(-cap, cap).toInt()
        return manualRange(startSquare, endSquare, firstRowText,
            lastRowText, totalRows, shownSteps, "bar")
    }

    private fun manualRange(
        startSquare: Int, endSquare: Int,
        firstRowText: String, lastRowText: String,
        totalRows: Int, shownSteps: Int, unit: String
    ): ManualResult {
        if (totalRows <= 0 || shownSteps <= 0) {
            return ManualResult(null, "There is no grid to highlight yet.")
        }
        val notes = mutableListOf<String>()
        var firstStep = min(startSquare, endSquare)
        var lastStep = max(startSquare, endSquare)
        if (firstStep < 1) {
            notes.add("start pulled up to square 1")
            firstStep = 1
        }
        if (lastStep < 1) {
            notes.add("end pulled up to square 1")
            lastStep = 1
        }
        if (lastStep > shownSteps) {
            notes.add("end pulled back to square $shownSteps, " +
                "the last square on the grid")
            lastStep = shownSteps
        }
        if (firstStep > shownSteps) {
            notes.add("start pulled back to square $shownSteps")
            firstStep = shownSteps
        }
        // Rows: blank means all rows; typed rows either way round,
        // clamped to the real rows.
        val typedFirst = parseNumber(firstRowText)
        val typedLast = parseNumber(lastRowText)
        if ((firstRowText.isNotBlank() && typedFirst == null) ||
            (lastRowText.isNotBlank() && typedLast == null)
        ) {
            return ManualResult(
                null,
                "Row numbers must be plain numbers, like 1 for " +
                    "the top row — or leave them blank for all rows."
            )
        }
        var firstRow = typedFirst ?: 1
        var lastRow = typedLast ?: totalRows
        if (firstRow > lastRow) {
            val swap = firstRow; firstRow = lastRow; lastRow = swap
        }
        if (firstRow < 1) {
            notes.add("first row pulled up to row 1")
            firstRow = 1
        }
        if (lastRow < 1) {
            notes.add("last row pulled up to row 1")
            lastRow = 1
        }
        if (lastRow > totalRows) {
            notes.add("last row pulled back to row $totalRows, " +
                "the bottom row")
            lastRow = totalRows
        }
        if (firstRow > totalRows) {
            notes.add("first row pulled back to row $totalRows")
            firstRow = totalRows
        }
        val selection = GridSelectionRect(
            firstRow - 1, lastRow - 1, firstStep - 1, lastStep - 1
        )
        val note = if (notes.isEmpty()) null else
            "($unit numbers fixed to fit the grid: " +
                notes.joinToString("; ") + ".)"
        return ManualResult(selection, null, note)
    }

    /** A typed whole number, or null for blank/not-a-number. */
    fun parseNumber(text: String): Int? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        // Allow a leading minus so "-5" clamps with a plain note
        // instead of just refusing.
        return trimmed.toIntOrNull()
    }
}
