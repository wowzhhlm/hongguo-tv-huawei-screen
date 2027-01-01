// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

// 官方 App 排行榜（mainRank）数据：两级标签与 real 接口。
//
// 2027-01-02 用户抓包（鸿蒙红果 7.4.9.32，HttpShark01-2_01_05_55.har）确认：
// 首页响应 `cell_view.cell_selector.outer_row` 下发全部一级分类与子榜 id；
// 榜单内容由 `GET /reading/bookapi/bookmall/cell/change/v:version/` 按
// `tab_type=26` + `selected_items`（一级）+ `sub_selected_items`（子榜）返回，
// 响应结构 `data.cell_view.cell_data[].video_data[0]`（与推荐流同族，无 video_detail）。

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** 官方 App 排行榜一级分类（对应首页 `cell_selector` 的 `selected_items`）。 */
enum class RankChannel(val label: String, val selectedItems: String) {
    ALL("全部", "all"),
    COMIC("漫剧", "comic_series_rank"),
    HUMAN("真人剧", "human"),
    AI("AI剧", "ai_playlet");

    /** 该分类下的子榜，顺序与官方配置一致。 */
    val boards: List<RankBoard>
        get() = RankBoard.entries.filter { it.channel == this }
}

/**
 * 官方 App 排行榜子榜（对应 `sub_selected_items`）。顺序与抓包下发的
 * `cell_selector` 配置一致：全部 8 榜、漫剧 6 榜、真人剧 8 榜、AI剧 8 榜。
 */
enum class RankBoard(val channel: RankChannel, val label: String, val subId: String) {
    ALL_RECOMMEND(RankChannel.ALL, "推荐榜", "ranklist_hot_sc"),
    ALL_HOT(RankChannel.ALL, "热播榜", "ranklist_hot_play_sc"),
    ALL_PRESTIGE(RankChannel.ALL, "臻果榜", "ranklist_prestige"),
    ALL_NEW(RankChannel.ALL, "新剧榜", "ranklist_new_rank_sc"),
    ALL_SEARCH(RankChannel.ALL, "热搜榜", "ranklist_hot_search_sc"),
    ALL_CHASE(RankChannel.ALL, "追更榜", "ranklist_chase_update"),
    ALL_MUST(RankChannel.ALL, "必看榜", "ranklist_must_watch"),
    ALL_FOLLOWED(RankChannel.ALL, "收藏榜", "ranklist_followed"),

    COMIC_RECOMMEND(RankChannel.COMIC, "推荐榜", "comic_series_hot_rank"),
    COMIC_HOT(RankChannel.COMIC, "热播榜", "comic_series_hot_play"),
    COMIC_PRESTIGE(RankChannel.COMIC, "臻果榜", "comic_series_prestige"),
    COMIC_NEW(RankChannel.COMIC, "新剧榜", "comic_series_new_rank"),
    COMIC_SUBSCRIBE(RankChannel.COMIC, "预约榜", "comic_series_subscribe"),
    COMIC_SEARCH(RankChannel.COMIC, "热搜榜", "comic_series_hot_search"),

    HUMAN_RECOMMEND(RankChannel.HUMAN, "推荐榜", "human_hot_sc"),
    HUMAN_HOT(RankChannel.HUMAN, "热播榜", "human_hot_play"),
    HUMAN_PRESTIGE(RankChannel.HUMAN, "臻果榜", "human_prestige"),
    HUMAN_NEW(RankChannel.HUMAN, "新剧榜", "human_new_rank"),
    HUMAN_SUBSCRIBE(RankChannel.HUMAN, "预约榜", "human_subscribe"),
    HUMAN_SEARCH(RankChannel.HUMAN, "热搜榜", "human_hot_search"),
    HUMAN_MUST(RankChannel.HUMAN, "必看榜", "human_must_watch"),
    HUMAN_FOLLOWED(RankChannel.HUMAN, "收藏榜", "human_followed"),

