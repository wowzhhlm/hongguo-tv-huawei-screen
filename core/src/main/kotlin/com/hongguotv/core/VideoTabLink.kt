// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * `video_tab` 取址链路（2026-12-03 之后唯一在现网可用的取址入口）。
 *
 * ## 为什么需要它
 *
 * `POST /novel/player/video_model/v1/` 与 `POST /novel/player/multi_video_model/v1/`
 * 自协议换代后对本仓库的匿名身份一律返回 `HTTP 200 + 0 字节`：
 * 换 license（646637794 / 279266862）、换版本族（73932 / 74332 / 74732）、
 * 换头集合（khronos+helios+medusa / 仅 helios+medusa）、换域名（b 域 / `reading.snssdk.com`）
 * 均无改善；同一时刻把抓包原请求原样重放却能拿到完整模型，说明签名输入（尤其
 * `x-medusa` 明文结构）与官方客户端仍有差异，不是身份或出口问题。
 *
 * 同一套 v5 签名打 `GET /reading/bookapi/video_tab/multi_video_model/v1/` 可以稳定取回
 * 本集模型（实测 `code=0`、5 档片源、含 `main_url` 与 `encrypt_info.spade_a`）。
 * 该接口无请求正文，签名只覆盖 query，因此不受 `x-ss-stub` 与正文摘要那一支影响。
 *
 * ## 协议要点
 *
 * - 签名方式与详情接口一致：`Signer(mobileV5 = true).signPlayback(base, query, null, now)`，
 *   query 自带 `ts` / `_rticket`，分支判定必须落在 0。
 * - 业务参数全部是字符串（`video_id_type=0`、`need_all_video_definition=1`、
 *   `video_platform=1024`、`source=0`、空的 `from_video_id`），少一项都可能被判成异常客户端。
 * - 响应结构为 `data.video_model_data[<videoId>].video_model`，`video_model` 可能是
 *   JSON 对象或字符串；片源在 `video_list[]`，档位信息在 `video_meta`。
 * - 登录态不是必要条件，但带 Cookie 时服务端会额外下发 `authorization`，不影响取址。
 */
internal object VideoTabLink {
    internal const val HOST = "api5-normal-sinfonlineb.fqnovel.com"
    private const val PATH = "/reading/bookapi/video_tab/multi_video_model/v1/"
    private fun base(host: String) = "https://$host$PATH"

    /** 业务参数：与官方客户端的视频页请求逐字段一致。 */
    private fun query(values: Map<String, String>, videoId: String): LinkedHashMap<String, String> =
        LinkedHashMap<String, String>().apply {
            putAll(values)
            put("video_id", videoId)
            put("video_id_type", "0")
            put("device_level", "1")
            put("need_all_video_definition", "1")
            put("need_mp4_align", "0")
            put("use_os_player", "0")
            put("video_platform", "1024")
            put("source", "0")
            put("from_video_id", "")
        }

    /**
     * 构造签名 GET。`profile` 的 query 字段、UA 与注册身份必须同源：
     * 机型 / 版本三处不一致会被服务端判成异常客户端。
     */
    internal fun request(
        videoId: String,
        values: Map<String, String>,
        now: Long,
        userAgent: String,
        cookie: String = "",
        host: String = HOST,
        deviceToken: String = "",
    ): Request {
        val parameters = query(values, videoId)
        val signed = Signer(clock = { now }, device = parameters, mobileV5 = true)
            .signPlayback(base(host), parameters, null, now = now)
        val builder = Request.Builder().url(signed.url)
        // 签名头由 Signer 给出（khronos / helios / medusa）；UA 换成调用方画像的那一条。
        signed.headers.forEach { (key, value) -> if (key != "User-Agent") builder.header(key, value) }
        builder.header("User-Agent", userAgent)
        builder.header("Accept-Language", "zh-CN,zh;q=0.9")
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        // 注册响应下发的设备令牌；抓包中播放请求均带 x-tt-token。
        if (deviceToken.isNotBlank()) builder.header("x-tt-token", deviceToken)
        return builder.get().build()
    }

