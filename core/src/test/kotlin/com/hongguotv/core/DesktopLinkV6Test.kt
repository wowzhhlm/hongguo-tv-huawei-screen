// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** V6 协议的回归测试：常量全部来自 2026-12-03 HttpShark 抓包的实测值。 */
class DesktopLinkV6Test {
    private val now = 1_796_294_962_000L
    private val values = mapOf(
        "aid" to "8662", "app_name" to "novelread", "iid" to "1861888012245579",
        "device_id" to "2609576847407623", "cdid" to "ca0228d7-e64a-4cba-8c7c-fd6099913029",
        "version_code" to "74732", "version_name" to "7.4.7.32",
        "device_platform" to "openHarmony", "os" to "openHarmony",
        "device_type" to "LEM-AL50", "device_brand" to "HUAWEI",
        "channel" to "huawei_store_8662", "os_version" to "7.0.0.111",
    )

    @Test fun heliosCarriesCapturedLicense() {
        val signer = Signer({ now }, values, random = { 0.5 }, processNonce = "synthetic", desktopV6 = true)
        val signed = signer.signPlayback("https://example.test/model", values, null, now)
        // x-helios = 4 字节随机 + 2×16 字节密文，base64 后恒为 48 字符（314/314 抓包样本）。
        assertEquals(48, signed.headers.getValue("x-helios").length)
        assertEquals(listOf("x-helios", "x-medusa").sorted(),
            signed.headers.keys.filter { it.startsWith("x-") }.sorted())
    }

    @Test fun requestUsesCapturedBodyHeadersAndDoesNotSendKhronos() {
        val body = DesktopLinkV6.singleBody("7685643752794229784")
        assertEquals(
            """{"video_id":"7685643752794229784","biz_param":{"need_all_video_definition":true,"video_platform":0},"content_type":1004}""",
            body.toString(Charsets.UTF_8),
        )
        val request = DesktopLinkV6.singleRequest("7685643752794229784", values, values.getValue("device_id"), now)
        assertEquals(DesktopLinkV6.HOST, request.url.host)
        assertEquals("/novel/player/video_model/v1/", request.url.encodedPath)
        assertNull("V6 不得携带 x-khronos", request.header("x-khronos"))
        assertNotNull(request.header("x-helios"))
        assertNotNull(request.header("x-medusa"))
        assertEquals("Cronet/TTNetVersion:4efc5883 2025-10-09 QuicVersion:d9628e3d 2024-10-11", request.header("User-Agent"))
        assertEquals("1.0.6", request.header("x-vc-bdturing-sdk-version"))
        assertEquals("application/json", request.header("Content-Type"))
        val stub = java.security.MessageDigest.getInstance("MD5").digest(body)
            .joinToString("") { "%02x".format(it) }
        assertEquals("V6 的 x-ss-stub 必须是小写 MD5", stub, request.header("x-ss-stub"))
        val sent = okio.Buffer().also { request.body!!.writeTo(it) }.readByteArray()
        assertArrayEquals(body, sent)
    }

    @Test fun legacyV5StillSendsKhronosWithOldLicense() {
        val v5 = Signer({ now }, values, random = { 0.5 }, processNonce = "synthetic", mobileV5 = true)
        assertEquals("646637794", V5Constants.license)
        assertEquals("279266862", V5Constants.licenseDesktop)
        val signed = v5.signPlayback("https://example.test/model", values, null, now)
        assertEquals((now / 1000).toString(), signed.headers["x-khronos"])
    }

    @Test fun parsesCapturedVideoModelWithCencKey() {
        val model = JSONObject().put("video_list", org.json.JSONArray().put(
            JSONObject()
                .put("codec_type", "bytevc1")
                .put("main_url", "https://v5-ex-reading-video-a.qznovelvod.com/sample.mp4")
                .put("quality_desc", "360p")
                .put("video_meta", JSONObject().put("definition", "360p").put("vwidth", 640).put("vheight", 360))
                .put("encrypt_info", JSONObject()
                    .put("encrypt", true)
                    .put("kid", "6aa8e445f8818ba994a59c880002ebeb")
                    .put("spade_a", "08AThlTBE4hbwRyKVMYciFXFEopa2hKjW9oToVrdE6NZ3yRftNQ5Xkc=")
                    .put("encryption_method", "cenc-aes-ctr")),
        ))
        val root = JSONObject().put("code", 0).put("data", JSONObject().put("video_model", model.toString()))
        val parsed = DesktopLinkV6.parse(root.toString())
        assertEquals(1, parsed.size)
        assertNotNull(parsed.single().key)
    }