    AI_RECOMMEND(RankChannel.AI, "推荐榜", "ai_playlet_hot_sc"),
    AI_HOT(RankChannel.AI, "热播榜", "ai_playlet_hot_play"),
    AI_PRESTIGE(RankChannel.AI, "臻果榜", "ai_playlet_prestige"),
    AI_NEW(RankChannel.AI, "新剧榜", "ai_playlet_new_rank"),
    AI_SUBSCRIBE(RankChannel.AI, "预约榜", "ai_playlet_subscribe"),
    AI_SEARCH(RankChannel.AI, "热搜榜", "ai_playlet_hot_search"),
    AI_MUST(RankChannel.AI, "必看榜", "ai_playlet_must_watch"),
    AI_FOLLOWED(RankChannel.AI, "收藏榜", "ai_playlet_followed");

    /** 预约榜条目尚未上线：没有分集与详情页，走预约而不是播放详情。 */
    val isReservation: Boolean
        get() = subId.endsWith("_subscribe")

    /**
     * 推荐榜按账号「观看/互动/兴趣」个性化排序（官方页面明示）：同一账号在不同
     * 设备、甚至同一设备两次刷新都会不同。未登录的匿名设备身份拿到的列表与
     * 手机账号不一致属服务端风控决策，无法用参数对齐。
     */
    val personalized: Boolean
        get() = label == "推荐榜"
}

/** 一个 App 榜单的快照（与官网 SSR 的 [SiteRankSnapshot] 分离，数据源不同）。 */
data class RankSnapshot(val board: RankBoard, val items: List<Series>, val ranking: ComicRanking) {
    // Website tags mix genres with content types and cast/character names.
    // Only known genre tokens can become filters; never infer genres from prose.
    val topics: List<String>
        get() =
            items
                .flatMap { topics(it) }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
                )
                .map { it.key }

    fun filtered(topic: String) =
        if (topic.isBlank()) items else items.filter { topic in topics(it) }

    private fun topics(item: Series) =
        item.tags.split(" · ").map(String::trim).filter { it in genreTopics }.distinct()

    companion object {
        // Deliberately conservative: unknown metadata stays on the card,
        // but must not create a new filter.
        private val genreTopics =
            setOf(
                "都市", "都市修仙", "玄幻", "仙侠", "修仙", "武侠", "奇幻", "科幻",
                "穿越", "重生", "逆袭", "系统", "脑洞", "异能", "末世", "游戏", "电竞",
                "古装", "古风", "古代", "历史", "宫廷", "宫斗", "宅斗", "权谋", "民国", "年代",
                "爱情", "言情", "现言", "古言", "甜宠", "虐恋", "暗恋", "恋爱", "婚恋",
                "闪婚", "先婚后爱", "破镜重圆", "总裁", "霸总", "豪门", "豪门恩怨",
                "家庭", "家族", "亲情", "萌宝", "女性", "女性成长", "大女主",
                "职场", "校园", "青春", "成长", "励志", "创业", "现实", "乡村", "农村",
                "剧情", "喜剧", "搞笑", "轻喜剧", "治愈", "悬疑", "推理", "探案", "犯罪",
                "复仇", "战神", "神医", "赘婿", "高手下山", "热血", "动作", "冒险", "战斗",
                "大男主",
            )
    }
}

/**
 * 官方 App 排行榜数据源：走已登录/匿名注册身份的 signed 请求
 * `GET /reading/bookapi/bookmall/cell/change/v:version/`（tab_type=26 + 两级标签 id），
 * 一页 10–12 条，按 `next_offset` 翻页到 `has_more=false`。
 */
