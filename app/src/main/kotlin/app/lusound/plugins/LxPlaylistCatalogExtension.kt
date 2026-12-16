package app.lusound.plugins

import app.lusound.core.model.PlaylistTagOption
import app.lusound.core.model.RemotePlaylist
import app.lusound.core.model.RemotePlaylistDetail
import app.lusound.core.model.RemotePlaylistPage
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class ShareLinkResolution(
    val sourceKey: String,
    val remoteId: String,
    val canonicalUrl: String? = null,
)

object LxPlaylistTags {
    fun forPlatform(platform: String): List<PlaylistTagOption> = when (platform.lowercase(Locale.US)) {
        "wy" -> listOf(
            PlaylistTagOption("wy-all", "推荐热门", "全部"),
            PlaylistTagOption("wy-cn", "华语", "华语"),
            PlaylistTagOption("wy-pop", "流行", "流行"),
            PlaylistTagOption("wy-west", "欧美", "欧美"),
            PlaylistTagOption("wy-jp", "日语", "日语"),
            PlaylistTagOption("wy-rock", "摇滚", "摇滚"),
            PlaylistTagOption("wy-folk", "民谣", "民谣"),
            PlaylistTagOption("wy-elec", "电子", "电子"),
            PlaylistTagOption("wy-light", "轻音乐", "轻音乐"),
            PlaylistTagOption("wy-ost", "影视原声", "影视原声"),
            PlaylistTagOption("wy-acg", "ACG", "ACG"),
        )
        "tx" -> listOf(
            PlaylistTagOption("tx-all", "推荐热门", "10000000"),
            PlaylistTagOption("tx-cn", "国语", "165"),
            PlaylistTagOption("tx-canton", "粤语", "166"),
            PlaylistTagOption("tx-west", "欧美", "167"),
            PlaylistTagOption("tx-pop", "流行", "6"),
            PlaylistTagOption("tx-light", "轻音乐", "15"),
            PlaylistTagOption("tx-rock", "摇滚", "11"),
            PlaylistTagOption("tx-elec", "电子", "24"),
            PlaylistTagOption("tx-ost", "影视原声", "133"),
        )
        "kw" -> listOf(
            PlaylistTagOption("kw-hot", "最热推荐", "hot"),
            PlaylistTagOption("kw-new", "最新上线", "new"),
        )
        "kg" -> listOf(
            PlaylistTagOption("kg-hot", "热门推荐", "3"),
            PlaylistTagOption("kg-new", "最新精选", "2"),
            PlaylistTagOption("kg-soar", "飙升歌单", "6"),
        )
        "mg" -> listOf(
            PlaylistTagOption("mg-hot", "精选推荐", "1"),
            PlaylistTagOption("mg-new", "最新歌单", "2"),
        )
        else -> emptyList()
    }
}

object LxPlaylistShareLinkParser {
    private val SHORTHAND_REGEX = Regex("""^(wy|tx|kw|kg|mg)\s*[:：]\s*(\d{4,20})$""", RegexOption.IGNORE_CASE)
    private val NUMERIC_ID_REGEX = Regex("""^\d{4,20}$""")
    private val HTTP_URL_REGEX = Regex("""https?://[^\s\u4e00-\u9fa5"'<>]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCTUATION = ".,;:!?)]}）】》」"

    fun parsePlaylistLinkSync(input: String, preferredPlatform: String? = null): ShareLinkResolution? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        SHORTHAND_REGEX.matchEntire(trimmed)?.let { match ->
            return ShareLinkResolution(
                sourceKey = match.groupValues[1].lowercase(Locale.US),
                remoteId = match.groupValues[2],
                canonicalUrl = null,
            )
        }

        val pref = preferredPlatform?.lowercase(Locale.US)
        if (pref != null && pref in LxPlatformInfo.searchablePlatformKeys && NUMERIC_ID_REGEX.matches(trimmed)) {
            return ShareLinkResolution(sourceKey = pref, remoteId = trimmed, canonicalUrl = null)
        }

        val targetUrl = extractFirstHttpUrl(trimmed) ?: trimmed
        val lower = targetUrl.lowercase(Locale.US)

        if ("163.com" in lower || "music.163" in lower) {
            val id = extractQueryParam("id", targetUrl)
                ?: firstCapture(targetUrl, Regex("""/playlist/(\d+)"""))
                ?: firstCapture(targetUrl, Regex("""playlist\?[^#]*\bid=(\d+)"""))
            if (id != null) return ShareLinkResolution("wy", id, targetUrl)
        }

        if ("qq.com" in lower) {
            val id = firstCapture(targetUrl, Regex("""/playlist/(\d+)"""))
                ?: extractQueryParam("disstid", targetUrl)
                ?: extractQueryParam("tid", targetUrl)
                ?: extractQueryParam("id", targetUrl)
            if (id != null) return ShareLinkResolution("tx", id, targetUrl)
        }

        if ("kuwo.cn" in lower) {
            val id = firstCapture(targetUrl, Regex("""/playlist_detail/(\d+)"""))
                ?: firstCapture(targetUrl, Regex("""/playlist/(\d+)"""))
                ?: extractQueryParam("pid", targetUrl)
                ?: extractQueryParam("id", targetUrl)
            if (id != null) return ShareLinkResolution("kw", id, targetUrl)
        }

        if ("kugou.com" in lower) {
            val id = firstCapture(targetUrl, Regex("""/special/single/(\d+)"""))
                ?: firstCapture(targetUrl, Regex("""/plist/list/(\d+)"""))
                ?: extractQueryParam("specialid", targetUrl)
                ?: extractQueryParam("id", targetUrl)
            if (id != null) return ShareLinkResolution("kg", id, targetUrl)
        }

        if ("migu.cn" in lower) {
            val id = firstCapture(targetUrl, Regex("""/playlist/(\d+)"""))
                ?: extractQueryParam("musicListId", targetUrl)
                ?: extractQueryParam("id", targetUrl)
            if (id != null) return ShareLinkResolution("mg", id, targetUrl)
        }

        return null
    }

