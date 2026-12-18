// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-18 桌面版 v1.2.38 详情抓包形态的契约测试。 */
class DesktopDetailV38Test {
    private val profile = PlaybackDeviceSession.Profile(
        values = mapOf(
            "device_id" to "700000000000000001",
            "iid" to "700000000000000002",
            "cdid" to "11111111-2222-3333-4444-555555555555",
            "klink_egdi" to "klink-test",
            "version_name" to "7.4.9.32",
        ),
        cookie = "install_id=700000000000000002",
        deviceToken = "device-token-1",
    )

    private fun gunzip(bytes: ByteArray): String =
        GZIPInputStream(ByteArrayInputStream(bytes)).readBytes().decodeToString()

    @Test
    fun requestUsesCapturedShape() {
        val request = DesktopDetailV38.request(profile, listOf("7717682679008742424"), 1797590000000L)
        assertEquals("api5-normal-lq.fqnovel.com", request.url.host)
        assertEquals("/novel/player/multi_video_detail/v1/", request.url.encodedPath)
        // 28 项抓包 query（+ 末尾 _rticket），顺序固定。
        val names = request.url.queryParameterNames.toList()
        assertEquals(DesktopDetailV38.QUERY_KEYS + "_rticket", names)
        assertEquals("700000000000000001", request.url.queryParameter("device_id"))
        assertEquals("73932", request.url.queryParameter("version_code"))
        assertEquals("7.3.9.32", request.url.queryParameter("version_name"))
        assertEquals("xiaomi", request.url.queryParameter("device_brand"))
        assertEquals("23127PN0CC", request.url.queryParameter("device_type"))
        // 签名头：旧版 medusa/helios + khronos；没有 x-ss-stub。
        assertNotNull(request.header("x-khronos"))
        assertNotNull(request.header("x-helios"))
        assertNotNull(request.header("x-medusa"))
        assertNull(request.header("x-ss-stub"))
        assertEquals("gzip", request.header("Content-Encoding"))
        assertEquals("8662", request.header("x-ss-dp"))
    }

    @Test
    fun bodyIsGzippedCapturedTemplateWithAllSeriesIds() {
        val body = DesktopDetailV38.gzip(DesktopDetailV38.bodyText(listOf("1", "2")))
        val text = gunzip(body)
        assertEquals(DesktopDetailV38.bodyText(listOf("1", "2")), text)
        val json = JSONObject(text)
        assertEquals("1,2", json.getString("series_id"))
        assertEquals("preload", json.getString("dr_scene"))
        val biz = json.getJSONObject("biz_param")
        assertTrue(biz.has("disable_video_relate_book"))
        assertTrue(biz.has("need_mp4_align"))
        assertTrue(biz.has("use_os_player"))
        assertTrue(biz.has("use_server_dns"))
    }

    @Test
    fun signedHeadersArePerRequestAndBoundToBody() {
        val request = DesktopDetailV38.request(profile, listOf("123"), 1797590000000L)
        val other = DesktopDetailV38.request(profile, listOf("1234"), 1797590000000L)
        // x-medusa 绑定请求体（body MD5 进 f13）；换分集 id 必须换签名值。
        assertTrue(other.header("x-medusa") != request.header("x-medusa"))
        assertTrue(other.header("x-helios") != request.header("x-helios"))
        // 同一个请求里 khronos 与 helios 同源：ts 在 _rticket 的秒级邻域内。
        val ts = request.header("x-khronos")!!.toLong()
        val ticket = request.url.queryParameter("_rticket")!!.toLong()
        assertTrue(kotlin.math.abs(ticket / 1000 - ts) <= 1)
    }
}
