// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

// 推荐流接口适配：处理推荐请求、分页游标和内容结果。

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 快照里保留的“最近已展示”数量：冷启动据此跳过前段时间看过的作品，同时避免去重集合过大导致推荐池被判空。 */
private const val SNAPSHOT_SEEN_LIMIT = 24

/** 单页请求的最大尝试次数（含过滤/去重跳页）；正常 3 次，整页被过滤时最多放宽到 9 次。 */
private const val MAX_FEED_ATTEMPTS = 9

/** Pagination cursor; only bounded, account/source-scoped snapshots are used for cold starts. */
class RecommendationCursor
internal constructor(
    @Volatile internal var session: String = "",
    @Volatile internal var offset: Int = 0,
) {
    internal val seen = linkedSetOf<String>()
    internal var expectedPage = 1
    internal var lastPage = 0
    internal var lastResult: CatalogPage? = null
    /** 生成快照时的推荐策略标识；策略或数据源变化后旧游标失效。 */
    @Volatile var policy: String = ""
    /** 玄幻优先推荐池的找剧筛选游标；null 表示从第一页开始。 */
    @Volatile var discovery: DiscoveryCursor? = null
    internal data class CellFlow(val cellId: String, val planId: String, val versionTag: String)
    @Volatile internal var cellFlow: CellFlow? = null
    internal var needsBootstrap = false
    @Volatile internal var unsignedFallback = false
    @Volatile internal var signedProfile: PlaybackDeviceSession.Profile? = null

    /** 推荐策略切换：丢弃旧会话、偏移与去重集合，从新策略的冷启动内容重新开始。 */
    fun restartForPolicy(policy: String) {
        restartServer()
        lastPage = 0
        lastResult = null
        expectedPage = 1
        synchronized(seen) { seen.clear() }
        discovery = null
        this.policy = policy
    }

    internal fun restartServer() {
        session = ""
        offset = 0
        cellFlow = null
        needsBootstrap = false
    }

    fun nextBatch(restartSession: Boolean = false) =
        RecommendationCursor(if (restartSession) "" else session, if (restartSession) 0 else offset)
            .also {
                it.remember(seenIds())
                if (!restartSession) {
                    it.policy = policy
                    it.discovery = discovery
                    it.cellFlow = cellFlow
                    it.needsBootstrap = needsBootstrap
                    it.unsignedFallback = unsignedFallback
                    it.signedProfile = signedProfile
                }
            }

    // UI 展示记录与后台分页共用集合；单独锁集合，不能让 UI 等待 page() 的网络锁。
    internal fun seenIds(): Set<String> = synchronized(seen) { seen.toSet() }

    internal fun remember(ids: Collection<String>) {
        synchronized(seen) {
            seen.addAll(ids)
            while (seen.size > 540) seen.remove(seen.first())
        }
    }

    /**
     * 冷启动续刷用的最小快照：分页会话、offset 与最近看过的 ID。不含任何凭据。
     *
     * 同进程可继续使用原服务端会话；跨进程或换注册身份后重读入口，
     * 保留最近去重记录，避免重新播放同一批冷启动作品。
     */
    fun snapshot(): String =
        JSONObject()
            .put("schema", 2)
            .put("unsignedFallback", unsignedFallback)
            .put("cellFlow", cellFlow?.let {
                JSONObject().put("cellId", it.cellId).put("planId", it.planId).put("versionTag", it.versionTag)
            })
            .put("policy", policy)
            .put("discovery", discovery?.let {
                JSONObject().put("offset", it.offset).put("session", it.session).put("page", it.page)
            })
            .put("session", session)
            .put("offset", offset)
            .put("seen", JSONArray(seenIds().toList().takeLast(SNAPSHOT_SEEN_LIMIT)))
            .toString()

    /** 记录一部已在首页展示过的作品；冷启动时用它跳过重复内容。 */
    fun markSeen(id: String) {
        if (id.isBlank() || id.length > 32) return
        remember(listOf(id))
    }

    /** 最近已展示的作品 ID（供找剧池按最近已展示滑窗去重）。 */
    fun seenSnapshot(): Set<String> = seenIds()

    /** 是否已经刷出进度（有服务端会话或非零 offset）；用于判断要不要接着上次继续。 */
    val hasProgress: Boolean
        get() = session.isNotEmpty() || offset > 0

    /** 恢复 [snapshot]；格式不合法或数值越界时返回 false，调用方按新会话处理。 */
    fun restore(value: String): Boolean {
        val saved = runCatching { JSONObject(value) }.getOrNull() ?: return false
        val savedSession = saved.optString("session")
        val savedOffset = saved.optInt("offset", 0)
        if (savedSession.length > 4096 || savedOffset !in 0..1_000_000 ||
            savedSession.any { it == '\r' || it == '\n' || it == '\u0000' }) return false
        val savedFlow = saved.optJSONObject("cellFlow")
        val flow = savedFlow?.let {
            val cellId = it.optString("cellId")
            val planId = it.optString("planId")
            val versionTag = it.optString("versionTag")
            if (!cellId.matches(Regex("[1-9][0-9]{0,29}")) ||
                !planId.matches(Regex("[1-9][0-9]{0,29}")) ||
                versionTag.length > 4096 || versionTag.any { ch -> ch == '\r' || ch == '\n' || ch == '\u0000' }) return false
            CellFlow(cellId, planId, versionTag)
        }
        session = savedSession
        offset = savedOffset
        cellFlow = flow
        discovery =
            saved.optJSONObject("discovery")?.let {
                runCatching {
                    DiscoveryCursor(
                        it.optInt("offset", 0),
                        it.optString("session"),
                        it.optInt("page", 0),
                    )
                }.getOrNull()
            }
        policy = saved.optString("policy")
        signedProfile = null
        unsignedFallback = saved.optBoolean("unsignedFallback", false)
        // 旧快照没有单列续刷信息，重新读取入口元数据但保留去重，不能一直沿用错误分页。
        needsBootstrap = saved.optInt("schema", 1) < 2 && hasProgress
        synchronized(seen) {
            seen.clear()
            // 旧版本快照可能存了几百个 seen：恢复时只保留最近一小段，避免冷启动池被去重集合判空。
            val restored = mutableListOf<String>()
            saved.optJSONArray("seen")?.let { rows ->
                for (i in 0 until minOf(rows.length(), 540)) {
                    rows.optString(i).takeIf(String::isNotBlank)?.let { restored += it }
                }
            }
            restored.takeLast(SNAPSHOT_SEEN_LIMIT).forEach { seen += it }
        }
        return true
    }

    /**
     * A local starter page, with no persisted server session. The next read starts a new server
     * session at offset zero and filters these already-displayed IDs as usual.
     */
    @Synchronized
    fun restoreStarter(page: CatalogPage): Boolean {
        if (
            expectedPage != 1 ||
                lastPage != 0 ||
                offset != 0 ||
                session.isNotBlank() ||
                seenIds().isNotEmpty() ||
                page.items.isEmpty()
        )
            return false
        remember(page.items.map { it.id })
        lastResult = page
        lastPage = 1
        expectedPage = 2
        return true
    }
}