    internal fun parsePlaylistLinkFromHtml(
        html: String,
        finalUrl: String,
        preferredPlatform: String? = null,
    ): ShareLinkResolution? {
        val lowerUrl = finalUrl.lowercase(Locale.US)

        if ("163" in lowerUrl || "music.163.com" in html) {
            val id = firstCapture(html, Regex("""playlist\?id=(\d{5,20})"""))
                ?: firstCapture(html, Regex("""/playlist/(\d{5,20})"""))
            if (id != null) return ShareLinkResolution("wy", id, finalUrl)
        }

        if ("qq.com" in lowerUrl || "y.qq.com" in html) {
            val id = firstCapture(html, Regex("""(?:disstid|taoge\.html\?id=|/playlist/)(\d{5,20})"""))
                ?: firstCapture(html, Regex(""""disstid"\s*:\s*"?(\d{5,20})"?"""))
            if (id != null) return ShareLinkResolution("tx", id, finalUrl)
        }

        if ("kuwo" in lowerUrl || "kuwo.cn" in html) {
            val id = firstCapture(html, Regex("""(?:playlist_detail/|playlist/|pid=)(\d{5,20})"""))
            if (id != null) return ShareLinkResolution("kw", id, finalUrl)
        }

        if ("kugou" in lowerUrl || "kugou.com" in html) {
            val id = firstCapture(html, Regex("""(?:specialid=|/special/single/|/plist/list/)(\d{4,20})"""))
                ?: firstCapture(html, Regex(""""specialid"\s*:\s*"?(\d{4,20})"?"""))
            if (id != null) return ShareLinkResolution("kg", id, finalUrl)
        }

        if ("migu" in lowerUrl || "migu.cn" in html) {
            val id = firstCapture(html, Regex("""(?:musicListId=|/playlist/)(\d{5,20})"""))
            if (id != null) return ShareLinkResolution("mg", id, finalUrl)
        }

        val pref = preferredPlatform?.lowercase(Locale.US)
        if (pref != null && pref in LxPlatformInfo.searchablePlatformKeys) {
            val id = firstCapture(
                html,
                Regex("""(?:playlist|disstid|specialid|musicListId)[=/":\s]+(\d{5,20})"""),
            )
            if (id != null) return ShareLinkResolution(pref, id, finalUrl)
        }

        return null
    }

    internal fun extractFirstHttpUrl(text: String): String? {
        val match = HTTP_URL_REGEX.find(text) ?: return null
        var found = match.value
        while (found.isNotEmpty() && found.last() in TRAILING_PUNCTUATION) {
            found = found.dropLast(1)
        }
        return found.ifEmpty { null }
    }

    private fun extractQueryParam(name: String, rawUrl: String): String? {
        val normalized = rawUrl.replace("/#/", "/")
        val parsed = normalized.toHttpUrlOrNull()
        val fromHttpUrl = parsed?.queryParameter(name)?.takeIf { NUMERIC_ID_REGEX.matches(it) }
        if (fromHttpUrl != null) return fromHttpUrl
        val regex = Regex("""(?:[?&])${Regex.escape(name)}=(\d{4,20})""", RegexOption.IGNORE_CASE)
        return firstCapture(rawUrl, regex)
    }

    private fun firstCapture(text: String, regex: Regex): String? =
        regex.find(text)?.groupValues?.getOrNull(1)
}

suspend fun LxPlatformCatalogProvider.fetchPlaylists(
    platform: String,
    tagValue: String? = null,
    page: Int = 1,
    limit: Int = 24,
): RemotePlaylistPage {
    val key = platform.lowercase(Locale.US)
    val resolvedTag = tagValue ?: LxPlaylistTags.forPlatform(key).firstOrNull()?.value.orEmpty()
    return when (key) {
        "wy" -> fetchNetEasePlaylists(resolvedTag.ifEmpty { "全部" }, page, limit)
        "tx" -> fetchQqPlaylists(resolvedTag.toIntOrNull() ?: 10_000_000, page, limit)
        "kw" -> fetchKuwoPlaylists(if (resolvedTag == "new") "new" else "hot", page, limit)
        "kg" -> fetchKugouPlaylists(resolvedTag.toIntOrNull() ?: 3, page, limit)
        "mg" -> fetchMiguPlaylists(if (resolvedTag == "2") 2 else 1, page, limit)
        else -> RemotePlaylistPage(playlists = emptyList(), page = page, hasMore = false, sourceKey = key)
    }
}

suspend fun LxPlatformCatalogProvider.fetchPlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int = 10_000,
): RemotePlaylistDetail = when (playlist.sourceKey.lowercase(Locale.US)) {
    "wy" -> fetchNetEasePlaylistDetail(playlist, limit)
    "tx" -> fetchQqPlaylistDetail(playlist, limit)
    "kw" -> fetchKuwoPlaylistDetail(playlist, limit)
    "kg" -> fetchKugouPlaylistDetail(playlist, limit)
    "mg" -> fetchMiguPlaylistDetail(playlist, limit)
    else -> RemotePlaylistDetail(playlist = playlist, tracks = emptyList())
}

