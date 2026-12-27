package dev.drumpads

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class SavedTracksTest {
    private val beat = Beat("Удары", LoopSpec(3), longArrayOf(1L, 3_000_000L shl 5), 84, 2)
    private val track = Track(
        name = "Партия",
        clips = listOf(Clip(2, beat.id), Clip(7, beat.id, RepeatMode.Times, 3, 1)),
        mute = true, solo = true, gain = 1.35f, pan = -.22f, echo = .25f, room = .7f,
        points = listOf(GainPoint(1, .2f), GainPoint(10, .6f))
    )
    private val song = Song(
        bars = 12, tracks = listOf(track, Track("Пустая")),
        patterns = listOf(beat, beat.copy(id = newId(), title = "Не используется")),
        markers = listOf(Marker(2, "Куплет")), region = Region(1, 5)
    )

    @Test fun archiveSavesOnlyReferencedPatternsAndRetainsLinkedClipsAndMix() {
        val archive = song.trackArchive(track, "Копия")
        val output = ByteArrayOutputStream()
        SongFile.write(output, archive)
        val saved = SongFile.read(output.toByteArray().inputStream())
        assertEquals("Копия", saved.name)
        assertEquals(track.copy(name = "Копия"), saved.tracks.single())
        assertArrayEquals(beat.notes, saved.patterns.single().notes)
        assertTrue(saved.markers.isEmpty())
        assertNull(saved.region)

        val destination = Song(bars = 5, meter = Meter(180, 7, 8), patterns = listOf(beat),
            markers = listOf(Marker(1, "Разгон")), region = Region(1, 3))
        val once = destination.addArchive(saved)
        val twice = once.addArchive(saved)
        assertEquals(16, twice.bars)
        assertEquals(destination.meter, twice.meter)
        assertEquals(destination.markers, twice.markers)
        assertEquals(destination.region, twice.region)
        assertEquals(destination.id, twice.id)
        assertEquals(3, twice.patterns.size)
        assertEquals(3, twice.patterns.map { it.id }.distinct().size)
        for (index in 1..2) {
            val newId = twice.patterns[index].id
            val expected = saved.tracks.single().copy(clips = track.clips.map { it.copy(patternId = newId) })
            assertEquals(expected, twice.tracks[destination.tracks.lastIndex + index])
            assertNotSame(saved.patterns.single().notes, twice.patterns[index].notes)
            assertArrayEquals(beat.notes, twice.patterns[index].notes)
        }
    }

    @Test fun onlyExtendsProjectToFitTheLastClipAndEnforcesTrackLimit() {
        for (mode in RepeatMode.values()) {
            val lane = track.copy(clips = listOf(Clip(9, beat.id, mode, 5)))
            val archive = song.trackArchive(lane, "Тест")
            val end = when (mode) {
                RepeatMode.Times -> 24
                RepeatMode.Range -> 14
                else -> 12
            }
            assertEquals(end, Song(bars = 1).addArchive(archive).bars)
            assertEquals(40, Song(bars = 40).addArchive(archive).bars)
        }
        val full = Song(tracks = List(Song.MAX_TRACKS) { Track("Дорожка $it") })
        assertThrows(IllegalArgumentException::class.java) {
            full.addArchive(song.trackArchive(track, "Переполнение"))
        }
    }
}
