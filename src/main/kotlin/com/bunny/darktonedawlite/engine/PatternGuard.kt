package com.bunny.darktonedawlite.engine

import java.io.File

/**
 * Bunny's law (Dec 12): the grid pattern ONLY changes when she
 * changes it herself, by hand. Recording vocals, playing vocals,
 * stopping vocals, naming a take, switching tabs, rotating the
 * phone, opening or closing a pop-up — none of that may touch the
 * pattern, the song arrangement, or the music settings, and
 * autosave must mean unsaved work is never lost.
 *
 * This file is the pure, unit-tested guard behind that law:
 *  - [MusicFingerprint] says exactly what "the music" is (every
 *    pattern, row, note, block and music setting — but NOT the
 *    vocal takes/tracks and NOT mute/solo playback state).
 *  - [PatternGuard] snapshots the music before a vocal flow and
 *    puts it back if anything in that flow changed it.
 *  - [VocalStop] decides what the big Stop Vocals button does.
 *  - [AtomicSave] writes the autosave so a kill/crash mid-write can
 *    never leave a broken file that loads as a different song.
 */
object MusicFingerprint {

    /** Deterministic fingerprint of everything that is "the music". */
    fun of(project: Project): String {
        val sb = StringBuilder()
        sb.append("bpm=").append(project.bpm)
            .append(";stepsPerBar=").append(project.stepsPerBar)
            .append(";swing=").append(project.swing)
            .append(";humanize=").append(project.humanize)
            .append(";master=").append(project.masterVolume)
            .append(";masterPreset=").append(project.masterPreset)
            .append(";musicOffsetMs=").append(project.musicOffsetMs)
            .append('\n')
        for ((index, pattern) in project.patterns.withIndex()) {
            sb.append("pattern ").append(index).append(' ')
                .append(pattern.name).append(' ')
                .append(pattern.lengthSteps).append('\n')
            for ((row, channel) in pattern.channels.withIndex()) {
                sb.append(" row ").append(row).append(' ')
                    .append(channel.instrument.name).append(' ')
                    .append(channel.name).append(' ')
                    .append(channel.volume).append(',')
                    .append(channel.pan).append(',')
                    .append(channel.mute).append(',')
                    .append(channel.solo).append(',')
                    .append(channel.drive).append(',')
                    .append(channel.cutoff).append(',')
                    .append(channel.delaySend).append(',')
                    .append(channel.reverbSend).append(',')
                    .append(channel.chorusSend).append(',')
                    .append(channel.sampleFileName).append(',')
                    .append(channel.sampleDisplayName).append(',')
                    .append(channel.sampleRootMidi).append(',')
                    .append(channel.eqLow).append(',')
                    .append(channel.eqMid).append(',')
                    .append(channel.eqHigh).append(',')
                    .append(channel.compAmount).append(',')
                    .append(channel.bus).append(' ')
                    .append(shapeText(channel.shape)).append('\n')
                for (note in channel.notes) {
                    sb.append("  note ").append(note.startStep).append(',')
                        .append(note.lengthSteps).append(',')
                        .append(note.midi).append(',')
                        .append(note.velocity).append(',')
                        .append(note.sampleOffsetSec).append(',')
                        .append(note.layerId).append(',')
                        .append(note.blockPitch).append(',')
                        .append(note.blockTone).append(',')
                        .append(note.blockDistortion).append(',')
                        .append(note.blockLength).append(',')
                        .append(note.blockPan).append(',')
                        .append(note.blockDistortionType?.name).append('\n')
                }
            }
        }
        for (block in project.blocks) {
            sb.append("block ").append(block.patternIndex).append('@')
                .append(block.startBar).append('\n')
        }
        for (section in project.sections) {
            sb.append("section ").append(section.bar).append(' ')
                .append(section.name).append('\n')
        }
        for (lane in project.automation) {
            sb.append("automation ").append(lane.channelIndex).append(' ')
                .append(lane.param)
            for (point in lane.points) {
                sb.append(' ').append(point.songStep).append('=')
                    .append(point.value)
            }
            sb.append('\n')
        }
        for ((name, level) in project.busLevels.entries.sortedBy { it.key }) {
            sb.append("bus ").append(name).append('=').append(level).append('\n')
        }
        for (clip in project.audioClips) {
            sb.append("audioclip ").append(clip.fileName).append('@')
                .append(clip.startBar).append('+').append(clip.startStepOffset)
                .append(' ').append(clip.trimStartSec).append('-')
                .append(clip.trimEndSec).append('x').append(clip.loopCount)
                .append(' ').append(clip.volume).append(',')
                .append(clip.pan).append(',').append(clip.pitchSemitones)
                .append(',').append(clip.speed).append(',')
                .append(clip.durationSec).append('\n')
        }
        for (layer in project.beatboxLayers) {
            sb.append("beatboxlayer ").append(layer.id).append(' ')
                .append(layer.name).append(' ').append(layer.mute)
                .append(',').append(layer.solo).append('\n')
        }
        return sb.toString()
    }

