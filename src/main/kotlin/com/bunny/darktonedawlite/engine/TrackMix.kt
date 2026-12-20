package com.bunny.darktonedawlite.engine

/**
 * Music track vs vocal tracks (v2.2). Pure (no Android), unit-tested.
 *
 * The song is two separate sides that play over each other:
 *  - MUSIC: the pattern blocks on the Playlist plus loaded audio clips.
 *  - VOCALS: any number of named vocal tracks layered over the music.
 * Each side has its own Mute/Solo, so Bunny can play just the music,
 * just the vocals, or both together. Each vocal track then has its
 * own volume, pan, effects (preset + params), Mute and Solo, and each
 * take on a track has its own Mute/Solo for comping — choosing which
 * take(s) you hear. Recording a new take never silences the others:
 * music and the other vocal tracks keep playing while you record
 * (headphones on, so they don't leak into the microphone).
 *
 * Solo rule at every level: if anything at that level is soloed, only
 * the soloed ones sound; Mute always wins over Solo.
 */
object TrackMix {

    data class Audible(val music: Boolean, val vocals: Boolean)

    /** Master Music/Vocals mute+solo. */
    fun audible(project: Project): Audible {
        val anySolo = project.musicSolo || project.vocalSolo
        return Audible(
            music = !project.musicMute && (!anySolo || project.musicSolo),
            vocals = !project.vocalMute && (!anySolo || project.vocalSolo)
        )
    }

    fun trackFor(project: Project, clip: VocalClip): VocalTrack? =
        project.vocalTracks.firstOrNull { it.id == clip.trackId }

    /** One vocal track, under the master Vocals mute/solo. */
    fun trackAudible(project: Project, track: VocalTrack): Boolean {
        if (!audible(project).vocals) return false
        val anySolo = project.vocalTracks.any { it.solo }
        return !track.mute && (!anySolo || track.solo)
    }

    /**
     * One take: its track must sound, the take must not be muted, and
     * if any take on the same track is soloed only soloed takes sound
     * (comping within the track; other tracks are unaffected).
     * A take whose track is missing (old project) sounds under the
     * master Vocals control with its own settings.
     */
    fun clipAudible(project: Project, clip: VocalClip): Boolean {
        val track = trackFor(project, clip)
        if (track != null) {
            if (!trackAudible(project, track)) return false
        } else if (!audible(project).vocals) {
            return false
        }
        if (clip.mute) return false
        val anyTakeSolo = project.vocalClips.any {
            it.trackId == clip.trackId && it.solo
        }
        return !anyTakeSolo || clip.solo
    }

    /**
     * Make sure there is at least one named vocal track and every
     * take belongs to a real one (old projects load with one track).
     * The first track inherits the first take's preset/effects so an
     * old song sounds exactly as it did.
     */
    fun ensureTracks(project: Project): List<VocalTrack> {
        if (project.vocalTracks.isEmpty()) {
            val first = project.vocalClips.firstOrNull()
            project.vocalTracks.add(
                VocalTrack(
                    id = 1,
                    name = "Vocal 1",
                    preset = first?.preset ?: VocalPreset.CLASSIC_HELLEKTRO,
                    params = first?.params?.copy()
                        ?: VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO),
                    effectLayers = first?.effectLayers
                        ?.map { it.copy() }?.toMutableList() ?: mutableListOf()
                ).also { track ->
                    if (track.effectLayers.isNotEmpty()) {
                        track.preset = track.effectLayers[0].preset
                        track.params = track.effectLayers[0].params
                    }
                }
            )
        }
        val ids = project.vocalTracks.map { it.id }.toSet()
        val fallback = project.vocalTracks.first().id
        for (clip in project.vocalClips) {
            if (clip.trackId !in ids) clip.trackId = fallback
        }
        return project.vocalTracks
    }

    /** Add a new named vocal track, starting from the last track's sound. */
    fun addTrack(project: Project, name: String? = null): VocalTrack {
        ensureTracks(project)
        val id = (project.vocalTracks.maxOfOrNull { it.id } ?: 0) + 1
        val last = project.vocalTracks.lastOrNull()
        val track = VocalTrack(
            id = id,
            name = name?.takeIf { it.isNotBlank() } ?: "Vocal $id",
            volume = last?.volume ?: 0.9f,
            pan = 0f,
            preset = last?.preset ?: VocalPreset.CLASSIC_HELLEKTRO,
            params = last?.params?.copy()
                ?: VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO),
            effectLayers = last?.effectLayers
                ?.map { it.copy() }?.toMutableList() ?: mutableListOf()
        ).also { track ->
            if (track.effectLayers.isNotEmpty()) {
                track.preset = track.effectLayers[0].preset
                track.params = track.effectLayers[0].params
            }
        }
        project.vocalTracks.add(track)
        return track
    }

    /**
     * Delete a vocal track. Its takes are NOT deleted: they move to
     * the first remaining track. The last track cannot be deleted.
     */
    fun deleteTrack(project: Project, trackId: Int): Boolean {
        ensureTracks(project)
        if (project.vocalTracks.size <= 1) return false
        val track = project.vocalTracks.firstOrNull { it.id == trackId }
            ?: return false
        project.vocalTracks.remove(track)
        val fallback = project.vocalTracks.first().id
        for (clip in project.vocalClips) {
            if (clip.trackId == trackId) clip.trackId = fallback
        }
        return true
    }

    /** Milliseconds -> steps (16ths) at [bpm], for timing nudges. */
    fun offsetSteps(offsetMs: Double, bpm: Double): Double =
        Dsp.fin(offsetMs, 0.0).coerceIn(-60000.0, 60000.0) *
            Dsp.fin(bpm, 140.0).coerceIn(40.0, 240.0) / 15000.0

    /** One beat in milliseconds at [bpm] (the plain nudge unit). */
    fun beatMs(bpm: Double): Double =
        60000.0 / Dsp.fin(bpm, 140.0).coerceIn(40.0, 240.0)

    /**
     * Sync / align everything: music and every vocal track back to
     * exactly on the bar (all timing nudges zero). Speeds, volumes,
     * effects and takes are untouched. Returns tracks aligned.
     */
    fun alignAll(project: Project): Int {
        project.musicOffsetMs = 0.0
        ensureTracks(project)
        for (track in project.vocalTracks) track.offsetMs = 0.0
        return project.vocalTracks.size
    }

    fun takesOn(project: Project, trackId: Int): List<VocalClip> =
        project.vocalClips.filter { it.trackId == trackId }

    /**
     * Comp choice: hear this take, mute the other takes on its track
     * (they stay saved, just silent). Returns takes muted.
     */
    fun useThisTake(project: Project, clip: VocalClip): Int {
        var muted = 0
        for (other in project.vocalClips) {
            if (other.trackId != clip.trackId) continue
            if (other === clip) {
                other.mute = false
                other.solo = false
            } else {
                if (!other.mute) muted++
                other.mute = true
                other.solo = false
            }
        }
        return muted
    }

    /** Comp choice: layer every take on the track together again. */
    fun layerAllTakes(project: Project, trackId: Int): Int {
        var count = 0
        for (clip in project.vocalClips) {
            if (clip.trackId != trackId) continue
            clip.mute = false
            clip.solo = false
            count++
        }
        return count
    }
}