suspend fun LxPlatformCatalogProvider.resolveShareLink(
    input: String,
    preferredPlatform: String? = null,
): ShareLinkResolution? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null

    LxPlaylistShareLinkParser.parsePlaylistLinkSync(trimmed, preferredPlatform)?.let { return it }

    val rawUrlStr = LxPlaylistShareLinkParser.extractFirstHttpUrl(trimmed) ?: return null
    val parsedUrl = rawUrlStr.toHttpUrlOrNull() ?: return null
    if (parsedUrl.scheme != "http" && parsedUrl.scheme != "https") return null

    return withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                val finalUrlStr = resp.request.url.toString()
                LxPlaylistShareLinkParser.parsePlaylistLinkSync(finalUrlStr, preferredPlatform)
                    ?.let { return@use ShareLinkResolution(it.sourceKey, it.remoteId, finalUrlStr) }

                val html = runCatching { readBoundedText(resp, 2 * 1024 * 1024) }.getOrNull() ?: return@use null
                LxPlaylistShareLinkParser.parsePlaylistLinkFromHtml(html, finalUrlStr, preferredPlatform)
            }
        } catch (_: IOException) {
            null
        }
    }
}

suspend fun LxPlatformCatalogProvider.resolveAndFetchPlaylist(
    fromShareInput: String,
    preferredPlatform: String? = null,
    limit: Int = 10_000,
): Pair<RemotePlaylistDetail, String?>? {
    val resolved = resolveShareLink(fromShareInput, preferredPlatform) ?: return null
    val seed = RemotePlaylist(
        remoteId = resolved.remoteId,
        sourceKey = resolved.sourceKey,
        title = "",
    )
    val detail = fetchPlaylistDetail(seed, limit)
    if (detail.tracks.isEmpty() && detail.playlist.title.isEmpty()) return null

    val normalizedPlaylist = if (detail.playlist.title.isEmpty()) {
        detail.playlist.copy(title = "${LxPlatformInfo.displayName(resolved.sourceKey)}歌单 ${resolved.remoteId}")
    } else {
        detail.playlist
    }
    return detail.copy(playlist = normalizedPlaylist) to resolved.canonicalUrl
}

// MARK: - NetEase Cloud Music (wy)

private suspend fun LxPlatformCatalogProvider.fetchNetEasePlaylists(
    category: String,
    page: Int,
    limit: Int,
): RemotePlaylistPage {
    val base = endpoints.wyPlaylists.toHttpUrlOrNull()
        ?: return RemotePlaylistPage(emptyList(), page, false, "wy")
    val url = base.newBuilder()
        .addQueryParameter("cat", category)
        .addQueryParameter("order", "hot")
        .addQueryParameter("limit", limit.toString())
        .addQueryParameter("offset", maxOf(0, (page - 1) * limit).toString())
        .build()

    val req = Request.Builder()
        .url(url)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://music.163.com/")
        .build()

    val root = fetchJsonObject(req) ?: return RemotePlaylistPage(emptyList(), page, false, "wy")
    val rawList = root.arr("playlists") ?: return RemotePlaylistPage(emptyList(), page, false, "wy")
    val hasMore = root.boolVal("more") ?: (rawList.size >= limit)

    val playlists = rawList.mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val rid = item.str("id") ?: return@mapNotNull null
        val title = decodeHtmlEntities(item.str("name").orEmpty())
        if (title.isEmpty()) return@mapNotNull null

        val creator = decodeHtmlEntities(item.obj("creator")?.str("nickname").orEmpty()).ifEmpty { "网易云音乐" }
        val desc = decodeHtmlEntities(item.str("description").orEmpty())
        var cover = upgradeToHttps(item.str("coverImgUrl").orEmpty())
        if (cover.isNotEmpty() && "?" !in cover) cover += "?param=400y400"
        val playCount = item.longVal("playCount") ?: 0L
        val trackCount = item.intVal("trackCount")

        RemotePlaylist(
            remoteId = rid,
            sourceKey = "wy",
            title = title,
            creator = creator,
            descriptionText = desc,
            coverUrl = cover.ifEmpty { null },
            playCountText = RemotePlaylist.formatPlayCount(playCount),
            trackCount = trackCount,
        )
    }
    return RemotePlaylistPage(playlists, page, hasMore, "wy")
}

private suspend fun LxPlatformCatalogProvider.fetchNetEasePlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int,
): RemotePlaylistDetail {
    val url = endpoints.wyPlaylistDetail.format(Locale.US, playlist.remoteId, limit).toHttpUrlOrNull()
        ?: return RemotePlaylistDetail(playlist, emptyList())
    val req = Request.Builder()
        .url(url)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://music.163.com/")
        .build()

    val root = fetchJsonObject(req) ?: return RemotePlaylistDetail(playlist, emptyList())
    val pl = root.obj("playlist") ?: return RemotePlaylistDetail(playlist, emptyList())

    var updated = playlist
    pl.str("name")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
    pl.obj("creator")?.str("nickname")?.takeIf { it.isNotEmpty() }
        ?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
    pl.str("coverImgUrl")?.takeIf { it.isNotEmpty() }?.let { raw ->
        var cover = upgradeToHttps(raw)
        if ("?" !in cover) cover += "?param=400y400"
        updated = updated.copy(coverUrl = cover)
    }
    pl.str("description")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(descriptionText = decodeHtmlEntities(it)) }
    pl.intVal("trackCount")?.let { updated = updated.copy(trackCount = it) }

    val trackIds = (pl.arr("trackIds") ?: JsonArray(emptyList()))
        .take(limit)
        .mapNotNull { (it as? JsonObject)?.longVal("id") }

    val inlineSongs = (pl.arr("tracks") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
    val songItems = if (trackIds.size > inlineSongs.size) {
        val batched = mutableListOf<JsonObject>()
        trackIds.chunked(200).forEach { chunk ->
            fetchNetEaseSongsByIds(chunk)?.let { batched.addAll(it) }
        }
        batched.ifEmpty { inlineSongs }
    } else {
        inlineSongs
    }

    val tracks = songItems.mapNotNull(::parseNetEaseTrack)
    return RemotePlaylistDetail(updated, tracks)
}

