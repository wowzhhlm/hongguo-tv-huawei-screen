// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.DeviceRegister
import com.hongguotv.core.DramaFeedState
import com.hongguotv.core.FeedStartupSnapshot
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 默认推荐与手机端未登录首页同源：签名 tab_type=16 官方推荐流 + 服务端 cell/change 续刷，
 * 客户端只剔除竖屏，不按题材重排，保留官方热度与互动排序。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class FeedGuestSourceTest {
    private fun session() = com.hongguotv.core.PlaybackDeviceSession { DeviceRegister.Registered("333", "444") }

    private fun videoRows(entries: List<Triple<String, String, Boolean>>): JSONArray {
        val rows = JSONArray()
        entries.forEach { (id, tags, vertical) ->
            val schema = JSONArray()
            tags.split(" · ").forEach { schema.put(JSONObject().put("name", it)) }
            rows.put(
                JSONObject()
                    .put("series_id", id)
                    .put("series_title", "作品$id")
                    .put("vertical", vertical)
                    .put("category_schema", schema.toString())
                    .put("followed_cnt", 1000)
                    .put("series_play_cnt", 2000)
                    .put("episode_cnt", 10)
            )
        }
        return rows
    }

    private fun tabResponse(
        entries: List<Triple<String, String, Boolean>>,
        tab: Int = 16,
        sessionId: String = "s1",
        withFlow: Boolean = false,
    ): String {
        val cell = JSONObject().put("cell_data", JSONArray().put(JSONObject().put("video_data", videoRows(entries))))
        val tabItem =
            JSONObject()
                .put("tab_type", tab)
                .put("session_id", sessionId)
                .put("cell_data", JSONArray().put(cell))
        if (withFlow) {
            tabItem
                .put("bottom_unlimited", true)
                .put("bookstore_id", "12345")
                .put("version_tag", "vt-1")
            tabItem
                .getJSONArray("cell_data")
                .getJSONObject(0)
                .put("cell_id_str", "7294257141911650341")
        }
        return JSONObject().put("code", 0)
            .put("data", JSONObject().put("tab_item", JSONArray().put(tabItem)))
            .toString()
    }

    private fun cellResponse(
        entries: List<Triple<String, String, Boolean>>,
        nextOffset: Int,
        sessionId: String = "s1",
    ): String {
        val view = JSONObject().put("cell_data", JSONArray().put(JSONObject().put("video_data", videoRows(entries))))
        return JSONObject()
            .put("code", 0)
            .put(
                "data",
                JSONObject()
                    .put("session_id", sessionId)
                    .put("next_offset", nextOffset)
                    .put("cell_view", view),
            )
            .toString()
    }

    /** 游客默认推荐走签名 tab16；竖屏被剔除，题材顺序保持服务端原样（不再玄幻置顶）。 */
    @Test
    fun guestRecommendationUsesOfficialTab16AndKeepsServerOrder() {
        val paths = mutableListOf<String>()
        val queries = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    paths += chain.request().url.encodedPath
                    queries += chain.request().url.query.toString()
                    val body =
                        tabResponse(
                            listOf(
                                Triple("101", "古装 · 朝堂谋略", false),
                                Triple("102", "玄幻 · 玄幻仙侠", false),
                                Triple("103", "家庭 · 家庭伦理", true),
                                Triple("104", "都市 · 都市玄幻", false),
                                Triple("105", "奇幻 · 奇幻脑洞", false),
                            )
                        )
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        val backend =
            PublicFeedBackend(
                720,
                http = http,
                account = null,
                playbackSession = session(),
                feedSession = session(),
                hideVerticalFeed = { true },
            )
        try {
            val page = backend.recommendations(1, DramaFeedState().recommendationCursor)
            assertTrue(paths.first().contains("/reading/bookapi/bookmall/tab/"))
            assertTrue(queries.first().contains("tab_type=16"))
            // 服务端顺序原样保留：玄幻 102 不会越过古装 101，竖屏 103 被剔除。
            assertEquals(listOf("101", "102", "104", "105"), page.items.map { it.id })
        } finally {
            backend.close()
        }
    }

    /** 首屏拿到推荐单元后，第 2 页与「换一批」都带 cell_id 走 cell/change 续刷，不再回到 tab 首页。 */
    @Test
    fun guestRecommendationCarriesCellFlowAcrossPagesAndRefresh() {
        val paths = mutableListOf<String>()
        val queries = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    paths += chain.request().url.encodedPath
                    queries += chain.request().url.query.toString()
                    val isCell = chain.request().url.encodedPath.contains("/cell/change/")
                    val body =
                        if (!isCell) {
                            tabResponse(
                                listOf(
                                    Triple("111", "古装 · 朝堂谋略", false),
                                    Triple("112", "玄幻 · 玄幻仙侠", false),
                                ),
                                withFlow = true,
                            )
                        } else {
                            val offset = chain.request().url.queryParameter("offset")?.toInt() ?: 0
                            val next = if (offset == 0) "12" else "24"
                            cellResponse(
                                listOf(
                                    Triple("12$next", "玄幻 · 玄幻仙侠", false),
                                    Triple("13$next", "奇幻 · 奇幻脑洞", false),
                                ),
                                nextOffset = next.toInt() + 12,
                            )
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        val backend =
            PublicFeedBackend(
                720,
                http = http,
                account = null,
                playbackSession = session(),
                feedSession = session(),
                hideVerticalFeed = { true },
            )
        try {
            val state = DramaFeedState()
            val first = backend.recommendations(1, state.recommendationCursor)
            assertEquals(listOf("111", "112"), first.items.map { it.id })

            val second = backend.recommendations(2, state.recommendationCursor)
            assertTrue(paths.last().contains("/bookmall/cell/change/"))
            assertTrue(queries.last().contains("cell_id=7294257141911650341"))
            assertTrue(queries.last().contains("change_type=0"))
            assertEquals(listOf("1212", "1312"), second.items.map { it.id })

            state.refresh()
            val refreshed = backend.recommendations(1, state.recommendationCursor)
            assertTrue(paths.last().contains("/bookmall/cell/change/"))
            assertTrue(queries.last().contains("offset=24"))
            assertEquals(listOf("1224", "1324"), refreshed.items.map { it.id })
        } finally {
            backend.close()
        }
    }

    /** 旧版玄幻优先策略写入的找剧游标（discovery）与策略标记在冷启动时丢弃，改从官方推荐首页重来。 */
    @Test
    fun legacyXuanhuanCursorResetsToOfficialFeed() {
        val paths = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    paths += chain.request().url.encodedPath
                    val body =
                        tabResponse(
                            listOf(
                                Triple("211", "古装 · 朝堂谋略", false),
                                Triple("212", "玄幻 · 玄幻仙侠", false),
                            )
                        )
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        val backend =
            PublicFeedBackend(
                720,
                http = http,
                account = null,
                playbackSession = session(),
                feedSession = session(),
                hideVerticalFeed = { true },
            )
        try {
            val state = DramaFeedState()
            state.recommendationCursor.restore(
                """{"schema":2,"session":"d","offset":0,"seen":["999"],"policy":"xuanhuan-v5-mobile-mix","discovery":{"offset":24,"session":"ds","page":2}}"""
            )
            val fresh = backend.recommendations(1, state.recommendationCursor)
            assertTrue(paths.first().contains("/bookmall/tab/"))
            assertEquals(listOf("211", "212"), fresh.items.map { it.id })
            assertEquals(FeedStartupSnapshot.POLICY, state.recommendationCursor.policy)
            assertEquals(null, state.recommendationCursor.discovery)
        } finally {
            backend.close()
        }
    }

    @Test
    fun comicCategoryUsesSignedFeedInsteadOfLandpage() {
        val paths = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val path = chain.request().url.encodedPath
                    paths += path
                    val body =
                        tabResponse(
                            listOf(
                                Triple("201", "玄幻 · 玄幻仙侠", false),
                                Triple("202", "玄幻 · 玄幻仙侠", true),
                            ),
                            tab = 36,
                        )
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        val backend =
            PublicFeedBackend(
                720,
                http = http,
                account = null,
                playbackSession = session(),
                feedSession = session(),
                hideVerticalFeed = { true },
            )
        try {
            val page =
                backend.categoryRecommendations(
                    com.hongguotv.core.DramaCategory.COMIC,
                    1,
                    DramaFeedState().recommendationCursor,
                )
            assertTrue(paths.first().contains("/bookmall/tab/"))
            assertEquals(listOf("201"), page.items.map { it.id })
        } finally {
            backend.close()
        }
    }
}
