package com.bunny.darktonedawlite.engine

/**
 * Record Whole Mix (bounce) capture buffer. Pure, unit-tested.
 *
 * While everything plays together (grid music + vocal tracks),
 * the player taps each rendered stereo block into here as PCM16,
 * exactly what was heard. Capped at 5 minutes so a forgotten
 * recording cannot fill a low-end phone: at the cap, capturing
 * stops by itself and the UI saves what it has.
 */
class MixCapture(
    sampleRate: Int = SAMPLE_RATE,
    maxFrames: Int = SAMPLE_RATE * 300 // 5 minutes
) {
    val sampleRate: Int = sampleRate.coerceIn(4000, 384000)
    val maxFrames: Int = maxFrames.coerceIn(0, SAMPLE_RATE * 3600)
    private val chunks = ArrayList<ShortArray>()

    /** Stereo frames captured so far. */
    var frames: Int = 0
        private set

    var capturing: Boolean = false
        private set

    val seconds: Int get() = if (sampleRate > 0) frames / sampleRate else 0
    val isFull: Boolean get() = frames >= maxFrames

    fun start() {
        synchronized(chunks) {
            chunks.clear()
            frames = 0
            capturing = true
        }
    }

    /** Add one interleaved-stereo PCM16 block. Returns still-capturing. */
    fun addBlock(interleavedStereo: ShortArray): Boolean {
        synchronized(chunks) {
            if (!capturing) return false
            val blockFrames = interleavedStereo.size / 2
            if (blockFrames <= 0) return capturing
            val room = maxFrames - frames
            if (room <= 0) {
                capturing = false
                return false
            }
            if (blockFrames <= room) {
                chunks.add(interleavedStereo.copyOf())
                frames += blockFrames
            } else {
                chunks.add(interleavedStereo.copyOf(room * 2))
                frames += room
            }
            if (frames >= maxFrames) capturing = false
            return capturing
        }
    }

    /** Stop and return the whole mix as interleaved stereo floats. */
    fun stopToStereoFloat(): FloatArray {
        synchronized(chunks) {
            capturing = false
            val out = FloatArray(frames * 2)
            var at = 0
            for (chunk in chunks) {
                for (value in chunk) {
                    if (at >= out.size) break
                    out[at++] = value / 32768f
                }
            }
            chunks.clear()
            frames = 0
            return out
        }
    }
}

/** Plain suggested names for the name-and-save boxes. Pure. */
object VocalNaming {

    /** e.g. "Vocal 1 take 2" — the name box starts with this. */
    fun suggestedTakeName(trackName: String, takeCountOnTrack: Int): String {
        val track = trackName.trim().take(80).ifEmpty { "Vocal" }
        return "$track take ${takeCountOnTrack.coerceIn(1, 99999)}"
    }

    /** e.g. "Untitled Song mix" — the bounce name box starts here. */
    fun suggestedMixName(projectName: String): String {
        val song = projectName.trim().take(80).ifEmpty { "Untitled Song" }
        return "$song mix"
    }
}