private suspend fun LxPlatformCatalogProvider.fetchNetEaseSongsByIds(ids: List<Long>): List<JsonObject>? {
    if (ids.isEmpty()) return null
    val url = endpoints.wySongDetail.toHttpUrlOrNull() ?: return null
    val cArray = buildJsonArray {
        ids.forEach { id -> add(buildJsonObject { put("id", id) }) }
    }
    val cJson = json.encodeToString(cArray)
    val body = FormBody.Builder(Charsets.UTF_8).add("c", cJson).build()
    val req = Request.Builder()
        .url(url)
        .post(body)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://music.163.com/")
        .build()
    val root = fetchJsonObject(req) ?: return null
    return root.arr("songs")?.mapNotNull { it as? JsonObject }
}

// MARK: - QQ Music (tx)

private suspend fun LxPlatformCatalogProvider.fetchQqPlaylists(
    tagId: Int,
    page: Int,
    limit: Int,
): RemotePlaylistPage {
    val url = endpoints.txMusicu.toHttpUrlOrNull() ?: return RemotePlaylistPage(emptyList(), page, false, "tx")
    val sin = maxOf(0, (page - 1) * limit)
    val payload = buildJsonObject {
        put("comm", buildJsonObject { put("cv", 1602); put("ct", 20) })
        put(
            "playlist",
            buildJsonObject {
                put("method", "get_playlist_by_tag")
                put("module", "playlist.PlayListPlazaServer")
                put(
                    "param",
                    buildJsonObject {
                        put("id", tagId)
                        put("sin", sin)
                        put("size", limit)
                        put("order", 5)
                        put("cur_page", page)
                    },
                )
            },
        )
    }

    val req = Request.Builder()
        .url(url)
        .post(json.encodeToString(payload).toRequestBody(LxPlatformCatalogProvider.JSON_MEDIA_TYPE))
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://y.qq.com/")
        .build()

    val root = fetchJsonObject(req) ?: return RemotePlaylistPage(emptyList(), page, false, "tx")
    val data = root.obj("playlist")?.obj("data") ?: return RemotePlaylistPage(emptyList(), page, false, "tx")
    val list = data.arr("v_playlist") ?: return RemotePlaylistPage(emptyList(), page, false, "tx")

    val total = data.intVal("total") ?: 0
    val playlists = list.mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val tid = item.str("tid") ?: return@mapNotNull null
        val title = decodeHtmlEntities(item.str("title").orEmpty())
        if (title.isEmpty()) return@mapNotNull null

        val creator = decodeHtmlEntities(item.obj("creator_info")?.str("nick").orEmpty()).ifEmpty { "QQ 音乐" }
        val rawCover = item.str("cover_url_big") ?: item.str("cover_url_medium") ?: item.str("cover_url_small") ?: ""
        val cover = upgradeToHttps(rawCover)
        val accessNum = item.longVal("access_num") ?: 0L
        val songCount = item.arr("song_ids")?.size

        RemotePlaylist(
            remoteId = tid,
            sourceKey = "tx",
            title = title,
            creator = creator,
            descriptionText = decodeHtmlEntities(item.str("desc").orEmpty()),
            coverUrl = cover.ifEmpty { null },
            playCountText = RemotePlaylist.formatPlayCount(accessNum),
            trackCount = songCount,
        )
    }

    val hasMore = if (total > 0) sin + playlists.size < total else playlists.size >= limit
    return RemotePlaylistPage(playlists, page, hasMore, "tx")
}

