// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页推荐题材回归：玄幻/仙侠优先、五类题材每批最多 1 条兜底、策略切换使旧游标失效。 */
class ThemePreferenceTest {
    private fun series(id: String, tags: String, vertical: Boolean = false) =
        Series(id = id, title = "剧$id", tags = tags, vertical = vertical)

    @Test
    fun allFiveSuppressedThemesAreRecognized() {
        for (theme in ThemePreference.SUPPRESSED_THEMES) {
            assertTrue(theme, ThemePreference.isSuppressed(series("s", "$theme · 现代")))
        }
        assertFalse(ThemePreference.isSuppressed(series("x", "玄幻 · 玄幻仙侠 · 升级流")))
        assertFalse(ThemePreference.isSuppressed(series("f", "奇幻 · 奇幻脑洞 · 时空穿梭")))
    }

    @Test
    fun urbanXuanhuanCountsAsSuppressedNotXuanhuan() {
        val urbanXuanhuan = series("u", "都市 · 都市玄幻 · 命运翻盘")
        assertTrue(ThemePreference.isSuppressed(urbanXuanhuan))
        assertFalse(ThemePreference.isXuanhuan(urbanXuanhuan))
    }

    @Test
    fun arrangePutsXuanhuanFirstAndKeepsOneSuppressedFallback() {
        val urban = series("u1", "都市 · 职场 · 现代")
        val fantasy = series("f1", "奇幻 · 奇幻脑洞 · 时空穿梭")
        val xuanhuan1 = series("x1", "玄幻 · 玄幻仙侠 · 升级流")
        val family = series("f2", "家庭 · 家庭温情")
        val xianxia = series("x2", "仙侠 · 仙侠修真")
        val other = series("o1", "古装 · 朝堂谋略")
        val urban2 = series("u2", "都市 · 医疗")
        val ordered = ThemePreference.arrange(
            listOf(urban, fantasy, xuanhuan1, family, xianxia, other, urban2)
        )
        // 玄幻/仙侠在前（保持原相对顺序），其他非抑制题材居中，抑制题材最多 1 条垫底。
        assertEquals(listOf("x1", "x2", "f1", "o1", "u1"), ordered.map { it.id })
    }

    @Test
    fun arrangeKeepsAllSuppressedWhenNoOtherContent() {
        val ordered = ThemePreference.arrange(
            listOf(series("u1", "都市"), series("f1", "家庭"), series("y1", "青春"))
        )
        assertEquals(listOf("u1"), ordered.map { it.id })
    }

    @Test
    fun preferredStarterRequiresFourXuanhuanInFirstSix() {
        val good = listOf(
            series("1", "玄幻 · 玄幻仙侠"),
            series("2", "玄幻 · 玄幻仙侠"),
            series("3", "仙侠 · 修仙"),
            series("4", "玄幻 · 升级流"),
            series("5", "古装"),
            series("6", "奇幻 · 奇幻脑洞"),
        )
        assertTrue(ThemePreference.isPreferredStarter(good))
        val bad = listOf(
            series("1", "奇幻 · 奇幻脑洞"),
            series("2", "都市 · 都市爱情"),
            series("3", "玄幻 · 玄幻仙侠"),
            series("4", "古装"),
            series("5", "古装"),
            series("6", "古装"),
        )
        assertFalse(ThemePreference.isPreferredStarter(bad))
    }

    @Test
    fun softAcceptKeepsOneSuppressedItemAsFallbackPerPage() {
        val accept = ThemePreference.suppressEverydayAccept()
        val urban = series("u1", "都市 · 人生转折 · 追妻 · 现代")
        val family = series("f1", "家庭 · 家庭温情 · 锦鲤")
        val youth = series("y1", "青春 · 校园 · 成长")
        val xuanhuan = series("x1", "玄幻 · 玄幻仙侠 · 升级流")
        assertTrue(accept(xuanhuan))
        assertTrue(accept(urban))
        assertFalse(accept(family))
        assertFalse(accept(youth))
    }

    @Test
    fun softAcceptNeverEmptiesAnAllSuppressedPage() {
        val accept = ThemePreference.suppressEverydayAccept()
        val page = listOf(
            series("u1", "都市 · 职场 · 现代"),
            series("f1", "家族 · 家族纷争 · 古代"),
            series("v1", "综艺 · 轻松搞笑"),
        )
        // 服务端热度顺序里第一条被抑制项作为补充保留，其余剔除。
        assertEquals(listOf("u1"), page.filter(accept).map { it.id })
    }

    @Test
    fun horizontalFilterCombinesWithThemeSuppression() {
        val accept = ThemePreference.suppressEverydayAccept()
        val horizontal: (Series) -> Boolean = { !it.vertical }
        val verticalXuanhuan = series("vx", "玄幻 · 玄幻仙侠 · 升级流", vertical = true)
        val horizontalXuanhuan = series("hx", "玄幻 · 玄幻仙侠 · 升级流")
        assertFalse(horizontal(verticalXuanhuan) && accept(verticalXuanhuan))
        assertTrue(horizontal(horizontalXuanhuan) && accept(horizontalXuanhuan))
    }

    @Test
    fun cursorPolicySnapshotRoundTripAndReset() {
        val cursor = RecommendationCursor()
        cursor.restore("""{"schema":2,"session":"s1","offset":24,"seen":["1","2"],"policy":"old"}""")
        assertEquals("old", cursor.policy)
        assertTrue(cursor.hasProgress)
        cursor.restartForPolicy(ThemePreference.POLICY)
        assertEquals(ThemePreference.POLICY, cursor.policy)
        assertFalse(cursor.hasProgress)
        assertTrue(cursor.seenIds().isEmpty())
        val snapshot = cursor.snapshot()
        val restored = RecommendationCursor()
        assertTrue(restored.restore(snapshot))
        assertEquals(ThemePreference.POLICY, restored.policy)
    }

    @Test
    fun cursorDiscoverySnapshotRoundTripAndPolicyReset() {
        val cursor = RecommendationCursor()
        val next = DiscoveryCursor(offset = 24, session = "sess-1", page = 2)
        cursor.policy = ThemePreference.POLICY
        cursor.discovery = next
        val restored = RecommendationCursor()
        assertTrue(restored.restore(cursor.snapshot()))
        assertEquals(next, restored.discovery)
        assertEquals(ThemePreference.POLICY, restored.policy)

        // 翻页/「换一批」复制游标时带上找剧游标；主动重置去重时从第一页重来。
        assertEquals(next, cursor.nextBatch().discovery)
        assertNull(cursor.nextBatch(restartSession = true).discovery)

        // 策略失效同时丢弃找剧游标；快照里不合法的找剧游标按无游标处理。
        cursor.restartForPolicy(ThemePreference.POLICY)
        assertNull(cursor.discovery)
        val bad = RecommendationCursor()
        assertTrue(bad.restore("""{"schema":2,"discovery":{"offset":0,"session":"","page":1}}"""))
        assertNull(bad.discovery)
    }
}