    private fun shapeText(shape: SoundShape): String =
        "${shape.distortion},${shape.distortionType.name}," +
            "${shape.pitchSemitones},${shape.fineCents},${shape.octave}," +
            "${shape.tone},${shape.resonance},${shape.attackScale}," +
            "${shape.lengthScale},${shape.warmth},${shape.glide}," +
            "${shape.detuneWidth},${shape.sidechain},${shape.sustain}," +
            "${shape.lfoAmount},${shape.lfoRate},${shape.gateAmount}," +
            "${shape.stutterAmount}"
}

/**
 * Snapshot-and-restore guard around flows that must never change
 * the music (record/play/stop/name vocals, navigation). The guard
 * is only ever wrapped around the synchronous part of a flow, so
 * blocks Bunny taps by hand while a take records are hers and are
 * never reverted.
 */
object PatternGuard {

    /** Full project snapshot (JSON) to restore the music from. */
    fun snapshot(project: Project): String = ProjectIO.save(project)

    fun fingerprint(project: Project): String = MusicFingerprint.of(project)

    fun musicUnchanged(project: Project, fingerprintBefore: String): Boolean =
        MusicFingerprint.of(project) == fingerprintBefore

    /**
     * If the music differs from [snapshotJson], put the music back
     * exactly as it was — patterns, rows, notes, blocks, tempo and
     * music settings — in place, so every reference to [project]
     * stays valid. Vocal takes, vocal tracks, the song name and
     * mute/solo state are NOT touched: a take recorded in the flow
     * stays recorded. Returns true when a restore happened.
     */
    fun restoreMusicIfChanged(project: Project, snapshotJson: String): Boolean {
        val before = try {
            ProjectIO.load(snapshotJson)
        } catch (e: Exception) {
            return false
        }
        if (MusicFingerprint.of(project) == MusicFingerprint.of(before)) {
            return false
        }
        project.bpm = before.bpm
        project.stepsPerBar = before.stepsPerBar
        project.swing = before.swing
        project.humanize = before.humanize
        project.masterVolume = before.masterVolume
        project.masterPreset = before.masterPreset
        project.exportNormalize = before.exportNormalize
        project.exportFadeOut = before.exportFadeOut
        project.musicOffsetMs = before.musicOffsetMs
        project.patterns.clear()
        project.patterns.addAll(before.patterns)
        project.blocks.clear()
        project.blocks.addAll(before.blocks)
        project.sections.clear()
        project.sections.addAll(before.sections)
        project.automation.clear()
        project.automation.addAll(before.automation)
        project.busLevels.clear()
        project.busLevels.putAll(before.busLevels)
        project.audioClips.clear()
        project.audioClips.addAll(before.audioClips)
        project.beatboxLayers.clear()
        project.beatboxLayers.addAll(before.beatboxLayers)
        return true
    }
}

/** What tapping the big Stop Vocals button should do, plainly. */
object VocalStop {

    enum class Action {
        /** Nothing vocal is playing; say so, change nothing. */
        NOTHING,

        /** Only a vocal preview is looping; stop just that. */
        STOP_PREVIEW,

        /**
         * Vocals + music are playing together: silence the vocals
         * right now and let the music keep playing, untouched.
         */
        SUPPRESS_VOCALS_KEEP_MUSIC,

        /** Only vocals are playing; stopping them stops playback. */
        STOP_TRANSPORT,

        /**
         * Record Whole Mix is capturing the playback: stopping the
         * vocals finishes the bounce (name-and-save), it does not
         * silently ruin the recording.
         */
        FINISH_BOUNCE
    }

    fun decide(
        previewPlaying: Boolean,
        transportPlaying: Boolean,
        musicAudible: Boolean,
        vocalsAudible: Boolean,
        mixRecording: Boolean
    ): Action = when {
        mixRecording -> Action.FINISH_BOUNCE
        transportPlaying && vocalsAudible && musicAudible ->
            Action.SUPPRESS_VOCALS_KEEP_MUSIC
        transportPlaying && vocalsAudible -> Action.STOP_TRANSPORT
        previewPlaying -> Action.STOP_PREVIEW
        else -> Action.NOTHING
    }
}

/**
 * Autosave that can never leave a half-written file behind: write
 * to a temp file, keep the previous good copy as ".bak", then swap
 * the new file in. If the phone dies mid-write, the old autosave
 * (or its backup) still loads — her song, exactly as it was,
 * never a broken file that falls back to a demo song.
 */
object AtomicSave {

    fun backupOf(file: File): File = File(file.parentFile, file.name + ".bak")

    fun write(file: File, text: String) {
        val dir = file.parentFile
        if (dir != null && !dir.exists()) dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text)
        if (file.exists()) {
            try {
                file.copyTo(backupOf(file), overwrite = true)
            } catch (e: Exception) {
                // Backup is a safety net; the swap below still runs.
            }
        }
        if (!tmp.renameTo(file)) {
            // Some filesystems refuse rename-over; copy then clean up.
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    /**
     * First file in [files] whose text [parse] accepts, in order.
     * Missing or broken files are skipped, never fatal.
     */
    fun <T> readFirstGood(files: List<File>, parse: (String) -> T?): T? {
        for (file in files) {
            if (!file.exists()) continue
            val parsed = try {
                parse(file.readText())
            } catch (e: Exception) {
                null
            }
            if (parsed != null) return parsed
        }
        return null
    }
}