private suspend fun LxPlatformCatalogProvider.fetchQqPlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int,
): RemotePlaylistDetail {
    endpoints.txPlaylistDetailPrimary.format(Locale.US, playlist.remoteId).toHttpUrlOrNull()?.let { primaryUrl ->
        val req = Request.Builder()
            .url(primaryUrl)
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .header("Referer", "https://y.qq.com/")
            .build()
        val root = fetchJsonObject(req)
        val cd = root?.arr("cdlist")?.firstOrNull() as? JsonObject
        val songs = cd?.arr("songlist")
        if (cd != null && !songs.isNullOrEmpty()) {
            var updated = playlist.copy(trackCount = songs.size)
            cd.str("dissname")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
            cd.str("logo")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(coverUrl = upgradeToHttps(it)) }
            (cd.str("nickname") ?: cd.str("nick"))?.takeIf { it.isNotEmpty() }
                ?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
            cd.str("desc")?.takeIf { it.isNotEmpty() }
                ?.let { updated = updated.copy(descriptionText = stripHtmlTags(decodeHtmlEntities(it))) }

            val tracks = songs.take(limit).mapNotNull { el ->
                val item = el as? JsonObject ?: return@mapNotNull null
                val mid = item.str("songmid")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = decodeHtmlEntities(item.str("songname").orEmpty())
                if (title.isEmpty()) return@mapNotNull null
                val singers = (item.arr("singer") ?: JsonArray(emptyList()))
                    .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
                    .joinToString(" / ")
                val album = decodeHtmlEntities(item.str("albumname").orEmpty()).ifEmpty { "QQ 音乐" }
                val albumMid = item.str("albummid").orEmpty()
                val coverUrl = if (albumMid.isEmpty()) null else "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
                val interval = item.doubleVal("interval") ?: 0.0
                val numericId = item.str("songid").orEmpty()

                Track(
                    id = "remote:tx:$mid",
                    title = title,
                    artist = singers.ifEmpty { "未知艺人" },
                    album = album,
                    durationSec = interval,
                    sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                    sourceKey = "tx",
                    remoteId = mid,
                    artworkUrl = coverUrl,
                    availableQualities = emptyList(),
                    extraMetadata = mapOf("songmid" to mid, "numericId" to numericId),
                )
            }
            return RemotePlaylistDetail(updated, tracks)
        }
    }

    val tidLong = playlist.remoteId.toLongOrNull() ?: return RemotePlaylistDetail(playlist, emptyList())
    val musicuUrl = endpoints.txMusicu.toHttpUrlOrNull() ?: return RemotePlaylistDetail(playlist, emptyList())
    val pageSize = 300
    var begin = 0
    val allTracks = mutableListOf<Track>()
    var updated = playlist

    for (ignored in 0 until 40) {
        val remaining = limit - allTracks.size
        if (remaining <= 0) break
        val requestNum = minOf(pageSize, remaining)
        val payload = buildJsonObject {
            put(
                "req_0",
                buildJsonObject {
                    put("module", "music.srfDissInfo.aiDissInfo")
                    put("method", "uniform_get_Dissinfo")
                    put(
                        "param",
                        buildJsonObject {
                            put("disstid", tidLong)
                            put("userinfo", if (begin == 0) 1 else 0)
                            put("tag", if (begin == 0) 1 else 0)
                            put("song_begin", begin)
                            put("song_num", requestNum)
                        },
                    )
                },
            )
        }
        val req = Request.Builder()
            .url(musicuUrl)
            .post(json.encodeToString(payload).toRequestBody(LxPlatformCatalogProvider.JSON_MEDIA_TYPE))
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .header("Referer", "https://y.qq.com/")
            .build()

        val data = fetchJsonObject(req)?.obj("req_0")?.obj("data") ?: break
        val songs = data.arr("songlist") ?: break
        if (songs.isEmpty()) break

        if (begin == 0) {
            data.obj("dirinfo")?.let { dir ->
                dir.str("title")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
                dir.str("picurl")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(coverUrl = upgradeToHttps(it)) }
                dir.obj("creator")?.str("nick")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
                dir.str("desc")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(descriptionText = stripHtmlTags(decodeHtmlEntities(it))) }
            }
        }

        val pageTracks = songs.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val mid = item.str("mid")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = decodeHtmlEntities(item.str("name").orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            val singers = (item.arr("singer") ?: JsonArray(emptyList()))
                .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString(" / ")
            val albumDict = item.obj("album")
            val album = decodeHtmlEntities(albumDict?.str("name").orEmpty()).ifEmpty { "QQ 音乐" }
            val albumMid = albumDict?.str("mid").orEmpty()
            val coverUrl = if (albumMid.isEmpty()) null else "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
            val interval = item.doubleVal("interval") ?: 0.0
            val numericId = item.str("id").orEmpty()

            Track(
                id = "remote:tx:$mid",
                title = title,
                artist = singers.ifEmpty { "未知艺人" },
                album = album,
                durationSec = interval,
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "tx",
                remoteId = mid,
                artworkUrl = coverUrl,
                availableQualities = emptyList(),
                extraMetadata = mapOf("songmid" to mid, "numericId" to numericId),
            )
        }
        allTracks.addAll(pageTracks)

        val totalSongs = data.intVal("total_song_num") ?: 0
        begin += songs.size
        if (songs.size < requestNum || (totalSongs > 0 && begin >= totalSongs)) break
    }

    return if (allTracks.isNotEmpty()) {
        RemotePlaylistDetail(updated.copy(trackCount = allTracks.size), allTracks)
    } else {
        RemotePlaylistDetail(playlist, emptyList())
    }
}

// MARK: - Kuwo Music (kw)

private suspend fun LxPlatformCatalogProvider.fetchKuwoPlaylists(
    order: String,
    page: Int,
    limit: Int,
): RemotePlaylistPage {
    val base = endpoints.kwPlaylists.toHttpUrlOrNull()
        ?: return RemotePlaylistPage(emptyList(), page, false, "kw")
    val url = base.newBuilder()
        .addQueryParameter("loginUid", "0")
        .addQueryParameter("loginSid", "0")
        .addQueryParameter("appUid", "76039576")
        .addQueryParameter("pn", maxOf(1, page).toString())
        .addQueryParameter("rn", limit.toString())
        .addQueryParameter("order", order)
        .build()

    val req = Request.Builder()
        .url(url)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://www.kuwo.cn/")
        .build()

    val data = fetchJsonObject(req)?.obj("data") ?: return RemotePlaylistPage(emptyList(), page, false, "kw")
    val list = data.arr("data") ?: return RemotePlaylistPage(emptyList(), page, false, "kw")
    val total = data.intVal("total") ?: 0

    val playlists = list.mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val pid = item.str("id") ?: return@mapNotNull null
        val title = decodeHtmlEntities(item.str("name").orEmpty())
        if (title.isEmpty()) return@mapNotNull null
        val creator = decodeHtmlEntities(item.str("uname").orEmpty()).ifEmpty { "酷我音乐" }
        val desc = decodeHtmlEntities(item.str("desc").orEmpty())
        val img = upgradeToHttps(item.str("img").orEmpty())
        val listenCnt = item.longVal("listencnt") ?: 0L
        val totalSongs = item.intVal("total")

        RemotePlaylist(
            remoteId = pid,
            sourceKey = "kw",
            title = title,
            creator = creator,
            descriptionText = desc,
            coverUrl = img.ifEmpty { null },
            playCountText = RemotePlaylist.formatPlayCount(listenCnt),
            trackCount = totalSongs,
        )
    }
    val hasMore = if (total > 0) page * limit < total else playlists.size >= limit
    return RemotePlaylistPage(playlists, page, hasMore, "kw")
}

