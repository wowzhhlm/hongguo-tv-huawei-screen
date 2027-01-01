// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.24.30 回归：详情页热度指标、预约榜语义分流、筛选通道横竖屏识别。
 */
class HeatAndReservationTest {
    @Test
    fun detailParsesRealFollowersPlaysAndHotScore() {
        val body =
            """{"code":0,"data":{"7717682679008742424":{"video_data":{""" +
                """"series_title":"公路求生榜一第四季","series_cover":"","series_intro":"",""" +
                """"episode_cnt":191,"followed_cnt":2396409,"series_play_cnt":13893494,""" +
                """"hot_score":54813759,"video_list":[{"vid":"1001","vid_index":1}]}}}}"""
        val parsed = DesktopLinkV6.parseDetail(body, "7717682679008742424")
        assertEquals(2396409L, parsed.followers)
        assertEquals(13893494L, parsed.plays)
        assertEquals(54813759L, parsed.hotScore)

        val client =
            OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(null))
                    .build()
            }).build()
        val session =
            PlaybackDeviceSession(register = {
                DeviceRegister.Registered(
                    deviceId = "700000000000000001",
                    installId = "700000000000000002",
                    deviceToken = "device-token-1",
                    klinkEgdi = "klink-test",
                )
            })
        val detail = ContentRepository(http = client, playbackSession = session).detail("7717682679008742424")
        assertEquals(2396409L, detail.series.followers)
        assertEquals(13893494L, detail.series.plays)
        assertEquals(54813759L, detail.series.hotScore)
        assertTrue(detail.series.heatSummary().contains("239.6万 追剧"))
        assertTrue(detail.series.heatSummary().contains("1389万 播放"))
        assertTrue(detail.series.heatSummary().contains("热度 5481万"))
    }

    @Test
    fun heatSummaryFallsBackToRankTextAndPreservesReservationFields() {
        val reserved =
            Series(
                "7720663010133412888",
                "持械入宋：第十三季",
                heatText = "2424.4万期待",
                metricsText = "550收藏",
                reservationOnly = true,
                expectedPublishText = "预计1月15日上线",
                subscribeText = "549.8万人预约",
            )
        val summary = reserved.heatSummary()
        assertTrue(summary.contains("2424.4万期待"))
        assertTrue(summary.contains("549.8万人预约"))
        assertTrue(summary.contains("预计1月15日上线"))
        val roundTrip = Series.fromJson(reserved.toJson())
        assertEquals(reserved, roundTrip)
        assertTrue(roundTrip.reservationOnly)
        assertEquals("预计1月15日上线", roundTrip.expectedPublishText)
        assertEquals("", Series("1", "无指标").heatSummary())
        assertEquals("1.2万", Series.formatHeat(12_345))
        assertEquals("233.6万", Series.formatHeat(2_336_000))
    }

    @Test
    fun comicRankParseMarksReservationOnlyAndRetainsMetrics() {
        val row =
            """{"seriesId":"7720663010133412888","title":"持械入宋：第十三季","cover":"",""" +
                """"description":"","rank":1,"rankType":"subscribe","reservationOnly":true,""" +
                """"primaryMetricText":"2424.4万期待","heatText":"2424.4万期待",""" +
                """"favoriteText":"550收藏","subscribeText":"549.8万人预约",""" +
                """"expectedPublishText":"预计1月15日上线","episodeCount":0,"episodeVids":[],"tags":[]}"""
        val html =
            """<html><script id="_ROUTER_DATA">{"loaderData":{"rank_subscribe-drama/page":""" +
                """{"rankKey":"hongguo-subscribe","pageNum":1,"updatedText":"更新于今日",""" +
                """"content":{"isSuccess":true,"rankList":[$row],"pagination":{"totalPages":5,"pageNum":1}}}}}</script></html>"""
        val page = ComicRank.parse(html, 1, SiteRankBoard.SUBSCRIBE)
        assertEquals(1, page.items.size)
        val item = page.items.first()
        assertTrue(item.reservationOnly)
        assertEquals("预计1月15日上线", item.expectedPublishText)
        assertEquals("549.8万人预约", item.subscribeText)
        assertEquals("2424.4万期待", item.heatText)
        assertTrue(item.metricsText.contains("550收藏"))
    }

    @Test
    fun filteredDiscoveryParserReadsVerticalAndPlayCount() {
        val raw =
            """{"code":0,"data":{"has_more":false,"next_offset":0,"session_id":"s1",""" +
                """"selector_rows":[{"type":"genre","items":[{"selector_item_id":"comic_series","show_name":"漫剧"}]}],""" +
                """"video_data":[{"series_id":"7722582933554334744","title":"贴地武夫","cover":"",""" +
                """"video_desc":"","episode_cnt":1000,"vertical":true,"play_cnt":78600000,"category_schema":"[]"}]}}"""
        val page = FilteredDiscoveryParser.parse(raw, null)
        assertEquals(1, page.items.size)
        assertTrue(page.items.first().vertical)
        assertEquals(78600000L, page.items.first().plays)
        assertFalse(page.items.first().reservationOnly)
    }
}
