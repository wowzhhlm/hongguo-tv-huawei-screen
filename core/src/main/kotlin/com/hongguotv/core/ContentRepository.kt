// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

// 内容数据访问入口：封装搜索、详情与播放信息请求；界面层通过此处获取内容数据。

import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 站点 CDN 在重定向时下发 ttwid 并拦截无 Cookie 的后续请求，内存 Cookie 罐使其自动流转。 */
class MemoryCookies : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    // RFC 语义：同名 + 同域 + 同路径的新 Cookie 替换旧值，而不是叠加。
    private fun List<Cookie>.replacedBy(cookies: List<Cookie>) =
        filter { kept ->
                cookies.none {
                    it.name == kept.name && it.domain == kept.domain && it.path == kept.path
                }
            }
            .toMutableList()
            .also { it += cookies }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        store.compute(url.host) { _, kept -> kept.orEmpty().replacedBy(cookies) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return store[url.host].orEmpty().filter { it.expiresAt > now }
    }
}

internal fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key, "").trim()

internal fun cleanUrl(s: String) =
    s.replace("\\/", "/")
        .replace("\\u002F", "/", ignoreCase = true)
        .replace("\\u0026", "&")
        .replace("&amp;", "&")

data class Series(
    val id: String,
    val title: String,
    val cover: String = "",
    val description: String = "",
    val badge: String = "",
    val tags: String = "",
    /**
     * 追剧（收藏）人数。取自推荐流 `video_detail.followed_cnt`，服务端未提供时为 0。
     * 0 与「确实没人收藏」在界面上不做区分，一律不展示——宁可不显示，也不编造热度。
     */
    val followers: Long = 0,
    /** 播放量。取自推荐流 `video_detail.series_play_cnt`，未提供时为 0。 */
    val plays: Long = 0,
    /** 热度分。取自详情响应 `video_data.hot_score`，未提供时为 0。 */
    val hotScore: Long = 0,
    /** 榜单热度文案（如「7860万热度」「2424.4万期待」），仅用于展示，不做数值推断。 */
    val heatText: String = "",
    /** 榜单补充指标（如「9分 · 90万收藏 · 432.4万点赞」）。 */
    val metricsText: String = "",
    /** 预约榜条目尚未上线：没有分集与详情页，不能套用播放详情链路。 */
    val reservationOnly: Boolean = false,
    /** 预约榜预计上线文案（如「预计1月15日上线」）。 */
    val expectedPublishText: String = "",
    /** 预约榜预约人数文案（如「549.8万人预约」）。 */
    val subscribeText: String = "",
    /** 视频是否为竖屏画面。推荐流取首集 `video_list[0].vertical`；未提供时按横屏处理。 */
    val vertical: Boolean = false,
) {
    /** 详情页热度摘要：只展示服务端真实提供的指标，全部缺失时返回空串。 */
    fun heatSummary(): String {
        val parts = mutableListOf<String>()
        if (followers > 0) parts += "❤ ${formatHeat(followers)} 追剧"
        if (plays > 0) parts += "★ ${formatHeat(plays)} 播放"
        if (hotScore > 0) parts += "热度 ${formatHeat(hotScore)}"
        if (parts.isEmpty() && heatText.isNotBlank()) parts += heatText
        if (metricsText.isNotBlank()) parts += metricsText
        if (reservationOnly) {
            if (subscribeText.isNotBlank()) parts += subscribeText
            if (expectedPublishText.isNotBlank()) parts += expectedPublishText
        }
        return parts.joinToString("  ·  ")
    }

    fun toJson() =
        JSONObject()
            .put("id", id)
            .put("title", title)
            .put("cover", cover)
            .put("description", description)
            .put("badge", badge)
            .put("tags", tags)
            .put("followers", followers)
            .put("plays", plays)
            .put("hotScore", hotScore)
            .put("heatText", heatText)
            .put("metricsText", metricsText)
            .put("reservationOnly", reservationOnly)
            .put("expectedPublishText", expectedPublishText)
            .put("subscribeText", subscribeText)
            .put("vertical", vertical)

    companion object {
        /** 热度数字：万级保留一位小数，千万级起取整，避免电视屏上出现「1055.2万」这类噪声。 */
        fun formatHeat(value: Long): String =
            when {
                value >= 100_000_000 -> "%.1f亿".format(value / 100_000_000.0)
                value >= 10_000_000 -> "%d万".format(value / 10_000)
                value >= 10_000 -> "%.1f万".format(value / 10_000.0)
                else -> value.toString()
            }

        fun fromJson(o: JSONObject) =
            Series(
                o.str("id"),
                o.str("title"),
                o.str("cover"),
                o.str("description"),
                o.str("badge"),
                o.str("tags"),
                followers = o.optLong("followers", 0),
                plays = o.optLong("plays", 0),
                hotScore = o.optLong("hotScore", 0),
                heatText = o.str("heatText"),
                metricsText = o.str("metricsText"),
                reservationOnly = o.optBoolean("reservationOnly", false),
                expectedPublishText = o.str("expectedPublishText"),
                subscribeText = o.str("subscribeText"),
                vertical = o.optBoolean("vertical", false),
            )
    }
}

data class Detail(val series: Series, val episodes: List<String>)

data class RankPosition(val rank: Int?, val heat: String, val metrics: String = "")

data class ComicRanking(
    val positions: Map<String, RankPosition>,
    val totalPages: Int,
    val updatedText: String,
)

data class TrialHint(val episodeId: String, val episodeCount: Int)

data class CatalogPage(
    val items: List<Series>,
    val hasMore: Boolean,
    val ranking: ComicRanking? = null,
    val discovery: DiscoveryInfo? = null,
    val trialHints: Map<String, TrialHint> = emptyMap(),
    /** 精确搜索无命中、由联想候选按相关度补齐的结果（界面需标明"相关推荐"）。 */
    val related: Boolean = false,
)

data class StreamInfo(val url: String, val key: ByteArray?, val quality: String, val backupUrl: String? = null)

/** One playable rendition; width/height are the coded dimensions when the API reports them. */
data class Rendition(
    val quality: Int,
    val codec: String,
    val width: Int?,
    val height: Int?,
    val url: String,
    val key: ByteArray?,
    val backupUrl: String? = null,
) {
    fun toStreamInfo() = StreamInfo(url, key, if (quality > 0) "${quality}P" else "自动", backupUrl)
}

/**
 * All playable renditions of one episode. Capability-first selection: TV boxes commonly cap AVC
 * decoders at 1920x1088 with width/height checked independently, rejecting portrait sizes.
 */
class StreamLadder(val renditions: List<Rendition>) {
    // Ascending order: a greater element is the better tier (higher quality, h264 over others).
    // maxWithOrNull picks the best tier; minWithOrNull yields the closest-below fallback.
    private val better =
        compareBy<Rendition> { it.quality }.thenBy { if (it.codec in AVC_LABELS) 1 else 0 }

    fun select(maxQuality: Int, supported: (Rendition) -> Boolean = { true }): Rendition? {
        val pool = renditions.filter(supported).ifEmpty { renditions }
        return pool.filter { it.quality in 1..maxQuality }.maxWithOrNull(better)
            ?: pool.filter { it.quality <= 0 }.maxWithOrNull(better)
            ?: pool.minWithOrNull(better)
    }

    /** select() first, then every lower or equal tier best-first for verified downgrade. */
    fun playbackOrder(
        maxQuality: Int,
        supported: (Rendition) -> Boolean = { true },
    ): List<Rendition> {
        val pick = select(maxQuality, supported) ?: return emptyList()
        val alternates =
            renditions
                .filter { it !== pick && it.quality <= pick.quality }
                .sortedWith(better.reversed())
        return listOf(pick) + alternates
    }

    companion object {
        private val AVC_LABELS = setOf("h264", "avc", "avc1", "avc3")
    }
}

class ContentHttpException(val statusCode: Int) : IOException("内容请求失败（HTTP $statusCode）")

private class PlaybackModelRejectedException(val code: Int) : IOException("播放接口暂不可用（错误码 $code）")
internal class PlaybackServiceBackoffException : IOException("播放服务繁忙，请稍后重试")

class SearchSessionExpiredException : IOException("搜索结果已过期，请从第 1 页重新搜索")

/** `detail` 仅携带路径代号、HTTP/字节数/协议与注册结果，不含地址与凭据。 */
class EmptyPlaybackResponseException(val detail: String? = null, val allPlaybackModelsEmpty: Boolean = false) :
    IOException("播放接口暂时返回空响应，请稍后重试")

class PlaybackDiagnosticException(val detail: String) : IOException("播放恢复诊断")

/** Classify empty playback responses before JSON parsing so bounded recovery can handle them. */
internal fun playbackJson(raw: String, stage: String): JSONObject {
    val text = raw.trim().removePrefix("\uFEFF").trim()
    if (text.isEmpty()) throw EmptyPlaybackResponseException("stage=$stage")
    return try { JSONObject(text) } catch (_: org.json.JSONException) {
        throw IOException(if (stage == "device-register") "播放设备初始化响应格式异常，请重试" else "播放信息响应格式异常，请重试")
    }
}

/** 连续前台空失败的恢复阈值；全路径已知为空时，还可在本轮剩余额度内提前恢复。 */
private const val IDENTITY_ROTATE_ROUNDS = 2

/** 韧性取址的设备轮换上限：本机画像 + 备用画像，有界防止无限注册。 */
internal const val BACKUP_DEVICE_ROUNDS = 3

