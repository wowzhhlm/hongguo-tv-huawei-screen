// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * 2026-12-03 桌面版 v1.2.24 实抓播放链路（协议代号 V6）。
 *
 * 与 v0.23.0 内置链路的三处硬差异，全部来自 HttpShark 抓包与播放器二进制静态分析：
 *  1. license 由 646637794 换代为 279266862（x-helios 314/314 样本反解一致）；
 *  2. 签名头集合精简为 x-helios + x-medusa，不再发送 x-khronos；
 *  3. 设备画像为 openHarmony / LEM-AL50 / 7.4.7.32，UA 为抓包中的 Cronet 串。
 *
 * 单集取址用 `POST /novel/player/video_model/v1/`，请求体必须带
 * `content_type = 1004` 与 `biz_param.need_all_video_definition = true,video_platform = 0`；
 * 批量取址用 `POST /novel/player/multi_video_model/v1/`，请求体为
 * `{"video_id":"id1,id2","biz_param":{"video_platform":1024}}`。
 *
 * 本对象只做请求构造和模型解析，网络错误分类与重试仍由调用方负责。
 */
internal object DesktopLinkV6 {
    const val HOST: String = "api5-normal-sinfonlineb.fqnovel.com"
    internal const val SINGLE_PATH = "/novel/player/video_model/v1/"
    internal const val MULTI_PATH = "/novel/player/multi_video_model/v1/"
    internal const val DETAIL_PATH = "/novel/player/multi_video_detail/v1/"
    /** 桌面版 v1.2.38 出现的详情预加载备选路径（请求体同 [detailBody]）。 */
    internal const val DETAIL_PRELOAD_PATH = "/novel/player/multi_video_detail/preload/v1"
    private val JSON: okhttp3.MediaType = "application/json".toMediaType()

    /** 抓包中详情请求的固定缩略图裁剪配置（base64 JSON）。 */
    internal const val IMAGE_SHRINK =
        "W3siaW1hZ2VfdHlwZSI6MywiaW1hZ2Vfd2lkdGgiOjkwMCwic2hyaW5rX3R5cGUiOjN9LHsiaW1hZ2VfdHlwZSI6NCwiaW1hZ2Vfd2lkdGgiOjU0LCJzaHJpbmtfdHlwZSI6NH1d"

    /** 2026-12-03 抓包 query 的完整键集合，顺序即签名拼接顺序。 */
    private val CAPTURED_KEYS = listOf(
        "need_personal_recommend", "compliance_status", "cdid", "klink_egdi", "os_version",
        "app_name", "channel", "os_api", "aid", "device_platform", "language",
        "update_version_code", "device_id", "density_dpi", "device_type", "ssmix",
        "version_name", "resolution", "app_version", "iid", "os", "device_brand",
        "display_name", "version_code", "device_model", "rom_version", "package",
        "dragon_device_type", "oaid",
    )

    /** 单集请求体，字段顺序与抓包一致（签名只覆盖 query 与 body 字节，顺序必须稳定）。 */
    internal fun singleBody(videoId: String): ByteArray =
        """{"video_id":"$videoId","biz_param":{"need_all_video_definition":true,"video_platform":0},"content_type":1004}"""
            .toByteArray(Charsets.UTF_8)

    /** 批量请求体：抓包中多集取址使用的精简形态。 */
    internal fun multiBody(videoIds: Collection<String>): ByteArray =
        """{"video_id":"${videoIds.joinToString(",")}","biz_param":{"video_platform":1024}}"""
            .toByteArray(Charsets.UTF_8)