private suspend fun LxPlatformCatalogProvider.fetchKuwoPlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int,
): RemotePlaylistDetail {
    val base = endpoints.kwPlaylistDetail.toHttpUrlOrNull() ?: return RemotePlaylistDetail(playlist, emptyList())
    val pageSize = 300
    var updated = playlist
    val allTracks = mutableListOf<Track>()
    val seenIds = mutableSetOf<String>()

    for (page in 0 until 40) {
        val remaining = limit - allTracks.size
        if (remaining <= 0) break
        val rn = minOf(pageSize, remaining)
        val url = base.newBuilder()
            .addQueryParameter("op", "getlistinfo")
            .addQueryParameter("pid", playlist.remoteId)
            .addQueryParameter("pn", page.toString())
            .addQueryParameter("rn", rn.toString())
            .addQueryParameter("encode", "utf8")
            .addQueryParameter("keyset", "pl2012")
            .addQueryParameter("identity", "kuwo")
            .addQueryParameter("pcmp4", "1")
            .addQueryParameter("vipver", "MUSIC_9.0.5.0_W1")
            .addQueryParameter("newver", "1")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .header("Referer", "https://www.kuwo.cn/")
            .build()

        val root = fetchJsonObject(req) ?: break
        val list = root.arr("musiclist") ?: break
        if (list.isEmpty()) break

        if (page == 0) {
            root.str("title")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
            (root.str("pic") ?: root.str("pic200"))?.takeIf { it.isNotEmpty() }
                ?.let { updated = updated.copy(coverUrl = upgradeToHttps(it)) }
            root.str("uname")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
            root.str("info")?.takeIf { it.isNotEmpty() }?.let { updated = updated.copy(descriptionText = decodeHtmlEntities(it)) }
        }

        for (el in list) {
            val item = el as? JsonObject ?: continue
            val rid = item.str("id")?.replace("MUSIC_", "").orEmpty()
            if (rid.isEmpty() || !seenIds.add(rid)) continue
            val title = decodeHtmlEntities(item.str("name").orEmpty())
            if (title.isEmpty()) continue
            val artist = decodeHtmlEntities(item.str("artist").orEmpty().ifEmpty { "未知艺人" }).replace("&", " / ")
            val album = decodeHtmlEntities(item.str("album").orEmpty()).ifEmpty { "未知专辑" }
            val duration = item.doubleVal("duration") ?: 0.0
            val rawPic = item.str("albumpic")?.takeIf { it.isNotEmpty() }
                ?: item.str("musicPic")?.takeIf { it.isNotEmpty() }
                ?: item.str("artistPic")?.takeIf { it.isNotEmpty() }
            val normalizedPic = rawPic?.let {
                upgradeToHttps(it.replace("http://img1.kwcdn.kuwo.cn/", "https://img2.kuwo.cn/"))
            }

            allTracks.add(
                Track(
                    id = "remote:kw:$rid",
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = duration,
                    sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                    sourceKey = "kw",
                    remoteId = rid,
                    artworkUrl = normalizedPic,
                    availableQualities = emptyList(),
                    extraMetadata = mapOf("songmid" to rid),
                ),
            )
        }

        val totalCount = root.intVal("total") ?: 0
        if (list.size < rn || (totalCount > 0 && allTracks.size >= totalCount)) break
    }

    return RemotePlaylistDetail(updated.copy(trackCount = allTracks.size), allTracks)
}

// MARK: - Kugou Music (kg)

private suspend fun LxPlatformCatalogProvider.fetchKugouPlaylists(
    sort: Int,
    page: Int,
    limit: Int,
): RemotePlaylistPage {
    val base = endpoints.kgPlaylists.toHttpUrlOrNull()
        ?: return RemotePlaylistPage(emptyList(), page, false, "kg")
    val url = base.newBuilder()
        .addQueryParameter("plat", "0")
        .addQueryParameter("withsong", "0")
        .addQueryParameter("sort", sort.toString())
        .addQueryParameter("categoryid", "0")
        .addQueryParameter("page", maxOf(1, page).toString())
        .addQueryParameter("pagesize", limit.toString())
        .build()

    val req = Request.Builder()
        .url(url)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .build()

    val data = fetchJsonObject(req)?.obj("data") ?: return RemotePlaylistPage(emptyList(), page, false, "kg")
    val info = data.arr("info") ?: return RemotePlaylistPage(emptyList(), page, false, "kg")
    val total = data.intVal("total") ?: 0

    val playlists = info.mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val sid = item.str("specialid") ?: return@mapNotNull null
        val title = decodeHtmlEntities(item.str("specialname").orEmpty())
        if (title.isEmpty()) return@mapNotNull null
        val creator = decodeHtmlEntities(
            (item.str("username") ?: item.str("nickname")).orEmpty(),
        ).ifEmpty { "酷狗音乐" }
        val desc = decodeHtmlEntities(item.str("intro").orEmpty())
        val rawImg = item.str("imgurl").orEmpty()
        val cover = if (rawImg.isEmpty()) null else normalizeKugouImageUrl(rawImg)
        val playCount = item.longVal("playcount") ?: 0L
        val songCount = item.intVal("songcount")

        RemotePlaylist(
            remoteId = sid,
            sourceKey = "kg",
            title = title,
            creator = creator,
            descriptionText = desc,
            coverUrl = cover,
            playCountText = RemotePlaylist.formatPlayCount(playCount),
            trackCount = songCount,
        )
    }
    val hasMore = if (total > 0) page * limit < total else playlists.size >= limit
    return RemotePlaylistPage(playlists, page, hasMore, "kg")
}