class ContentRepository
@JvmOverloads
constructor(
    val http: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .cookieJar(MemoryCookies())
            .dns(DohDns.DEFAULT)
            .build(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val playbackSession: PlaybackDeviceSession = PlaybackDeviceSession(),
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    // 签名时钟与应用时钟同源：测试可注入，重签后的 ts/_rticket 保持在同一时间基上。
    private val signer = Signer(clock)

    // 有界恢复状态：部分采样中新会话可以恢复，但不能保证消除所有空响应。
    // prefetch/试播/正式播放可能并发，统一持锁；轮换的网络 I/O 在锁外执行。
    private val playbackIdentityLock = Any()
    private var emptyPlaybackRounds = 0
    private var emptyPlaybackRotated = false
    private var playbackFailureGeneration = 0
    private var playbackRotationResult: Boolean? = null
    private var playbackRotationAt = 0L

    // 榜单页偶发被 CDN 软拦截（空响应或挂起到超时）：收紧超时并单次重试，
    // 让整榜失败在最坏约 15 秒内暴露，而不是分钟级的全局超时。
    private val rankHttp: OkHttpClient by lazy {
        http
            .newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    private val site = "https://hongguoduanju.com"
    private val suggestionWebId = UUID.randomUUID().toString()

    private data class SearchCursor(
        val searchId: String,
        val passback: String,
        val offset: Int?,
        val updatedAt: Long,
    )

    private val searchCursors = linkedMapOf<Triple<ContentType, String, Int>, SearchCursor>()

    private data class UpcomingPlaybackModel(val entry: JSONObject, val savedAt: Long)

    private val upcomingPlaybackModels = linkedMapOf<String, UpcomingPlaybackModel>()
    private val playbackModelOwner = Any()
    private val requestedPlaybackModels = linkedSetOf<String>()

    // 构造并执行内容请求，统一检查 HTTP 状态和响应大小；仅按规则重试临时故障。
    private fun text(
        url: String,
        signed: Signer.Request? = null,
        retryTransient: Boolean = false,
        client: OkHttpClient = http,
        retryEmptyPlayback: Boolean = false,
    ): String {
        val request = signedRequest(url, signed)
        var retries = 0
        while (true) {
            try {
                return fetchOnce(request, client, refreshTicket = retryEmptyPlayback)
            } catch (e: IOException) {
                val temporary = PlayRetryPlan.temporary(e)
                val delay =
                    if (e is EmptyPlaybackResponseException) listOf(700L, 1500L).getOrNull(retries)
                    else if (retries == 0) 700L else null
                if (
                    !retryTransient ||
                        !temporary ||
                        delay == null ||
                        Thread.currentThread().isInterrupted
                )
                    throw e
                // 空响应最多三次读取；连接故障仍只重试一次，不改变搜索、榜单的原有预算。
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException("请求已取消")
                }
                retries++
            }
        }
    }

    // 构造内容请求：站点 UA 与语言头在前，签名头按序覆盖；供 text() 与播放信息重试循环共用。
    private fun signedRequest(url: String, signed: Signer.Request?): Request.Builder {
        val request =
            Request.Builder()
                .url(url)
                .header("User-Agent", VendorConstants.VIDEO_UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
        if (signed == null && request.build().url.host == "hongguoduanju.com") {
            request.header("Referer", "$site/")
            // Search rejects the abbreviated browser UA; retain the complete client UA there.
            if (request.build().url.encodedPath != "/api/search/result")
                request.header("User-Agent", "Mozilla/5.0")
        }
        signed?.headers?.forEach { (k, v) -> request.header(k, v) }
        signed?.body?.let {
            request.post(it.toRequestBody("application/json; charset=utf-8".toMediaType()))
        }
        return request
    }

    /** Sign the final query and body together, using the same registered identity in Medusa.
     * Never refresh _rticket after signing; each retry builds a new signature instead.
     */
    private fun playbackRequest(
        base: String,
        identity: PlaybackDeviceSession.Profile,
        extra: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): Request.Builder {
        // 2026-12-17：版本必须取自注册身份本身。旧实现固定 73932，
        // 与 74932 真机画像混用会被服务端判为身份自相矛盾。
        val profile = identity.values
        val signed = identity.signer(clock, profile)
            .signPlayback(base, profile + extra, body, now = clock())
        return signedRequest(signed.url, signed).apply {
            if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie)
        }
    }

    /** 单集播放协议使用真实 Gorgon/Argus/Ladon；不能混用旧 Medusa 签名或账户 Cookie。 */
    private fun singleVideoModel(id: String, identity: PlaybackDeviceSession.Profile,
        trace: PlaybackRequestTrace, client: OkHttpClient): JSONObject {
        val now = clock()
        val allowed = setOf("ac", "channel", "aid", "app_name", "version_code", "version_name",
            "device_platform", "os", "ssmix", "device_type", "device_brand", "language", "os_api",
            "os_version", "manifest_version_code", "resolution", "dpi", "update_version_code", "device_id", "iid")
        val profile = identity.values.filterKeys { it in allowed } + mapOf("_rticket" to now.toString())
        val query = Signer.encode(profile.toSortedMap())
        val payload = """{"biz_param":{"need_all_video_definition":true,"video_platform":3},"content_type":1,"video_id":"$id"}""".toByteArray()
        val request = Request.Builder()
            .url("https://${PlayRetryPlan.host(0)}/novel/player/video_model/v1/?$query")
            .header("User-Agent", identity.videoUa)
            .header("Accept", "application/json").header("Sdk-Version", "2").header("X-XS-From-Web", "0")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        PlayerSignature().headers(query, payload, identity.values.getValue("device_id"), now)
            .forEach { (key, value) -> request.header(key, value) }
        // The caller may have a catalogue cookie jar; this protocol must remain anonymous.
        val anonymous = client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
        val raw = fetchPlaybackModel(request, anonymous, trace, PlaybackRequestTrace.Stage.SINGLE)
        val root = try { JSONObject(raw) } catch (_: Exception) { throw IOException("播放信息格式异常") }
        val code = root.optInt("code", root.optInt("Code", 0))
        if (code != 0) throw PlaybackModelRejectedException(code)
        val data = root.optJSONObject("data") ?: throw IOException("播放信息为空")
        val encoded = data.opt("video_model")
        val model = when (encoded) {
            is JSONObject -> encoded
            is String -> runCatching { JSONObject(encoded) }.getOrElse {
                runCatching { JSONObject(String(decode64(encoded), Charsets.UTF_8)) }.getOrNull()
            }
            else -> data.takeIf { it.optJSONArray("video_list") != null }
        } ?: throw IOException("播放信息格式异常")
        return JSONObject().put("video_model", model)
    }

    /** 单次请求执行：HTTP 状态、响应大小与空响应判定；重试策略由调用方决定。 */
    private fun fetchOnce(
        request: Request.Builder, client: OkHttpClient, refreshTicket: Boolean,
        rejectEmptyPlayback: Boolean = refreshTicket,
        observed: ((Int, Int?, okhttp3.Protocol) -> Unit)? = null,
    ): String {
        val next =
            request.build().let { original ->
                if (refreshTicket)
                    original
                        .newBuilder()
                        .url(
                            original.url
                                .newBuilder()
                                .setQueryParameter("_rticket", clock().toString())
                                .build()
                        )
                        .build()
                else original
            }
        return RequestScope.execute(client.newCall(next)) { response ->
            if (!response.isSuccessful) {
                observed?.invoke(response.code, null, response.protocol)
                throw ContentHttpException(response.code)
            }
            val body = response.body ?: throw IOException("内容响应为空")
            if (body.contentLength() > 16 * 1024 * 1024) throw IOException("内容响应过大")
            val input = body.byteStream()
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (out.size() <= 16 * 1024 * 1024) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            val bytes = out.toByteArray()
            if (bytes.size > 16 * 1024 * 1024) throw IOException("内容响应过大")
            observed?.invoke(response.code, bytes.size, response.protocol)
            val content = String(bytes, Charsets.UTF_8)
            if (rejectEmptyPlayback && content.isBlank()) {
                if (!response.header("Retry-After").isNullOrBlank()) throw PlaybackServiceBackoffException()
                throw EmptyPlaybackResponseException()
            }
            content
        }
    }

    private fun fetchPlaybackModel(
        request: Request.Builder,
        client: OkHttpClient,
        trace: PlaybackRequestTrace,
        stage: PlaybackRequestTrace.Stage,
    ): String {
        var recorded = false
        val host = request.build().url.host
        return try {
            fetchOnce(request, client, refreshTicket = false, rejectEmptyPlayback = true) { code, bytes, protocol ->
                recorded = true
                trace.response(stage, host, code, bytes, protocol)
            }
        } catch (problem: IOException) {
            if (!recorded) trace.failed(stage, host, problem)
            throw problem
        }
    }

    private fun resetPlaybackFailures() = synchronized(playbackIdentityLock) {
        emptyPlaybackRounds = 0
        emptyPlaybackRotated = false
        playbackRotationResult = null
        playbackFailureGeneration++
    }

    private fun router(url: String) = extractRouter(text(url)).getJSONObject("loaderData")

    private fun card(item: JSONObject): Series {
        val o = item.optJSONObject("video_data") ?: item
        val count =
            o.optInt(
                "episode_cnt",
                o.optJSONObject("series_episode_info")?.optInt("episode_cnt", 0) ?: 0,
            )
        val tags = o.optJSONArray("tags") ?: o.optJSONArray("category_list") ?: JSONArray()
        return Series(
            o.str("series_id"),
            o.str("series_name").ifEmpty { o.str("series_title").ifEmpty { item.str("name") } },
            cleanUrl(o.str("series_cover")),
            o.str("series_intro"),
            o.str("episode_right_text").ifEmpty { if (count > 0) "全 ${count} 集" else "" },
            (0 until minOf(tags.length(), 5)).joinToString(" · ") {
                tags.optJSONObject(it)?.str("name") ?: tags.optString(it)
            },
            followers = o.optLong("followed_cnt", o.optLong("favorite_cnt", 0)).coerceAtLeast(0),
            plays = o.optLong("series_play_cnt", 0).coerceAtLeast(0),
        )
    }

    private fun valid(rows: List<Series>) =
        rows
            .filter { it.id.matches(Regex("[0-9]{1,30}")) && it.title.isNotBlank() }
            .distinctBy { it.id }

    fun comicRanking(page: Int = 1): CatalogPage {
        require(page in 1..100)
        return ComicRank.parse(text("$site/rank/hot-comic-drama?page=$page"), page)
    }

    private val warmRanks = WarmPageCache<CatalogPage>(20)
    private val warmDiscovery = WarmPageCache<FilteredDiscoveryPage>(4)
    private val warmDetails = WarmPageCache<Detail>(12)

    fun warmRankPage(board: RankBoard, page: Int): CatalogPage = fetchRankPage(board, page).also {
        warmRanks.put("${board.name}:$page", it)
    }
    fun warmDiscovery(): FilteredDiscoveryPage = fetchFilteredDiscovery(DiscoverySelection(), null).also {
        warmDiscovery.put("default", it)
    }
    fun warmDetail(id: String) { warmDetails.put(id, fetchDetail(id)) }

    fun rankPage(board: RankBoard, page: Int = 1): CatalogPage =
        warmRanks.take("${board.name}:$page") ?: fetchRankPage(board, page)

    private fun fetchRankPage(board: RankBoard, page: Int): CatalogPage {
        require(page in 1..100)
        // 榜单走收紧超时的专用客户端并重试一次瞬时失败；ttwid 由内存 Cookie 罐自动携带。
        val body =
            text("$site/rank/${board.route}?page=$page", retryTransient = true, client = rankHttp)
        return ComicRank.parse(body, page, board)
    }

    fun rankSnapshot(board: RankBoard): RankSnapshot {
        val first = rankPage(board)
        val meta = first.ranking ?: throw IOException("榜单信息缺失")
        // Public boards currently expose 100 entries across five pages. Never claim
        // a complete board if the upstream size changes beyond this bounded request.
        if (meta.totalPages > 5) throw IOException("榜单页数已变化，请稍后重试")
        val rows = first.items.toMutableList()
        val positions = meta.positions.toMutableMap()
        for (page in 2..meta.totalPages) {
            val next = rankPage(board, page)
            if (next.ranking?.totalPages != meta.totalPages) throw IOException("榜单正在更新，请刷新重试")
            rows += next.items
            positions.putAll(next.ranking.positions)
        }
        return RankSnapshot(board, rows.distinctBy { it.id }, meta.copy(positions = positions))
    }

    fun home(page: Int = 1, type: ContentType = ContentType.SHORT): CatalogPage {
        require(page in 1..100)
        if (type == ContentType.COMIC) return comicRanking(page)
        val data = router("$site/category?tab=1&sort_type=1" + if (page > 1) "&page=$page" else "")
        val section =
            data.optJSONObject("category_page")
                ?: data.optJSONObject("category_$")
                ?: throw IOException("首页数据结构已变化")
        val rows =
            section.optJSONArray("recommendList")
                ?: section.optJSONObject("categoryData")?.optJSONArray("recommendList")
                ?: throw IOException("首页数据暂不可用")
        val items = valid(rows.objects().map(::card))
        val lastPage = section.optJSONObject("pagination")?.optInt("totalPages", 100) ?: 100
        return CatalogPage(items, items.isNotEmpty() && page < minOf(lastPage, 100))
    }

    fun filteredDiscovery(
        selection: DiscoverySelection,
        cursor: DiscoveryCursor? = null,
    ): FilteredDiscoveryPage =
        (if (cursor == null && selection.values.isEmpty()) warmDiscovery.take("default") else null)
            ?: fetchFilteredDiscovery(selection, cursor)

    private fun fetchFilteredDiscovery(selection: DiscoverySelection, cursor: DiscoveryCursor?): FilteredDiscoveryPage {
        val values = VendorConstants.device.toMutableMap()
        for (key in
            listOf(
                "version_code",
                "manifest_version_code",
                "update_version_code",
                "pv_player",
            )) values[key] = "73532"
        values["version_name"] = "7.3.5.32"
        val signed =
            signer.sign(
                "https://api5-normal-sinfonlineb.fqnovel.com/reading/distribution/category/landpage/v/",
                values,
                selection.request(cursor).toString().toByteArray(Charsets.UTF_8),
            )
        return FilteredDiscoveryParser.parse(
            text(signed.url, signed, retryTransient = true),
            cursor,
        )
    }

    fun discover(category: DramaCategory, topic: String = "", page: Int = 1): CatalogPage {
        require(
            page in 1..100 && (topic.isEmpty() || topic.matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*")))
        )
        val path = "/category/${category.route}" + if (topic.isBlank()) "" else "/$topic"
        val data = router("$site$path?page=$page")
        val section =
            data.optJSONObject("category_$")
                ?: data.optJSONObject("category_page")
                ?: throw IOException("分类找剧数据已变化")
        val info = DiscoveryParser.info(section, category, topic, page)
        val rows = section.optJSONArray("recommendList") ?: throw IOException("分类剧集列表缺失")
        val items = valid(rows.objects().map(::card))
        if (rows.length() > 0 && items.isEmpty()) throw IOException("分类剧集格式已变化")
        return CatalogPage(items, items.isNotEmpty() && page < info.totalPages, discovery = info)
    }

    // 按内容类型执行关键词搜索；分页状态由对应的搜索实现维护。
    fun search(keyword: String, page: Int = 1, type: ContentType = ContentType.SHORT): CatalogPage {
        require(keyword.isNotBlank() && keyword.length <= 80 && page in 1..100)
        // 2026-12-14：官网 `/api/search/result` 已被站点 `sdk-glue` 风控接管，
        // 无浏览器侧签名一律 `HTTP 444`，作为兜底只会把 444 当成最终错误抛给界面。
        // 搜索统一走 App 的 `search/tab`（注册身份放行），不再回落到官网。
        return appSearch(keyword, page, type)
    }

    /** Anonymous first-party website suggestions; pinyin matching is provided by the server. */
    // 获取服务端搜索联想，供遥控搜索输入框展示候选词。
    fun searchSuggestions(keyword: String): List<String> {
        val clean = keyword.trim()
        if (clean.isEmpty()) return emptyList()
        require(clean.length <= 80)
        val raw =
            text(
                "$site/incent_resource/suggestion?app_id=8662&web_id=$suggestionWebId&query=${Signer.encode(clean)}&count=8"
            )
        val rows = JSONObject(raw).optJSONArray("suggest_list") ?: throw IOException("搜索联想暂不可用")
        val serverWords =
            rows
                .objects()
                .map {
                    it.str("name").ifBlank {
                        it.optJSONArray("display_words")?.optString(0).orEmpty().trim()
                    }
                }
                .filter { it.isNotBlank() && it.length <= 80 }
                .distinct()
                .take(8)
        // 3~4 位首字母缩写也用音节扩展补联想，让「YXJ」在候选词里就能看到「阴仙劫」。
        val query = PinyinInitials.of(clean)
        val expanded = initialsSuggestAugment(clean, query)
        return (expanded + serverWords).distinct().take(8)
    }

    /** 联想词首字母扩展：只用前 10 个高频音节，最多 3 秒，避免逐键输入时拖慢界面。 */
    private fun initialsSuggestAugment(keyword: String, initials: String): List<String> {
        if (keyword.length !in 3..4 || initials.length != keyword.length) return emptyList()
        val expansions = PinyinInitials.expansions(keyword, limit = 10)
        val pool = Executors.newFixedThreadPool(4)
        val collected = Collections.synchronizedList(mutableListOf<String>())
        val futures = mutableListOf<Future<*>>()
        val deadline = clock() + 3000L
        for (expanded in expansions) {
            if (clock() > deadline || collected.size >= 4) break
            futures += pool.submit {
                if (clock() > deadline) return@submit
                runCatching {
                    val raw =
                        text(
                            "$site/incent_resource/suggestion?app_id=8662&web_id=$suggestionWebId" +
                                "&query=${Signer.encode(expanded)}&count=20",
                        )
                    JSONObject(raw).optJSONArray("suggest_list")?.objects().orEmpty().mapNotNull { row ->
                        row.str("name").takeIf { it.isNotBlank() && it.length <= 80 }
                    }
                }.getOrNull()?.let(collected::addAll)
            }
        }
        pool.shutdown()
        val waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        for (future in futures) {
            val remaining = waitUntil - System.nanoTime()
            if (remaining <= 0) break
            runCatching { future.get(remaining, TimeUnit.NANOSECONDS) }
        }
        pool.shutdownNow()
        val matched = collected.distinct().filter { PinyinInitials.of(it).startsWith(initials) }
        FeedTrace.log("HGSUGGEST initials=$keyword expanded=${futures.size} matched=${matched.size}")
        return matched.take(4)
    }

    /** The public website now loads cross-category results through its JSON endpoint. */
    fun searchAll(keyword: String, page: Int = 1, type: ContentType? = null): CatalogPage {
        require(keyword.isNotBlank() && keyword.length <= 80 && page in 1..100)
        val raw =
            text(
                "$site/api/search/result?query=${Signer.encode(keyword)}&page=$page",
                retryTransient = true,
            )
        val section =
            try {
                JSONObject(raw)
            } catch (_: Exception) {
                throw IOException("搜索响应格式已变化，请稍后重试")
            }
        if (section.has("pageNum") && section.optInt("pageNum") != page)
            throw IOException("搜索页码不匹配，请重新搜索")
        val rows = section.optJSONArray("searchList") ?: throw IOException("搜索数据结构已变化")
        val filtered = rows.objects().filter {
            val genre = it.optJSONObject("video_data")?.str("genre").orEmpty()
            type == null || genre == (if (type == ContentType.COMIC) "205" else "203") ||
                (type == ContentType.SHORT && genre.isBlank())
        }
        val items = SearchPayload.prioritize(valid(filtered.map(::card)), keyword)
        val more =
            when {
                section.has("hasMore") -> section.optBoolean("hasMore")
                section.optInt("totalPages") > 0 -> page < section.optInt("totalPages")
                else -> page < 100
            }
        // Filtering a recommendation-only page must not hide later matching pages.
        return CatalogPage(items, rows.length() > 0 && page < 100 && more)
    }

    /** `search/tab` 取址形态诊断结果：只保留状态、字节数与首段文本，便于逐形态对照。 */
    internal data class SearchWireResult(
        val variant: String,
        val status: Int,
        val bytes: Int,
        val code: Int?,
        val snippet: String,
        val body: String = "",
    )

    /**
     * 逐形态探测搜索接口（`--search-wire`）。
     *
     * 2026-12-14：官网 `/api/search/result` 已被站点 `sdk-glue` 风控接管（无浏览器侧签名一律
     * `HTTP 444`），因此搜索只能依赖 App 的 `search/tab`。该接口按设备放行：未注册身份回
     * `200 + 0B`，故这里用注册身份 + 三种签名形态对照，确定可用组合。
     */
    internal fun searchWire(
        keyword: String,
        variant: String,
        type: ContentType = ContentType.SHORT,
        profileTag: String? = null,
        tabType: Int? = null,
    ): SearchWireResult {
        val base = "https://api5-normal-sinfonlinea.fqnovel.com/reading/bookapi/search/tab/v"
        val useProfile = variant.startsWith("profile")
        if (useProfile && profileTag != null) PlaybackDeviceProfiles.selectForProbe(profileTag)
        val profile = if (useProfile) playbackSession.profile(http) else null
        val values = linkedMapOf<String, String>()
        values.putAll(profile?.values ?: VendorConstants.device)
        if (profile == null) {
            for (k in listOf("version_code", "manifest_version_code", "update_version_code", "pv_player"))
                values[k] = "72232"
            values["version_name"] = "7.2.2.32"
        }
        values.putAll(
            linkedMapOf(
                "query" to keyword,
                "count" to "20",
                "offset" to "0",
                "tab_type" to (tabType ?: type.searchTab).toString(),
                "bookshelf_search_plan" to "4",
                "use_correct" to "true",
                "user_is_login" to "0",
            )
        )
        val activeSigner =
            when {
                profile == null -> signer
                variant.contains("v5only") -> Signer(clock, profile.values, mobileV5 = true)
                else -> profile.signer(clock, values)
            }
        val signed =
            if (variant.contains("v5")) activeSigner.signPlayback(base, values, null, clock())
            else activeSigner.sign(base, values)
        val builder = signedRequest(signed.url, signed)
        if (variant.contains("cookie"))
            profile?.cookie?.takeIf { it.isNotBlank() }?.let { builder.header("Cookie", it) }
        if (variant.contains("ua"))
            profile?.videoUa?.takeIf { it.isNotBlank() }?.let { builder.header("User-Agent", it) }
        return RequestScope.execute(http.newCall(builder.build())) { response ->
            val text = response.body?.string().orEmpty()
            val code = runCatching { JSONObject(text).optInt("code") }.getOrNull()
            SearchWireResult(
                variant,
                response.code,
                text.toByteArray(Charsets.UTF_8).size,
                code,
                text.replace('\n', ' ').take(160),
                text,
            )
        }
    }

    private fun appSearch(keyword: String, page: Int, type: ContentType): CatalogPage {
        // 2026-12-14：`search/tab` 按设备放行。固定 vendor 身份只回 `200 + 0B`，
        // 官网 `/api/search/result` 已被站点 sdk-glue 风控（`HTTP 444`），
        // 因此搜索必须使用与播放同一份注册身份，并回传注册下发的 Cookie。
        var profile = searchProfile()
        val cursor =
            synchronized(searchCursors) {
                val now = clock()
                searchCursors.entries.removeAll {
                    now - it.value.updatedAt > 300000 ||
                        (page == 1 && it.key.first == type && it.key.second == keyword)
                }
                searchCursors[Triple(type, keyword, page - 1)]
            }
        if (type == ContentType.COMIC && page > 1 && cursor == null)
            throw SearchSessionExpiredException()
        for (attempt in 0..1) {
            val values = linkedMapOf<String, String>()
            values.putAll(profile.values)
            values.putAll(
                linkedMapOf(
                    "query" to keyword,
                    // 2026-12-18 桌面版 1.2.24 实抓协议：tab_name/search_source/count 必带。
                    "tab_name" to "feed",
                    "search_source" to "1",
                    "count" to "0",
                    "offset" to ((page - 1) * 20).toString(),
                    "tab_type" to type.searchTab.toString(),
                    "bookshelf_search_plan" to "4",
                    "use_correct" to "false",
                    "user_is_login" to "0",
                )
            )
            cursor?.let {
                if (it.searchId.isNotBlank()) values["search_id"] = it.searchId
                if (it.passback.isNotBlank()) values["passback"] = it.passback
                it.offset
                    ?.takeIf { offset -> offset >= 0 }
                    ?.let { offset -> values["offset"] = offset.toString() }
            }
            val signed =
                profile.v5Signer(clock, profile.values).signPlayback(
                    "https://api5-normal-sinfonlinea.fqnovel.com/reading/bookapi/search/tab/v",
                    values,
                    now = clock(),
                )
            val headers =
                LinkedHashMap(signed.headers).apply {
                    put("User-Agent", profile.videoUa)
                    if (profile.cookie.isNotBlank()) put("Cookie", profile.cookie)
                }
            val raw =
                try {
                    text(signed.url, signed.copy(headers = headers))
                } catch (e: ContentHttpException) {
                    // 平台风控会直接断连（444），不要把状态码原样抛给遥控界面。
                    throw SearchUnavailableException(
                        if (e.statusCode == 444) "搜索服务暂时不可用，请稍后重试"
                        else "搜索服务暂时不可用（HTTP ${e.statusCode}），请稍后重试",
                        e,
                    )
                }
            // 搜索接口对「设备身份未被当前节点放行」回 HTTP 200 + 0 字节。
            // 同身份继续重放只会继续空响应；换一套新注册的红果身份（aid=8662）再试一次。
            if (raw.isBlank()) {
                if (attempt == 0) {
                    val renewed = renewSearchProfile(profile)
                    if (renewed != null) {
                        profile = renewed
                        continue
                    }
                }
                break
            }
            // 与官网搜索共用同一解析器：高亮标题去标签、id 校验、has_more 多形态、
            // 以及无匹配词时的关键词过滤都只有一份口径，避免「有些词搜出来是空的」。
            val parsed = SearchPayload.parse(raw, type, keyword)
            val items =
                if (page == 1 && PinyinInitials.isInitialsQuery(keyword))
                    initialsSearchAugment(keyword, parsed.items) { expanded ->
                        searchRaw(expanded, type, profile)
                    }
                else parsed.items
            synchronized(searchCursors) {
                searchCursors[Triple(type, keyword, page)] =
                    SearchCursor(parsed.searchId, parsed.passback, parsed.nextOffset, clock())
                while (searchCursors.size > 100) searchCursors.remove(searchCursors.keys.first())
            }
            return CatalogPage(items, parsed.hasMore && page < 100)
        }
        // App 搜索接口被节点风控回空正文时，改用官网同源的联想接口。它返回完整 video_data
        // （series_id / 标题 / 封面 / 集数），可复用同一解析器，保证用户仍能搜到剧。
        val fallback = websiteSearchFallback(keyword, type, page)
        if (fallback != null) {
            val items =
                if (page == 1 && PinyinInitials.isInitialsQuery(keyword))
                    initialsSearchAugment(keyword, fallback.items) { expanded ->
                        suggestionCells(expanded)?.let { cells -> parseCells(cells, type, expanded) } ?: emptyList()
                    }
                else fallback.items
            return CatalogPage(items, fallback.hasMore, related = fallback.related)
        }
        // 主接口与原始缩写联想均空时，仍尝试音节扩展联想。
        if (page == 1 && PinyinInitials.isInitialsQuery(keyword)) {
            val expanded =
                initialsSearchAugment(keyword, emptyList()) { query ->
                    suggestionCells(query)?.let { cells -> parseCells(cells, type, query) } ?: emptyList()
                }
            if (expanded.isNotEmpty()) return CatalogPage(expanded, false)
        }
        throw SearchUnavailableException("搜索服务返回空内容，请稍后重试；这不一定是电视网络故障")
    }

    /**
     * 首字母缩写兜底：服务端缩写索引只覆盖热门剧（`YXJ` 仅回「野心家」等），
     * 但同一接口支持全拼/音节前缀（`yinxj` / `yinxianjie` 可命中「阴仙劫」）。
     * 把首字母展开成「音节 + 剩余缩写」并发补查，只保留标题真实拼音首字母命中的结果，
     * 排在服务端原有结果之前；不影响中文词与全拼查询。
     */
    private fun initialsSearchAugment(
        keyword: String,
        serverItems: List<Series>,
        fetch: (String) -> List<Series>,
    ): List<Series> {
        val expansions = PinyinInitials.expansions(keyword)
        if (expansions.isEmpty()) return serverItems
        val query = PinyinInitials.of(keyword)
        val pool = Executors.newFixedThreadPool(4)
        val collected = Collections.synchronizedList(mutableListOf<Series>())
        val futures = mutableListOf<Future<*>>()
        val deadline = clock() + 7000L
        for (expanded in expansions) {
            val matched = collected.count { PinyinInitials.of(it.title).startsWith(query) }
            if (clock() > deadline || matched >= 8) break
            futures += pool.submit {
                if (clock() > deadline) return@submit
                runCatching { fetch(expanded) }.getOrNull()?.let(collected::addAll)
            }
        }
        pool.shutdown()
        val waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        for (future in futures) {
            val remaining = waitUntil - System.nanoTime()
            if (remaining <= 0) break
            runCatching { future.get(remaining, TimeUnit.NANOSECONDS) }
        }
        pool.shutdownNow()
        val matched = collected.distinctBy { it.id }.filter { PinyinInitials.of(it.title).startsWith(query) }
        val merged = (matched + serverItems).distinctBy { it.id }.take(40)
        FeedTrace.log("HGSEARCH initials=$keyword expanded=${futures.size} matched=${matched.size} total=${merged.size}")
        return PinyinInitials.rank(merged, keyword)
    }

    /** 单次首字母扩展查询：复用与正式搜索相同的注册身份与签名，不改动分页游标。 */
    private fun searchRaw(
        keyword: String,
        type: ContentType,
        profile: PlaybackDeviceSession.Profile,
    ): List<Series> {
        val values = linkedMapOf<String, String>()
        values.putAll(profile.values)
        values.putAll(
            linkedMapOf(
                "query" to keyword,
                "tab_name" to "feed",
                "search_source" to "1",
                "count" to "0",
                "offset" to "0",
                "tab_type" to type.searchTab.toString(),
                "bookshelf_search_plan" to "4",
                "use_correct" to "false",
                "user_is_login" to "0",
            ),
        )
        val signed =
            profile.v5Signer(clock, profile.values).signPlayback(
                "https://api5-normal-sinfonlinea.fqnovel.com/reading/bookapi/search/tab/v",
                values,
                now = clock(),
            )
        val headers =
            LinkedHashMap(signed.headers).apply {
                put("User-Agent", profile.videoUa)
                if (profile.cookie.isNotBlank()) put("Cookie", profile.cookie)
            }
        val raw = text(signed.url, signed.copy(headers = headers))
        if (raw.isBlank()) return emptyList()
        return runCatching { SearchPayload.parse(raw, type, keyword).items }.getOrDefault(emptyList())
    }

    /**
     * 官网联想接口兜底：把 `suggest_list[].video_data` 组装成 `search/tab` 同形响应，
     * 复用 [SearchPayload.parse] 的清洗与关键词排序口径。联想接口只有第一页。
     */
    private fun websiteSearchFallback(keyword: String, type: ContentType, page: Int): CatalogPage? {
        if (page != 1) return null
        // 参考桌面版：完整剧名（含冒号季标）先用主标题再补一次，保留同一剧集家族的季。
        val mainTitle = keyword.split(Regex("[:：]"), limit = 2).first().trim()
        val queries = linkedSetOf(keyword).apply { if (mainTitle.length >= 2 && mainTitle != keyword) add(mainTitle) }
        val cells = JSONArray()
        var reachable = false
        for (query in queries) {
            // 联想接口返回 null 表示网络/接口异常；返回空数组表示接口正常但无视频条目。
            val got = suggestionCells(query) ?: continue
            reachable = true
            for (cell in got.objects()) cells.put(cell)
        }
        // 联想接口本身不可用（或没有任何带 video_data 的候选）才视为搜索服务不可用。
        if (!reachable) return null
        // 主标题过滤能同时保留精确命中与其他季；完整剧名只在没有冒号时使用。
        val rankKeyword = if (queries.size > 1) mainTitle else keyword
        val items = parseCells(cells, type, rankKeyword)
        if (items.isNotEmpty()) return CatalogPage(items, false)
        // 联想候选按相似意图给出，标题不一定连续包含完整查询词
        // （如「诸天葬帝」→「葬帝归来，无敌诸天」「暮年大帝，再战诸天」）。
        // 精确匹配为空时按相邻二字命中数给相关剧，避免把可用候选误报成搜索失败。
        val all = parseCells(cells, type, "")
        val related = SearchPayload.related(all, rankKeyword)
        if (related.isNotEmpty()) {
            FeedTrace.log("HGSEARCH related=$keyword count=${related.size}")
            return CatalogPage(related, false, related = true)
        }
        // 联想接口可达但没有相关剧：这是正常的"无结果"，不该让界面报网络故障。
        return CatalogPage(emptyList(), false)
    }

    /** 官网联想词中含完整 video_data 的条目，组装成 `search/tab` 同形的 data 数组。
     *  返回 null 表示联想接口请求或响应解析失败（服务不可达）。 */
    private fun suggestionCells(query: String): JSONArray? {
        val cells = JSONArray()
        val raw =
            runCatching {
                text(
                    "$site/incent_resource/suggestion?app_id=8662&web_id=$suggestionWebId" +
                        "&query=${Signer.encode(query)}&count=20",
                )
            }.getOrNull() ?: return null
        val rows = runCatching { JSONObject(raw).optJSONArray("suggest_list") }.getOrNull() ?: return null
        for (row in rows.objects()) {
            val video = row.optJSONObject("video_data") ?: continue
            val id = video.str("series_id")
            if (!id.matches(Regex("[0-9]{1,30}"))) continue
            if (video.str("series_title").isBlank()) video.put("series_title", row.str("name"))
            cells.put(JSONObject().put("video_data", video))
        }
        return cells
    }

    private fun parseCells(cells: JSONArray, type: ContentType, keyword: String): List<Series> {
        if (cells.length() == 0) return emptyList()
        val body =
            JSONObject()
                .put("code", 0)
                .put(
                    "data",
                    JSONObject().put(
                        "search_tabs",
                        JSONArray().put(
                            JSONObject()
                                .put("tab_type", type.searchTab)
                                .put("data", cells)
                                .put("has_more", false),
                        ),
                    ),
                ).toString()
        return runCatching { SearchPayload.parse(body, type, keyword).items }.getOrDefault(emptyList())
    }

    /** 搜索只认红果（aid=8662）身份；当前若停留在番茄备份源，先切回红果画像。 */
    private fun searchProfile(): PlaybackDeviceSession.Profile {
        val profile =
            try {
                playbackSession.profile(http)
            } catch (e: PlaybackDeviceRegistrationException) {
                throw SearchUnavailableException("搜索服务暂时不可用：设备初始化失败，请稍后重试", e)
            }
        if (profile.values["aid"] == "8662") return profile
        if (playbackSession.rotateTo(http, "hongguo-74932")) {
            return playbackSession.profile(http)
        }
        return profile
    }

    /** 搜索身份不被放行（空正文）时重新注册一套红果匿名身份；失败返回 null。 */
    private fun renewSearchProfile(current: PlaybackDeviceSession.Profile): PlaybackDeviceSession.Profile? {
        val switched =
            runCatching { playbackSession.rotateTo(http, "hongguo-74932") }.getOrDefault(false) ||
                runCatching { playbackSession.rotate(http, current) }.getOrDefault(false)
        if (!switched) return null
        return runCatching { playbackSession.profile(http) }.getOrNull()
    }

    private val producerCredits = linkedMapOf<String, Producer>()

    private fun producerMetadata(ids: List<String>): Map<String, Producer> {
        require(ids.all { it.matches(Regex("[0-9]{1,30}")) })
        val result = synchronized(producerCredits) { producerCredits.filterKeys { it in ids } }.toMutableMap()
        for (batch in ids.distinct().filterNot { it in result }.chunked(20)) {
            // 主链路是内容分发域的主体资料；旧 bookapi 只在它整批失败时兜底，
            // 现网该接口对短剧常回 200 + 空正文，是「制作方资料读取失败」的直接来源。
            // 两条都失败时把异常抛给界面，按钮保留「重试」而不是显示「暂无资料」。
            val rows =
                runCatching { fetchCreatorCredits(batch) }
                    .recoverCatching { fetchLegacyCredits(batch) }
                    .getOrThrow()
                    .filterKeys { it in batch }
            result.putAll(rows)
            synchronized(producerCredits) {
                producerCredits.putAll(rows)
                while (producerCredits.size > 200) producerCredits.remove(producerCredits.keys.first())
            }
        }
        return result
    }

    /** `main_creator_users_group` 批量取主体；`req_ids` 必须是数字，否则网关 400。 */
    private fun fetchCreatorCredits(batch: List<String>): Map<String, Producer> {
        val numbers = batch.mapNotNull { it.toLongOrNull() }
        if (numbers.size != batch.size) throw IOException("作品 id 超出可编码范围")
        val payload =
            JSONObject()
                .put("req_ids", JSONArray(numbers))
                .put("req_fields", JSONArray().put("main_creator_users_group"))
                .toString()
                .toByteArray()
        val signed = signer.sign(
            "https://api5-normal-sinfonlinea.fqnovel.com/reading/distribution/book_pack_fields/inner_feed_detail/v1/",
            VendorConstants.device,
            payload,
        )
        return Producers.parseCreators(JSONObject(text(signed.url, signed)))
    }

    private fun fetchLegacyCredits(batch: List<String>): Map<String, Producer> {
        val signed = signer.sign(
            "https://api5-normal-sinfonlinec.fqnovel.com/reading/bookapi/multi-detail/v1/",
            VendorConstants.device + mapOf("book_id" to batch.joinToString(","), "book_type" to "2"),
        )
        return Producers.parse(JSONObject(text(signed.url, signed)))
    }

    fun producer(id: String): Producer? = producerMetadata(listOf(id))[id]

    /** Known related works are useful even when the upstream search service is unavailable. */
    fun relatedProducerWorks(producer: Producer, current: Series): List<Series> {
        val candidates = listOf(current) + related(current.id).filterNot { it.upcoming }.map { it.series }
        return Producers.verified(producer, candidates, producerMetadata(candidates.map { it.id }))
    }

    /** Search is a candidate source, never proof of attribution or a complete filmography. */
    fun producerWorks(producer: Producer, page: Int = 1): ProducerPage {
        require(producer.name.isNotBlank() && producer.name.length <= 200 && page in 1..100)
        val raw = JSONObject(text("$site/api/search/result?query=${Signer.encode(producer.name)}&page=$page"))
        val rows = raw.optJSONArray("searchList") ?: throw IOException("制作方作品检索暂不可用，请稍后重试")
        if (raw.has("pageNum") && raw.optInt("pageNum") != page) throw IOException("作品页码不匹配，请重新打开")
        val candidates = valid(rows.objects().filter {
            it.optJSONObject("video_data")?.str("genre") in listOf("203", "205")
        }.map(::card))
        val verified = Producers.verified(producer, candidates, producerMetadata(candidates.map { it.id }))
        val more = when {
            raw.has("hasMore") -> raw.optBoolean("hasMore")
            raw.optInt("totalPages") > 0 -> page < raw.optInt("totalPages")
            else -> rows.length() > 0
        }
        return ProducerPage(verified, more && page < 100)
    }

    private val relatedCache = linkedMapOf<String, List<RelatedWork>>()

    fun related(id: String, force: Boolean = false): List<RelatedWork> {
        require(id.matches(Regex("[0-9]{1,30}")))
        if (!force)
            synchronized(relatedCache) {
                relatedCache[id]?.let {
                    return it
                }
            }
        var failure: Exception? = null
        val values =
            VendorConstants.device.toMutableMap().apply {
                for (key in
                    listOf(
                        "version_code",
                        "manifest_version_code",
                        "update_version_code",
                        "pv_player",
                    )) put(key, "72232")
                put("version_name", "7.2.2.32")
                putAll(
                    mapOf(
                        "scene" to "10",
                        "from" to "detail_page_more_related",
                        "book_id" to id,
                        "new_search_middle_page" to "false",
                        "bookstore_tab_type" to "0",
                        "query_history_removed" to "false",
                        "user_is_login" to "0",
                        "bookstore_tab" to "0",
                        "search_middle_page_version" to "0",
                        "pad_column_detail" to "0",
                        "hot_word_exchange" to "false",
                        "device_level" to "3",
                        "limit" to "0",
                        "offset" to "0",
                        "is_horizontal_screen" to "false",
                        "reader_single_col_from_ip_strategy" to "false",
                    )
                )
            }
        for (host in
            listOf(
                "api5-normal-sinfonlinec.fqnovel.com",
                "api5-normal-hl.fqnovel.com",
                "api5-normal-lf.fqnovel.com",
            )) {
            try {
                val request = signer.sign("https://$host/reading/bookapi/plan/v:version/", values)
                val raw = text(request.url, request)
                if (raw.isBlank()) {
                    failure = IOException("相关作品接口暂无响应")
                    continue
                }
                val rows = RelatedWorks.parse(raw, id)
                synchronized(relatedCache) {
                    if (relatedCache.size >= 8) relatedCache.remove(relatedCache.keys.first())
                    relatedCache[id] = rows
                }
                return rows
            } catch (problem: Exception) {
                if (Thread.currentThread().isInterrupted) throw problem
                failure = problem
            }
        }
        throw IOException("相关作品暂时无法加载，请重试", failure)
    }

    fun detail(id: String): Detail = warmDetails.take(id) ?: fetchDetail(id)

    /**
     * 分集详情。优先走桌面版 V38 详情接口，失败再退 App V6 与网页 SSR。
     *
     * 2026-12-03 起网页 `detail` 的 `vid_list` 只返回 3 个 `v1_` 前缀网页播放器编号，
     * 集数也不完整（`accessible_episode_cnt=3` / `episode_cnt=859`）；拿它当分集列表
     * 会在数字校验处失败，表现为「获取分集数据失败」。App 接口返回全量数字 vid。
     *
     * 2026-12-27 实网对照：V38 详情形态在服务端偶发 HTTP 200 + 0 字节（匿名身份与登录态均可能命中，
     * 搜索结果因为没有预热缓存而最先暴露「分集数据异常」）。三个 API 域共用同一签名形态，
     * 换 host 与时间戳等同一次独立重试；仍空再退 V6 与网页 SSR。
     */
    private val detailHosts = listOf(
        "api5-normal-lq.fqnovel.com",
        "api5-normal-hl.fqnovel.com",
        "api5-normal-sinfonlinea.fqnovel.com",
    )

    private fun fetchDetail(id: String): Detail {
        require(id.matches(Regex("[0-9]{1,30}")))
        for (host in detailHosts) {
            runCatching { fetchDetailV38(id, host) }.getOrNull()?.let { return it }
            FeedTrace.log("HGDETAIL v38-empty host=$host id=$id")
        }
        runCatching { fetchDetailV6(id) }.getOrNull()?.let { return it }
        FeedTrace.log("HGDETAIL v6-empty id=$id")
        return fetchDetailWeb(id)
    }

    /** 桌面版 v1.2.38 同款详情请求（2026-12-18 抓包）：成功时返回全量数字分集 vid。 */
    private fun fetchDetailV38(id: String, host: String = DesktopDetailV38.HOST): Detail {
        val identity = playbackSession.existing() ?: playbackSession.profile(http)
        val request = DesktopDetailV38.request(identity, listOf(id), clock(), host = host)
        val anonymous = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        val detail = DesktopLinkV6.parseDetail(DesktopLinkV6.fetch(anonymous, request), id)
        FeedTrace.log("HGDETAIL v38-ok host=$host id=$id episodes=${detail.episodes.size}")
        return Detail(
            Series(
                id = id,
                title = detail.title,
                cover = cleanUrl(detail.cover),
                description = detail.intro,
                badge = detail.episodeRightText.ifEmpty { "全 ${detail.episodeCount} 集" },
                tags = detail.tags,
                followers = detail.followers,
                plays = detail.plays,
                hotScore = detail.hotScore,
            ),
            detail.episodes,
        )
    }

    private fun fetchDetailV6(id: String): Detail {
        // 2026-12-03 实测：详情接口对 openHarmony/74732 画像（抓包真实身份）返回
        // HTTP 200 + 0 字节，对 73932 / 7.3.9.32 Android 版本族返回完整 859 集。
        // 版本字段必须整体覆盖，不能与桌面画像的 74732 混拼。
        val identity = playbackSession.existing()
            ?: playbackSession.profile(http)
        val values = identity.values.toMap() + VendorConstants.device + mapOf(
            "version_code" to "73932", "version_name" to "7.3.9.32",
            "manifest_version_code" to "73932", "update_version_code" to "73932",
            "pv_player" to "73932",
        )
        val anonymous = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        val request = DesktopLinkV6.detailRequest(
            id, values, values.getValue("device_id"), clock(),
            cookie = identity.cookie, deviceToken = identity.deviceToken,
        )
        val detail = try {
            DesktopLinkV6.parseDetail(DesktopLinkV6.fetch(anonymous, request), id)
        } catch (primary: IOException) {
            RequestScope.ensureActive()
            // 桌面版 v1.2.38 同款备选路径：multi_video_detail/preload/v1/（同请求体）。
            val fallback = DesktopLinkV6.detailPreloadRequest(
                id, values, values.getValue("device_id"), clock(),
                cookie = identity.cookie, deviceToken = identity.deviceToken,
            )
            try {
                DesktopLinkV6.parseDetail(DesktopLinkV6.fetch(anonymous, fallback), id)
            } catch (fallbackError: IOException) {
                fallbackError.addSuppressed(primary)
                throw fallbackError
            }
        }
        return Detail(
            Series(
                id = id,
                title = detail.title,
                cover = cleanUrl(detail.cover),
                description = detail.intro,
                badge = detail.episodeRightText.ifEmpty { "全 ${detail.episodeCount} 集" },
                tags = detail.tags,
                followers = detail.followers,
                plays = detail.plays,
                hotScore = detail.hotScore,
            ),
            detail.episodes,
        )
    }

    private fun fetchDetailWeb(id: String): Detail {
        val o =
            router("$site/detail?series_id=$id")
                .optJSONObject("detail_page")
                ?.optJSONObject("seriesDetail") ?: throw IOException("剧集详情暂不可用")
        val raw = o.optJSONArray("vid_list") ?: throw IOException("分集暂不可用")
        val episodes = (0 until raw.length()).map { raw.getString(it) }
        if (
            episodes.isEmpty() ||
                episodes.any { !it.matches(Regex("[0-9]{1,30}")) } ||
                episodes.distinct().size != episodes.size
        ) {
            FeedTrace.log("HGDETAIL web-invalid id=$id count=${episodes.size} first=${episodes.firstOrNull()}")
            throw IOException("分集数据暂不可用，请稍后重试")
        }
        return Detail(card(o).copy(id = id), episodes)
    }

    /**
     * 官方 App 现行的播放模型接口：`GET /reading/bookapi/video_tab/multi_video_model/v1/`。
     *
     * 服务端对播放模型的放行策略按时间窗与「身份 × 路径」波动，注释结论均须带日期快照：
     * - 2026-11-02：旧 `POST /novel/player` 全域名 200+0 字节（无签名形态），GET video_tab 出五档。
     * - 2026-11-05：无签名请求（含本 GET）被验签阶段短路返回空；带签名 POST 曾恢复五档。
     * - 2026-11-06 `--signmatrix` 复测：无签名 GET 稳定空；签名 GET/POST 均可出五档但随身份
     *   波动；同日后续采样中，新连接仍空，同身份同一集静默一分钟后仍空，新会话首发可用。
     *   尚不能区分频率限制、签名/请求指纹校验与身份/路径限制，轮换不保证恢复。
     *   当日缺 Cookie 或 x-ss-stub 的 POST 形态均空，保留完整签名与会话形态。
     * 官方 APK（classes5.dex 的 `RpcOperation`）仍保留这条 GET 路径，参数取自
     * `GetVideoModelRequest` 的 `@SerializedName`（snake_case）；缺任一字段服务端回
     * `100103 PARAM_INVALID`。
     *
     * 失败（非 0 code、空正文、结构不符、网络异常）一律返回 null，由调用方回退签名 POST 旧接口，
     * 调用方按会话健康度、次数和绝对截止时间选择后续路径。
     */
    private fun tabVideoModel(
        id: String,
        identity: PlaybackDeviceSession.Profile,
        trace: PlaybackRequestTrace = PlaybackRequestTrace(),
        transport: OkHttpClient = http,
        strict: Boolean = false,
        mobileV5: Boolean = false,
        userAgent: String? = null,
    ): JSONObject? {
        val extra = mapOf(
            "video_id" to id, "video_id_type" to "0", "device_level" to "1",
            "need_all_video_definition" to "1", "need_mp4_align" to "0",
            "use_os_player" to "0", "video_platform" to "1024", "source" to "0",
            "from_video_id" to "",
        )
        // One preferred request; the legacy path retains the bounded cross-host retry budget.
        for (host in listOf(PlayRetryPlan.hosts.first())) {
            val request = if (mobileV5) MobilePlayback.videoTabRequest(id, identity.values, host, clock(),
                userAgent = userAgent ?: identity.videoUa,
                cookie = identity.cookie, deviceToken = identity.deviceToken)
            else playbackRequest(
                "https://$host/reading/bookapi/video_tab/multi_video_model/v1/",
                identity, extra,
            )
            val text =
                try {
                    fetchPlaybackModel(request, transport, trace, PlaybackRequestTrace.Stage.GET)
                } catch (problem: IOException) {
                    if (strict || Thread.currentThread().isInterrupted) throw problem
                    continue
                } catch (problem: RuntimeException) {
                    if (strict) throw problem
                    continue
                }
            val root = runCatching { JSONObject(text) }.getOrNull()
            if (root == null) { trace.rejected(); continue }
            if (strict) PlaybackModels.checkStatus(root)
            val code = root.optInt("code", root.optInt("Code", -1))
            if (code != 0) { trace.rejected(code); continue }
            val data = root.optJSONObject("data") ?: continue
            val rows = data.optJSONObject("video_model_data") ?: data
            val row =
                rows.optJSONObject(id)
                    ?: if (strict) null else rows.keys().asSequence().mapNotNull { rows.optJSONObject(it) }.firstOrNull()
            val model = PlaybackModels.objectValue(row?.opt("video_model")) ?: continue
            if (!strict && (model.optJSONArray("video_list")?.length() ?: 0) == 0) continue
            return JSONObject().put("video_model", model)
        }
        return null
    }

    /** 诊断旁路：返回原始 video_list 各档（含 bytevc2），不参与正式播放路径；relay 探针专用。 */
    fun rawVideoModel(id: String): List<Rendition> {
        require(id.matches(Regex("[0-9]{1,30}")))
        val entry = tabVideoModel(id, playbackSession.profile(http)) ?: return emptyList()
        val model = entry.optJSONObject("video_model") ?: JSONObject(entry.str("video_model"))
        return model.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { row ->
            runCatching {
                val meta = row.optJSONObject("video_meta") ?: return@runCatching null
                val encryption = row.optJSONObject("encrypt_info") ?: return@runCatching null
                val codec = meta.str("codec_type").lowercase()
                val url = cleanUrl(row.str("main_url"))
                if (codec.isBlank() || (!url.startsWith("https://") && !url.startsWith("http://")))
                    return@runCatching null
                val key =
                    encryption
                        .str("spade_a")
                        .takeIf(String::isNotBlank)
                        ?.let(MediaCrypto::deriveKey)
                if (
                    key == null &&
                        encryption.opt("encrypt") !in listOf(false, 0, "0", "false")
                )
                    return@runCatching null
                Rendition(
                    qualityNumber(meta.str("definition")),
                    codec,
                    dimension(meta, "vwidth", "width"),
                    dimension(meta, "vheight", "height"),
                    url,
                    key,
                )
            }.getOrNull()
        }
    }

    fun stream(
        id: String,
        maxQuality: Int = 1080,
        supported: (Rendition) -> Boolean = { true },
    ): StreamInfo {
        val selected =
            streamLadder(id).select(maxQuality, supported)
                ?: throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val info = selected.toStreamInfo()
        return if (selected.quality > maxQuality) info.copy(quality = info.quality + "（兼容资源）")
        else info
    }

    fun shouldDeferPlaybackPrefetch(): Boolean = playbackSession.shouldDeferPlaybackPrefetch(clock())

    /**
     * v5 model requests use the same anonymous registration across foreground and prefetch.
     *
     * [tryDefaultEndpoint] 打开桌面端 v1.2.32 适配的「官方接口改验证方式」新端点：主
     * `player/v1` 空响应后先试 `default/v1`。默认关闭以维持既有回归契约；韧性链路
     * [streamLadderWithBackup] 会打开它。所有请求头 UA 都取自当前注册画像，避免拼接。
     */
    fun streamLadderWithCompatibility(
        id: String,
        metadataAhead: List<String> = emptyList(),
        speculative: Boolean = false,
        onPrimaryEmpty: (() -> Unit)? = null,
        tryDefaultEndpoint: Boolean = false,
    ): StreamLadder = streamLadderWithCompatibility(
        id, metadataAhead, speculative, onPrimaryEmpty, tryDefaultEndpoint, null,
    )

    /** internal 重载只服务韧性链路：显式传入本轮画像，避免并发轮换时混用两套身份。 */
    internal fun streamLadderWithCompatibility(
        id: String,
        metadataAhead: List<String>,
        speculative: Boolean,
        onPrimaryEmpty: (() -> Unit)?,
        tryDefaultEndpoint: Boolean,
        profileOverride: PlaybackDeviceSession.Profile?,
    ): StreamLadder =
        RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(if (speculative) 2 else 8)) {
            val profile = profileOverride ?: if (speculative) playbackSession.existing()
                ?: throw IOException("播放设备尚未就绪") else playbackSession.profile(http)
            // 首次播放仍按「主模型 → default/v1 → video_tab」的既有顺序走一遍；
            // 一旦本进程确认 video_tab 可用，后续分集直接用它，省掉两次注定空响应的 POST。
            if (profile.tabPreferred) {
                try {
                    return@withDeadline streamLadderVideoTab(id, 1080, profile)
                        .also { profile.recordPlayablePrimaryModel() }
                } catch (tabEmpty: EmptyPlaybackResponseException) {
                    profile.recordEmptyPrimaryModel(clock())
                } catch (tabRejected: PlaybackSourceException) {
                    // 本集在 video_tab 侧没有可解码档位（典型：只剩 bytevc2，或本集未下发）：
                    // 这是「这部剧这一集取不到」，不是整条链路不可用。落到下面的完整链路
                    // （video_model / default / 换主机）再试，避免视频源单一化后整部剧打不开。
                    RequestScope.ensureActive()
                } catch (tabProblem: IOException) {
                    RequestScope.ensureActive()
                }
            }
            try {
                MobilePlayback.ladder(id, profile.values, http, MobilePlayback.signer, clock(),
                    userAgent = profile.playerUa,
                    cookie = profile.cookie, deviceToken = profile.deviceToken)
                    .also { profile.recordPlayablePrimaryModel() }
            } catch (empty: EmptyPlaybackResponseException) {
                profile.recordEmptyPrimaryModel(clock())
                if (speculative) throw empty
                RequestScope.ensureActive()
                onPrimaryEmpty?.invoke()

                // 官方接口改验证方式：主端点空后先试 default/v1（桌面端 v1.2.32 同款）。
                // 只吞空响应与传输类异常；业务错误/限流仍由后续链路按既有规则处理。
                if (tryDefaultEndpoint) {
                    try {
                        return@withDeadline MobilePlayback.defaultModelLadder(
                            id, profile.values, http, MobilePlayback.signer, clock(),
                            userAgent = profile.playerUa,
                            cookie = profile.cookie, deviceToken = profile.deviceToken,
                        ).also { profile.recordPlayablePrimaryModel() }
                    } catch (defaultEmpty: EmptyPlaybackResponseException) {
                        empty.addSuppressed(defaultEmpty)
                    } catch (defaultProblem: IOException) {
                        RequestScope.ensureActive()
                        // 业务错误/限流是确定性结果，不能被降级成「空响应」掩盖。
                        if (!PlayRetryPlan.temporary(defaultProblem)) throw defaultProblem
                        empty.addSuppressed(defaultProblem)
                    }
                    RequestScope.ensureActive()
                    // 桌面版 v1.2.38 取流方式对齐：default/v1 仍为空时再试 preload/v1。
                    // 与 default 相同，只吞空响应与临时故障；确定性业务错误直接上抛。
                    try {
                        return@withDeadline MobilePlayback.preloadModelLadder(
                            id, profile.values, http, MobilePlayback.signer, clock(),
                            userAgent = profile.playerUa,
                            cookie = profile.cookie, deviceToken = profile.deviceToken,
                        ).also { profile.recordPlayablePrimaryModel() }
                    } catch (preloadEmpty: EmptyPlaybackResponseException) {
                        empty.addSuppressed(preloadEmpty)
                    } catch (preloadProblem: IOException) {
                        RequestScope.ensureActive()
                        if (!PlayRetryPlan.temporary(preloadProblem)) throw preloadProblem
                        empty.addSuppressed(preloadProblem)
                    }
                    RequestScope.ensureActive()
                }

                val transport = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
                val trace = PlaybackRequestTrace()
                // video_tab：签名 GET、无请求正文。请求形态由 [VideoTabLink] 统一构造——
                // 旧实现把「空字节」当正文送进签名（摘要按 MD5(空) 计），而官方 GET 的
                // 签名输入是无正文（零摘要），两者签名不同，服务端按异常客户端静默回空包。
                val rows = try {
                    val request = VideoTabLink.request(
                        id, profile.values, clock(), profile.videoUa, profile.cookie,
                        deviceToken = profile.deviceToken,
                    )
                    val text = fetchPlaybackModel(
                        request.newBuilder(), transport, trace, PlaybackRequestTrace.Stage.GET,
                    )
                    VideoTabLink.parse(text, id) { model ->
                        FplayLink.ladder(model, transport, profile.videoUa, profile.cookie)
                    }
                } catch (noSource: PlaybackSourceException) {
                    // 只有 bytevc2 档时不算失败：下面会用同一身份试另一台主机拿 HEVC。
                    if (noSource.reason != PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE) throw noSource
                    // 走到这里说明 fallback_api（fplay，codec_type=1）也没换出可解码档：
                    // 后续两步（换接入点、POST model）对这种上游只发 VVC 的集必然无功而返。
                    empty.addSuppressed(
                        PlaybackDiagnosticException("video-tab-bytevc2-only ${trace.summary()}")
                    )
                    emptyList()
                } catch (tabShape: EmptyPlaybackResponseException) {
                    // 回包里没有本集的模型（拿回来的是别的分集 / 结构缺字段）属于
                    // 「这一集取不到」：换接入点与 video_model 仍有机会，不在这里
                    // 直接把整条链路判死，交给后面的兜底步骤继续试。
                    if (tabShape.detail?.startsWith("stage=video-tab-") == true) {
                        // 带上上游给的具体 stage：no-episode / other-episode 是「本集条目缺失」，
                        // empty / no-data 是「整包空」，两者的处置不同，远端只看一行诊断要能分开。
                        empty.addSuppressed(
                            PlaybackDiagnosticException("video-tab-no-model ${tabShape.detail} ${trace.summary()}")
                        )
                        emptyList<Rendition>()
                    } else {
                        throw EmptyPlaybackResponseException(empty.detail, allPlaybackModelsEmpty = true).apply {
                            addSuppressed(empty)
                            addSuppressed(PlaybackDiagnosticException("video-tab-empty ${trace.summary()}"))
                        }
                    }
                } catch (fallback: IOException) {
                    val failure = if (fallback is ContentHttpException)
                        PlaybackSourceException(PlaybackSourceException.Reason.HTTP_REJECTED, fallback.statusCode)
                    else fallback
                    throw failure.apply {
                        addSuppressed(empty)
                        addSuppressed(PlaybackDiagnosticException("video-tab ${trace.summary()}"))
                    }
                }
                RequestScope.ensureActive()
                if (rows.isNotEmpty()) {
                    // 本进程已确认 video_tab 可用：后续分集直接走它，省掉两次空响应 POST。
                    profile.recordTabPlayable()
                    return@withDeadline StreamLadder(rows)
                }
                empty.addSuppressed(
                    PlaybackDiagnosticException("video-tab-no-model codec-only ${trace.summary()}")
                )

                // 备用接入点必须与主接入点不同：PlayRetryPlan.hosts[0] 与 VideoTabLink.HOST
                // 是同一个域名，直接取 host(0) 会让下面的「换一台再取」退化成同域重放，
                // 分支恒不进入，报文里只剩 alternate-model 一步注定 200/0B 的 POST。
                val alternateHost = PlayRetryPlan.hosts.firstOrNull { it != VideoTabLink.HOST }
                    ?: VideoTabLink.HOST
                // 同一集在不同接入点可能下发不同档位：主接入点只剩 bytevc2 时，换一台再取一次。
                if (alternateHost != VideoTabLink.HOST) {
                    val retryRows = runCatching {
                        val request = VideoTabLink.request(
                            id, profile.values, clock(), profile.videoUa, profile.cookie, alternateHost,
                            deviceToken = profile.deviceToken,
                        )
                        VideoTabLink.parse(
                            fetchPlaybackModel(
                                request.newBuilder(), transport, trace, PlaybackRequestTrace.Stage.GET,
                            ),
                            id,
                        ) { model ->
                            FplayLink.ladder(model, transport, profile.videoUa, profile.cookie)
                        }
                    }.getOrNull().orEmpty()
                    if (retryRows.isNotEmpty()) {
                        profile.recordTabPlayable()
                        return@withDeadline StreamLadder(retryRows)
                    }
                    empty.addSuppressed(
                        PlaybackDiagnosticException(
                            "video-tab-alternate-empty ${trace.summary()} host=${PlayRetryPlan.tag(alternateHost)}"
                        )
                    )
                }

                // The tab model can contain only bytevc2. The mobile model on the same host can supply HEVC.
                try {
                    MobilePlayback.ladder(
                        id, profile.values, http, MobilePlayback.signer, clock(), host = alternateHost,
                        userAgent = profile.playerUa,
                        cookie = profile.cookie, deviceToken = profile.deviceToken,
                    )
                } catch (alternate: IOException) {
                    RequestScope.ensureActive()
                    alternate.addSuppressed(empty)
                    alternate.addSuppressed(
                        PlaybackDiagnosticException(
                            "video-tab-no-compatible-source ${trace.summary()} alternate-model=${PlayRetryPlan.tag(alternateHost)}"
                        )
                    )
                    throw alternate
                }
            }
        }

    /**
     * 前台韧性取址：对齐桌面端 v1.2.32「本机设备取不到播放地址时自动换用备用设备」。
     *
     * 每轮换一套自洽画像并重新匿名注册（[PlaybackDeviceSession.rotate]），用新设备重试
     * default/v1 + 主链路。成功后 [rememberWorkingProfile] 固定该画像供下次冷启动优先复用。
     * 后台预取 [speculative] 绝不注册/轮换，只尝试已就绪身份一次。
     */
    fun streamLadderWithBackup(
        id: String,
        metadataAhead: List<String> = emptyList(),
        speculative: Boolean = false,
        onPrimaryEmpty: (() -> Unit)? = null,
    ): StreamLadder {
        val rounds = if (speculative) 1 else BACKUP_DEVICE_ROUNDS
        var lastFailure: IOException? = null
        for (round in 0 until rounds) {
            RequestScope.ensureActive()
            if (round > 0) {
                // 换备用设备：重新注册一套新身份。注册失败就停在当前轮，不消耗后续额度。
                if (!playbackSession.rotate(http)) break
                // 备用设备必须重新取址，不能复用旧设备留下的模型缓存。
                synchronized(upcomingPlaybackModels) { upcomingPlaybackModels.clear() }
            }
            // 锁定本轮身份：后续 default/v1、video_tab、备用 host 都用它，成功后也记住它。
            val roundProfile = playbackSession.existing()
                ?: if (speculative) throw IOException("播放设备尚未就绪") else playbackSession.profile(http)
            try {
                val ladder = streamLadderWithCompatibility(
                    id, metadataAhead, speculative,
                    if (round == 0) onPrimaryEmpty else null,
                    tryDefaultEndpoint = !speculative,
                    profileOverride = roundProfile,
                )
                if (!speculative) playbackSession.rememberWorkingProfile(roundProfile)
                return ladder
            } catch (empty: EmptyPlaybackResponseException) {
                lastFailure = empty
                // 业务码/限流类失败换设备也无用，立刻上抛；纯空响应才值得轮换。
                if (speculative || !empty.allPlaybackModelsEmpty) throw empty
            } catch (problem: IOException) {
                lastFailure = problem
                // 只有临时故障（超时/连接/5xx）值得换设备重试；业务拒绝（码错误、4xx、
                // 格式异常、无可用源）换设备也无用，立即上抛，避免无谓注册与等待。
                if (speculative) throw problem
                if (!PlayRetryPlan.temporary(problem)) {
                    // 「无可用片源」是唯一值得换协议再试的确定性结果：最后的 V6 链路走桌面端
                    // 画像与另一套接口，对同一集可能下发不同档位；其余拒绝换协议同样无用。
                    if (problem is PlaybackSourceException &&
                        problem.reason == PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE
                    ) break
                    throw problem
                }
            }
        }
        // 旧链路（Android 画像 + 旧 license）全部失败后，用桌面版 v1.2.24 实抓协议做最后一次取址。
        // 这次尝试沿用已注册身份的 device_id / iid，只替换协议上下文，不重新注册设备。
        if (!speculative || lastFailure != null) {
            try {
                val token = playbackSession.existing()?.deviceToken.orEmpty()
                return streamLadderDesktopV6(id, speculative = speculative, deviceToken = token)
            } catch (v6: IOException) {
                if (lastFailure == null) lastFailure = v6 else lastFailure!!.addSuppressed(v6)
            }
        }
        // 2026-12-17：红果主源全部失败后，换番茄身份（aid=1967 / com.dragon.read.next）
        // 重新注册并取址。同一份短剧 id 在两侧均由现网真机成功取回 video_model。
        if (!speculative && lastFailure != null && playbackSession.existing()?.profileTag != PlaybackDeviceProfiles.fanqie74932.tag) {
            val switched =
                try {
                    playbackSession.rotateTo(http, PlaybackDeviceProfiles.fanqie74932.tag)
                } catch (error: IOException) {
                    lastFailure!!.addSuppressed(error)
                    false
                }
            if (switched) {
                synchronized(upcomingPlaybackModels) { upcomingPlaybackModels.clear() }
                try {
                    return streamLadderDesktopV6(
                        id, speculative = speculative,
                        deviceToken = playbackSession.existing()?.deviceToken.orEmpty(),
                    )
                } catch (fanqie: IOException) {
                    lastFailure!!.addSuppressed(fanqie)
                }
            }
        }
        throw lastFailure ?: EmptyPlaybackResponseException("stage=backup-devices-exhausted")
    }

    /**
     * `video_tab` 取址（2026-12-03 起现网唯一可用的播放模型入口）。
     *
     * `POST /novel/player/video_model/v1/` 与 `multi_video_model/v1/` 对本仓库匿名身份
     * 一律回 `HTTP 200 + 0 字节`；`GET /reading/bookapi/video_tab/multi_video_model/v1/`
     * 用同一套 v5 签名可以稳定取回本集模型（无请求正文，签名只覆盖 query）。
     *
     * 播放地址由 [VideoTabLink] 构造，这里只负责传输、状态码分类与档位选择。
     */
    internal fun streamLadderVideoTab(
        id: String,
        maxQuality: Int = 1080,
        profile: PlaybackDeviceSession.Profile? = null,
    ): StreamLadder {
        RequestScope.ensureActive()
        val active = profile ?: playbackSession.existing() ?: playbackSession.profile(http)
        val request = VideoTabLink.request(
            id, active.values, clock(), active.videoUa, active.cookie,
            deviceToken = active.deviceToken,
        )
        val transport = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        val text = RequestScope.execute(transport.newCall(request)) { response ->
            if (!response.isSuccessful) throw ContentHttpException(response.code)
            response.body?.string().orEmpty()
        }
        val rows = VideoTabLink.parse(text, id) { model ->
            // 本集只下发 bytevc2 时改走 fallback_api（fplay）换 h265。
            FplayLink.ladder(model, transport, active.videoUa, active.cookie)
        }
        // 返回全部可解码档位：下游 StreamLadder.select 会按 maxQuality 与解码能力挑选，
        // 只留一档会丢掉「高码率不可解时退回低档」的余地。
        return StreamLadder(rows)
    }

    /**
     * 2026-12-03 桌面版 v1.2.24 实抓协议（V6）取址，用于既有链路全部失效时的最终降级。
     *
     * 旧链路（v3 / v5）用的是已换代 license 646637794 与 Android 画像；上游换代后
     * 这些请求返回空包。V6 用 openHarmony/74732 画像 + license 279266862，签名头只有
     * x-helios + x-medusa。设备 id / iid 仍来自本仓库匿名注册，不复用抓包身份。
     */
    internal fun streamLadderDesktopV6(
        id: String,
        maxQuality: Int = 1080,
        speculative: Boolean = false,
        deviceToken: String = "",
    ): StreamLadder {
        RequestScope.ensureActive()
        val identity = playbackSession.existing()
            ?: if (speculative) throw IOException("播放设备尚未就绪") else playbackSession.profile(http)
        // 用当前身份来源对应的 V6 画像：红果 8662 与番茄 1967 的 query 不能互换。
        val profile = PlaybackDeviceProfiles.v6For(identity.profileTag)
        val values = identity.values.toMap() + profile.fields
        val now = clock()
        val anonymous = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        val errors = mutableListOf<IOException>()
        // v1.2.38 桌面版接入点集合：主域之后追加 lq / api3 扩展域，最后一轮取址多几次机会。
        val hosts = listOf(DesktopLinkV6.HOST) + PlayRetryPlan.extendedHosts
        for (host in hosts) {
            val request = DesktopLinkV6.multiRequest(listOf(id), values, values.getValue("device_id"), now,
                cookie = identity.cookie, deviceToken = deviceToken, host = host)
            val result = runCatching { DesktopLinkV6.fetch(anonymous, request) }
                .mapCatching { DesktopLinkV6.parse(it, id) }
                .mapCatching { ladder ->
                    val picked = PlaybackModels.pick(ladder.map {
                        StreamInfo(it.url, it.key, it.quality.toString(), it.backupUrl)
                    }, maxQuality)
                    StreamLadder(ladder.filter { it.url == picked.url })
                }
            if (result.isSuccess) return result.getOrThrow()
            result.exceptionOrNull()?.let { errors += it as IOException }
            RequestScope.ensureActive()
        }
        throw errors.lastOrNull() ?: EmptyPlaybackResponseException("stage=v6-no-source")
    }

    /** Retained legacy transport for compatibility regression coverage. */
    internal fun legacyStreamLadderWithCompatibility(id: String, metadataAhead: List<String> = emptyList(), speculative: Boolean = false): StreamLadder {
        try {
            return streamLadder(id, metadataAhead, speculative)
        } catch (error: IOException) {
            RequestScope.ensureActive()
            if (!(error is EmptyPlaybackResponseException ||
                    error is ContentHttpException && error.statusCode in listOf(401, 403))) throw error
            if (speculative) {
                // Reuse an already registered device; background work must never register or rotate one.
                val device = devices.existing() ?: throw error
                try {
                    return RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(2)) { playerLadder(id, device) }
                } catch (fallback: IOException) {
                    RequestScope.ensureActive()
                    fallback.addSuppressed(error)
                    throw fallback
                }
            }
            try {
                // Registration and retries remain inside the existing playback deadline.
                val device = RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(8)) { devices.obtain() }
                return RequestScope.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(8)) {
                    try { playerLadder(id, device) } catch (empty: EmptyPlaybackResponseException) {
                        if (!empty.allPlaybackModelsEmpty) throw empty
                        RequestScope.ensureActive()
                        val replacement = try { devices.refreshEmpty(device) } catch (registration: IOException) {
                            RequestScope.ensureActive()
                            empty.addSuppressed(PlaybackDiagnosticException("compat-reg=failed"))
                            empty.addSuppressed(registration)
                            throw empty
                        }
                        if (replacement == null) {
                            empty.addSuppressed(PlaybackDiagnosticException("compat-reg=cooldown"))
                            throw empty
                        }
                        synchronized(upcomingPlaybackModels) { upcomingPlaybackModels.clear() }
                        try { playerLadder(id, replacement) } catch (again: IOException) {
                            RequestScope.ensureActive()
                            if (again is DeviceRejectedException && again.identityExpired) devices.rejectReplacement(replacement)
                            again.addSuppressed(PlaybackDiagnosticException("compat-reg=ok"))
                            again.addSuppressed(empty)
                            throw again
                        }
                    } catch (rejected: DeviceRejectedException) {
                        if (!rejected.identityExpired) throw rejected
                        RequestScope.ensureActive()
                        synchronized(upcomingPlaybackModels) { upcomingPlaybackModels.clear() }
                        val replacement = devices.refreshRejected(device)
                        try { playerLadder(id, replacement) } catch (again: DeviceRejectedException) {
                            if (again.identityExpired) devices.rejectReplacement(replacement)
                            throw again
                        }
                    }
                }
            } catch (fallback: IOException) {
                RequestScope.ensureActive()
                fallback.addSuppressed(error)
                throw fallback
            }
        }
    }

    /** 读取一集的可播档位；前台按会话路径健康度选择，后台只轻量准备一次。 */
    @JvmOverloads
    fun streamLadder(id: String, metadataAhead: List<String> = emptyList(), speculative: Boolean = false): StreamLadder {
        require(id.matches(Regex("[0-9]{1,30}")))
        require(metadataAhead.size <= 2 && metadataAhead.all { it.matches(Regex("[0-9]{1,30}")) })
        val firstRead = synchronized(requestedPlaybackModels) {
            val first = requestedPlaybackModels.add(id)
            while (requestedPlaybackModels.size > 64) requestedPlaybackModels.remove(requestedPlaybackModels.first())
            first
        }
        // 后续模型仅在内存保留 60 秒，领取即移除；失败重试不会反复复用同一个旧地址。
        val cached =
            synchronized(upcomingPlaybackModels) {
                val now = clock()
                upcomingPlaybackModels.entries.removeAll { now - it.value.savedAt !in 0..60_000 }
                upcomingPlaybackModels.remove(id)?.entry
            } ?: playbackSession.takeModel(id, playbackModelOwner, clock()).takeIf { firstRead }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(if (speculative) 2000 else 8000)
        val entry =
            cached
                ?: RequestScope.withDeadline(deadline) {
                    val ids = (listOf(id) + metadataAhead).distinct()
                    // 单集接口优先；旧批量接口仅保留为有界兼容回退，两者复用注册身份。
                    val trace = PlaybackRequestTrace()
                    fun transport(fresh: Boolean = false): OkHttpClient {
                        val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                        if (remaining <= 0) throw java.net.SocketTimeoutException("播放信息读取超时")
                        return http.newBuilder()
                            .connectTimeout(minOf(remaining, 4000), TimeUnit.MILLISECONDS)
                            .readTimeout(minOf(remaining, 4000), TimeUnit.MILLISECONDS)
                            .callTimeout(remaining, TimeUnit.MILLISECONDS)
                            .apply { if (fresh) connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)) }
                            .build()
                    }
                    val previousIdentity = playbackSession.profile(transport())
                    // 后台不消耗前台失败额度，也不触发注册；前台按已知失效状态恢复一次。
                    fun refreshIdentity(previous: PlaybackDeviceSession.Profile): PlaybackDeviceSession.Profile {
                        RequestScope.ensureActive()
                        val rotationGeneration = synchronized(playbackIdentityLock) {
                            // 失败注册五秒后允许后续前台调用再试；替代身份仍失败则至少冷却三十秒。
                            // 只在后续请求中重新开放额度，不新增后台定时循环。
                            val cooldown = if (playbackRotationResult == false) 5_000L else 30_000L
                            if (emptyPlaybackRotated && playbackRotationResult != null &&
                                clock() - playbackRotationAt >= cooldown) {
                                emptyPlaybackRotated = false
                                playbackRotationResult = null
                            }
                            if (!speculative && !emptyPlaybackRotated) {
                                emptyPlaybackRotated = true
                                playbackRotationAt = clock()
                                playbackFailureGeneration
                            } else null
                        }
                        if (rotationGeneration != null) {
                            try {
                                val ready = playbackSession.rotate(transport(), previous)
                                RequestScope.ensureActive()
                                synchronized(playbackIdentityLock) {
                                    if (playbackFailureGeneration == rotationGeneration) {
                                        playbackRotationResult = ready
                                        playbackRotationAt = clock()
                                    }
                                }
                            } catch (error: IOException) {
                                synchronized(playbackIdentityLock) {
                                    if (playbackFailureGeneration == rotationGeneration) {
                                        emptyPlaybackRotated = false
                                        playbackRotationResult = null
                                        playbackFailureGeneration++
                                    }
                                }
                                throw error
                            }
                        }
                        return playbackSession.profile(transport())
                    }
                    val shouldRefresh = !speculative && (synchronized(playbackIdentityLock) {
                        emptyPlaybackRounds >= IDENTITY_ROTATE_ROUNDS
                    } || previousIdentity.routes.exhausted(clock()))
                    var identity = if (shouldRefresh) refreshIdentity(previousIdentity) else previousIdentity
                    val plan = identity.routes.plan(clock(), speculative)
                    val pendingRoutes = java.util.ArrayDeque(plan)
                    val payload =
                        """{"biz_param":{"detail_page_version":0,"device_level":1,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":${JSONArray(ids)}}}"""
                            .toByteArray()
                    var current: JSONObject? = null
                    var responseMap: JSONObject? = null
                    var lastError: IOException? = null
                    var allEmpty = plan.isNotEmpty()
                    var postCount = 0
                    var emptyPosts = 0
                    var attempts = 0
                    while (attempts < (if (speculative) 1 else 4)) {
                        if (pendingRoutes.isEmpty()) {
                            // 已知路径全部为空时，在本轮剩余额度内恢复身份，不先弹错误再重跑整轮。
                            if (!speculative && identity.routes.exhausted(clock())) {
                                val replacement = refreshIdentity(identity)
                                if (replacement !== identity) {
                                    identity = replacement
                                    pendingRoutes.addAll(identity.routes.plan(clock(), false))
                                }
                            }
                            if (pendingRoutes.isEmpty()) break
                        }
                        val route = pendingRoutes.removeFirst()
                        val attempt = attempts++
                        val client = transport(fresh = attempt > 0)
                        if (!route.single) postCount++
                        try {
                            val row = if (route.single) {
                                singleVideoModel(id, identity, trace, client)
                            } else {
                                val request = playbackRequest(
                                    "https://${route.host}/novel/player/multi_video_model/v1/",
                                    identity, body = payload,
                                )
                                val body = fetchPlaybackModel(request, client, trace, PlaybackRequestTrace.Stage.POST)
                                val data = try { JSONObject(body) } catch (_: Exception) {
                                    throw IOException("播放信息格式异常")
                                }
                                val code = data.optInt("Code", data.optInt("code", 0))
                                if (code != 0) throw IOException("播放接口暂不可用（错误码 $code）")
                                val map = data.optJSONObject("data") ?: throw IOException("播放信息为空")
                                responseMap = map
                                map.optJSONObject(id) ?: (if (ids.size == 1)
                                    map.keys().asSequence().mapNotNull { map.optJSONObject(it) }.firstOrNull() else null)
                                    ?: throw IOException("播放信息为空")
                            }
                            // 只有模型结构有效才记为健康，HTTP 200 或非空正文不能代表播放成功。
                            val model = row.optJSONObject("video_model") ?: runCatching { JSONObject(row.str("video_model")) }.getOrNull()
                            if (model == null || (model.optJSONArray("video_list")?.length() ?: 0) == 0 && !model.has("fallback_api"))
                                throw IOException("播放信息格式异常")
                            current = row
                            RequestScope.ensureActive()
                            identity.offerModel(id, row, playbackModelOwner, clock())
                            identity.routes.success(route, clock())
                            if (!speculative) resetPlaybackFailures()
                            break
                        } catch (error: IOException) {
                            RequestScope.ensureActive()
                            if (error is PlaybackServiceBackoffException ||
                                error is ContentHttpException && error.statusCode in 400..499 ||
                                error is PlaybackModelRejectedException && error.code != 100103) throw error
                            lastError = error
                            val empty = error is EmptyPlaybackResponseException
                            allEmpty = allEmpty && empty
                            if (!route.single && empty) emptyPosts++
                            if (route.single || empty || PlayRetryPlan.temporary(error)) identity.routes.failed(route, clock(), empty)
                            // 单集接口明确不支持该参数时可回退；拒绝/限流已在上方停止。批量格式错误不盲试。
                            if (!route.single && !PlayRetryPlan.temporary(error)) throw error
                        } finally {
                            if (attempt > 0) client.connectionPool.evictAll()
                        }
                    }
                    if (current == null) {
                        RequestScope.ensureActive()
                        if (!speculative) synchronized(playbackIdentityLock) {
                            emptyPlaybackRounds = if (allEmpty || postCount > 0 && emptyPosts == postCount) emptyPlaybackRounds + 1 else 0
                        }
                        val error = lastError
                        if (error == null || error is EmptyPlaybackResponseException) {
                            val rotation = synchronized(playbackIdentityLock) {
                                if (!emptyPlaybackRotated) "" else " rotated=1 reg=" +
                                    when (playbackRotationResult) { true -> "ok"; false -> "failed"; null -> "pending" }
                            }
                            throw EmptyPlaybackResponseException(
                                (if (plan.isEmpty()) "route=cooldown" else trace.summary()) + rotation,
                            )
                        }
                        throw error
                    }
                    val map = responseMap ?: JSONObject()
                    synchronized(upcomingPlaybackModels) {
                        ids.drop(1).forEach { next ->
                            map.optJSONObject(next)
                                ?.takeIf { row ->
                                    val model = row.opt("video_model")
                                    (model is JSONObject ||
                                        model is String && model.isNotBlank()) &&
                                        row.toString().toByteArray(Charsets.UTF_8).size <=
                                            256 * 1024
                                }
                                ?.let {
                                    upcomingPlaybackModels[next] =
                                        UpcomingPlaybackModel(it, clock())
                                }
                        }
                        while (upcomingPlaybackModels.size > 6) upcomingPlaybackModels.remove(
                            upcomingPlaybackModels.keys.first()
                        )
                    }
                    current
                }
        val model = entry.optJSONObject("video_model") ?: JSONObject(entry.str("video_model"))
        if (cached != null && !speculative) resetPlaybackFailures()
        // The current model already carries plain media URLs, dimensions and CENC keys.
        // Only use the legacy fallback endpoint when this shape has no usable rendition.
        val inline =
            model.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { row ->
                runCatching {
                        val meta = row.optJSONObject("video_meta") ?: return@runCatching null
                        val encryption =
                            row.optJSONObject("encrypt_info") ?: return@runCatching null
                        val codec = meta.str("codec_type").lowercase()
                        val url = cleanUrl(row.str("main_url"))
                        if (
                            codec.isBlank() ||
                                codec in setOf("bytevc2", "bvc2") ||
                                (!url.startsWith("https://") && !url.startsWith("http://"))
                        )
                            return@runCatching null
                        val width = dimension(meta, "vwidth", "width") ?: return@runCatching null
                        val height = dimension(meta, "vheight", "height") ?: return@runCatching null
                        val key =
                            encryption
                                .str("spade_a")
                                .takeIf(String::isNotBlank)
                                ?.let(MediaCrypto::deriveKey)
                        if (
                            key == null &&
                                encryption.opt("encrypt") !in listOf(false, 0, "0", "false")
                        )
                            return@runCatching null
                        Rendition(
                            qualityNumber(meta.str("definition")),
                            codec,
                            width,
                            height,
                            url,
                            key,
                        )
                    }
                    .getOrNull()
            }
        if (inline.isNotEmpty()) return StreamLadder(inline)
        val raw = model.opt("fallback_api")
        val fallback =
            when (raw) {
                is JSONObject -> raw.str("fallback_api")
                is JSONArray -> raw.optString(0)
                else ->
                    runCatching { JSONObject(raw.toString()).str("fallback_api") }
                        .getOrDefault(raw.toString())
            }
        if (!fallback.startsWith("https://")) throw IOException("播放地址格式异常")
        var info =
            playbackJson(text(fallback), "video-info").optJSONObject("video_info")?.optJSONObject("data")
                ?: throw IOException("没有播放资源")
        var videoList = info.optJSONObject("video_list") ?: throw IOException("没有可用清晰度")
        val offered = videoList.keys().asSequence().mapNotNull(videoList::optJSONObject).toList()
        if (offered.isNotEmpty() && offered.all {
                it.str("main_url").isNotBlank() &&
                    it.str("codec_type").lowercase() in setOf("bytevc2", "bvc2")
            }) {
            // 官方播放器有 force_codec 和 codec_type=0 的兼容路径。仅全档 bytevc2 时
            // 额外读取一次；参数名不保证返回 h264，必须继续按实际模型与视频轨道选档。
            val compatible = fallback.toHttpUrl().newBuilder()
                .setQueryParameter("codec_type", "0")
                .setQueryParameter("force_codec", "h264")
                .build().toString()
            info = playbackJson(text(compatible), "compatible-video-info").optJSONObject("video_info")?.optJSONObject("data")
                ?: throw IOException("没有播放资源")
            videoList = info.optJSONObject("video_list") ?: throw IOException("没有可用清晰度")
        }
        // ByteVC2 resources can expose playable audio but no video track in Android's MP4
        // extractor.
        // Keep missing legacy codec labels usable, but never select a known incompatible variant.
        val rows =
            videoList
                .keys()
                .asSequence()
                .mapNotNull { k -> videoList.optJSONObject(k)?.let { k to it } }
                .filter {
                    it.second.str("main_url").isNotEmpty() &&
                        it.second.str("codec_type").lowercase() !in setOf("bytevc2", "bvc2")
                }
                .map { (k, o) ->
                    Triple(
                        qualityNumber(
                            o.str("quality_desc").ifEmpty {
                                o.str("height").ifEmpty {
                                    o.str("vheight").ifEmpty { o.str("quality").ifEmpty { k } }
                                }
                            }
                        ),
                        k,
                        o,
                    )
                }
                .sortedByDescending { it.first }
                .toList()
        val seed = info.str("key_seed")
        // A broken rendition entry must not take down otherwise playable siblings.
        val renditions =
            rows.mapNotNull { (quality, _, o) ->
                runCatching {
                        var url = cleanUrl(o.str("main_url"))
                        if (seed.isNotEmpty()) url = MediaCrypto.decryptUrl(url, decode64(seed))
                        if (!url.startsWith("https://") && !url.startsWith("http://"))
                            return@runCatching null
                        Rendition(
                            quality,
                            o.str("codec_type").lowercase(),
                            dimension(o, "vwidth", "width"),
                            dimension(o, "vheight", "height"),
                            url,
                            o.str("spade_a").takeIf { it.isNotEmpty() }?.let(MediaCrypto::deriveKey),
                        )
                    }
                    .getOrNull()
            }
        if (renditions.isEmpty()) throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        return StreamLadder(renditions)
    }

    private fun dimension(o: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            val value = o.optInt(key, 0)
            if (value > 0) return value
        }
        return null
    }

    private val devices = PlayerDeviceSource(http)
    internal fun registeredStream(id: String, maxQuality: Int = 1080): StreamInfo {
        require(id.matches(Regex("[0-9]{1,30}")))
        for(attempt in 0..1) {
            try { return playerStream(id,maxQuality) }
            catch(e: DeviceRejectedException) { devices.invalidate() }
            catch(e: Exception) { if(Thread.currentThread().isInterrupted) throw e; break }
        }
        return currentStream(id,maxQuality)
    }
    internal fun currentStream(id: String, maxQuality: Int = 1080): StreamInfo {
        require(id.matches(Regex("[0-9]{1,30}")))
        val signed=signer.sign("https://api5-normal-sinfonlineb.fqnovel.com/reading/bookapi/video_tab/multi_video_model/v1/",VendorConstants.device + mapOf("video_id" to id,"video_id_type" to "0","device_level" to "1","need_all_video_definition" to "1","need_mp4_align" to "0","use_os_player" to "0","video_platform" to "1024","source" to "0","from_video_id" to ""))
        val data=try { JSONObject(playbackText(signed.url,signed)) } catch(e: org.json.JSONException) {
            throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        }
        PlaybackModels.checkStatus(data)
        val map=data.optJSONObject("data") ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val model=PlaybackModels.model(map.optJSONObject("video_model_data") ?: map,id) ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val direct=PlaybackModels.candidates(model)
        if(direct.isNotEmpty()) return PlaybackModels.pick(direct,maxQuality)
        val fallback=PlaybackModels.fallback(model) ?: throw PlaybackSourceException(PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE)
        val response=try { JSONObject(playbackText(fallback)) } catch(e: org.json.JSONException) {
            throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        }
        PlaybackModels.checkStatus(response)
        val info=response.optJSONObject("video_info")?.optJSONObject("data")
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        return PlaybackModels.pick(PlaybackModels.candidates(info),maxQuality)
    }

    /** Playback-only HTTP classification; catalog/search transport stays unchanged. */
    private fun playbackText(url: String, signed: Signer.Request? = null): String {
        val request=Request.Builder().url(url).header("User-Agent",VendorConstants.VIDEO_UA).header("Accept-Language","zh-CN,zh;q=0.9")
        signed?.headers?.forEach { (key,value) -> request.header(key,value) }
        signed?.body?.let { request.post(it.toRequestBody("application/json; charset=utf-8".toMediaType())) }
        return RequestScope.execute(http.newCall(request.build())) { response ->
            if(response.code in 400..499 && response.code !in setOf(408,429))
                throw PlaybackSourceException(PlaybackSourceException.Reason.HTTP_REJECTED,response.code)
            if(!response.isSuccessful) throw IOException("播放请求失败（HTTP ${response.code}）")
            val body=response.body ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            val limit=16*1024*1024
            if(body.contentLength()>limit) throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192); val input=body.byteStream()
            while(out.size()<=limit) { val count=input.read(buffer); if(count<0) break; out.write(buffer,0,count) }
            if(out.size()>limit) throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
            String(out.toByteArray(),Charsets.UTF_8)
        }
    }
    private fun playerStream(id: String, maxQuality: Int): StreamInfo {
        val selected = playerLadder(id).select(maxQuality)
            ?: throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val stream = selected.toStreamInfo()
        return if (selected.quality > maxQuality) stream.copy(quality = stream.quality + "（兼容资源）") else stream
    }

    private fun playerLadder(id: String, device: PlayerDevice = devices.obtain()): StreamLadder {
        val rows = mutableListOf<Rendition>()
        var rejected = false
        var identityExpired = false
        var sawResponse = false
        var emptyModels = 0
        val trace = PlaybackRequestTrace()
        var transportFailure: Exception? = null
        val requests = listOf(
            Triple(PlayerDeviceSource.substituteDevice(PlayerDeviceSource.SHORTPLAY_URL, device), PlayerDeviceSource.shortplayBody(id), mapOf("User-Agent" to "com.dragon.read", "Content-Type" to "application/json; charset=utf-8")),
            Triple(PlayerDeviceSource.substituteDevice(PlayerDeviceSource.PHOENIX_URL, device), PlayerDeviceSource.phoenixBody(id), mapOf("User-Agent" to VendorConstants.VIDEO_UA, "Accept" to "application/json; charset=utf-8,application/x-protobuf", "Content-Type" to "application/json", "x-xs-from-web" to "0", "sdk-version" to "2")),
        )
        for ((index, request) in requests.withIndex()) {
            val (url, body, headers) = request
            try {
                val signed = PlayerSigner.headers(url.substringAfter('?', ""), body)
                val data = playbackJson(fetch(url, headers + signed, body, trace,
                    if (index == 0) PlaybackRequestTrace.Stage.COMPAT_SHORT else PlaybackRequestTrace.Stage.COMPAT_MULTI), "compatibility-model")
                val code = data.optInt("code", data.optInt("Code", 0))
                if (code != 0) trace.rejected(code)
                if (code == 10001 || code == 10002 || code == 110001) throw DeviceRejectedException("播放接口拒绝该设备", identityExpired = true)
                sawResponse = true
                if(code!=0) throw IOException("播放接口拒绝请求（错误码 $code）")
                val payload=data.optJSONObject("data") ?: JSONObject()
                val model=PlaybackModels.model(payload,id) ?: continue
                for (model in listOf(model)) {
                    rows += PlaybackModels.renditions(model)
                    val fallbackUrl = StreamModels.fallbackApiUrl(model)
                    if (fallbackUrl.startsWith("https://")) runCatching {
                        val fallback = playbackJson(fetch(fallbackUrl, mapOf("User-Agent" to PlayerDeviceSource.FALLBACK_USER_AGENT, "Accept-Language" to "zh-CN,zh;q=0.9"), null), "compatibility-video-info")
                        val info = fallback.optJSONObject("video_info")?.optJSONObject("data")
                        if (info != null) rows += PlaybackModels.renditions(info)
                    }.onFailure { if (it is IOException) transportFailure = it }
                }
            } catch (e: EmptyPlaybackResponseException) { emptyModels++; transportFailure = e }
            catch (e: DeviceRejectedException) { rejected = true; identityExpired = identityExpired || e.identityExpired }
            catch (e: Exception) { if(Thread.currentThread().isInterrupted) throw e; transportFailure = e }
        }
        if (rows.isEmpty()) {
            if (rejected) throw DeviceRejectedException("播放设备已被上游拒绝", identityExpired).apply {
                addSuppressed(PlaybackDiagnosticException("stage=compatibility-model ${trace.summary()}"))
            }
            if (transportFailure is EmptyPlaybackResponseException) throw EmptyPlaybackResponseException(
                "${transportFailure.detail ?: "stage=compatibility-model"} ${trace.summary()}", emptyModels == requests.size)
            transportFailure?.addSuppressed(PlaybackDiagnosticException("stage=compatibility-model ${trace.summary()}"))
            if (!sawResponse) throw transportFailure ?: IOException("播放接口暂不可用")
            throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集").apply {
                addSuppressed(PlaybackDiagnosticException("stage=compatibility-model ${trace.summary()}"))
            }
        }
        return StreamLadder(rows.distinctBy { it.url })
    }

    private fun fetch(url: String, headers: Map<String, String>, body: ByteArray?,
        trace: PlaybackRequestTrace? = null, stage: PlaybackRequestTrace.Stage = PlaybackRequestTrace.Stage.GET): String {
        val request = Request.Builder().url(url).header("Accept-Language", "zh-CN,zh;q=0.9")
        headers.forEach { (k, v) -> request.header(k, v) }
        body?.let { request.post(it.toRequestBody("application/json; charset=UTF-8".toMediaType())) }
        var observed = false
        return try { RequestScope.execute(http.newCall(request.build())) { response ->
            if (!response.isSuccessful) {
                trace?.response(stage, request.build().url.host, response.code, null, response.protocol)
                observed = true
            }
            if (response.code == 401 || response.code == 403) throw DeviceRejectedException("播放请求被拒绝（HTTP ${response.code}）")
            if (!response.isSuccessful) throw IOException("内容请求失败（HTTP ${response.code}）")
            val bodyStream = response.body ?: throw IOException("内容响应为空")
            if (bodyStream.contentLength() > 16 * 1024 * 1024) throw IOException("内容响应过大")
            val input = bodyStream.byteStream(); val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (out.size() <= 16 * 1024 * 1024) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
            if (out.size() > 16 * 1024 * 1024) throw IOException("内容响应过大")
            trace?.response(stage, request.build().url.host, response.code, out.size(), response.protocol)
            observed = true
            val content = String(out.toByteArray(), Charsets.UTF_8)
            // An explicit upstream backoff is not evidence of a stale identity.
            if (trace != null && content.isBlank() && !response.header("Retry-After").isNullOrBlank())
                throw PlaybackServiceBackoffException()
            content
        } } catch (error: IOException) {
            if (!observed) trace?.failed(stage, request.build().url.host, error)
            throw error
        }
    }
    companion object {
        @Volatile var deviceStore: PlayerDeviceStore? = null
        fun extractRouter(html: String): JSONObject {
            val marker = html.indexOf("_ROUTER_DATA")
            if (marker < 0) throw IOException("页面没有内容数据")
            val first = html.indexOf('{', marker)
            if (first < 0) throw IOException("页面数据格式错误")
            var depth = 0
            var quoted = false
            var escaped = false
            for (i in first until html.length) {
                val ch = html[i]
                if (quoted) {
                    if (escaped) escaped = false
                    else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
                    continue
                }
                when (ch) {
                    '"' -> quoted = true
                    '{',
                    '[' -> depth++
                    '}',
                    ']' -> {
                        depth--
                        if (depth == 0) return JSONObject(html.substring(first, i + 1))
                    }
                }
            }
            throw IOException("页面数据不完整")
        }

        fun qualityNumber(value: String): Int =
            Regex("2160|1440|1080|720|576|540|480|360").find(value)?.value?.toInt()
                ?: mapOf("1920" to 1080, "1280" to 720, "1024" to 576, "854" to 480, "640" to 360)[
                    value]
                ?: value.toIntOrNull()
                ?: 0
    }
}
