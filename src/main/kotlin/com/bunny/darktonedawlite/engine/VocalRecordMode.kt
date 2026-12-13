package com.bunny.darktonedawlite.engine

/**
 * The two obvious ways to record a vocal take (v2.2.1 fix).
 *
 * ALONE means just the voice: the music is stopped first and never
 * plays, and it is silent by default — no count-in clicks and no
 * metronome unless the singer turns those on for alone recording.
 * OVER_MUSIC means the music (and other vocal tracks) play while
 * the new take is recorded, with the usual optional count-in.
 */
enum class VocalRecordMode {
    ALONE,
    OVER_MUSIC
}

/** What one vocal recording actually does, decided before it starts. */
data class VocalRecordPlan(
    val mode: VocalRecordMode,
    /** Start (or keep) the music playing while recording. */
    val playMusic: Boolean,
    /** Stop any playing music/preview before recording starts. */
    val stopMusicFirst: Boolean,
    /** One bar of count-in clicks before the take starts. */
    val countInClicks: Boolean,
    /** Metronome clicks on every beat while recording. */
    val metronomeClicks: Boolean
)

object VocalRecordModes {
    /** Alone recording is silent unless the singer asks for clicks. */
    const val ALONE_COUNT_IN_DEFAULT = false
    const val ALONE_METRONOME_DEFAULT = false

    fun plan(
        mode: VocalRecordMode,
        aloneCountIn: Boolean = ALONE_COUNT_IN_DEFAULT,
        aloneMetronome: Boolean = ALONE_METRONOME_DEFAULT,
        overMusicCountIn: Boolean = true
    ): VocalRecordPlan = when (mode) {
        VocalRecordMode.ALONE -> VocalRecordPlan(
            mode = mode,
            playMusic = false,
            stopMusicFirst = true,
            countInClicks = aloneCountIn,
            metronomeClicks = aloneMetronome
        )
        VocalRecordMode.OVER_MUSIC -> VocalRecordPlan(
            mode = mode,
            playMusic = true,
            stopMusicFirst = false,
            countInClicks = overMusicCountIn,
            metronomeClicks = false
        )
    }
}
