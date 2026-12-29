// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-29「输入 YXJ 搜不出阴仙劫」回归：服务端缩写索引遗漏冷门剧时的客户端音节扩展兜底。 */
class PinyinInitialsSearchTest {
    private fun searchBody(vararg rows: Pair<String, String>): String {
        val cells = rows.joinToString(",") { (id, title) ->
            """{"video_data":{"series_id":"$id","series_name":"$title","series_cover":"","series_intro":"","episode_cnt":10}}"""
        }
        return """{"code":0,"data":{"search_tabs":[{"tab_type":${ContentType.SHORT.searchTab},"data":[$cells],"has_more":false}]}}"""
    }

    @Test
    fun initialsOfChineseTitlesAndExpansion() {
        assertEquals("YXJ", PinyinInitials.of("阴仙劫"))
        assertEquals("YXJ", PinyinInitials.of("野心家"))
        assertEquals("YXJYMFC", PinyinInitials.of("一席家宴明分寸"))
        assertTrue(PinyinInitials.isInitialsQuery("YXJ"))
        assertTrue(!PinyinInitials.isInitialsQuery("阴仙劫"))
        assertTrue(!PinyinInitials.isInitialsQuery("yinxianjie"))
        assertEquals("yinxj", PinyinInitials.expansions("YXJ").first())
    }

    @Test
    fun initialsQueryRecoversDramaMissingFromServerInitialsIndex() {
        val queries = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val query = chain.request().url.queryParameter("query").orEmpty()
            synchronized(queries) { queries += query }
            val body = when (query) {
                "YXJ" -> searchBody("1" to "野心家", "2" to "一席家宴明分寸")
                "yinxj" -> searchBody("7721012535180135449" to "阴仙劫", "3" to "隐姓二十年，只为护女归来")
                else -> searchBody()
            }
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
                deviceId = "700000000000000003",
                installId = "700000000000000004",
                deviceToken = "device-token-3",
                klinkEgdi = "klink-test",
            )
        })
        val repo = ContentRepository(http = client, playbackSession = session)
        val page = repo.search("YXJ")
        assertEquals("7721012535180135449", page.items.first().id)
        assertEquals("阴仙劫", page.items.first().title)
        assertTrue(queries.contains("yinxj"))
        assertTrue("服务端原有结果仍需保留", page.items.any { it.id == "1" })
        assertTrue("拼音首字母不匹配的扩展结果必须剔除", page.items.none { it.id == "3" })
    }

    @Test
    fun initialsQueryAlsoRecoversWhenSearchTabReturnsEmptyBody() {
        val queries = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val url = chain.request().url
            val query = url.queryParameter("query").orEmpty()
            synchronized(queries) { queries += "${url.encodedPath}?$query" }
            val body = if (url.encodedPath.endsWith("/search/tab/v")) {
                ""
            } else {
                val rows = when (query) {
                    "YXJ" -> """[{"name":"一叶知秋","video_data":{"series_id":"1","series_title":"一叶知秋"}}]"""
                    "yinxj" -> """[{"name":"阴仙劫","video_data":{"series_id":"7721012535180135449","series_title":"阴仙劫","episode_cnt":10}}]"""
                    else -> "[]"
                }
                """{"suggest_list":$rows}"""
            }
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
                deviceId = "700000000000000005",
                installId = "700000000000000006",
                deviceToken = "device-token-5",
                klinkEgdi = "klink-test",
            )
        })
        val repo = ContentRepository(http = client, playbackSession = session)
        val page = repo.search("YXJ")
        assertEquals("7721012535180135449", page.items.first().id)
        assertEquals("阴仙劫", page.items.first().title)
        assertTrue(queries.any { it == "/incent_resource/suggestion?yinxj" })
        assertTrue("阴仙劫", repo.searchSuggestions("YXJ").contains("阴仙劫"))
    }
}
