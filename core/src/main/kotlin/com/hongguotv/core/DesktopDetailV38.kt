// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 桌面版 v1.2.38 的剧集详情请求形态（2026-12-18 本机真实抓包，200 / 610 KB 成功样本）。
 *
 * 与旧版 V6 详情的差异（每一条都来自抓包原文，不是推测）：
 *  - 域名 `api5-normal-lq.fqnovel.com`；
 *  - query 28 项（见 [QUERY_KEYS]，按字母序，`_rticket` 在最前）；
 *  - 请求体是 **gzip 压缩** 的批量 JSON：`series_id` 支持逗号分隔多部，
 *    `dr_scene=preload`，含 `disable_video_relate_book / need_mp4_align / use_os_player / use_server_dns`；
 *  - 签名走 **旧版（非 v5）medusa/helios**：license `1588093228`，头集合只有
 *    `x-khronos + x-helios + x-medusa`，**不带 x-ss-stub**；
 *  - 画像为 7.3.9.32 / xiaomi 14（[PlaybackDeviceProfiles] 的 `xiaomi14-73932`）。
 *
 * 服务端对 v5 medusa 的详情请求回 200+0 字节，对这套旧签名形态才放行（已实测）。
 */
internal object DesktopDetailV38 {
    const val HOST: String = "api5-normal-lq.fqnovel.com"
    internal const val PATH = "/novel/player/multi_video_detail/v1/"

    /** 抓包 query 的 28 个键，顺序即签名拼接顺序（字母序）。 */
    internal val QUERY_KEYS = listOf(
        "ac", "aid", "app_name", "cdid", "channel", "compliance_status", "device_brand",
        "device_id", "device_platform", "device_type", "dpi", "dragon_device_type", "host_abi",
        "iid", "is_android_pad_screen", "language", "manifest_version_code",
        "need_personal_recommend", "os", "os_api", "os_version", "player_so_load", "pv_player",
        "resolution", "ssmix", "update_version_code", "version_code", "version_name",
    )

    private val JSON = "application/json; charset=utf-8".toMediaType()

    /** 2026-12-18 抓包请求体（解 gzip 后），仅 `series_id` 变化。 */
    internal fun bodyText(seriesIds: Collection<String>): String =
        """{"biz_param":{"detail_page_version":0,"disable_digg_stat":false,""" +
            """"disable_video_relate_book":false,"need_all_video_definition":false,""" +
            """"need_mp4_align":false,"source":7,"use_os_player":false,"use_server_dns":false},""" +
            """"dr_scene":"preload","series_id":"${seriesIds.joinToString(",")}"}"""

    internal fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    /** 详情请求用画像：7.3.9.32 / xiaomi 14（抓包原文）。*/
    internal val profile: PlaybackProfile
        get() = PlaybackDeviceProfiles.all.first { it.tag == "xiaomi14-73932" }

    /** 把注册身份（device_id/iid/cdid）套到 73932 xiaomi 画像上，得到抓包那套 query 字段。 */
    internal fun queryValues(identity: PlaybackDeviceSession.Profile): LinkedHashMap<String, String> {
        val merged = LinkedHashMap<String, String>()
        merged.putAll(profile.values())
        merged["device_id"] = identity.values["device_id"].orEmpty()
        merged["iid"] = identity.values["iid"].orEmpty()
        merged["cdid"] = identity.values["cdid"].orEmpty()
        val out = LinkedHashMap<String, String>()
        for (key in QUERY_KEYS) merged[key]?.let { out[key] = it }
        return out
    }

    /**
     * 生成详情请求：query（28 项 + `_rticket`）走旧版 medusa/helios 签名，请求体 gzip。
     * `_rticket` 与 ts 同步步进，直到 `branch()==0`（旧版 6 个分支全部已实现）。
     */
    internal fun request(
        identity: PlaybackDeviceSession.Profile,
        seriesIds: Collection<String>,
        now: Long,
        withCookie: Boolean = true,
        host: String = HOST,
    ): Request {
        val values = queryValues(identity)
        val body = gzip(bodyText(seriesIds))
        val signer = Signer(clock = { now }, device = values, mobileV5 = false)
        val tsBase = (now / 1000).toInt()
        for (offset in 0..1023) {
            val ticket = now + offset
            val ts = tsBase + offset
            val query = Signer.encode(values + ("_rticket" to ticket.toString()))
            if (signer.branch(query, body, ts) != 0) continue
            val url = "https://$host$PATH?$query"
            val builder = Request.Builder().url(url)
            builder.header("User-Agent", profile.videoUa)
            builder.header("Accept", "application/json; charset=utf-8,application/x-protobuf")
            builder.header("Content-Type", "application/json; charset=utf-8")
            builder.header("Content-Encoding", "gzip")
            builder.header("x-khronos", ts.toString())
            builder.header("x-helios", signer.helios(ts))
            builder.header("x-medusa", signer.medusa(url, body, ts, values))
            builder.header("x-ss-req-ticket", ticket.toString())
            builder.header("x-reading-request", "$ticket-" + (100000000..999999999).random())
            builder.header("sdk-version", "2")
            builder.header("x-xs-from-web", "0")
            builder.header("x-ss-dp", "8662")
            builder.header("x-vc-bdturing-sdk-version", "4.0.3.cn")
            builder.header("passport-sdk-version", "5051452")
            builder.header("lc", "101")
            builder.header("x-tt-store-region", "cn-js")
            builder.header("x-tt-store-region-src", "uid")
            if (identity.deviceToken.isNotBlank()) builder.header("x-tt-dt", identity.deviceToken)
            if (withCookie && identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            builder.post(body.toRequestBody(JSON))
            return builder.build()
        }
        error("无法生成详情签名")
    }
}
