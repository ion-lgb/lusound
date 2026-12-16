package app.lusound.plugins

import app.lusound.core.model.LyricPayload
import app.lusound.core.model.SearchResultPage
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import com.github.houbb.opencc4j.util.ZhConverterUtil
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class LxCatalogEndpoints(
    val wySearch: String = "https://music.163.com/api/cloudsearch/pc",
    val wyLyricPrimary: String = "https://music.163.com/api/song/lyric?os=pc&id=%s&lv=-1&kv=-1&tv=-1",
    val wyLyricFallback: String = "https://interface.music.163.com/api/song/lyric?id=%s&lv=1&tv=1&rv=1",
    val wyPlaylists: String = "https://music.163.com/api/playlist/list",
    val wyPlaylistDetail: String = "https://music.163.com/api/v6/playlist/detail?id=%s&n=%d",
    val wySongDetail: String = "https://music.163.com/api/v3/song/detail",
    val kwSearch: String = "https://search.kuwo.cn/r.s",
    val kwCover: String = "https://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic&pictype=500&size=500&rid=%s",
    val kwLyric: String = "https://www.kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=%s",
    val kwPlaylists: String = "https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList",
    val kwPlaylistDetail: String = "https://nplserver.kuwo.cn/pl.svc",
    val kgSearch: String = "http://mobilecdn.kugou.com/api/v3/search/song",
    val kgCover: String = "http://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=%s",
    val kgLyricSearch: String = "https://lyrics.kugou.com/search",
    val kgLyricDownload: String = "https://lyrics.kugou.com/download",
    val kgPlaylists: String = "http://mobilecdn.kugou.com/api/v3/category/special",
    val kgPlaylistDetail: String = "http://mobilecdn.kugou.com/api/v3/special/song",
    val kgPlaylistInfo: String = "http://mobilecdn.kugou.com/api/v3/special/info?specialid=%s",
    val mgSearch: String = "https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/search_all.do",
    val mgPlaylists: String = "https://app.c.nf.migu.cn/MIGUM2.0/v2.0/content/getMusicData.do",
    val mgPlaylistSongs: String = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/user/queryMusicListSongs.do",
    val mgPlaylistDetail: String = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/user/queryMusicListDetail.do?musicListId=%s",
    val txSearch: String = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg",
    val txMusicu: String = "https://u.y.qq.com/cgi-bin/musicu.fcg",
    val txLyric: String = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=%s&format=json&nobase64=1",
    val txPlaylistDetailPrimary: String =
        "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&disstid=%s&format=json",
)

/**
 * Built-in public catalog metadata & lyric provider for standard LX Music platform keys
 * (`wy`, `kw`, `kg`, `tx`, `mg`), ported 1:1 from upstream Sonora `LXPlatformCatalogProvider`.
 * Only retrieves public track metadata, covers, playlists, and lyrics; playable stream URLs
 * remain strictly resolved on demand by user-enabled LX custom source plugins.
 */
