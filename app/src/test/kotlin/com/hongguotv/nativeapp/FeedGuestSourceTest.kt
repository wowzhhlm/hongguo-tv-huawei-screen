// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import com.hongguotv.core.DeviceRegister
import com.hongguotv.core.DramaFeedState
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** 游客推荐走横屏漫剧流（tab_type=36）并剔除竖屏项：对应实机“推荐页大量竖屏”的修复。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class FeedGuestSourceTest {
    private fun session() = com.hongguotv.core.PlaybackDeviceSession { DeviceRegister.Registered("333", "444") }

    private fun feedResponse(entries: List<Pair<String, Boolean>>, tab: Int): String {
        val rows = JSONArray()
        entries.forEach { (id, vertical) ->
            rows.put(
                JSONObject().put("series_id", id).put("series_title", "作品$id").put("vertical", vertical)
            )
        }
        val cell = JSONObject().put("cell_data", JSONArray().put(JSONObject().put("video_data", rows)))
        val tabItem =
            JSONObject().put("tab_type", tab).put("session_id", "s").put("cell_data", JSONArray().put(cell))
        return JSONObject().put("code", 0)
            .put("data", JSONObject().put("tab_item", JSONArray().put(tabItem)))
            .toString()
    }

    private fun discoveryPage(
        entries: List<Triple<String, String, Boolean>>,
        session: String = "s",
        hasMore: Boolean = false,
        nextOffset: Int = entries.size,
    ): String {
        val rows = JSONArray()
        entries.forEach { (id, tags, vertical) ->
            val schema = JSONArray()
            tags.split(" · ").forEach { schema.put(JSONObject().put("name", it)) }
            rows.put(
                JSONObject()
                    .put("series_id", id)
                    .put("title", "作品$id")
                    .put("category_schema", schema.toString())
                    .put("episode_cnt", 10)
                    .put("play_cnt", 100)
                    .put("vertical", vertical)
            )
        }
        val selectorRows =
            JSONArray().put(
                JSONObject()
                    .put("type", "genre")
                    .put("items", JSONArray().put(JSONObject().put("selector_item_id", "comic_series").put("show_name", "漫剧")))
            )
        return JSONObject()
            .put("code", 0)
            .put(
                "data",
                JSONObject()
                    .put("video_data", rows)
                    .put("selector_rows", selectorRows)
                    .put("session_id", session)
                    .put("has_more", hasMore)
                    .put("next_offset", nextOffset),
            )
            .toString()
    }

    /**
     * v0.24.32 起游客默认推荐走官方找剧筛选 `genre=comic_series`（漫剧池），
     * 客户端玄幻/仙侠置顶、五类抑制题材每批最多 1 条垫底；不再使用每页仅 3 条且题材混杂的 tab36 推荐流。
     */
    @Test
    fun guestRecommendationUsesComicDiscoveryAndRanksXuanhuanFirst() {
        val paths = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    paths += chain.request().url.encodedPath
                    val buffer = okio.Buffer()
                    chain.request().body?.writeTo(buffer)
                    bodies += buffer.readUtf8()
                    val body =
                        discoveryPage(
                            listOf(
                                Triple("101", "玄幻 · 玄幻仙侠", false),
                                Triple("102", "玄幻 · 玄幻仙侠", true),
                                Triple("103", "都市 · 都市爱情", false),
                                Triple("104", "玄幻 · 玄幻仙侠", false),
                                Triple("105", "玄幻 · 升级流", false),
                                Triple("106", "奇幻 · 奇幻脑洞", false),
                                Triple("107", "仙侠 · 修仙", false),
                                Triple("108", "玄幻 · 玄幻仙侠", false),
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
                suppressEverydayThemes = { true },
            )
        try {
            val page = backend.recommendations(1, DramaFeedState().recommendationCursor)
            org.junit.Assert.assertTrue(paths.first().contains("/category/landpage/"))
            org.junit.Assert.assertTrue(bodies.first().contains("\"genre\":[\"comic_series\"]"))
            // 玄幻/仙侠保持原相对顺序置顶，竖屏 102 被剔除，输出 6 条中 5 条玄幻 + 1 条奇幻。
            assertEquals(listOf("101", "104", "105", "107", "108", "106"), page.items.map { it.id })
        } finally {
            backend.close()
        }
    }

    /**
     * 找剧游标跟随 [DramaFeedState] 游标推进：第 2 页、「换一批」复制的新游标都从
     * 上一页 next_offset 续读，不再回到第一页；旧策略的 tab36 游标冷启动后自动重置。
     */
    @Test
    fun guestRecommendationCarriesDiscoveryCursorAcrossPagesAndRefresh() {
        val requests = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val buffer = okio.Buffer()
                    chain.request().body?.writeTo(buffer)
                    val body = buffer.readUtf8()
                    val offset = Regex("\"offset\":(\\d+)").find(body)?.groupValues?.get(1).orEmpty()
                    val sessionId = Regex("\"session_id\":\"([^\"]*)\"").find(body)?.groupValues?.get(1).orEmpty()
                    requests += "offset=$offset;session=$sessionId"
                    val page =
                        when (offset) {
                            "0" ->
                                discoveryPage(
                                    listOf(
                                        Triple("111", "玄幻 · 玄幻仙侠", false),
                                        Triple("112", "都市 · 都市爱情", false),
                                        Triple("113", "玄幻 · 升级流", false),
                                        Triple("114", "玄幻 · 玄幻仙侠", false),
                                        Triple("115", "玄幻 · 玄幻仙侠", false),
                                    ),
                                    session = "ds",
                                    hasMore = true,
                                    nextOffset = 24,
                                )
                            "24" ->
                                discoveryPage(
                                    listOf(
                                        Triple("121", "家庭 · 家庭温情", false),
                                        Triple("122", "玄幻 · 玄幻仙侠", false),
                                        Triple("123", "仙侠 · 修仙", false),
                                        Triple("124", "玄幻 · 玄幻仙侠", false),
                                        Triple("125", "玄幻 · 玄幻仙侠", false),
                                        Triple("126", "奇幻 · 奇幻脑洞", false),
                                    ),
                                    session = "ds",
                                    hasMore = true,
                                    nextOffset = 48,
                                )
                            else ->
                                discoveryPage(
                                    listOf(
                                        Triple("131", "玄幻 · 玄幻仙侠", false),
                                        Triple("132", "都市 · 都市爱情", false),
                                        Triple("133", "仙侠 · 修仙", false),
                                    ),
                                    session = "ds",
                                )
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(page.toResponseBody("application/json".toMediaType()))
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
                suppressEverydayThemes = { true },
            )
        try {
            val state = DramaFeedState()
            val first = backend.recommendations(1, state.recommendationCursor)
            assertEquals(listOf("111", "113", "114", "115", "112"), first.items.map { it.id })
            assertEquals(com.hongguotv.core.DiscoveryCursor(24, "ds", 2), state.recommendationCursor.discovery)

            // 第 2 页：带上一页 next_offset 与会话，输出第二页的玄幻优先批次（4 条玄幻足以一页成批）。
            val second = backend.recommendations(2, state.recommendationCursor)
            assertEquals(listOf("122", "123", "124", "125", "126", "121"), second.items.map { it.id })
            assertEquals("offset=24;session=ds", requests.last())
            assertEquals(com.hongguotv.core.DiscoveryCursor(48, "ds", 3), state.recommendationCursor.discovery)

            // 「换一批」：state.refresh 复制游标（nextBatch）后从第 1 页续读，请求仍指向 offset=48。
            state.refresh()
            val refreshed = backend.recommendations(1, state.recommendationCursor)
            assertEquals(listOf("131", "133", "132"), refreshed.items.map { it.id })
            assertEquals("offset=48;session=ds", requests.last())

            // 旧策略游标（tab36 会话）冷启动：策略不匹配 → 丢弃并从第一页重新取。
            val legacy = DramaFeedState()
            legacy.recommendationCursor.restore(
                """{"schema":2,"session":"tab36","offset":48,"seen":["999"],"policy":"xuanhuan-v3"}"""
            )
            val fresh = backend.recommendations(1, legacy.recommendationCursor)
            assertEquals(listOf("111", "113", "114", "115", "112"), fresh.items.map { it.id })
            assertEquals("offset=0;session=", requests.last())
            assertEquals(com.hongguotv.core.ThemePreference.POLICY, legacy.recommendationCursor.policy)
            assertEquals(com.hongguotv.core.DiscoveryCursor(24, "ds", 2), legacy.recommendationCursor.discovery)
        } finally {
            backend.close()
        }
    }

    /** 升级首屏：旧 tab36 游标与旧题材首屏缓存都会失效；新游标写入后，下次冷启动接着找剧页续刷。 */
    @Test
    fun guestUpgradeReplacesLegacyStarterAndResumesDiscoveryOnRestart() {
        val activity =
            org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val cache = FeedStartupCache(activity.get())
        cache.save(
            "guest",
            "recommend",
            com.hongguotv.core.CatalogPage(
                listOf(com.hongguotv.core.Series("901", "旧都市", tags = "都市 · 都市爱情")),
                true,
            ),
        )
        cache.saveCursor("guest", "recommend", """{"schema":2,"session":"tab36","offset":45,"seen":["901"]}""")
        val requests = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val buffer = okio.Buffer()
                    chain.request().body?.writeTo(buffer)
                    val body = buffer.readUtf8()
                    val offset = Regex("\"offset\":(\\d+)").find(body)?.groupValues?.get(1).orEmpty()
                    requests += offset
                    val page =
                        if (offset == "0") {
                            discoveryPage(
                                listOf(
                                    Triple("211", "玄幻 · 玄幻仙侠", false),
                                    Triple("212", "都市 · 都市爱情", false),
                                    Triple("213", "玄幻 · 升级流", false),
                                    Triple("214", "玄幻 · 玄幻仙侠", false),
                                    Triple("215", "玄幻 · 玄幻仙侠", false),
                                ),
                                session = "ds",
                                hasMore = true,
                                nextOffset = 24,
                            )
                        } else {
                            discoveryPage(
                                listOf(
                                    Triple("221", "玄幻 · 玄幻仙侠", false),
                                    Triple("222", "都市 · 都市爱情", false),
                                ),
                                session = "ds",
                            )
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(page.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        fun backend() =
            PublicFeedBackend(
                720,
                http = http,
                startupCache = cache,
                account = null,
                playbackSession = session(),
                feedSession = session(),
                hideVerticalFeed = { true },
                suppressEverydayThemes = { true },
            )
        try {
            val first = backend()
            val state = DramaFeedState()
            val fresh = first.recommendations(1, state.recommendationCursor)
            first.close()
            // 旧缓存与旧游标均被丢弃：第一次请求就是找剧第一页，输出玄幻优先批次。
            assertEquals(listOf("0"), requests)
            assertEquals(listOf("211", "213", "214", "215", "212"), fresh.items.map { it.id })
            assertEquals(
                com.hongguotv.core.DiscoveryCursor(24, "ds", 2),
                state.recommendationCursor.discovery,
            )

            // 冷启动：恢复带 policy 与找剧游标的快照，首屏直接续读下一页。
            val second = backend()
            val resumed = second.recommendations(1, DramaFeedState().recommendationCursor)
            second.close()
            assertEquals(listOf("0", "24"), requests)
            assertEquals(listOf("221", "222"), resumed.items.map { it.id })
        } finally {
            activity.pause().stop().destroy()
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
                    val body = feedResponse(listOf("201" to false, "202" to true), 36)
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
            org.junit.Assert.assertTrue(paths.first().contains("/bookmall/tab/"))
            assertEquals(listOf("201"), page.items.map { it.id })
        } finally {
            backend.close()
        }
    }
}