    /**
     * 由已注册身份构造播放请求。身份的 device_id / iid 来自匿名注册，不能写死抓包值。
     * `profile` 必须是 [PlaybackDeviceProfiles] 的 openharmony-74732 画像，避免跨设备拼接。
     */
    internal fun request(
        path: String,
        body: ByteArray,
        values: Map<String, String>,
        deviceId: String,
        now: Long,
        cookie: String = "",
        deviceToken: String = "",
        androidV5: Boolean = false,
        host: String = HOST,
    ): Request {
        // 2026-12-17 抓包确认现网真机为 7.4.9.32，签名与 74732 同代；旧值保留兼容既有画像。
        require(values["version_code"] in setOf("74932", "74732", "73932")) { "V6 请求必须使用 74932/74732/73932 设备画像" }
        // 抓包 query 为 29 项封闭集合，不含 ac / host_abi / player_so_load /
        // is_android_pad_screen / manifest_version_code / pv_player 等 Android 字段，
        // 且用 density_dpi 而非 dpi。多项或少项都会被详情接口判成异常客户端回空包，
        // 因此签名前按抓包集合做白名单投影。
        val protocol = LinkedHashMap<String, String>()
        for (key in CAPTURED_KEYS) values[key]?.let { protocol[key] = it }
        values["dpi"]?.let { protocol.putIfAbsent("density_dpi", it) }
        protocol.putIfAbsent("oaid", "")
        val signed = Signer(
            clock = { now },
            device = protocol,
            processNonce = protocol["process_nonce"] ?: java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(18).also(java.security.SecureRandom()::nextBytes)),
            mobileV5 = androidV5,
            desktopV6 = !androidV5,
        ).signPlayback("https://$host$path", protocol, body, now = now,
            includeTicket = androidV5)

