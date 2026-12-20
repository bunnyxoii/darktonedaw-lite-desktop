package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.sin

/** CryptWave SHARE-WITH-ALL items (DJ skipped: no DJ on PC). */
class Deep328ShareCryptTest {
    private fun finite(a: FloatArray) = a.all { it.isFinite() }
    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, d) in entries) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() }
        }
        return out.toByteArray()
    }

    @Test fun quotedNaNNameSurvivesAndJsonClean() {
        val p = Project(name = "NaN Infinity Song", bpm = Double.NaN)
        p.masterVolume = Float.POSITIVE_INFINITY
        val json = ProjectIO.save(p)
        assertFalse(json.contains(":NaN")); assertFalse(json.contains(":Infinity"))
        val back = ProjectIO.load(json)
        assertEquals("NaN Infinity Song", back.name)
        assertTrue(back.bpm.isFinite())
        assertEquals(json, ProjectIO.save(back))
    }

    @Test fun pasteBoundsPlainRefusal() {
        val p = Project(); VocalGridRows.ensure(p)
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        val cb = GridSelection.capture(p, 0, 10, GridSelectionRect(0, 0, 0, 15))
        val before = ProjectIO.save(p)
        // PC grid ends at square 8192 (CryptWave 4096): paste inside
        // it is fine; every refusal must change nothing.
        for ((target, repeat) in listOf(9000 to 1, 16 to 1000, 16 to Int.MAX_VALUE, -5 to 1)) {
            val snap = ProjectIO.save(p)
            val r = GridSelection.paste(p, 0, 10, cb, 0, target, repeat)
            assertFalse("paste $target/$repeat", r.success)
            assertEquals(snap, ProjectIO.save(p))
        }
        val r2 = GridSelection.paste(p, 0, 10, cb, 0, Int.MAX_VALUE, 1)
        assertFalse(r2.success); assertEquals(before, ProjectIO.save(p))
    }

    @Test fun moveLayerInvalidDirectionSafe() {
        val p = DemoProject.create(); VocalGridRows.ensure(p)
        val track = p.vocalTracks[0]
        VocalStack.addPreset(track, VocalPreset.DEMON_GROWL)
        val names = VocalStack.effective(track).map { it.name }
        for (d in listOf(0, 2, -99, Int.MAX_VALUE, Int.MIN_VALUE)) {
            VocalStack.move(track, 0, d)
        }
        assertEquals(names, VocalStack.effective(track).map { it.name })
    }

    @Test fun zipSongJsonLoadsAndPathStripped() {
        val p = DemoProject.create()
        val wav = WavIO.write(FloatArray(4800) { 0.1f }, 48000)
        val zip = zipOf(
            "song.json" to ProjectIO.save(p).toByteArray(),
            "../../evil.wav" to wav,
            "info.json" to "{}".toByteArray()
        )
        val r = ZipImport.read(zip)
        assertNotNull("song.json must load as project", r.projectJson)
        assertEquals(p.name, ProjectIO.load(r.projectJson!!).name)
        assertTrue(r.media.any { it.name == "evil.wav" })
        assertTrue(r.media.none { it.name.contains("/") || it.name.contains("..") })
        try {
            ZipImport.read(byteArrayOf(1, 2, 3, 4)); fail("garbage zip accepted")
        } catch (e: IllegalArgumentException) { /* plain */ }
    }

    @Test fun dspRecoversAfterNaN() {
        fun run(feed: (Float) -> Float): FloatArray {
            repeat(4800) { feed(Float.NaN) }
            return FloatArray(4800) { feed((0.5 * sin(it * 0.1)).toFloat()) }
        }
        fun audible(a: FloatArray) = finite(a) && a.any { abs(it) > 0.01f }
        val bq = Biquad(); bq.setLowpass(1000.0, 0.7)
        assertTrue("biquad", audible(run { bq.process(it) }))
        val op = OnePole(); op.setCutoff(1000.0)
        assertTrue("onepole", audible(run { op.process(it) }))
        val dl = DelayLine(48000); dl.delaySamples = 100
        assertTrue("delay", finite(run { dl.process(it) }))
        val ps = PitchShifter(Double.NaN)
        assertTrue("pitchshifter NaN semis", finite(run { ps.process(it) }))
        ps.semitones = 12.0
        assertTrue("pitchshifter recovers", finite(run { ps.process(it) }))
    }

    @Test fun renderBlockHugeBoundedAndTouchNegative() {
        val p = DemoProject.create()
        val s = RenderSession(p, emptyMap())
        val out = s.renderBlock(Int.MAX_VALUE)
        assertTrue("bounded ${out.size}", out.size <= 48000 * 2 * 65)
        assertTrue(finite(out))
        val r = TouchSelect.manualBySquares("-5", "-1", "-5", "-1", 20, 128)
        val sel = r.selection
        assertNotNull(sel)
        assertTrue(sel!!.rowStart >= 0 && sel.stepStart >= 0)
        assertTrue(sel.rowEnd >= sel.rowStart && sel.stepEnd >= sel.stepStart)
    }

    @Test fun synthNaNStringsAndBakeOriginalUnchanged() {
        val songs = SynthIO.decodeSongs("song|NaN|Infinity\nnote|NaN|NaN|NaN|NaN")
        for (s in songs) {
            assertTrue(s.bpm.isFinite())
            for (n in s.notes) assertTrue(n.startStep.isFinite() && n.velocity.isFinite())
        }
        val params = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE)
        params.pitchShift = Double.NaN
        val audio = FloatArray(48000) { (0.4 * sin(it * 0.05)).toFloat() }
        val baked = bakeAdjustedVocal(audio, VocalPreset.VOICE_PITCHER_FEMININE, params, Double.NaN)
        assertTrue(finite(baked))
        assertTrue("original params untouched", params.pitchShift.isNaN())
    }
}
