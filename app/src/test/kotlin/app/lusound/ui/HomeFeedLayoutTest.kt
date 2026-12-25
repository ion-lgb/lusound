package app.lusound.ui

import app.lusound.core.model.RemotePlaylist
import app.lusound.core.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFeedLayoutTest {
    private fun makePlaylist(index: Int): RemotePlaylist = RemotePlaylist(
        remoteId = "pl-$index",
        sourceKey = "wy",
        title = "Playlist $index",
        creator = "Creator $index",
    )

    private fun makeTrack(id: String, dateAddedMs: Long = 0L): Track = Track(
        id = id,
        title = "Title $id",
        artist = "Artist $id",
        dateAddedMs = dateAddedMs,
    )

    @Test
    fun historyTakesPrecedenceAndDeduplicatesPreservingRecentOrder() {
        val playlists = (1..12).map(::makePlaylist)
        val history = listOf(
            makeTrack("t3"),
            makeTrack("t1"),
            makeTrack("t3"),
            makeTrack("t2"),
            makeTrack("t1"),
        )
        val favorites = listOf(makeTrack("fav1"))
        val local = listOf(makeTrack("loc1", dateAddedMs = 999L))

        val sections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = history,
            favoriteTracks = favorites,
            localTracks = local,
        )

        assertEquals(ListenAgainSource.HISTORY, sections.listenAgainSource)
        assertEquals(listOf("t3", "t1", "t2"), sections.listenAgainTracks.map { it.id })
        assertTrue(sections.listenAgainPlaylists.isEmpty())
        assertEquals((1..8).map { "pl-$it" }, sections.heroPlaylists.map { it.remoteId })
        assertEquals((9..12).map { "pl-$it" }, sections.gridPlaylists.map { it.remoteId })
    }

    @Test
    fun fallsBackFromHistoryToFavoritesToLocalNewestFirstToPlaylists() {
        val playlists = (1..20).map(::makePlaylist)
        val favorites = listOf(makeTrack("fav1"), makeTrack("fav2"), makeTrack("fav1"))
        val local = listOf(
            makeTrack("loc_old", dateAddedMs = 100L),
            makeTrack("loc_new", dateAddedMs = 500L),
            makeTrack("loc_mid", dateAddedMs = 300L),
        )

        val favSections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = emptyList(),
            favoriteTracks = favorites,
            localTracks = local,
        )
        assertEquals(ListenAgainSource.FAVORITES, favSections.listenAgainSource)
        assertEquals(listOf("fav1", "fav2"), favSections.listenAgainTracks.map { it.id })
        assertEquals((9..20).map { "pl-$it" }, favSections.gridPlaylists.map { it.remoteId })

        val localSections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = emptyList(),
            favoriteTracks = emptyList(),
            localTracks = local,
        )
        assertEquals(ListenAgainSource.LOCAL, localSections.listenAgainSource)
        assertEquals(listOf("loc_new", "loc_mid", "loc_old"), localSections.listenAgainTracks.map { it.id })
        assertEquals((9..20).map { "pl-$it" }, localSections.gridPlaylists.map { it.remoteId })

        val playlistSections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = emptyList(),
            favoriteTracks = emptyList(),
            localTracks = emptyList(),
        )
        assertEquals(ListenAgainSource.PLAYLISTS, playlistSections.listenAgainSource)
        assertTrue(playlistSections.listenAgainTracks.isEmpty())
        assertEquals((1..8).map { "pl-$it" }, playlistSections.heroPlaylists.map { it.remoteId })
        assertEquals((9..16).map { "pl-$it" }, playlistSections.listenAgainPlaylists.map { it.remoteId })
        assertEquals((17..20).map { "pl-$it" }, playlistSections.gridPlaylists.map { it.remoteId })
    }

    @Test
    fun heroAndGridPlaylistsNeverOverlap() {
        val playlists = (1..18).map(::makePlaylist)

        val withHistory = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = listOf(makeTrack("h1")),
            favoriteTracks = emptyList(),
            localTracks = emptyList(),
        )
        val combinedWithHistory = withHistory.heroPlaylists.map { it.id } + withHistory.gridPlaylists.map { it.id }
        assertEquals(combinedWithHistory.size, combinedWithHistory.distinct().size)

        val playlistsFallback = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = emptyList(),
            favoriteTracks = emptyList(),
            localTracks = emptyList(),
        )
        val combinedFallback = playlistsFallback.heroPlaylists.map { it.id } +
            playlistsFallback.listenAgainPlaylists.map { it.id } +
            playlistsFallback.gridPlaylists.map { it.id }
        assertEquals(playlists.map { it.id }, combinedFallback)
        assertEquals(combinedFallback.size, combinedFallback.distinct().size)
    }

    @Test
    fun smallPlaylistCountWithoutTracksProducesNoDuplicates() {
        val playlists = (1..5).map(::makePlaylist)

        val sections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = emptyList(),
            favoriteTracks = emptyList(),
            localTracks = emptyList(),
        )

        assertEquals(ListenAgainSource.PLAYLISTS, sections.listenAgainSource)
        assertEquals((1..5).map { "pl-$it" }, sections.heroPlaylists.map { it.remoteId })
        assertTrue(sections.listenAgainPlaylists.isEmpty())
        assertTrue(sections.gridPlaylists.isEmpty())
    }

    @Test
    fun deduplicatesSameTitleAndArtistAcrossDifferentTrackIds() {
        val playlists = (1..3).map(::makePlaylist)
        val history = listOf(
            Track(id = "wy:1", title = " Faded ", artist = "Alan Walker"),
            Track(id = "tx:99", title = "faded", artist = "  alan walker "),
            Track(id = "wy:2", title = "Spectre", artist = "Alan Walker"),
        )

        val sections = HomeFeedLayout.buildSections(
            playlists = playlists,
            historyTracks = history,
            favoriteTracks = emptyList(),
            localTracks = emptyList(),
        )

        assertEquals(ListenAgainSource.HISTORY, sections.listenAgainSource)
        assertEquals(listOf("wy:1", "wy:2"), sections.listenAgainTracks.map { it.id })
    }
}
