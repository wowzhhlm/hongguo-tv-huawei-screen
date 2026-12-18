// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跨端协议契约：TV 的取址路径 / 域名 / query 顺序 / 签名头 / UA 必须与桌面版 v1.2.38
 * 二进制中的事实一致。契约文件同时可作为桌面端与 TV 端共用的核对清单。
 */
class DesktopV138ContractTest {
    private val contract: JSONObject by lazy {
        val stream = javaClass.classLoader.getResourceAsStream("protocol/hongguo-v1.2.38-contract.json")
            ?: error("缺少协议契约文件")
        JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }
    private val now = 1_796_294_962_000L

    private fun values(): Map<String, String> {
        val keys = contract.getJSONArray("queryKeys")
        val base = linkedMapOf(
            "version_code" to "74732", "version_name" to "7.4.7.32",
            "device_platform" to "openHarmony", "os" to "openHarmony",
            "device_type" to "LEM-AL50", "device_brand" to "HUAWEI",
            "channel" to "huawei_store_8662", "os_version" to "7.0.0.111",
            "aid" to "8662", "app_name" to "novelread", "iid" to "1861888012245579",
            "device_id" to "2609576847407623", "cdid" to "ca0228d7-e64a-4cba-8c7c-fd6099913029",
            "density_dpi" to "520", "resolution" to "1080*2340", "language" to "zh",
            "update_version_code" to "74732", "ssmix" to "a", "package" to "com.phoenix.read.next",
            "device_model" to "LEM-AL50", "rom_version" to "7.0.0.111",
            "dragon_device_type" to "phone", "display_name" to "红果免费短剧",
            "app_version" to "7.4.7.32", "os_api" to "12", "compliance_status" to "0",
            "need_personal_recommend" to "1", "klink_egdi" to "k", "oaid" to "",
        )
        return (0 until keys.length()).associate { keys.getString(it) to base.getValue(keys.getString(it)) }
    }

    @Test fun endpointPathsMatchDesktopV138Contract() {
        val e = contract.getJSONObject("endpoints")
        assertEquals(e.getString("single"), DesktopLinkV6.SINGLE_PATH)
        assertEquals(e.getString("multi"), DesktopLinkV6.MULTI_PATH)
        assertEquals(e.getString("detail"), DesktopLinkV6.DETAIL_PATH)
        assertEquals(e.getString("detailPreload"), DesktopLinkV6.DETAIL_PRELOAD_PATH)
        assertEquals(e.getString("modelPlayer"), MobilePlayback.PATH_MODEL_PLAYER)
        assertEquals(e.getString("modelDefault"), MobilePlayback.PATH_MODEL_DEFAULT)
        assertEquals(e.getString("modelPreload"), MobilePlayback.PATH_MODEL_PRELOAD)
        assertEquals("279266862", V5Constants.licenseDesktop)
        assertEquals(contract.getString("licenseDesktop"), V5Constants.licenseDesktop)
    }

    @Test fun hostCoverageIncludesDesktopV138ExtendedHosts() {
        val hosts = contract.getJSONArray("hosts").let { array ->
            (0 until array.length()).map { array.getString(it) }
        }
        val available = (listOf(DesktopLinkV6.HOST, VideoTabLink.HOST) + PlayRetryPlan.hosts + PlayRetryPlan.extendedHosts).toSet()
        assertTrue("契约中每个域名都应出现在 TV 候选集内", available.containsAll(hosts))
        assertEquals("api5-normal-sinfonlineb.fqnovel.com", DesktopLinkV6.HOST)
    }

    @Test fun desktopV6RequestMatchesContractHeadersQueryAndUa() {
        val values = values()
        val request = DesktopLinkV6.singleRequest("7685643752794229784", values, values.getValue("device_id"), now)
        val contractHeaders = contract.getJSONArray("desktopV6Headers").let { a -> (0 until a.length()).map { a.getString(it) } }
        contractHeaders.forEach { assertNotNull("缺少签名头 $it", request.header(it)) }
        val forbidden = contract.getJSONArray("forbiddenDesktopV6Headers").let { a -> (0 until a.length()).map { a.getString(it) } }
        forbidden.forEach { assertNull("V6 不应携带 $it", request.header(it)) }
        assertEquals(contract.getJSONObject("userAgents").getString("desktopV6"), request.header("User-Agent"))
        val expectedKeys = contract.getJSONArray("queryKeys").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(expectedKeys, request.url.queryParameterNames.toList())
    }

    @Test fun bodiesMatchContractTemplates() {
        val templates = contract.getJSONObject("bodyTemplates")
        assertEquals(
            templates.getString("single").replace("{videoId}", "7685643752794229784"),
            DesktopLinkV6.singleBody("7685643752794229784").toString(Charsets.UTF_8),
        )
        assertEquals(
            templates.getString("multi").replace("{ids}", "111,222"),
            DesktopLinkV6.multiBody(listOf("111", "222")).toString(Charsets.UTF_8),
        )
    }

    @Test fun detailPreloadFallbackUsesSameBodyAndAndroidV5Headers() {
        val values = values()
        val primary = DesktopLinkV6.detailRequest("7695724906075409470", values, values.getValue("device_id"), now)
        val preload = DesktopLinkV6.detailPreloadRequest("7695724906075409470", values, values.getValue("device_id"), now)
        assertEquals(DesktopLinkV6.DETAIL_PRELOAD_PATH, preload.url.encodedPath)
        assertEquals(primary.url.encodedPath, DesktopLinkV6.DETAIL_PATH)
        val sentPrimary = okio.Buffer().also { primary.body!!.writeTo(it) }.readByteArray()
        val sentPreload = okio.Buffer().also { preload.body!!.writeTo(it) }.readByteArray()
        assertTrue(sentPrimary.contentEquals(sentPreload))
        assertNotNull(preload.header("x-khronos"))
        assertNotNull(preload.header("x-helios"))
    }
}