/** 有效推荐批次耗尽或连续重复，需要用户主动重新获取当前来源。 */
class NoNewRecommendationsException(val rememberedCount: Int = 0) : IOException("推荐接口未返回新作品，请稍后再试")

/**
 * 推荐链路诊断输出：默认丢弃（单测/Probe 不输出），App 层把 [sink] 接到 logcat。
 * 只输出路径、画像标签、条数与竖屏计数，不含 Cookie/签名等凭据。
 */
object FeedTrace {
    @Volatile var sink: ((String) -> Unit)? = null
    internal fun log(message: String) {
        sink?.invoke(message)
    }
}

/** Official App feed, not the public website's sorted category list. No behavior reporting. */
class RecommendationFeed(
    private val http: OkHttpClient,
    private val account: AccountCredentials? = null,
    private val cursor: RecommendationCursor = RecommendationCursor(),
    private val category: DramaCategory? = null,
    private val playbackSession: PlaybackDeviceSession? = null,
    /** 首页推荐 tab 类型：16=推荐流，36=漫剧，39=真人剧（与桌面版 tab 列表一致）。 */
    private val tabType: String = "16",
    /** 单条过滤（隐藏竖屏）；整页都被过滤掉时不报“没有新作品”，而是续读下一页。 */
    private val accept: (Series) -> Boolean = { true },
) {
    private val accountHttp =
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    fun page(page: Int): CatalogPage =
        synchronized(cursor) {
            require(page in 1..100)
            if (page == cursor.lastPage) return@synchronized checkNotNull(cursor.lastResult)
            if (page != cursor.expectedPage) throw IOException("推荐已刷新，请重新获取")
            if (category == null && cursor.needsBootstrap) cursor.restartServer()
            var attempt = 0
            var budget = 3
            while (attempt < budget && attempt < MAX_FEED_ATTEMPTS) {
                val hostIndex = attempt
                attempt++
                val signed = category == null && playbackSession != null && !cursor.unsignedFallback
                val identity = if (signed) {
                    RequestScope.ensureActive()
                    playbackSession!!.profile(accountHttp).also {
                        RequestScope.ensureActive()
                        // 服务端分页会话随注册身份使用；换身份或进程恢复后重读入口，保留去重。
                        if (cursor.signedProfile !== it && cursor.hasProgress) cursor.restartServer()
                        cursor.signedProfile = it
                    }
                } else null
                // 2026-12-17 实抓（红果 7.4.9.32 / openHarmony，#702）：
                // 首页「猜你喜欢」推荐必须按真机 query/UA 原样请求。旧实现写死 Android 74332、
                // 缺 tab_index / req_rank_algo / last_session_video_tab_type 等参数并带
                // `_rticket`，服务端只回 3 条裁剪内容且排序与手机端不一致。
                val params =
                    if (signed) signedFeedParams(identity!!.values, cursor)
                    else legacyParams(cursor)
                // 主域之外再备两个可用的同族域名：110 一类校验/限流错误换路比反复打同一节点更容易
                // 逃出去（与播放接口的换路策略一致）。
                val host = FEED_HOSTS[hostIndex % FEED_HOSTS.size]
                val flow = if (category == null) cursor.cellFlow else null
                // 未注册身份（旧签名链路）没有真机 query 构造器，单元续刷字段在这里补。
                if (flow != null && !signed) {
                    params["cell_id"] = flow.cellId
                    params["plan_id"] = flow.planId
                    params["version_tag"] = flow.versionTag
                    params["client_template"] = "7"
                    params["change_type"] = "0"
                    params["client_req_type"] = "2"
                    params["filter_ids"] = cursor.seenIds().joinToString(",")
                }
                val request =
                    if (category == null) {
                        // 首屏按真机走 tab；后续续刷走同一推荐单元的 cell/change。
                        val path =
                            if (flow == null) "/reading/bookapi/bookmall/tab/v1/"
                            else "/reading/bookapi/bookmall/cell/change/v1/"
                        val url = "$host$path".toHttpUrl().newBuilder()
                        params.forEach { (key, value) -> url.addQueryParameter(key, value) }
                        Request.Builder().url(url.build())
                    } else {
                        val genre =
                            if (category == DramaCategory.COMIC) "comic_series" else "short_play"
                        val selector = JSONObject().put("genre", JSONArray().put(genre))
                        listOf(
                                "sort",
                                "gender",
                                "category_dim_theme",
                                "category_dim_role",
                                "category_dim_epoch",
                                "online_time",
                                "creation_status",
                            )
                            .forEach { selector.put(it, JSONArray()) }
                        val body =
                            JSONObject()
                                .put(
                                    "req_scene",
                                    if (category == DramaCategory.COMIC) "comic_series"
                                    else "default",
                                )
                                .put("offset", cursor.offset)
                                .put("limit", 24)
                                .put("req_type", "only_content")
                                .put("need_selector_panel", false)
                                .put("client_req_type", if (cursor.offset == 0) 3 else 2)
                                .put("session_id", cursor.session)
                                .put("filter_ids", cursor.seenIds().joinToString(","))
                                .put("select_items", selector)
                                .toString()
                                .toByteArray()
                        val device = VendorConstants.device + params
                        val query =
                            params.filterKeys {
                                it !in
                                    setOf(
                                        "tab_type",
                                        "bottom_tab_type",
                                        "landing_bottom_tab_type",
                                        "offset",
                                        "client_req_type",
                                        "session_id",
                                    )
                            }
                        val signed =
                            Signer(device = device)
                                .sign(
                                    "$host/reading/distribution/category/landpage/v/",
                                    query,
                                    body,
                                )
                        Request.Builder()
                            .url(signed.url)
                            .post(
                                body.toRequestBody("application/json; charset=utf-8".toMediaType())
                            )
                            .apply { signed.headers.forEach { (key, value) -> header(key, value) } }
                    }
                request
                    .header(
                        "User-Agent",
                        if (signed) identity!!.appUa
                        else "com.dragon.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C)",
                    )
                    .header("Accept", "application/json")
                    .header("X-XS-From-Web", "0")
                    .header("Sdk-Version", "2")
                account?.cookie?.takeIf { it.isNotBlank() }?.let { request.header("Cookie", it) }
                if (identity != null) {
                    RequestScope.ensureActive()
                    val values = params
                    val base = request.build().url.newBuilder().query(null).build().toString()
                    val now = System.currentTimeMillis()
                    val phoneStyle = identity.values["device_platform"] == "openHarmony"
                    val signature = identity.recommendationSigner({ now }, values)
                        .signPlayback(
                            base,
                            values,
                            now = now,
                            // 抓包 #702/#569：openHarmony 推荐 query 不含 `_rticket`/`ts`。
                            includeTicket = !phoneStyle,
                        )
                    request.url(signature.url)
                    signature.headers.forEach { (key, value) -> request.header(key, value) }
                    request.header("User-Agent", identity.appUa)
                    request.header("Cookie", account?.cookie?.takeIf { it.isNotBlank() } ?: identity.cookie)
                }
                val result =
                    RequestScope.execute(accountHttp.newCall(request.build())) { response ->
                        JSONObject(feedResponse(response))
                    }
                val parsed =
                    try {
                        when {
                            category != null -> parseCategory(result)
                            flow != null -> parseCell(result)
                            else -> parse(result, tabType)
                        }
                    } catch (problem: Exception) {
                        // 110 一类错误多来自服务端判定旧分页会话不合法的限流/校验：丢掉旧
                        // session 与 offset 从头拉一次，否则用户只能等下次刷新才恢复。
                        val code = result.optInt("code", -1)
                        FeedTrace.log("HGFEED page=$page error code=$code msg=${result.optString("message").take(80)} signed=$signed")
                        // 账号推荐历史上存在设备校验 110；仅对此明确拒绝保留原 Cookie 只读兼容路径。
                        if (signed && code == 110) {
                            cursor.unsignedFallback = true
                            cursor.restartServer()
                            continue
                        }
                        if (code != 0 && cursor.session.isNotEmpty() && problem is IOException) {
                            cursor.restartServer()
                            continue
                        }
                        throw problem
                    }
                FeedTrace.log(
                    "HGFEED page=$page signed=$signed tab=$tabType " +
                        "route=${if (category != null) "landpage" else if (flow != null) "cell" else "tab"} " +
                        "fallback=${cursor.unsignedFallback} code=${result.optInt("code", -1)} " +
                        "items=${parsed.first.items.size} vertical=${parsed.first.items.count { it.vertical }} " +
                        "profile=${identity?.profileTag} " +
                        "flow=${cursor.cellFlow?.let { "${it.cellId}/${it.planId}" }} offset=${cursor.offset}"
                )
                val nextSession = parsed.second.ifBlank { cursor.session }
                val discoveredFlow = if (category == null && flow == null) cellFlow(result, tabType) else null
                cursor.offset = when {
                    flow != null -> {
                        val next = result.optJSONObject("data")?.optLong("next_offset", -1) ?: -1
                        if (next <= cursor.offset || next > 1_000_000)
                            throw IOException("推荐续页游标未前进，请重新获取")
                        next.toInt()
                    }
                    discoveredFlow != null -> 0
                    category == null -> cursor.offset + maxOf(1, rawVideoCount(result, tabType))
                    else -> result.getJSONObject("data").optInt("next_offset", cursor.offset + parsed.first.items.size)
                }
                cursor.session = nextSession
                if (discoveredFlow != null) cursor.cellFlow = discoveredFlow
                val seen = cursor.seenIds()
                val accepted = parsed.first.items.filter(accept)
                val fresh = parsed.first.copy(items = accepted.filter { it.id !in seen })
                cursor.remember(parsed.first.items.map { it.id })
                // 游标已经按对应协议推进，整页重复时继续读取下一批，不重复请求同一偏移。
                if (fresh.items.isEmpty()) {
                    // 整页都是被过滤掉的竖屏内容：多给几次续读预算，避免首屏直接判“没有新作品”。
                    if (accepted.isEmpty()) budget = minOf(budget + 2, MAX_FEED_ATTEMPTS)
                    continue
                }
                cursor.expectedPage = page + 1
                cursor.lastPage = page
                cursor.lastResult = fresh
                return@synchronized fresh
            }
            throw NoNewRecommendationsException(cursor.seenIds().size)
        }

    /**
     * 真机红果首页推荐 query（抓包 #702）：设备字段全部取自注册画像，再叠加 tab 上下文。
     * `user_agent` 只作为请求头，真实 query 里没有该参数。
     */
    private fun signedFeedParams(
        values: Map<String, String>,
        cursor: RecommendationCursor,
    ): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        // 只保留真机 #702 query 出现的设备字段：注册画像里的 player_so_load / host_abi /
        // manifest_version_code 等扩展字段真机推荐请求不带，混入后服务端直接回 200 + 0B。
        values.forEach { (key, value) -> if (key in FEED_QUERY_FIELDS) out[key] = value }
        // 真机是 openHarmony，但匿名注册身份缺少真机 App 下发的长 x-tt-token，带
        // `device_platform=openHarmony` 会被静默拒绝（200 + 0 字节）；服务端在
        // android 标识下仍按 os=openHarmony 与其余真机字段返回与手机一致的推荐流。
        out["device_platform"] = "android"
        val first = cursor.offset == 0 && cursor.session.isEmpty()
        out["tab_index"] = "0"
        out["last_tab_index"] = "0"
        out["tab_type"] = tabType
        out["last_tab_type"] = tabType
        out["offset"] = cursor.offset.toString()
        out["current_name"] = "false"
        out["gd_label"] = "false"
        out["app_mode"] = "0"
        out["client_req_type"] = if (first) "3" else "2"
        out["req_rank_algo"] = "0"
        out["req_rank_category_id"] = "0"
        out["bottom_tab_type"] = "7"
        out["landing_bottom_tab_type"] = "7"
        out["last_session_video_tab_type"] = tabType
        // 桌面版 v1.2.38 推荐流实抓参数：固定带 is_horizontal_screen=false，并补齐
        // stream_count / video_type_preferences_str / has_video_cache 等桌面版同款字段。
        // 内容横竖由注册画像（feed 专用 xiaomi14-73932 身份）与 tab 模板决定，不是开关：
        // 抓包已确认换画像即换内容类型，因此这里删除了原先误留的 horizontalScreen 死参数。
        out["is_horizontal_screen"] = "false"
        out["stream_count"] = "[{\"scene\":\"1\",\"StreamCount\":1,\"StreamType\":\"1\"}]"
        out["video_type_preferences_str"] = "[]"
        out["has_video_cache"] = "false"
        if (first) out["is_video_feed_tab_first_request_cold_start"] = "true"
        cursor.cellFlow?.let { flow ->
            out["cell_id"] = flow.cellId
            out["cell_sub_id"] = "0"
            out["plan_id"] = flow.planId
            out["version_tag"] = flow.versionTag
            out["change_type"] = "0"
            out["client_template"] = "7"
            out["tab_version"] = "double_col"
            out["unlimited_selector_change_type"] = "1"
        }
        if (cursor.session.isNotEmpty()) out["session_id"] = cursor.session
        return out
    }

    /** 未注册身份/分类推荐沿用的旧 Android 参数形态。 */
    private fun legacyParams(cursor: RecommendationCursor): LinkedHashMap<String, String> {
        val requestVersion = "73532"
        return linkedMapOf(
                "aid" to "8662",
                "app_name" to "novelread",
                "channel" to "update_64",
                "device_platform" to "android",
                "os" to "android",
                "ssmix" to "a",
                "device_type" to "25053RT47C",
                "device_brand" to "Redmi",
                "language" to "zh",
                "os_api" to "36",
                "os_version" to "16",
                "resolution" to "1280*2772",
                "dpi" to "520",
                "ac" to "wifi",
            )
            .apply {
                account?.let {
                    val allowed =
                        setOf(
                            "channel",
                            "device_platform",
                            "os",
                            "ssmix",
                            "device_type",
                            "device_brand",
                            "language",
                            "os_api",
                            "os_version",
                            "resolution",
                            "dpi",
                            "ac",
                        )
                    putAll(it.device.filterKeys { key -> key in allowed })
                    // 登录后不再带 device_id/iid：2026-11-03 实测带账号 Cookie 时
                    // 再塞登录用的固定设备号，feed 直接回 `110 ILLEGAL_ACCESS`；
                    // 只带 Cookie 返回 `0 SUCCESS`。设备身份由会话自身体现。
                }
                put("version_code", requestVersion)
                put("version_name", "7.3.5.32")
                put("manifest_version_code", requestVersion)
                put("update_version_code", requestVersion)
                put("tab_type", "16")
                put("bottom_tab_type", "7")
                put("landing_bottom_tab_type", "7")
                put("offset", cursor.offset.toString())
                put("client_req_type", if (cursor.offset == 0) "1" else "2")
                put("_rticket", System.currentTimeMillis().toString())
                if (cursor.session.isNotEmpty()) put("session_id", cursor.session)
            }
    }

    companion object {
        /**
         * TV 端封面优先用横版画面：`horiz_cover` → 首集视频帧 `cover` → 竖版海报 `series_cover`。
         * 竖版海报仅在横版字段缺失时兜底，避免推荐页整页呈现为竖长条。
         */
        private fun recommendationCover(row: JSONObject): String {
            val videos = row.optJSONArray("video_list")?.objects().orEmpty()
            val video =
                videos.firstOrNull { it.optInt("vid_index", -1) == 1 } ?: videos.firstOrNull()
            val candidates =
                listOf(
                    video?.str("horiz_cover").orEmpty(),
                    video?.str("cover").orEmpty(),
                    row.str("series_cover"),
                    row.str("cover"),
                )
            return cleanUrl(candidates.firstOrNull { it.isNotBlank() }.orEmpty())
        }

        /**
         * 首集是否为竖屏画面；仅作为排序信号，不改变可播性判断。
         *
         * 2026-12-17 抓包校正：推荐流真正的横竖屏标记在 `video_data[].vertical`
         * （同批 15 false / 2 true），而 `video_list[].vertical` 几乎全为 null。旧实现只读
         * `video_list` 并对缺失默认 false，等于把整页都判成横屏，横屏优先排序从未生效。
         * 这里优先用卡片外层信号，再回退到 `video_detail.video_list`，并对「明确竖屏」才返回 true，
         * 避免把缺字段的未知项误判为竖屏、反而挤掉真正的横屏。
         */
        private fun recommendationVertical(card: JSONObject, row: JSONObject): Boolean {
            // 外层 video_data.vertical 是推荐流里唯一有区分度的信号。
            if (card.has("vertical") && !card.isNull("vertical"))
                return card.optBoolean("vertical", false)
            if (row !== card && row.has("vertical") && !row.isNull("vertical"))
                return row.optBoolean("vertical", false)
            val videos = row.optJSONArray("video_list")?.objects().orEmpty()
            val video =
                videos.firstOrNull { it.optInt("vid_index", -1) == 1 } ?: videos.firstOrNull()
            return video?.optBoolean("vertical", false) ?: false
        }

        /** 推荐项的类型标签 `category_schema`，与详情页标签同格式，用于本地偏好加权。 */
        private fun recommendationTags(row: JSONObject): String {
            val raw = row.opt("category_schema")
            val array =
                when (raw) {
                    is JSONArray -> raw
                    is String ->
                        if (raw.trimStart().startsWith("[")) runCatching { JSONArray(raw) }.getOrNull()
                        else null
                    else -> null
                } ?: return ""
            return (0 until minOf(array.length(), 5))
                .mapNotNull { index ->
                    val item = array.optJSONObject(index)
                    (item?.str("name") ?: array.optString(index)).takeIf { it.isNotBlank() }
                }
                .distinct()
                .joinToString(" · ")
        }

        /**
         * The signed-in mall tab is personalized and far larger than account payloads; the strict 2
         * MiB account reader must not gate this feed.
         */
        private const val FEED_RESPONSE_LIMIT = 16 * 1024 * 1024L

        /** 真机推荐请求 query 里的设备字段白名单（红果 7.4.9.32 抓包 #702）。 */
        private val FEED_QUERY_FIELDS =
            setOf(
                "need_personal_recommend", "compliance_status", "version_code", "klink_egdi",
                "iid", "device_id", "device_model", "device_platform", "language", "os_api",
                "update_version_code", "device_brand", "device_type", "display_name",
                "rom_version", "package", "resolution", "app_name", "ssmix", "os",
                "density_dpi", "cdid", "channel", "os_version", "app_version", "version_name",
                "aid", "dragon_device_type", "oaid",
            )

        /** 推荐可用的同族域名；首选项沿用原来的 fqnovel 端点。 */
        private val FEED_HOSTS =
            listOf(
                "https://api5-normal-sinfonlinea.fqnovel.com",
                "https://api5-normal-hl.fqnovel.com",
                "https://api5-normal-lf.fqnovel.com",
            )

        internal fun feedResponse(response: okhttp3.Response): String {
            if (!response.isSuccessful) throw IOException("推荐请求失败（HTTP ${response.code}）")
            val body = response.body ?: throw IOException("推荐接口响应为空")
            if (body.contentLength() > FEED_RESPONSE_LIMIT) throw IOException("推荐接口响应过大")
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            val input = body.byteStream()
            while (out.size() <= FEED_RESPONSE_LIMIT) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            val bytes = out.toByteArray()
            if (bytes.size > FEED_RESPONSE_LIMIT) throw IOException("推荐接口响应过大")
            val text = String(bytes, Charsets.UTF_8)
            if (text.isBlank()) throw IOException("推荐接口返回空响应，请稍后重试")
            return text
        }

        /** 只接受服务端下发且标识完整的单列续刷上下文。 */
        private fun cellFlow(result: JSONObject, tabType: String = "16"): RecommendationCursor.CellFlow? {
            val tab = result.optJSONObject("data")?.optJSONArray("tab_item")?.objects()
                ?.firstOrNull { it.str("tab_type") == tabType } ?: return null
            if (!tab.optBoolean("bottom_unlimited")) return null
            val cellId = tab.optJSONArray("cell_data")?.optJSONObject(0)?.let {
                it.str("cell_id_str").ifBlank { it.str("cell_id") }
            }.orEmpty()
            val planId = tab.str("bookstore_id")
            val version = tab.str("version_tag")
            if (!cellId.matches(Regex("[1-9][0-9]{0,29}")) ||
                !planId.matches(Regex("[1-9][0-9]{0,29}")) || version.length > 4096 ||
                version.any { it == '\r' || it == '\n' || it == '\u0000' }) return null
            return RecommendationCursor.CellFlow(cellId, planId, version)
        }

        /** 将单元续刷响应归一化成现有卡片结构，首集核验与本地去重保持一致。 */
        internal fun parseCell(result: JSONObject): Pair<CatalogPage, String> {
            if (result.optInt("code", -1) != 0)
                throw IOException("推荐续刷暂不可用（错误码 ${result.optInt("code", -1)}）")
            val data = result.optJSONObject("data") ?: throw IOException("推荐续刷数据格式已变化")
            val view = data.optJSONObject("cell_view") ?: throw IOException("推荐续刷单元缺失")
            val cell = if (view.has("cell_data")) view else JSONObject().put("cell_data", JSONArray().put(view))
            val tab = JSONObject().put("tab_type", 16).put("session_id", data.str("session_id"))
                .put("cell_data", JSONArray().put(cell))
            val normalized = JSONObject().put("code", 0)
                .put("data", JSONObject().put("tab_item", JSONArray().put(tab)))
            // 单列响应的 has_more=false 仍可能带来新作品，由去重和最多三批尝试共同收敛。
            return parse(normalized)
        }

        internal fun parseCategory(result: JSONObject): Pair<CatalogPage, String> {
            if (result.optInt("code", -1) != 0)
                throw IOException("分类推荐暂不可用（错误码 ${result.optInt("code",-1)}）")
            val data = result.optJSONObject("data") ?: throw IOException("分类推荐数据格式已变化")
            val rows = data.optJSONArray("video_data")?.objects() ?: throw IOException("分类推荐列表缺失")
            // Normalize the known video_data card shapes through the same parser.
            val tab =
                JSONObject()
                    .put("tab_type", 16)
                    .put("session_id", data.str("session_id"))
                    .put(
                        "cell_data",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put(
                                        "cell_data",
                                        JSONArray()
                                            .put(JSONObject().put("video_data", JSONArray(rows))),
                                    )
                            ),
                    )
            val normalized =
                JSONObject()
                    .put("code", 0)
                    .put("data", JSONObject().put("tab_item", JSONArray().put(tab)))
            val parsed = parse(normalized)
            return parsed.first.copy(hasMore = data.optBoolean("has_more", true)) to parsed.second
        }

        /** 一次响应里实际下发的视频条数，用于推进服务端的按条 offset。 */
        internal fun rawVideoCount(result: JSONObject, tabType: String = "16"): Int {
            val tab =
                result.optJSONObject("data")?.optJSONArray("tab_item")?.objects()
                    ?.firstOrNull { it.str("tab_type") == tabType } ?: return 0
            val cells = tab.optJSONArray("cell_data") ?: return 0
            var count = 0
            for (i in 0 until cells.length()) {
                val inner = cells.optJSONObject(i)?.optJSONArray("cell_data") ?: continue
                for (k in 0 until inner.length()) {
                    count += inner.optJSONObject(k)?.optJSONArray("video_data")?.length() ?: 0
                }
            }
            return count
        }

        internal fun parse(result: JSONObject, tabType: String = "16"): Pair<CatalogPage, String> {
            if (result.optInt("code", -1) != 0)
                throw IOException("推荐暂不可用（错误码 ${result.optInt("code",-1)}），请稍后刷新")
            val tab =
                result.optJSONObject("data")?.optJSONArray("tab_item")?.objects()?.firstOrNull {
                    it.str("tab_type") == tabType
                } ?: throw IOException("推荐数据格式已变化 tabTypes=" + (result.optJSONObject("data")?.optJSONArray("tab_item")?.objects().orEmpty().joinToString(",") { it.str("tab_type") + ":" + it.str("title") }))
            val session = tab.str("session_id")
            if (session.length > 4096 || session.any { it == '\r' || it == '\n' || it == '\u0000' })
                throw IOException("推荐分页标记无效")
            // Pair<原始 video_data 卡片, 解包后的 video_detail>：外层卡片保留横竖屏信号。
            val rows =
                tab.optJSONArray("cell_data")?.objects().orEmpty().flatMap { cell ->
                    cell.optJSONArray("cell_data")?.objects().orEmpty().flatMap { card ->
                        card.optJSONArray("video_data")?.objects().orEmpty().map { outer ->
                            outer to (outer.optJSONObject("video_detail") ?: outer)
                        }
                    }
                }
            val items =
                rows
                    .mapNotNull { (outer, row) ->
                        val id = row.str("series_id").ifBlank { row.str("book_id") }
                        val title =
                            row.str("series_title")
                                .ifBlank { row.str("book_name") }
                                .ifBlank { row.str("title") }
                        if (!id.matches(Regex("[0-9]{1,24}")) || title.isBlank()) null
                        else
                            Series(
                                id,
                                title,
                                recommendationCover(row),
                                row.str("series_intro").ifBlank { row.str("video_desc") },
                                row.optInt("episode_cnt")
                                    .takeIf { it > 0 }
                                    ?.let { "共 $it 集" }
                                    .orEmpty(),
                                tags = recommendationTags(row),
                                followers =
                                    row.optLong("followed_cnt", row.optLong("favorite_cnt", 0))
                                        .coerceAtLeast(0),
                                plays = row.optLong("series_play_cnt", 0).coerceAtLeast(0),
                                // 手机端推荐流的热度分：优先 hot_score_data.score（HotScoreData），
                                // 兜底 hot_score；缺失时由首页详情回填补齐。
                                hotScore =
                                    row.optJSONObject("hot_score_data")?.optLong("score", 0)
                                        ?.takeIf { it > 0 }
                                        ?: row.optLong("hot_score", 0).coerceAtLeast(0),
                                vertical = recommendationVertical(outer, row),
                            )
                    }
                    .distinctBy { it.id }
            if (items.isEmpty()) throw IOException("推荐未返回可播放的剧集，请刷新重试")
            val hints =
                rows
                    .mapNotNull { (_, row) ->
                        val id = row.str("series_id").ifBlank { row.str("book_id") }
                        val first =
                            row.str("first_vid").ifBlank {
                                row.optJSONArray("video_list")
                                    ?.objects()
                                    ?.firstOrNull { it.optInt("vid_index") == 1 }
                                    ?.str("vid")
                                    .orEmpty()
                            }
                        val count = row.optInt("episode_cnt")
                        if (
                            id in items.map { it.id } &&
                                first.matches(Regex("[0-9]{1,30}")) &&
                                count > 0
                        )
                            id to TrialHint(first, count)
                        else null
                    }
                    .toMap()
            // Live offsets 0,1,2 return new cards despite false/missing has_more and
            // bottom_unlimited. This feed is not a category paginator. The caller stops
            // on duplicate-only batches and bounds each browse session to 100 pages.
            return CatalogPage(items, true, trialHints = hints) to session
        }
    }
}