private suspend fun LxPlatformCatalogProvider.fetchKugouPlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int,
): RemotePlaylistDetail {
    val base = endpoints.kgPlaylistDetail.toHttpUrlOrNull() ?: return RemotePlaylistDetail(playlist, emptyList())
    val pageSize = 300
    val allTracks = mutableListOf<Track>()
    val seenHashes = mutableSetOf<String>()

    for (page in 1..40) {
        val remaining = limit - allTracks.size
        if (remaining <= 0) break
        val reqSize = minOf(pageSize, remaining)
        val url = base.newBuilder()
            .addQueryParameter("plat", "0")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pagesize", reqSize.toString())
            .addQueryParameter("version", "9108")
            .addQueryParameter("specialid", playlist.remoteId)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .build()

        val data = fetchJsonObject(req)?.obj("data") ?: break
        val list = data.arr("info") ?: break
        if (list.isEmpty()) break

        for (el in list) {
            val item = el as? JsonObject ?: continue
            val hash = item.str("hash")?.takeIf { it.isNotEmpty() } ?: continue
            if (!seenHashes.add(hash)) continue
            val filename = decodeHtmlEntities(item.str("filename").orEmpty())
            if (filename.isEmpty()) continue

            val sepIdx = filename.indexOf(" - ")
            val (artist, title) = if (sepIdx >= 0) {
                val a = filename.substring(0, sepIdx).trim().ifEmpty { "未知艺人" }
                val t = filename.substring(sepIdx + 3).trim().ifEmpty { filename }
                a to t
            } else {
                "未知艺人" to filename
            }

            val album = decodeHtmlEntities(item.str("remark").orEmpty()).ifEmpty { "酷狗音乐" }
            val duration = item.doubleVal("duration") ?: 0.0
            val coverUrl = item.obj("trans_param")?.str("union_cover")
                ?.takeIf { it.isNotEmpty() }
                ?.let(::normalizeKugouImageUrl)

            val extra = buildMap {
                put("hash", hash)
                item.str("album_id")?.takeIf { it.isNotEmpty() }?.let { put("albumId", it) }
                item.str("sqhash")?.takeIf { it.isNotEmpty() }?.let { put("sqhash", it) }
            }

            allTracks.add(
                Track(
                    id = "remote:kg:$hash",
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = duration,
                    sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                    sourceKey = "kg",
                    remoteId = hash,
                    artworkUrl = coverUrl,
                    availableQualities = emptyList(),
                    extraMetadata = extra,
                ),
            )
        }

        val totalCount = data.intVal("total") ?: 0
        if (list.size < reqSize || (totalCount > 0 && allTracks.size >= totalCount)) break
    }

    var updated = playlist
    if (updated.title.isEmpty() || updated.coverUrl == null) {
        endpoints.kgPlaylistInfo.format(Locale.US, playlist.remoteId).toHttpUrlOrNull()?.let { infoUrl ->
            val infoReq = Request.Builder()
                .url(infoUrl)
                .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
                .build()
            fetchJsonObject(infoReq)?.obj("data")?.let { infoData ->
                infoData.str("specialname")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
                infoData.str("imgurl")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(coverUrl = normalizeKugouImageUrl(it)) }
                (infoData.str("nickname") ?: infoData.str("username"))?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
                infoData.str("intro")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(descriptionText = decodeHtmlEntities(it)) }
            }
        }
    }

    return RemotePlaylistDetail(updated.copy(trackCount = allTracks.size), allTracks)
}

// MARK: - Migu Music (mg)

private suspend fun LxPlatformCatalogProvider.fetchMiguPlaylists(
    type: Int,
    page: Int,
    limit: Int,
): RemotePlaylistPage {
    val base = endpoints.mgPlaylists.toHttpUrlOrNull()
        ?: return RemotePlaylistPage(emptyList(), page, false, "mg")
    val url = base.newBuilder()
        .addQueryParameter("count", limit.toString())
        .addQueryParameter("start", maxOf(1, page).toString())
        .addQueryParameter("templateVersion", "5")
        .addQueryParameter("type", type.toString())
        .build()

    val req = Request.Builder()
        .url(url)
        .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
        .header("Referer", "https://music.migu.cn/")
        .build()

    val data = fetchJsonObject(req)?.obj("data") ?: return RemotePlaylistPage(emptyList(), page, false, "mg")
    val itemList = (data.arr("contentItemList")?.firstOrNull() as? JsonObject)?.arr("itemList")
        ?: return RemotePlaylistPage(emptyList(), page, false, "mg")

    val playlists = itemList.mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val pid = extractMiguPlaylistId(item.str("actionUrl").orEmpty()) ?: return@mapNotNull null
        val title = decodeHtmlEntities(item.str("title").orEmpty())
        if (title.isEmpty()) return@mapNotNull null
        val creator = decodeHtmlEntities(item.str("subTitle").orEmpty()).ifEmpty { "咪咕音乐" }
        val img = upgradeToHttps(item.str("imageUrl").orEmpty())
        val playCountText = (item.arr("barList")?.firstOrNull() as? JsonObject)?.str("title").orEmpty()

        RemotePlaylist(
            remoteId = pid,
            sourceKey = "mg",
            title = title,
            creator = creator,
            descriptionText = "",
            coverUrl = img.ifEmpty { null },
            playCountText = playCountText,
        )
    }
    val hasMore = !data.str("nextPageUrl").isNullOrEmpty() && playlists.isNotEmpty()
    return RemotePlaylistPage(playlists, page, hasMore, "mg")
}