class LxPlatformCatalogProvider(
    baseHttpClient: OkHttpClient = OkHttpClient(),
    internal val endpoints: LxCatalogEndpoints = LxCatalogEndpoints(),
) {
    internal val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    internal val json: Json = Json { ignoreUnknownKeys = true }

    suspend fun search(
        query: String,
        platforms: List<String> = LxPlatformInfo.searchablePlatformKeys,
        page: Int = 1,
        limit: Int = 25,
    ): List<SearchResultPage> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val targetPlatforms = platforms
            .map { it.lowercase(Locale.US) }
            .distinct()
            .filter { it in LxPlatformInfo.searchablePlatformKeys }
        if (targetPlatforms.isEmpty()) return emptyList()

        val pages = coroutineScope {
            targetPlatforms.map { platform ->
                async { searchPlatform(platform, trimmed, page, limit) }
            }.awaitAll().filterNotNull().filter { it.tracks.isNotEmpty() }
        }

        val order = targetPlatforms.withIndex().associate { it.value to it.index }
        return pages.sortedBy { pageItem ->
            val key = pageItem.tracks.firstOrNull()?.sourceKey.orEmpty()
            order[key] ?: Int.MAX_VALUE
        }
    }

    suspend fun searchPlatform(
        platform: String,
        query: String,
        page: Int = 1,
        limit: Int = 25,
    ): SearchResultPage? = when (platform.lowercase(Locale.US)) {
        "wy" -> searchNetEase(query, page, limit)
        "kw" -> searchKuwo(query, page, limit)
        "kg" -> searchKugou(query, page, limit)
        "mg" -> searchMigu(query, page, limit)
        "tx" -> searchQQ(query, limit)
        else -> null
    }

    /**
     * Resolves lyrics from the track's own platform first, then falls back to cross-platform
     * synced lyrics by title + artist (with OpenCC Simplified Chinese normalization).
     */
    suspend fun fetchLyric(track: Track): LyricPayload? {
        if (!track.isRemote) return null
        val platform = track.sourceKey.lowercase(Locale.US)
        val primary = when (platform) {
            "wy" -> fetchNetEaseLyric(track.remoteId ?: track.id)
            "tx" -> fetchQqLyric(track.extraMetadata["songmid"] ?: track.remoteId ?: track.id)
            "kw" -> fetchKuwoLyric(track.remoteId ?: track.id)
            "kg" -> fetchKugouLyric(
                title = track.title,
                artist = track.artist,
                hash = track.extraMetadata["hash"] ?: track.remoteId ?: track.id,
                durationSeconds = track.durationSec,
            )
            "mg" -> track.extraMetadata["lyricUrl"]?.let { fetchDirectLyric(it, "咪咕音乐") }
            else -> null
        }

        if (primary != null && primary.lrc.trim().isNotEmpty()) {
            return primary
        }
        return fetchCrossPlatformFallbackLyric(track, excluding = platform)
    }

    suspend fun fetchCrossPlatformFallbackLyric(
        track: Track,
        excluding: String = "",
    ): LyricPayload? {
        val originPlatform = excluding.lowercase(Locale.US)
        val cleanTitle = stripBracketSuffixes(track.title)
        if (cleanTitle.isEmpty()) return null

        val simplifiedTitle = ZhConverterUtil.toSimple(cleanTitle)
        val simplifiedArtist = ZhConverterUtil.toSimple(track.artist)
        val queries = linkedSetOf(
            "$cleanTitle ${track.artist}".trim(),
            cleanTitle,
            "$simplifiedTitle $simplifiedArtist".trim(),
            simplifiedTitle,
        ).filter { it.isNotEmpty() }

        for (query in queries) {
            if (originPlatform != "kw") {
                val page = searchKuwo(query, page = 1, limit = 3)
                if (page != null) {
                    for (candidate in page.tracks) {
                        val rid = candidate.remoteId ?: continue
                        val payload = fetchKuwoLyric(rid)
                        if (payload != null && payload.lrc.isNotEmpty()) {
                            return payload.copy(sourceLabel = "酷我歌词匹配")
                        }
                    }
                }
            }

            if (originPlatform != "kg") {
                val page = searchKugou(query, page = 1, limit = 3)
                if (page != null) {
                    for (candidate in page.tracks) {
                        val hash = candidate.remoteId ?: continue
                        val payload = fetchKugouLyric(
                            title = candidate.title,
                            artist = candidate.artist,
                            hash = hash,
                            durationSeconds = candidate.durationSec,
                            sourceLabel = "酷狗歌词匹配",
                        )
                        if (payload != null && payload.lrc.isNotEmpty()) {
                            return payload
                        }
                    }
                }
            }

            if (originPlatform != "wy") {
                val page = searchNetEase(query, page = 1, limit = 3)
                if (page != null) {
                    for (candidate in page.tracks) {
                        val songId = candidate.remoteId ?: continue
                        val payload = fetchNetEaseLyric(songId)
                        if (payload != null && payload.lrc.isNotEmpty()) {
                            return payload.copy(sourceLabel = "网易云歌词匹配")
                        }
                    }
                }
            }
        }
        return null
    }

    suspend fun fetchCoverUrl(track: Track): String? {
        if (!track.isRemote) return null
        return when (track.sourceKey.lowercase(Locale.US)) {
            "kw" -> {
                val rid = track.remoteId ?: track.extraMetadata["songmid"] ?: return null
                if (rid.isEmpty()) null else fetchKuwoCoverUrl(rid)
            }
            "kg" -> {
                val hash = track.extraMetadata["hash"] ?: track.remoteId ?: return null
                if (hash.isEmpty()) null else fetchKugouCoverUrl(hash)
            }
            "tx" -> {
                val mid = track.extraMetadata["songmid"] ?: track.remoteId ?: return null
                if (mid.isEmpty()) null else fetchQqSongDetail(mid)?.coverUrl
            }
            else -> null
        }
    }

    // MARK: - NetEase Cloud Music (wy)

    private suspend fun searchNetEase(query: String, page: Int, limit: Int): SearchResultPage? {
        val url = endpoints.wySearch.toHttpUrlOrNull() ?: return null
        val body = FormBody.Builder(Charsets.UTF_8)
            .add("s", query)
            .add("type", "1")
            .add("limit", limit.toString())
            .add("offset", maxOf(0, (page - 1) * limit).toString())
            .build()

        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://music.163.com/")
            .build()

        val root = fetchJsonObject(req) ?: return null
        val result = root.obj("result") ?: return null
        val songs = result.arr("songs") ?: return null

        val total = result.intVal("songCount") ?: songs.size
        val tracks = songs.mapNotNull { (it as? JsonObject)?.let(::parseNetEaseTrack) }
        return SearchResultPage(
            tracks = tracks,
            page = page,
            totalCount = total,
            hasMore = page * limit < total,
            sourceName = LxPlatformInfo.displayName("wy"),
        )
    }

    internal fun parseNetEaseTrack(item: JsonObject): Track? {
        val songId = item.str("id") ?: return null
        val title = decodeHtmlEntities(item.str("name").orEmpty())
        if (title.isEmpty()) return null

        val artists = (item.arr("ar") ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
            .joinToString(" / ")
        val albumDict = item.obj("al")
        val albumName = decodeHtmlEntities(albumDict?.str("name").orEmpty()).ifEmpty { "未知专辑" }
        var picUrl = upgradeToHttps(albumDict?.str("picUrl").orEmpty())
        if (picUrl.isNotEmpty() && "?" !in picUrl) {
            picUrl += "?param=400y400"
        }
        val dtMs = item.doubleVal("dt") ?: 0.0

        return Track(
            id = "remote:wy:$songId",
            title = title,
            artist = artists.ifEmpty { "未知艺人" },
            album = albumName,
            durationSec = dtMs / 1000.0,
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "wy",
            remoteId = songId,
            artworkUrl = picUrl.ifEmpty { null },
            availableQualities = emptyList(),
        )
    }

    private suspend fun fetchNetEaseLyric(songId: String): LyricPayload? {
        val urls = listOf(
            endpoints.wyLyricPrimary.format(Locale.US, songId),
            endpoints.wyLyricFallback.format(Locale.US, songId),
        )
        for (rawUrl in urls) {
            val url = rawUrl.toHttpUrlOrNull() ?: continue
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header("Referer", "https://music.163.com/")
                .build()
            val root = fetchJsonObject(req) ?: continue
            val primaryLrc = root.obj("lrc")?.str("lyric")?.trim().orEmpty()
            val kLrc = root.obj("klyric")?.str("lyric")?.trim().orEmpty()
            val lrc = primaryLrc.ifEmpty { kLrc }
            if (lrc.isEmpty()) continue

            val tlyric = root.obj("tlyric")?.str("lyric")?.takeIf { it.isNotEmpty() }
            val rlyric = root.obj("romalrc")?.str("lyric")?.takeIf { it.isNotEmpty() }
            return LyricPayload(
                lrc = lrc,
                tlyric = tlyric,
                rlyric = rlyric,
                sourceLabel = "网易云音乐",
            )
        }
        return null
    }

    // MARK: - Kuwo Music (kw)

    private suspend fun searchKuwo(query: String, page: Int, limit: Int): SearchResultPage? {
        val base = endpoints.kwSearch.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("client", "kt")
            .addQueryParameter("all", query)
            .addQueryParameter("pn", maxOf(0, page - 1).toString())
            .addQueryParameter("rn", limit.toString())
            .addQueryParameter("uid", "794762570")
            .addQueryParameter("ver", "kwplayer_ar_9.2.2.1")
            .addQueryParameter("vipver", "1")
            .addQueryParameter("show_copyright_off", "1")
            .addQueryParameter("newver", "1")
            .addQueryParameter("ft", "music")
            .addQueryParameter("cluster", "0")
            .addQueryParameter("strategy", "2012")
            .addQueryParameter("encoding", "utf8")
            .addQueryParameter("rformat", "json")
            .addQueryParameter("vermerge", "1")
            .addQueryParameter("mobi", "1")
            .addQueryParameter("issubtitle", "1")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()

        val root = fetchJsonObject(req) ?: return null
        val abslist = root.arr("abslist") ?: return null
        val total = root.intVal("TOTAL") ?: abslist.size

        val tracks = abslist.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val rid = item.str("MUSICRID").orEmpty().replace("MUSIC_", "")
            if (rid.isEmpty()) return@mapNotNull null
            val title = decodeHtmlEntities(item.str("SONGNAME").orEmpty())
            if (title.isEmpty()) return@mapNotNull null

            val artist = decodeHtmlEntities(item.str("ARTIST").orEmpty().ifEmpty { "未知艺人" })
                .replace("&", " / ")
            val album = decodeHtmlEntities(item.str("ALBUM").orEmpty()).ifEmpty { "未知专辑" }
            val duration = item.doubleVal("DURATION") ?: 0.0
            val picUrl = buildKuwoCoverUrl(item)

            Track(
                id = "remote:kw:$rid",
                title = title,
                artist = artist,
                album = album,
                durationSec = duration,
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "kw",
                remoteId = rid,
                artworkUrl = picUrl,
                availableQualities = emptyList(),
                extraMetadata = mapOf("songmid" to rid),
            )
        }

        return SearchResultPage(
            tracks = tracks,
            page = page,
            totalCount = total,
            hasMore = page * limit < total,
            sourceName = LxPlatformInfo.displayName("kw"),
        )
    }

    private fun buildKuwoCoverUrl(item: JsonObject): String? {
        val short = item.str("web_albumpic_short")?.trim().orEmpty()
        if (short.isNotEmpty()) {
            if (short.startsWith("http://") || short.startsWith("https://")) {
                return upgradeToHttps(short)
            }
            return "https://img2.kuwo.cn/star/albumcover/${replaceKuwoSizePrefix(short, "500")}"
        }
        val artistShort = item.str("web_artistpic_short")?.trim().orEmpty()
        if (artistShort.isNotEmpty()) {
            if (artistShort.startsWith("http://") || artistShort.startsWith("https://")) {
                return upgradeToHttps(artistShort)
            }
            return "https://img1.kuwo.cn/star/starheads/${replaceKuwoSizePrefix(artistShort, "500")}"
        }
        val mvPic = item.str("hts_MVPIC")?.trim().orEmpty()
        return if (mvPic.isNotEmpty()) upgradeToHttps(mvPic) else null
    }

    private fun replaceKuwoSizePrefix(path: String, targetSize: String): String {
        for (prefix in listOf("120/", "70/", "150/", "240/", "300/")) {
            if (path.startsWith(prefix)) {
                return "$targetSize/${path.removePrefix(prefix)}"
            }
        }
        return path
    }

    private suspend fun fetchKuwoCoverUrl(rid: String): String? = withContext(Dispatchers.IO) {
        val url = endpoints.kwCover.format(Locale.US, rid).toHttpUrlOrNull() ?: return@withContext null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = readBoundedText(resp, MAX_CATALOG_BODY_BYTES).trim()
                if (!raw.startsWith("http://") && !raw.startsWith("https://")) return@use null
                val normalized = raw
                    .replace("http://img1.kwcdn.kuwo.cn/", "https://img2.kuwo.cn/")
                    .replace("https://img1.kwcdn.kuwo.cn/", "https://img2.kuwo.cn/")
                upgradeToHttps(normalized)
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun fetchKuwoLyric(rid: String): LyricPayload? {
        val url = endpoints.kwLyric.format(Locale.US, rid).toHttpUrlOrNull() ?: return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://www.kuwo.cn/")
            .build()

        val root = fetchJsonObject(req) ?: return null
        val lrcList = root.obj("data")?.arr("lrclist") ?: return null
        if (lrcList.isEmpty()) return null

        val lines = lrcList.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val line = obj.str("lineLyric")?.trim().orEmpty()
            if (line.isEmpty()) return@mapNotNull null
            val sec = obj.doubleVal("time") ?: return@mapNotNull null
            val mins = sec.toInt() / 60
            val rem = sec - mins * 60.0
            String.format(Locale.US, "[%02d:%05.2f]%s", mins, rem, line)
        }
        val formatted = lines.joinToString("\n")
        return if (formatted.isNotEmpty()) LyricPayload(lrc = formatted, sourceLabel = "酷我音乐") else null
    }

    // MARK: - Kugou Music (kg)

    private suspend fun searchKugou(query: String, page: Int, limit: Int): SearchResultPage? {
        val base = endpoints.kgSearch.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("keyword", query)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pagesize", limit.toString())
            .addQueryParameter("showtype", "1")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()

        val root = fetchJsonObject(req) ?: return null
        val data = root.obj("data") ?: return null
        val list = data.arr("info") ?: return null
        val total = data.intVal("total") ?: list.size

        val tracks = list.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val hash = item.str("hash")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = decodeHtmlEntities(item.str("songname").orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            val artist = decodeHtmlEntities(item.str("singername").orEmpty().ifEmpty { "未知艺人" })
            val album = decodeHtmlEntities(item.str("album_name").orEmpty()).ifEmpty { "未知专辑" }
            val duration = item.doubleVal("duration") ?: 0.0

            val extra = buildMap {
                put("hash", hash)
                item.str("album_id")?.takeIf { it.isNotEmpty() }?.let { put("albumId", it) }
                item.str("sqhash")?.takeIf { it.isNotEmpty() }?.let { put("sqhash", it) }
            }
            val picUrl = extractKugouCoverUrl(item)

            Track(
                id = "remote:kg:$hash",
                title = title,
                artist = artist,
                album = album,
                durationSec = duration,
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "kg",
                remoteId = hash,
                artworkUrl = picUrl,
                availableQualities = emptyList(),
                extraMetadata = extra,
            )
        }

        return SearchResultPage(
            tracks = tracks,
            page = page,
            totalCount = total,
            hasMore = page * limit < total,
            sourceName = LxPlatformInfo.displayName("kg"),
        )
    }

    private fun extractKugouCoverUrl(item: JsonObject): String? {
        val unionCover = item.obj("trans_param")?.str("union_cover").orEmpty()
        if (unionCover.isNotEmpty()) return normalizeKugouImageUrl(unionCover)
        val sizable = item.str("album_sizable_cover").orEmpty()
        if (sizable.isNotEmpty()) return normalizeKugouImageUrl(sizable)
        val img = item.str("img").orEmpty()
        return if (img.isNotEmpty()) normalizeKugouImageUrl(img) else null
    }

    internal fun normalizeKugouImageUrl(raw: String): String =
        upgradeToHttps(raw.replace("{size}", "400"))

    private suspend fun fetchKugouCoverUrl(hash: String): String? {
        val url = endpoints.kgCover.format(Locale.US, hash).toHttpUrlOrNull() ?: return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .build()
        val root = fetchJsonObject(req) ?: return null
        for (key in listOf("album_img", "imgUrl")) {
            val raw = root.str(key).orEmpty()
            if (raw.isNotEmpty()) return normalizeKugouImageUrl(raw)
        }
        val authors = root.arr("authors") ?: return null
        val avatar = (authors.firstOrNull() as? JsonObject)?.str("avatar").orEmpty()
        return if (avatar.isNotEmpty()) normalizeKugouImageUrl(avatar) else null
    }

    private suspend fun fetchKugouLyric(
        title: String,
        artist: String,
        hash: String,
        durationSeconds: Double,
        sourceLabel: String = "酷狗音乐",
    ): LyricPayload? {
        val searchBase = endpoints.kgLyricSearch.toHttpUrlOrNull() ?: return null
        val keyword = if (artist.isEmpty()) title else "$artist - $title"
        val durationMs = maxOf(0, (durationSeconds * 1000.0).toInt())
        val searchUrlBuilder = searchBase.newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("man", "yes")
            .addQueryParameter("client", "pc")
            .addQueryParameter("keyword", keyword)
            .addQueryParameter("hash", hash)
        if (durationMs > 0) {
            searchUrlBuilder.addQueryParameter("duration", durationMs.toString())
        }
        val searchReq = Request.Builder()
            .url(searchUrlBuilder.build())
            .header("User-Agent", BROWSER_UA)
            .build()

        val searchJson = fetchJsonObject(searchReq) ?: return null
        val first = searchJson.arr("candidates")?.firstOrNull() as? JsonObject ?: return null
        val id = first.str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val accesskey = first.str("accesskey")?.takeIf { it.isNotEmpty() } ?: return null

        val dlBase = endpoints.kgLyricDownload.toHttpUrlOrNull() ?: return null
        val dlUrl = dlBase.newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("client", "pc")
            .addQueryParameter("id", id)
            .addQueryParameter("accesskey", accesskey)
            .addQueryParameter("fmt", "lrc")
            .addQueryParameter("charset", "utf8")
            .build()
        val dlReq = Request.Builder()
            .url(dlUrl)
            .header("User-Agent", BROWSER_UA)
            .build()

        val dlJson = fetchJsonObject(dlReq) ?: return null
        val contentB64 = dlJson.str("content")?.takeIf { it.isNotEmpty() } ?: return null
        val decoded = try {
            Base64.getMimeDecoder().decode(contentB64.trim())
        } catch (_: IllegalArgumentException) {
            return null
        }
        var text = decoded.toString(Charsets.UTF_8)
        if (text.startsWith("\uFEFF")) {
            text = text.removePrefix("\uFEFF")
        }
        val cleaned = text.trim()
        return if (cleaned.isNotEmpty()) LyricPayload(lrc = cleaned, sourceLabel = sourceLabel) else null
    }

    // MARK: - Migu Music (mg)

    private suspend fun searchMigu(query: String, page: Int, limit: Int): SearchResultPage? {
        val base = endpoints.mgSearch.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("text", query)
            .addQueryParameter("pageNo", page.toString())
            .addQueryParameter("pageSize", limit.toString())
            .addQueryParameter("searchSwitch", """{"song":1}""")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://music.migu.cn/")
            .build()

        val root = fetchJsonObject(req) ?: return null
        val songData = root.obj("songResultData") ?: return null
        val results = songData.arr("result") ?: return null
        val total = songData.intVal("totalCount") ?: results.size

        val tracks = results.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val id = item.str("id").orEmpty()
            val contentId = item.str("contentId").orEmpty()
            val copyrightId = item.str("copyrightId").orEmpty()
            val primaryId = id.ifEmpty { contentId.ifEmpty { copyrightId } }
            if (primaryId.isEmpty()) return@mapNotNull null

            val title = decodeHtmlEntities(item.str("name").orEmpty())
            if (title.isEmpty()) return@mapNotNull null

            val singers = (item.arr("singers") ?: JsonArray(emptyList()))
                .mapNotNull { (it as? JsonObject)?.str("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString(" / ")
            val album = decodeHtmlEntities(
                ((item.arr("albums")?.firstOrNull() as? JsonObject)?.str("name")).orEmpty(),
            ).ifEmpty { "未知专辑" }
            val imgItems = item.arr("imgItems") ?: JsonArray(emptyList())
            val rawImg = (imgItems.lastOrNull() as? JsonObject)?.str("img")
                ?: (imgItems.firstOrNull() as? JsonObject)?.str("img")
            val imgUrl = rawImg?.takeIf { it.isNotEmpty() }?.let(::upgradeToHttps)

            val extra = buildMap {
                put("id", primaryId)
                if (copyrightId.isNotEmpty()) put("copyrightId", copyrightId)
                if (contentId.isNotEmpty()) put("contentId", contentId)
                item.str("lyricUrl")?.takeIf { it.isNotEmpty() }?.let { put("lyricUrl", upgradeToHttps(it)) }
            }

            Track(
                id = "remote:mg:$primaryId",
                title = title,
                artist = singers.ifEmpty { "未知艺人" },
                album = album,
                durationSec = 0.0,
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "mg",
                remoteId = primaryId,
                artworkUrl = imgUrl,
                availableQualities = emptyList(),
                extraMetadata = extra,
            )
        }

        return SearchResultPage(
            tracks = tracks,
            page = page,
            totalCount = total,
            hasMore = page * limit < total,
            sourceName = LxPlatformInfo.displayName("mg"),
        )
    }

    // MARK: - QQ Music (tx)

    private data class QqSongDetail(
        val albumName: String,
        val durationSec: Double,
        val coverUrl: String?,
    )

    private suspend fun searchQQ(query: String, limit: Int): SearchResultPage? {
        val base = endpoints.txSearch.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("is_xml", "0")
            .addQueryParameter("key", query)
            .addQueryParameter("g_tk", "5381")
            .addQueryParameter("loginUin", "0")
            .addQueryParameter("hostUin", "0")
            .addQueryParameter("format", "json")
            .addQueryParameter("inCharset", "utf8")
            .addQueryParameter("outCharset", "utf-8")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://y.qq.com/")
            .build()

        val root = fetchJsonObject(req) ?: return null
        val items = root.obj("data")?.obj("song")?.arr("itemlist") ?: return null
        val baseTracks = items.take(limit).mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val mid = item.str("mid")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = decodeHtmlEntities(item.str("name").orEmpty())
            if (title.isEmpty()) return@mapNotNull null
            val singer = decodeHtmlEntities(item.str("singer").orEmpty()).ifEmpty { "未知艺人" }
            val numericId = item.str("id").orEmpty()
            Track(
                id = "remote:tx:$mid",
                title = title,
                artist = singer,
                album = "QQ 音乐",
                durationSec = 0.0,
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "tx",
                remoteId = mid,
                availableQualities = emptyList(),
                extraMetadata = mapOf("songmid" to mid, "numericId" to numericId),
            )
        }

        val enriched = coroutineScope {
            baseTracks.mapIndexed { index, track ->
                async {
                    val mid = track.remoteId ?: return@async track
                    val detail = fetchQqSongDetail(mid) ?: return@async track
                    track.copy(
                        album = detail.albumName.ifEmpty { track.album },
                        durationSec = if (detail.durationSec > 0.0) detail.durationSec else track.durationSec,
                        artworkUrl = detail.coverUrl ?: track.artworkUrl,
                    )
                }
            }.awaitAll()
        }

        return SearchResultPage(
            tracks = enriched,
            page = 1,
            totalCount = enriched.size,
            hasMore = false,
            sourceName = LxPlatformInfo.displayName("tx"),
        )
    }

    private suspend fun fetchQqSongDetail(songMid: String): QqSongDetail? {
        val url = endpoints.txMusicu.toHttpUrlOrNull() ?: return null
        val payload = buildJsonObject {
            put(
                "songinfo",
                buildJsonObject {
                    put("method", "get_song_detail_yqq")
                    put("module", "music.pf_song_detail_svr")
                    put("param", buildJsonObject { put("song_mid", songMid) })
                },
            )
        }
        val req = Request.Builder()
            .url(url)
            .post(json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://y.qq.com/")
            .build()

        val root = fetchJsonObject(req) ?: return null
        val trackInfo = root.obj("songinfo")?.obj("data")?.obj("track_info") ?: return null
        val albumDict = trackInfo.obj("album")
        val albumName = decodeHtmlEntities(albumDict?.str("name").orEmpty())
        val albumMid = albumDict?.str("mid").orEmpty()
        val interval = trackInfo.doubleVal("interval") ?: 0.0
        val coverUrl = if (albumMid.isEmpty()) {
            null
        } else {
            "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
        }
        return QqSongDetail(albumName = albumName, durationSec = interval, coverUrl = coverUrl)
    }

    private suspend fun fetchQqLyric(songMid: String): LyricPayload? {
        val url = endpoints.txLyric.format(Locale.US, songMid).toHttpUrlOrNull() ?: return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://y.qq.com/")
            .build()
        val root = fetchJsonObject(req) ?: return null
        val rawLrc = root.str("lyric")?.takeIf { it.isNotEmpty() } ?: return null
        val lrc = decodeHtmlEntities(rawLrc)
        val trans = root.str("trans")?.takeIf { it.isNotEmpty() }?.let(::decodeHtmlEntities)
        return LyricPayload(lrc = lrc, tlyric = trans, sourceLabel = "QQ 音乐")
    }

    private suspend fun fetchDirectLyric(urlString: String, sourceLabel: String): LyricPayload? =
        withContext(Dispatchers.IO) {
            val url = upgradeToHttps(urlString).toHttpUrlOrNull() ?: return@withContext null
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .build()
            try {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val text = readBoundedText(resp, MAX_CATALOG_BODY_BYTES).trim()
                    if (text.isEmpty()) null else LyricPayload(lrc = text, sourceLabel = sourceLabel)
                }
            } catch (_: IOException) {
                null
            }
        }

    // MARK: - Shared HTTP & Normalization Helpers

    internal suspend fun fetchJsonObject(request: Request): JsonObject? {
        for (attempt in 0..1) {
            val shouldRetry = withContext(Dispatchers.IO) {
                try {
                    httpClient.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            return@withContext attempt == 0 && (resp.code >= 500 || resp.code == 429)
                        }
                        val bodyText = readBoundedText(resp, MAX_CATALOG_BODY_BYTES)
                        val parsed = runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
                        return@withContext parsed
                    }
                } catch (_: IOException) {
                    if (attempt == 0) return@withContext true
                    return@withContext null
                } catch (_: SerializationException) {
                    return@withContext null
                }
            }
            if (shouldRetry is JsonObject) return shouldRetry
            if (shouldRetry == null || shouldRetry == false) return null
            delay(300L)
        }
        return null
    }

    internal fun readBoundedText(response: okhttp3.Response, maxBytes: Int): String {
        val stream = response.body.byteStream()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("Catalog response exceeded $maxBytes bytes")
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    internal fun upgradeToHttps(raw: String): String =
        if (raw.startsWith("http://", ignoreCase = true)) "https://${raw.drop(7)}" else raw

    internal fun stripBracketSuffixes(title: String): String {
        val trimmed = title.trim()
        val match = BRACKET_SUFFIX_REGEX.find(trimmed) ?: return trimmed
        val stripped = trimmed.substring(0, match.range.first).trim()
        return stripped.ifEmpty { trimmed }
    }

    internal fun decodeHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&nbsp;", " ")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    companion object {
        internal const val BROWSER_UA: String =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_CATALOG_BODY_BYTES = 8 * 1024 * 1024
        private val BRACKET_SUFFIX_REGEX = Regex("""\s*[(\（\[【].*$""")
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.str(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.content
}

internal fun JsonObject.intVal(key: String): Int? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.intOrNull ?: prim.content.toIntOrNull()
}

internal fun JsonObject.longVal(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.longOrNull ?: prim.content.toLongOrNull()
}

internal fun JsonObject.doubleVal(key: String): Double? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.doubleOrNull ?: prim.content.toDoubleOrNull()
}

internal fun JsonObject.boolVal(key: String): Boolean? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    return prim.booleanOrNull
}
