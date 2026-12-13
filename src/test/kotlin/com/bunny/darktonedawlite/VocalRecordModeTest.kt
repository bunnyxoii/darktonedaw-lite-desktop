package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.VocalRecordMode
import com.bunny.darktonedawlite.engine.VocalRecordModes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VocalRecordModeTest {

    @Test
    fun aloneIsSilentByDefaultAndNeverPlaysMusic() {
        val plan = VocalRecordModes.plan(VocalRecordMode.ALONE)
        assertFalse(plan.playMusic)
        assertTrue(plan.stopMusicFirst)
        assertFalse(plan.countInClicks)
        assertFalse(plan.metronomeClicks)
        assertFalse(VocalRecordModes.ALONE_COUNT_IN_DEFAULT)
        assertFalse(VocalRecordModes.ALONE_METRONOME_DEFAULT)
    }

    @Test
    fun aloneClicksOnlyWhenTurnedOnAndStillNoMusic() {
        val plan = VocalRecordModes.plan(
            VocalRecordMode.ALONE,
            aloneCountIn = true,
            aloneMetronome = true
        )
        assertFalse(plan.playMusic)
        assertTrue(plan.stopMusicFirst)
        assertTrue(plan.countInClicks)
        assertTrue(plan.metronomeClicks)
    }

    @Test
    fun aloneIgnoresTheOverMusicCountInSetting() {
        // The shared over-music count-in being on must not make
        // alone recording click — that was the "music no matter
        // what" complaint in v2.2.
        val plan = VocalRecordModes.plan(
            VocalRecordMode.ALONE,
            overMusicCountIn = true
        )
        assertFalse(plan.countInClicks)
        assertFalse(plan.playMusic)
    }

    @Test
    fun overMusicPlaysMusicAndKeepsItsCountIn() {
        val withCountIn = VocalRecordModes.plan(
            VocalRecordMode.OVER_MUSIC,
            overMusicCountIn = true
        )
        assertTrue(withCountIn.playMusic)
        assertFalse(withCountIn.stopMusicFirst)
        assertTrue(withCountIn.countInClicks)

        val without = VocalRecordModes.plan(
            VocalRecordMode.OVER_MUSIC,
            overMusicCountIn = false
        )
        assertTrue(without.playMusic)
        assertFalse(without.countInClicks)
    }
}