private suspend fun LxPlatformCatalogProvider.fetchMiguPlaylistDetail(
    playlist: RemotePlaylist,
    limit: Int,
): RemotePlaylistDetail {
    val base = endpoints.mgPlaylistSongs.toHttpUrlOrNull() ?: return RemotePlaylistDetail(playlist, emptyList())
    val pageSize = 200
    val allTracks = mutableListOf<Track>()
    val seenIds = mutableSetOf<String>()

    for (page in 1..50) {
        val remaining = limit - allTracks.size
        if (remaining <= 0) break
        val reqSize = minOf(pageSize, remaining)
        val url = base.newBuilder()
            .addQueryParameter("musicListId", playlist.remoteId)
            .addQueryParameter("pageNo", page.toString())
            .addQueryParameter("pageSize", reqSize.toString())
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
            .header("Referer", "https://music.migu.cn/")
            .build()

        val root = fetchJsonObject(req) ?: break
        val list = root.arr("list") ?: break
        if (list.isEmpty()) break

        var addedThisPage = 0
        for (el in list) {
            val item = el as? JsonObject ?: continue
            val songId = item.str("songId").orEmpty()
            val contentId = item.str("contentId").orEmpty()
            val copyrightId = item.str("copyrightId").orEmpty()
            val primaryId = songId.ifEmpty { contentId.ifEmpty { copyrightId } }
            if (primaryId.isEmpty() || !seenIds.add(primaryId)) continue

            val title = decodeHtmlEntities(item.str("songName").orEmpty())
            if (title.isEmpty()) continue
            val artist = decodeHtmlEntities(item.str("singer").orEmpty()).ifEmpty { "未知艺人" }
            val album = decodeHtmlEntities(item.str("album").orEmpty()).ifEmpty { "咪咕音乐" }
            val rawImg = (item.arr("albumImgs")?.firstOrNull() as? JsonObject)?.str("img").orEmpty()
            val coverUrl = if (rawImg.isEmpty()) null else upgradeToHttps(rawImg)

            val extra = buildMap {
                put("id", primaryId)
                if (copyrightId.isNotEmpty()) put("copyrightId", copyrightId)
                if (contentId.isNotEmpty()) put("contentId", contentId)
                item.str("lrcUrl")?.takeIf { it.isNotEmpty() }?.let { put("lyricUrl", upgradeToHttps(it)) }
            }

            allTracks.add(
                Track(
                    id = "remote:mg:$primaryId",
                    title = title,
                    artist = artist,
                    album = album,
                    durationSec = 0.0,
                    sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                    sourceKey = "mg",
                    remoteId = primaryId,
                    artworkUrl = coverUrl,
                    availableQualities = emptyList(),
                    extraMetadata = extra,
                ),
            )
            addedThisPage++
        }

        val totalCount = root.intVal("totalCount") ?: 0
        if (addedThisPage == 0 || list.size < reqSize || (totalCount > 0 && allTracks.size >= totalCount)) break
    }

    var updated = playlist
    if (updated.title.isEmpty() || updated.coverUrl == null) {
        endpoints.mgPlaylistDetail.format(Locale.US, playlist.remoteId).toHttpUrlOrNull()?.let { infoUrl ->
            val infoReq = Request.Builder()
                .url(infoUrl)
                .header("User-Agent", LxPlatformCatalogProvider.BROWSER_UA)
                .header("Referer", "https://music.migu.cn/")
                .build()
            fetchJsonObject(infoReq)?.let { infoJson ->
                val infoObj = infoJson.obj("musicList") ?: infoJson
                infoObj.str("musicListName")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(title = decodeHtmlEntities(it)) }
                (infoObj.str("imgUrl") ?: infoObj.str("image"))?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(coverUrl = upgradeToHttps(it)) }
                infoObj.str("userName")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(creator = decodeHtmlEntities(it)) }
                infoObj.str("summary")?.takeIf { it.isNotEmpty() }
                    ?.let { updated = updated.copy(descriptionText = decodeHtmlEntities(it)) }
            }
        }
    }

    return RemotePlaylistDetail(updated.copy(trackCount = allTracks.size), allTracks)
}

private val MIGU_ID_REGEX = Regex("""id=(\d+)""")
private val BR_TAG_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

private fun extractMiguPlaylistId(actionUrl: String): String? =
    MIGU_ID_REGEX.find(actionUrl)?.groupValues?.getOrNull(1)

private fun stripHtmlTags(text: String): String = text
    .replace(BR_TAG_REGEX, "\n")
    .replace(HTML_TAG_REGEX, "")
    .trim()
