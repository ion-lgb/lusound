package app.lusound.core.contract

import app.lusound.core.model.CatalogCapability
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.PlaylistDetail
import app.lusound.core.model.SearchResultPage
import app.lusound.core.model.Track

/** Contract for public platform catalogs and JS catalog plugins. */
interface MusicCatalogProvider {
    val id: String
    val displayName: String
    val capabilities: Set<CatalogCapability>

    suspend fun search(query: String, page: Int, limit: Int): SearchResultPage
    suspend fun fetchPlaylist(id: String): PlaylistDetail
    suspend fun fetchLyric(forTrack: Track): LyricPayload?
}
