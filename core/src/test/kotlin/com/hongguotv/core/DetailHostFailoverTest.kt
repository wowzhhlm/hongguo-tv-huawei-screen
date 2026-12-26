// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-27「搜索进入剧集提示分集数据异常」回归：
 * V38 详情在服务端偶发 HTTP 200 + 0 字节，必须在换域重试后恢复，
 * 而不是直接掉到只返回 v1_ 编号的网页 SSR。
 */
class DetailHostFailoverTest {
    private val valid = """{"code":0,"data":{"video_data":{"series_title":"测试剧","series_cover":"",""" +
        """"series_intro":"","episode_cnt":2,"video_list":[{"vid":"1001","vid_index":1},""" +
        """{"vid":"1002","vid_index":2}]}}}"""

    @Test
    fun emptyResponsesOnFirstHostsFailOverToWorkingDetailHost() {
        val hits = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val host = chain.request().url.host
            hits += host
            val body = if (host == "api5-normal-sinfonlinea.fqnovel.com") valid else ""
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody(null))
                .build()
        }).build()
        val session = PlaybackDeviceSession(register = {
            DeviceRegister.Registered(
                deviceId = "700000000000000001",
                installId = "700000000000000002",
                deviceToken = "device-token-1",
                klinkEgdi = "klink-test",
            )
        })
        val repo = ContentRepository(http = client, playbackSession = session)
        val detail = repo.detail("7717682679008742424")
        assertEquals(listOf("1001", "1002"), detail.episodes)
        assertEquals("测试剧", detail.series.title)
        assertEquals(
            listOf(
                "api5-normal-lq.fqnovel.com",
                "api5-normal-hl.fqnovel.com",
                "api5-normal-sinfonlinea.fqnovel.com",
            ),
            hits.take(3),
        )
    }
}