    @Test fun multiBodyMatchesCapturedShape() {
        assertEquals(
            """{"video_id":"111,222","biz_param":{"video_platform":1024}}""",
            DesktopLinkV6.multiBody(listOf("111", "222")).toString(Charsets.UTF_8),
        )
    }

    @Test fun detailBodyMatchesCapturedShape() {
        // 2026-12-03 之后分集详情改走 `multi_video_detail/v1/` 的 preload 形态：
        // 实测只有这一组合能取回全量 859 集，`video_detail/v1/` 的旧台账形态只回 3 条。
        assertEquals(
            """{"biz_param":{"detail_page_version":0,"disable_digg_stat":false,""" +
                """"image_shrink_datas_str":"${DesktopLinkV6.IMAGE_SHRINK}","need_all_video_definition":false,""" +
                """"need_mp4_align":false,"screen_width_px":"900","source":7,""" +
                """"use_os_player":false,"use_server_dns":false},"dr_scene":"preload","series_id":"7695724906075409470"}""",
            DesktopLinkV6.detailBody("7695724906075409470").toString(Charsets.UTF_8),
        )
        val request = DesktopLinkV6.detailRequest("7695724906075409470", values, values.getValue("device_id"), now)
        assertEquals("/novel/player/multi_video_detail/v1/", request.url.encodedPath)
        assertEquals(DesktopLinkV6.HOST, request.url.host)
        // 详情走 7.3.9.32 的 Android v5 头集合（含 x-khronos）；桌面 7.4.7.32 的
        // helios+medusa 形态只对取址接口有效，对详情接口一律回空包。
        assertNotNull("Android v5 详情必须带 x-khronos", request.header("x-khronos"))
        assertNotNull(request.header("x-helios"))
    }

    @Test fun parsesVideoDetailIntoOrderedNumericEpisodes() {
        // 结构取自 2026-12-03 抓包 `data.video_data`：vid 为数字，vid_index 从 1 起。
        val list = org.json.JSONArray()
            .put(JSONObject().put("vid", "7695753996618714174").put("vid_index", 2))
            .put(JSONObject().put("vid", "7695753830301961278").put("vid_index", 1))
            .put(JSONObject().put("vid", "v1_webOnlyEpisode").put("vid_index", 3))
        val video = JSONObject()
            .put("series_title", "疯神镇妖官：那妖魔是楚大人第二季")
            .put("series_cover", "https://p6-novel.byteimg.com/sample.image")
            .put("series_intro", "简介")
            .put("episode_right_text", "全859集")
            .put("episode_cnt", 859)
            .put("video_list", list)
            .put("category_schema", org.json.JSONArray().put(JSONObject().put("name", "玄幻")).toString())
        val root = JSONObject().put("code", 0)
            .put("data", JSONObject().put("video_data", video))
        val detail = DesktopLinkV6.parseDetail(root.toString(), "7695724906075409470")
        assertEquals(listOf("7695753830301961278", "7695753996618714174"), detail.episodes)
        assertEquals(859, detail.episodeCount)
        assertEquals("全859集", detail.episodeRightText)
        assertEquals("玄幻", detail.tags)
    }

    @Test(expected = PlaybackSourceException::class)
    fun detailWithOnlyWebPlayerIdsIsRejected() {
        val video = JSONObject().put("video_list", org.json.JSONArray()
            .put(JSONObject().put("vid", "v1_Tsdqi61AKYEMSizbLUAO4NBTQv8")))
        val root = JSONObject().put("code", 0).put("data", JSONObject().put("video_data", video))
        DesktopLinkV6.parseDetail(root.toString(), "7695724906075409470")
    }
}