    /**
     * 解析本集片源。`video_model_data` 以 videoId 为键；缺本集键时按官方客户端行为
     * 退回第一个条目（响应里只会带回请求的那一集），但两者都缺视为空响应。
     *
     * [onCodecRejected] 只在「拿到本集模型但一档都不可解」时回调：现网部分分集只下发
     * bytevc2（H.266），而电视端解码器不支持它。模型里的 `fallback_api` 是官方留的第二条
     * 取址通道（vas fplay），换 `codec_type` 能拿到 h265，由 [FplayLink] 处理。
     */
    internal fun parse(
        text: String,
        videoId: String,
        onCodecRejected: ((JSONObject) -> List<Rendition>)? = null,
    ): List<Rendition> {
        if (text.isBlank()) throw EmptyPlaybackResponseException("stage=video-tab-empty")
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            throw PlaybackSourceException(PlaybackSourceException.Reason.INVALID_RESPONSE)
        }
        // 业务码非 0 是确定性拒绝（分集失效、参数不合法），不能当空响应被上游降级掩盖。
        PlaybackModels.checkStatus(root)
        val data = root.optJSONObject("data")
            ?: throw EmptyPlaybackResponseException("stage=video-tab-no-data")
        val inner = data.optJSONObject("video_model_data") ?: data
        // 严格只认本集：批量响应里可能带回相邻分集，拿错会让用户看到别的集。
        // 缺条目时按「整包无条目」与「有别的集但没本集」分开上报，远端只看一行诊断要能分辨。
        val entry =
            inner.optJSONObject(videoId)
                ?: throw EmptyPlaybackResponseException(
                    if (inner.length() == 0) "stage=video-tab-no-episode" else "stage=video-tab-other-episode",
                )
        val model = when (val raw = entry.opt("video_model") ?: entry.opt("video_model_data")) {
            is JSONObject -> raw
            is String -> runCatching { JSONObject(raw) }.getOrNull()
            else -> null
        } ?: entry
        val renditions = PlaybackModels.renditions(model)
        if (renditions.isNotEmpty()) return renditions
        if (onCodecRejected != null) {
            val recovered = onCodecRejected(model)
            if (recovered.isNotEmpty()) return recovered
        }
        throw PlaybackSourceException(PlaybackSourceException.Reason.NO_PLAYABLE_SOURCE)
    }
}

/**
 * `fallback_api` 第二取址通道（`vas-*.snssdk.com/video/fplay`）。
 *
 * ## 为什么需要
 * 部分分集的 `video_model.video_list` 五档全是 `bytevc2`（H.266/VVC），电视端解码器
 * 不支持；此时 video_tab 无论换接入点、换 `device_level`/`use_os_player`/`need_mp4_align`
 * 都只回 VVC（实测 16 组参数无差异），整条 v5 链路因此判死。
 *
 * 官方模型里同时下发 `fallback_api`，指向 fplay 分发服务，其 query 带 `codec_type`：
 * 实测 `1` → h265、`3` → bytevc1、`0/2/4/5/6/7` → bytevc2。改成 `1` 即可拿回
 * 完整 h265 五档，且这些档 `encrypt=false`、只需 `key_seed` 解 URL，比 VVC 档更好解。
 */
internal object FplayLink {
    /** 编码偏好：先 HEVC，再平台默认，最后 bytevc1；不可解的组合会被过滤掉。 */
    private val CODEC_PREFERENCE = listOf("1", "0", "3")

    /** 允许 fplay 的主机；模型里的 `fallback_api` 由上游下发，限定域名避免被指到别处。 */
    private val HOSTS = setOf("vas-lf-x.snssdk.com", "vas-lf.snssdk.com", "vas.snssdk.com")

    fun ladder(
        model: JSONObject,
        http: OkHttpClient,
        userAgent: String,
        cookie: String = "",
    ): List<Rendition> {
        val raw = PlaybackModels.fallback(model) ?: return emptyList()
        val base = raw.toHttpUrlOrNull()?.takeIf { it.host in HOSTS } ?: return emptyList()
        for (codec in CODEC_PREFERENCE) {
            RequestScope.ensureActive()
            val target = base.newBuilder().setQueryParameter("codec_type", codec).build()
            val text = runCatching {
                RequestScope.execute(http.newCall(
                    Request.Builder().url(target)
                        .header("User-Agent", userAgent)
                        .header("Accept-Language", "zh-CN,zh;q=0.9")
                        .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                        .get().build()
                )) { response ->
                    if (!response.isSuccessful) "" else response.body?.string().orEmpty()
                }
            // fplay 只是增强通道：任何传输/解析失败都回落到下一个 codec 或空表，
            // 不能让一次附加请求把本来还能走 POST/换机的链路判死。
            }.getOrElse { "" }
            if (text.isBlank()) continue
            val info = runCatching {
                JSONObject(text).optJSONObject("video_info")?.optJSONObject("data")
            }.getOrNull() ?: continue
            // fplay 的 video_list 与 video_tab 同构：key_seed 在 info 层，档位在 video_list。
            val rows = PlaybackModels.renditions(info)
            if (rows.isNotEmpty()) return rows
        }
        return emptyList()
    }
}
