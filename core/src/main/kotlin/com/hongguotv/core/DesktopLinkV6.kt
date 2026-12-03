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
    private const val SINGLE_PATH = "/novel/player/video_model/v1/"
    private const val MULTI_PATH = "/novel/player/multi_video_model/v1/"
    private val JSON: okhttp3.MediaType = "application/json".toMediaType()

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
    ): Request {
        require(values["version_code"] == "74732") { "V6 请求必须使用 74732 设备画像" }
        val signed = Signer(
            clock = { now },
            device = values,
            processNonce = values["process_nonce"] ?: java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(18).also(java.security.SecureRandom()::nextBytes)),
            mobileV5 = false,
            desktopV6 = true,
        ).signPlayback("https://$HOST$path", values, body, now = now)

        val builder = Request.Builder().url(signed.url)
        signed.headers.forEach { (key, value) -> builder.header(key, value) }
        builder.header("User-Agent", VendorConstants.DESKTOP_V6_UA)
        builder.header("Accept", "application/json")
        builder.header("Accept-Language", "zh-Hans")
        // 抓包中的 sdk/bdturing 头：播放请求必带，缺席会被判异常客户端。
        builder.header("sdk-version", "2")
        builder.header("x-xs-from-web", "0")
        builder.header("x-vc-bdturing-sdk-version", "1.0.6")
        builder.header("Content-Type", "application/json")
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        if (deviceToken.isNotBlank()) builder.header("x-tt-token", deviceToken)
        builder.post(body.toRequestBody(JSON))
        return builder.build()
    }

    internal fun singleRequest(
        videoId: String, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "",
    ): Request = request(SINGLE_PATH, singleBody(videoId), values, deviceId, now, cookie, deviceToken)

    internal fun multiRequest(
        videoIds: Collection<String>, values: Map<String, String>, deviceId: String, now: Long,
        cookie: String = "", deviceToken: String = "",
    ): Request = request(MULTI_PATH, multiBody(videoIds), values, deviceId, now, cookie, deviceToken)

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
}
