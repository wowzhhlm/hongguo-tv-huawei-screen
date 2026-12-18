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

    @Test
    fun guestRecommendationUsesComicFeedAndDropsVerticalItems() {
        val tabs = mutableListOf<String>()
        val http =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val tab = chain.request().url.queryParameter("tab_type")?.toIntOrNull() ?: 16
                    tabs += tab.toString()
                    val body = feedResponse(listOf("101" to false, "102" to true, "103" to false), tab)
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
            assertEquals("36", tabs.first())
            assertEquals(listOf("101", "103"), page.items.map { it.id })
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
