package com.bunny.darktonedawlite.engine

import kotlin.math.roundToInt

/**
 * Pure layout maths for the piano keys (Keys tab + pop-up panel).
 *
 * v2.1 fix: the Keys tab used to put every control row, the drum pads and
 * the hint ABOVE a weighted keyboard, so on a real phone the fixed rows
 * ate the whole content height and the weighted KeyboardView collapsed
 * to 0dp — no piano keys at all. The pop-up panel had the same flavour
 * of bug: it started at height 0 and only grew in a posted runnable,
 * and its Size buttons sat far down a horizontal scroll strip.
 *
 * The rules here are deliberately simple and guaranteed:
 *  - Keys tab keyboard is a FIXED height (300dp portrait, 190dp
 *    landscape); everything else scrolls below it.
 *  - Pop-up panel target height is computed synchronously (never from
 *    0 via post) and is at least header + 180dp, so the keys inside
 *    always keep at least 160dp in both rotations.
 */
object KeyboardLayout {
    const val KEYS_TAB_KEYBOARD_PORTRAIT_DP = 300
    const val KEYS_TAB_KEYBOARD_LANDSCAPE_DP = 190

    /** Control-strip height above the pop-up keys. */
    const val PANEL_HEADER_PORTRAIT_DP = 124 // tab strip row + controls row
    const val PANEL_HEADER_LANDSCAPE_DP = 62 // one combined strip row

    /** The pop-up keys themselves never get less than this. */
    const val PANEL_KEYBOARD_MIN_DP = 160

    /** Space reserved for the keys inside the panel minimum. */
    const val PANEL_KEYBOARD_SPACE_MIN_DP = 180

    /** Room left above a Full panel for transport + tab bar. */
    const val PANEL_FULL_RESERVE_DP = 124

    fun keysTabKeyboardHeightDp(landscape: Boolean): Int =
        if (landscape) KEYS_TAB_KEYBOARD_LANDSCAPE_DP
        else KEYS_TAB_KEYBOARD_PORTRAIT_DP

    fun panelHeaderHeightDp(landscape: Boolean): Int =
        if (landscape) PANEL_HEADER_LANDSCAPE_DP
        else PANEL_HEADER_PORTRAIT_DP

    /** Smallest panel height that still shows real keys. */
    fun panelMinHeightDp(landscape: Boolean): Int =
        panelHeaderHeightDp(landscape) + PANEL_KEYBOARD_SPACE_MIN_DP

    /** Height the keys get inside a panel of [panelHeightDp]. */
    fun panelKeyboardHeightDp(panelHeightDp: Int, landscape: Boolean): Int =
        (panelHeightDp.coerceIn(0, 100000) -
            panelHeaderHeightDp(landscape)).coerceAtLeast(0)

    /**
     * Synchronous target height for the pop-up panel.
     *
     * [fraction] is 1/3, 1/2 or 1.0 (Full). The result is never below
     * [panelMinHeightDp] — even on a short landscape screen — so the
     * keyboard inside always keeps at least [PANEL_KEYBOARD_MIN_DP].
     * Full leaves [PANEL_FULL_RESERVE_DP] above for transport + tabs.
     */
    fun panelTargetHeightDp(rootHeightDp: Int, fraction: Double, landscape: Boolean): Int {
        val minHeight = panelMinHeightDp(landscape)
        val root = rootHeightDp.coerceAtLeast(minHeight)
        val safeFraction = Dsp.fin(fraction, 0.5).coerceIn(0.0, 1.0)
        val raw = if (safeFraction >= 0.99) {
            root - PANEL_FULL_RESERVE_DP
        } else {
            (root * safeFraction).roundToInt()
        }
        return maxOf(raw.coerceAtMost(root), minHeight)
    }
}