        val builder = Request.Builder().url(signed.url)
        signed.headers.forEach { (key, value) -> builder.header(key, value) }
        builder.header("User-Agent", VendorConstants.DESKTOP_V6_UA)
        builder.header("Accept", "application/json")
        builder.header("Accept-Language", "zh-Hans")
        // 抓包中的 sdk/bdturing 头：播放请求必带，缺席会被判异常客户端。
        builder.header("sdk-version", "2")
        builder.header("x-xs-from-web", "0")
        builder.header("x-vc-bdturing-sdk-version", "1.0.6")
        builder.header("passport-sdk-version", "1")
        builder.header("Content-Type", "application/json")
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        if (deviceToken.isNotBlank()) builder.header("x-tt-token", deviceToken)
        builder.post(body.toRequestBody(JSON))
        return builder.build()
    }

    internal fun singleRequest(
        videoId: String, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "", androidV5: Boolean = false,
        host: String = HOST,
    ): Request = request(SINGLE_PATH, singleBody(videoId), values, deviceId, now, cookie, deviceToken,
        androidV5 = androidV5, host = host)

    internal fun multiRequest(
        videoIds: Collection<String>, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "", host: String = HOST,
    ): Request = request(MULTI_PATH, multiBody(videoIds), values, deviceId, now, cookie, deviceToken,
        host = host)

    /**
     * 分集详情请求体，逐字对齐 2026-12-03 抓包（`/novel/player/video_detail/v1/`）。
     *
     * 网页端 `hongguoduanju.com/detail` 自本次改版后 `vid_list` 只下发 3 个 `v1_` 前缀的
     * 网页播放器编号，既不能喂给 App 取址接口，也不含完整集数；完整 859 集与数字 vid
     * 只在 App 详情接口里。缺 `source=4`、`video_id_type`、`detail_page_version` 会返回
     * 精简结构或空列表。
     */
    internal fun detailBody(seriesId: String): ByteArray =
        ("""{"biz_param":{"detail_page_version":0,"disable_digg_stat":false,""" +
            """"image_shrink_datas_str":"$IMAGE_SHRINK","need_all_video_definition":false,""" +
            """"need_mp4_align":false,"screen_width_px":"900","source":7,""" +
            """"use_os_player":false,"use_server_dns":false},"dr_scene":"preload","series_id":"$seriesId"}""")
            .toByteArray(Charsets.UTF_8)

    internal fun detailRequest(
        seriesId: String, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "",
    ): Request = request(DETAIL_PATH, detailBody(seriesId), values, deviceId, now, cookie, deviceToken,
        androidV5 = true)

    /** v1.2.38 详情备选路径：与 [detailRequest] 同请求体，仅路径不同。 */
    internal fun detailPreloadRequest(
        seriesId: String, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "",
    ): Request = request(DETAIL_PRELOAD_PATH, detailBody(seriesId), values, deviceId, now, cookie,
        deviceToken, androidV5 = true)

    /** 详情接口解析结果：分集 id 已转为 App 取址接口可直接使用的数字 vid。 */
    internal data class SeriesDetail(
        val title: String,
        val cover: String,
        val intro: String,
        val episodeRightText: String,
        val tags: String,
        val episodeCount: Int,
        val episodes: List<String>,
        /** 追剧（收藏）人数、播放量与热度分，取自详情响应 `video_data`；缺失为 0。 */
        val followers: Long = 0,
        val plays: Long = 0,
        val hotScore: Long = 0,
    )

    /** 执行请求并读取模型正文；空正文按可恢复的空响应异常上报。 */
    internal fun fetch(client: OkHttpClient, request: Request): String {
        RequestScope.ensureActive()
        return RequestScope.execute(client.newCall(request)) { response ->
            if (!response.isSuccessful)
                throw PlaybackSourceException(PlaybackSourceException.Reason.HTTP_REJECTED, response.code)
            val text = response.body?.string().orEmpty()
            if (text.isBlank()) throw EmptyPlaybackResponseException("stage=v6-empty")
            text
        }
    }

    /**
     * 解析模型响应。PlaybackModels.renditions 已处理 CENC 解密与 bytevc2 过滤，
     * 这里只负责定位 video_model 字段（可能是字符串或对象）。
     */
    internal fun parse(text: String, videoId: String? = null): List<Rendition> {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        }
        PlaybackModels.checkStatus(root)
        val data = root.optJSONObject("data") ?: root
        val candidates = mutableListOf<JSONObject>()
        if (data.has("video_model")) {
            candidates += data.opt("video_model").asModel() ?: JSONObject()
        }
        for (key in data.keys()) {
            val row = data.optJSONObject(key) ?: continue
            row.opt("video_model")?.asModel()?.let { candidates += it }
        }
        val model = if (videoId != null) {
            // 批量响应按 id 精确取，避免拿错相邻剧集。
            data.optJSONObject(videoId)?.opt("video_model")?.asModel()
                ?: candidates.firstOrNull()
        } else candidates.firstOrNull()
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val out = PlaybackModels.renditions(model
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE))
        if (out.isEmpty()) throw PlaybackSourceException(PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE)
        return out
    }

    private fun Any?.asModel(): JSONObject? = when (this) {
        is JSONObject -> this
        is String -> runCatching { JSONObject(this) }.getOrNull()
            ?: runCatching { JSONObject(String(decode64(this), Charsets.UTF_8)) }.getOrNull()
        else -> null
    }

    /**
     * 解析详情响应：`data.video_data.video_list[].vid` 为数字分集 id，
     * `vid_index` 为集内序号（抓包从 1 起）。缺 `vid` 或非数字的条目跳过，
     * 因为它们无法用于 `video_model` 取址；全部无效才算失败。
     */
    internal fun parseDetail(text: String, seriesId: String): SeriesDetail {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        }
        PlaybackModels.checkStatus(root)
        val data = root.optJSONObject("data")
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val video = data.optJSONObject("video_data")
            ?: data.optJSONObject(seriesId)?.optJSONObject("video_data")
            ?: data.optJSONObject(seriesId)
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val raw = video.optJSONArray("video_list")
            ?: throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        val numbered = (0 until raw.length()).mapNotNull { index ->
            val row = raw.optJSONObject(index) ?: return@mapNotNull null
            val vid = row.optString("vid")
            if (!vid.matches(Regex("[0-9]{1,30}"))) return@mapNotNull null
            row.optInt("vid_index", Int.MAX_VALUE) to vid
        }.sortedBy { it.first }
        val episodes = numbered.map { it.second }.distinct()
        if (episodes.isEmpty())
            throw PlaybackSourceException(PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE)
        val schema = video.optString("category_schema")
        val tags = if (schema.startsWith("[")) runCatching {
            val array = org.json.JSONArray(schema)
            (0 until minOf(array.length(), 5)).mapNotNull {
                array.optJSONObject(it)?.optString("name")?.takeIf { name -> name.isNotEmpty() }
            }.joinToString(" · ")
        }.getOrDefault("") else ""
        return SeriesDetail(
            title = video.optString("series_title").ifEmpty { video.optString("series_name") },
            cover = video.optString("series_cover"),
            intro = video.optString("series_intro"),
            episodeRightText = video.optString("episode_right_text"),
            tags = tags,
            episodeCount = video.optInt("episode_cnt", episodes.size),
            episodes = episodes,
            followers = video.optLong("followed_cnt", video.optLong("favorite_cnt", 0)).coerceAtLeast(0),
            plays = video.optLong("series_play_cnt", 0).coerceAtLeast(0),
            hotScore = video.optLong("hot_score", 0).coerceAtLeast(0),
        )
    }
}
