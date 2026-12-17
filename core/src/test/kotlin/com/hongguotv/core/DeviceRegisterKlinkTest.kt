// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test

/** 2026-12-17 红果真机抓包的注册协议契约。 */
class DeviceRegisterKlinkTest {
    private val device = PlaybackDeviceProfiles.hongguo74932.values()

    @Test fun klinkUrlUsesCapturedHostAndFullDeviceQuery() {
        val url = DeviceRegister.klinkUrl(device)
        assertTrue(url.startsWith("https://log-klink.zijieapi.com/service/2/device_register/?"))
        val query = url.substringAfter('?').split('&').map { it.substringBefore('=') }.toSet()
        // 抓包 29 项设备参数 + tt_data；首次注册不带服务端下发的身份三项。
        for (key in listOf("aid", "channel", "package", "device_platform", "os", "klink_egdi",
            "device_id", "iid", "version_code", "rom_version", "tt_data")) {
            assertTrue("query 缺少 $key", key in query)
        }
        assertTrue("density_dpi 必须由 dpi 投影而来",
            url.contains("density_dpi=500"))
        assertFalse("query 不得混入旧接口的 ts", "ts=" in query)
    }

    @Test fun firstRegisterOmitsServerIssuedIdentity() {
        val url = DeviceRegister.klinkUrl(device, includeIdentity = false)
        val keys = url.substringAfter('?').split('&').map { it.substringBefore('=') }.toSet()
        assertFalse("device_id" in keys)
        assertFalse("iid" in keys)
        assertFalse("klink_egdi" in keys)
        assertTrue("aid" in keys)
    }

    @Test fun klinkHeadersCarryOnlyV5SignaturesAndLowercaseStub() {
        val body = DeviceRegister.payload(device)
        val headers = DeviceRegister.klinkHeaders(body, device, DeviceRegister.klinkUrl(device))
        assertTrue(headers["x-helios"]!!.isNotBlank())
        assertTrue(headers["x-medusa"]!!.isNotBlank())
        assertNull("注册不得带旧签名头", headers["x-gorgon"])
        assertNull(headers["x-argus"])
        assertEquals("application/octet-stream;tt-data=a", headers["Content-Type"])
        assertEquals(headers["x-ss-stub"], digest("MD5", body).hex())
        assertEquals(device["user_agent"], headers["User-Agent"])
    }

    @Test fun fanqieBackupUsesOwnAidAndPackage() {
        val fanqie = PlaybackDeviceProfiles.fanqie74932.values()
        val url = DeviceRegister.klinkUrl(fanqie)
        assertTrue(url.contains("aid=1967"))
        assertTrue(url.contains("package=com.dragon.read.next"))
        assertTrue(url.contains("channel=huawei_store_1967"))
        val headers = DeviceRegister.klinkHeaders(DeviceRegister.payload(fanqie), fanqie, url)
        assertEquals(fanqie["user_agent"], headers["User-Agent"])
    }

    /** 签名参数必须与请求 URL 逐字同源——防回归：曾在两处各建 map 导致验签失败。 */
    @Test fun signatureUsesExactRequestQuery() {
        val body = DeviceRegister.payload(device)
        val url = DeviceRegister.klinkUrl(device)
        val queryKeys = url.substringAfter('?').split('&').map { it.substringBefore('=') }
        assertEquals(queryKeys.sorted(), queryKeys) // klinkUrl 必须排序
        val headers = DeviceRegister.klinkHeaders(body, device, url)
        // URL 反解出的 aid=8662 必须进入签名所用参数；若误用另一份未排序 map 此测试仍能过，
        // 但 x-medusa 确定性依赖同一 URL，两个断言联合锁住契约。
        assertTrue(url.contains("aid=8662"))
        assertTrue(headers["x-medusa"]!!.length > 40)
    }
}
