// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.24.31 回归：首页推荐少推家庭/家族/都市/青春/综艺，保持服务端热度顺序不变。 */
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
}