class RankFeed(
    private val http: OkHttpClient,
    private val account: AccountCredentials? = null,
    private val session: PlaybackDeviceSession,
    private val debugLog: ((String) -> Unit)? = null,
) {
    private val accountHttp =
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    fun snapshot(board: RankBoard): RankSnapshot {
        val identity = session.profile(accountHttp)
        val items = mutableListOf<Series>()
        val positions = linkedMapOf<String, RankPosition>()
        val seen = mutableSetOf<String>()
        var offset = 0
        var sessionId = ""
        var rankVersion = ""
        var subtitle = ""
        var pages = 0
        val limit = 200
        while (pages < MAX_PAGES && items.size < limit) {
            val result = fetch(board, identity, offset, sessionId, rankVersion)
            if (result.optInt("code", -1) != 0)
                throw IOException("榜单暂不可用（错误码 ${result.optInt("code", -1)}）")
            val data = result.optJSONObject("data") ?: throw IOException("榜单数据格式已变化")
            if (pages == 0) {
                val titles =
                    data.optJSONObject("cell_view")?.optJSONArray("cell_data")?.objects()
                        ?.mapNotNull { cell ->
                            cell.optJSONArray("video_data")?.objects()?.firstOrNull()
                                ?.let { it.str("title").ifBlank { it.str("series_name") } }
                        }
                        ?.take(5)
                        .orEmpty()
                debugLog?.invoke(
                    "board=${board.subId} sel=${board.channel.selectedItems} off=$offset " +
                        "dev=${identity.values["device_platform"]}/${identity.values["device_model"]} " +
                        "aid=${identity.values["aid"]} app=${identity.values["app_name"]} " +
                        "ch=${identity.values["channel"]} hasToken=${identity.cookie.isNotBlank()} " +
                        "hasAccount=${account != null} sess=${sessionId.isNotEmpty()} " +
                        "next=${data.optInt("next_offset", 0)} more=${data.optBoolean("has_more", false)} " +
                        "top=${titles.joinToString(" / ")}"
                )
            }
            if (subtitle.isBlank()) subtitle = boardSubtitle(data, board)
            val added = parsePage(data, offset, board, items, positions, seen)
            sessionId = data.str("session_id").ifBlank { sessionId }
            rankVersion = data.str("rank_version").ifBlank { rankVersion }
            val next = data.optInt("next_offset", 0)
            val more = data.optBoolean("has_more", false)
            pages++
            if (added == 0 || !more || next <= offset || next > 1_000_000) break
            offset = next
        }
        if (items.isEmpty()) throw IOException("榜单暂未返回可展示的作品，请稍后重试")
        return RankSnapshot(board, items, ComicRanking(positions, 1, subtitle))
    }

    /**
     * 官方每榜文案（如「1月1日已更新·基于红果观看/互动以及个人兴趣排序」）：
     * 随响应的 cell_selector 配置下发，位于一级分类 sub_cell_selector 的子榜条目 sub_title。
     */
    private fun boardSubtitle(data: JSONObject, board: RankBoard): String {
        val selector =
            data.optJSONObject("cell_view")?.optJSONObject("cell_selector") ?: return ""
        val channels = selector.optJSONObject("outer_row")?.optJSONArray("items") ?: return ""
        for (channel in channels.objects()) {
            val subs =
                channel.optJSONObject("sub_cell_selector")?.optJSONObject("outer_row")
                    ?.optJSONArray("items") ?: continue
            for (sub in subs.objects()) {
                if (sub.str("selector_item_id") == board.subId) return sub.str("sub_title")
            }
        }
        return ""
    }

    private fun fetch(
        board: RankBoard,
        identity: PlaybackDeviceSession.Profile,
        offset: Int,
        sessionId: String,
        rankVersion: String,
    ): JSONObject {
        val values = LinkedHashMap<String, String>()
        identity.values.forEach { (key, value) -> if (key in QUERY_FIELDS) values[key] = value }
        // 2027-01-02 对齐手机真机抓包（鸿蒙 7 / 7.4.9.32 / LEM-AL50 / openHarmony）：
        // 此前用 Android xiaomi14 画像且缺 device_model / package / rom_version /
        // screen_width_px 等十余个字段，推荐榜返回与手机端完全不同的剧目；
        // 现取鸿蒙真机画像注册身份，并补齐手机请求中的全部业务字段。
        val phoneStyle = identity.values["device_platform"] == "openHarmony"
        values["tab_type"] = "26"
        values["last_tab_type"] = "26"
        values["tab_index"] = "0"
        values["last_tab_index"] = "0"
        values["selected_items"] = board.channel.selectedItems
        values["sub_selected_items"] = board.subId
        values["offset"] = offset.toString()
        values["need_personal_recommend"] = "1"
        values["compliance_status"] = "0"
        values["client_req_type"] = "2"
        values["client_template"] = "2"
        values["cell_id"] = RANK_CELL_ID
        values["cell_sub_id"] = "0"
        values["page"] = "0"
        values["limit"] = "0"
        values["rank_sub_info_id"] = "0"
        values["source_tab_type"] = "0"
        values["search_tab_type"] = "0"
        values["unlimited_selector_change_type"] = "2"
        values["cold_start_session"] = "0"
        values["is_horizontal_screen"] = "false"
        values["background_selected_items"] = ""
        values["panel_selected_items"] = ""
        values["reader_single_col_from_ip_strategy"] = "false"
        values["celebrity_user_id"] = ""
        values["screen_width_px"] = "3550"
        for (key in ZERO_FIELDS) values.putIfAbsent(key, "0")
        values["disable_digg_stat"] = "false"
        values["support_gender_list"] = "false"
        if (sessionId.isNotEmpty()) values["session_id"] = sessionId
        values["rank_version"] = rankVersion
        val base = "$HOST$PATH"
        val now = System.currentTimeMillis()
        val signed =
            identity.recommendationSigner({ now }, values)
                .signPlayback(base, values, now = now, includeTicket = !phoneStyle)
        val request =
            Request.Builder()
                .url(signed.url)
                .header("Accept", "application/json")
                .header("X-XS-From-Web", "0")
                .header("Sdk-Version", "2")
        signed.headers.forEach { (key, value) -> request.header(key, value) }
        request.header("User-Agent", identity.appUa)
        val cookie = account?.cookie?.takeIf { it.isNotBlank() } ?: identity.cookie
        if (cookie.isNotBlank()) request.header("Cookie", cookie)
        return RequestScope.execute(accountHttp.newCall(request.build())) { response ->
            if (!response.isSuccessful) throw IOException("榜单请求失败（HTTP ${response.code}）")
            val body = response.body ?: throw IOException("榜单接口响应为空")
            if (body.contentLength() > RESPONSE_LIMIT) throw IOException("榜单接口响应过大")
            val bytes = body.bytes()
            if (bytes.size > RESPONSE_LIMIT) throw IOException("榜单接口响应过大")
            val text = String(bytes, Charsets.UTF_8)
            if (text.isBlank()) throw IOException("榜单接口返回空响应，请稍后重试")
            JSONObject(text)
        }
    }

    private fun parsePage(
        data: JSONObject,
        baseOffset: Int,
        board: RankBoard,
        items: MutableList<Series>,
        positions: MutableMap<String, RankPosition>,
        seen: MutableSet<String>,
    ): Int {
        val cells = data.optJSONObject("cell_view")?.optJSONArray("cell_data") ?: return 0
        var added = 0
        for (cell in cells.objects()) {
            val video = cell.optJSONArray("video_data")?.objects()?.firstOrNull() ?: continue
            val id = video.str("series_id").ifBlank { video.str("book_id") }
            val title = video.str("title").ifBlank { video.str("series_name") }
            if (!id.matches(Regex("[0-9]{1,30}")) || title.isBlank() || !seen.add(id)) continue
            // `recommend_info.rank` 是页内编号（每页 offset 都从 1 重新开始，实测 01:07 与
            // 03:24 两轮抓包一致）；全局名次由响应跨页顺序决定（RecommendText 数值跨页递减），
            // 所以用累计收录序号作为全局名次，避免第 2 页起出现重复的「第 1 名」。
            val rank = items.size + 1
            val secondary =
                video
                    .optJSONArray("secondary_info_list")
                    ?.objects()
                    ?.map { it.str("content") }
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
            val recText =
                runCatching { JSONObject(video.str("rec_text_item")) }
                    .getOrNull()
                    ?.str("RecommendText")
                    .orEmpty()
            val heat =
                recText.ifBlank {
                    secondary
                        .firstOrNull { it.contains("热度") || it.contains("期待") || it.contains("推荐") }
                        .orEmpty()
                }
            val subscribeText = secondary.firstOrNull { it.contains("预约") }.orEmpty()
            val expectedText = secondary.firstOrNull { it.contains("上线") }.orEmpty()
            val metrics = secondary.filter { it != "预告" }.joinToString(" · ")
            val episodeCount = video.optInt("episode_cnt", 0)
            val badge =
                if (episodeCount > 0) "全 $episodeCount 集"
                else video.str("sub_title").substringBefore("·").ifBlank { "" }
            val tags = categoryNames(video).take(5).joinToString(" · ")
            items +=
                Series(
                    id = id,
                    title = title,
                    cover = cleanUrl(video.str("cover")),
                    description = video.str("video_desc"),
                    badge = badge,
                    tags = tags,
                    heatText = heat,
                    metricsText = metrics,
                    reservationOnly = board.isReservation || subscribeText.isNotEmpty(),
                    expectedPublishText = expectedText,
                    subscribeText = subscribeText,
                    vertical = video.optBoolean("vertical", false),
                )
            positions[id] = RankPosition(rank, heat, metrics)
            added++
        }
        return added
    }

    private fun categoryNames(video: JSONObject): List<String> {
        val raw = video.str("category_schema")
        if (raw.isBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return array.objects().map { it.str("name") }.filter { it.isNotBlank() }
    }

    companion object {
        const val HOST = "https://api5-normal-sinfonlinea.fqnovel.com"
        const val PATH = "/reading/bookapi/bookmall/cell/change/v:version/"
        private const val RANK_CELL_ID = "7470092475068071998"
        private const val MAX_PAGES = 20
        private const val RESPONSE_LIMIT = 4 * 1024 * 1024

        /** 与真机抓包一致的设备公共字段白名单（来自 PlaybackProfile 注册画像）。 */
        private val QUERY_FIELDS =
            setOf(
                "need_personal_recommend", "compliance_status", "version_code", "klink_egdi",
                "iid", "device_id", "device_model", "device_platform", "language", "os_api",
                "update_version_code", "device_brand", "device_type", "display_name",
                "rom_version", "package", "resolution", "app_name", "ssmix", "os",
                "density_dpi", "cdid", "channel", "os_version", "app_version", "version_name",
                "aid", "dragon_device_type", "oaid",
            )

        /** 抓包中恒为 0 的占位字段（服务端仍接收）。 */
        private val ZERO_FIELDS =
            listOf(
                "app_launch_times", "author_id", "book_comment_id", "category_id",
                "current_chapter_num", "ecom_category_id", "ecom_impression_start_time",
                "ecom_refresh_type", "ecom_sort_by", "feed_recommend_mode",
                "forum_payload_version", "forum_switch_closed", "genre", "genre_type",
                "idol_tag_id", "inner_algo", "inner_category_id", "item_id",
                "pad_column_cover", "pad_column_detail", "page_entry_time", "plan_id",
                "post_id", "related_book_id", "sub_genre", "sub_tag_id", "tag_id",
                "total_chapter_num", "web_page_version_code", "video_tab_cold_start",
            )
    }
}
