package com.bunny.darktonedawlite.engine

import java.util.ArrayDeque
import java.util.Deque

/**
 * Resource guards (v2.4.6, Dec 18 2026): a long session on a
 * complex, long song must not pile up memory until the app
 * dies. Undo snapshots are whole-project copies, so they are
 * capped by total size as well as count; audio caches are
 * capped by entries and by total samples. Pure and tested.
 */
object UndoGuard {
    /** Most snapshots kept, however small the song. */
    const val MAX_COUNT = 60
    /** Total snapshot characters kept (~64 MB of text worst case
     *  on a huge song; a normal song keeps all 60). */
    const val MAX_CHARS = 32 * 1024 * 1024
    /** The newest snapshots are never dropped, even on a huge
     *  song, so Undo always works for the last edits. */
    const val KEEP_AT_LEAST = 2

    /** Drop oldest snapshots (tail of the deque) until both caps fit. */
    @JvmStatic
    fun trim(stack: Deque<String>) {
        var total = 0L
        for (s in stack) total += s.length
        while (stack.size > KEEP_AT_LEAST &&
            (stack.size > MAX_COUNT || total > MAX_CHARS)
        ) {
            total -= stack.removeLast().length
        }
    }

    @JvmStatic
    fun totalChars(stack: Deque<String>): Long {
        var total = 0L
        for (s in stack) total += s.length
        return total
    }
}

/**
 * Bounded LRU cache of rendered audio. A long session tweaking
 * clip/vocal settings used to keep every rendered variant
 * forever; now the oldest variants fall out past the caps.
 */
class BoundedAudioCache(
    maxEntriesIn: Int,
    maxFloatsIn: Long
) {
    private val maxEntries: Int = maxEntriesIn.coerceIn(0, 100000)
    private val maxFloats: Long = maxFloatsIn.coerceIn(0L, 512L * 1024 * 1024)
    private val map = LinkedHashMap<String, FloatArray>(16, 0.75f, true)
    private var floats = 0L

    val size: Int get() = map.size
    val totalFloats: Long get() = floats

    fun clear() {
        map.clear()
        floats = 0L
    }

    fun getOrPut(key: String, make: () -> FloatArray): FloatArray {
        map[key]?.let { return it }
        val value = make()
        // A single render bigger than the whole budget is used
        // once and not kept, so it cannot evict everything else
        // or sit in memory for the rest of the session.
        if (maxEntries <= 0 || value.size.toLong() > maxFloats) return value
        map[key] = value
        floats += value.size
        val iter = map.entries.iterator()
        while ((map.size > maxEntries || floats > maxFloats) && iter.hasNext()) {
            val eldest = iter.next()
            if (eldest.key == key) break
            floats -= eldest.value.size
            iter.remove()
        }
        return value
    }
}
