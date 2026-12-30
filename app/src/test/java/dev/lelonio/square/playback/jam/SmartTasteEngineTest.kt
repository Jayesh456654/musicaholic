package dev.lelonio.square.playback.jam

import dev.lelonio.square.data.CatalogTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SmartTasteEngineTest {

    @Before
    fun setUp() {
        SmartTasteEngine.resetForTest()
    }

    private fun track(id: String, artist: String, name: String = "Song $id") = CatalogTrack(
        uri = "yt:$id",
        name = name,
        artist = artist,
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
    )

    @Test
    fun boostsPreferredArtistAndSeedMatchesAndPenalizesQuickSkips() {
        SmartTasteEngine.recordPlay("Hit 1", "The Weeknd", "yt:old1", hourOfDay = 20)
        SmartTasteEngine.recordQueue("The Weeknd", hourOfDay = 20)
        SmartTasteEngine.recordSkip("Skipped Artist", "yt:bad", elapsedMs = 5_000L, hourOfDay = 20)

        val candidates = listOf(
            track("bad", "Skipped Artist"),
            track("other", "Random Band"),
            track("wknd", "The Weeknd"),
            track("seedmatch", "Daft Punk"),
        )

        val ranked = SmartTasteEngine.rankCatalogTracks(
            candidates = candidates,
            seedTrack = track("current", "Daft Punk"),
            limit = 4,
            hourOfDay = 20,
        )

        assertEquals("yt:wknd", ranked[0].uri)
        assertEquals("yt:seedmatch", ranked[1].uri)
        assertEquals("yt:bad", ranked.last().uri)
    }

    @Test
    fun deduplicatesSameTitleAndArtistAndExcludesCurrentSeed() {
        val seed = track("1", "Artist A")
        val ranked = SmartTasteEngine.rankCatalogTracks(
            candidates = listOf(
                seed,
                track("2", "Artist B"),
                CatalogTrack(uri = "yt:2dup", name = "Song 2", artist = "Artist B", album = "Album"),
            ),
            seedTrack = seed,
            limit = 10,
            hourOfDay = 14,
        )

        assertEquals(1, ranked.size)
        assertEquals("yt:2", ranked[0].uri)
    }

    @Test
    fun filtersOutBhojpuriWhenNotSelectedAndBoostsPickedArtists() {
        SmartTasteEngine.saveOnboardingTaste(
            languages = listOf("Hindi", "English"),
            artists = listOf("Arijit Singh", "Pritam", "The Weeknd", "Coldplay", "Atif Aslam"),
        )

        assertFalse(SmartTasteEngine.isTrackAllowed("Lolipop Lagelu", "Pawan Singh", "Bhojpuri Hit"))
        assertTrue(SmartTasteEngine.isTrackAllowed("Kesariya", "Arijit Singh", "Brahmastra"))

        val ranked = SmartTasteEngine.rankCatalogTracks(
            candidates = listOf(
                track("bhoj", "Khesari Lal Yadav", "Bhojpuri DJ"),
                track("rand", "Unknown Singer", "Random Track"),
                track("arijit", "Arijit Singh", "Tum Hi Ho"),
            ),
            limit = 10,
            hourOfDay = 20,
        )

        assertEquals(2, ranked.size)
        assertEquals("yt:arijit", ranked[0].uri)
    }
}
