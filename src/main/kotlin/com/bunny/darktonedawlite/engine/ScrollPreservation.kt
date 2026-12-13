package com.bunny.darktonedawlite.engine

/**
 * Pure scroll-position memory (v2.1).
 *
 * Bug: adjusting the grid, or opening/closing a menu/dialog, rebuilt
 * the screen and every ScrollView/HorizontalScrollView came back at
 * 0,0 — the view auto-jumped to the top while Bunny was working.
 *
 * Law: screen/scroll/selection stays exactly where you are working
 * across menus, dialogs, adjustments, rebuilds and rotation. Manual
 * scroll only, never auto-jump. This class is the pure memory: the UI
 * saves each scroll view's position under a stable key before a
 * rebuild (and as it scrolls), then restores it after the rebuild.
 */
data class ScrollPosition(val x: Int, val y: Int) {
    /** Clamp into the actually-scrollable range of a rebuilt view. */
    fun clamped(maxX: Int, maxY: Int): ScrollPosition = ScrollPosition(
        x.coerceIn(0, maxX.coerceAtLeast(0)),
        y.coerceIn(0, maxY.coerceAtLeast(0))
    )

    companion object {
        val TOP = ScrollPosition(0, 0)
    }
}

class ScrollMemory {
    private val positions = mutableMapOf<String, ScrollPosition>()

    /** Remember where [key] was scrolled to (negative = top/left). */
    fun save(key: String, x: Int, y: Int) {
        positions[key] = ScrollPosition(x.coerceAtLeast(0), y.coerceAtLeast(0))
    }

    /** Where [key] should go back to; top only if never scrolled. */
    fun restore(key: String): ScrollPosition = positions[key] ?: ScrollPosition.TOP

    fun has(key: String): Boolean = positions.containsKey(key)

    /** Explicit user jump (e.g. jump-to-section) may forget a place. */
    fun forget(key: String) {
        positions.remove(key)
    }

    fun clear() {
        positions.clear()
    }

    /** Snapshot for saving across activity recreation. */
    fun snapshot(): Map<String, ScrollPosition> = positions.toMap()

    fun restoreSnapshot(snapshot: Map<String, ScrollPosition>) {
        positions.clear()
        positions.putAll(snapshot)
    }
}
