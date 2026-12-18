// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test

class TvFeedRankerTest {
    private fun series(id: String, tags: String = "", vertical: Boolean = false) =
        Series(id, "作品$id", tags = tags, vertical = vertical)

    private fun progress(
        series: Series,
        completed: Boolean = false,
        updatedAt: Long = 0L,
    ) = BackupProgress(series, "1", 0, 0L, 0L, completed, updatedAt)

    @Test
    fun horizontalCandidatesComeBeforeVerticalEvenWhenVerticalMatchesPreference() {
        val pref =
            TvFeedRanker.preference(
                history = listOf(progress(series("1", "言情"), updatedAt = 1_000L)),
                favorites = emptyList(),
                now = 1_000L,
            )
        val items =
            listOf(
                series("11", "言情", vertical = true),
                series("12", "悬疑", vertical = false),
                series("13", "言情", vertical = false),
            )
        assertEquals(listOf("13", "12", "11"), TvFeedRanker.rank(items, pref).map { it.id })
    }

    @Test
    fun favoritesAndHistoryTagsRaiseMatchingCandidatesWithoutDependingOnLogin() {
        val now = 10 * 86_400_000L
        val pref =
            TvFeedRanker.preference(
                history = listOf(progress(series("1", "奇幻 · 异界"), updatedAt = now)),
                favorites = listOf(series("2", "逆袭 · 大男主")),
                later = listOf(series("3", "冒险")),
                now = now,
            )
        val items =
            listOf(
                series("11", "都市"),
                series("12", "冒险"),
                series("13", "逆袭 · 古代"),
                series("14", "都市"),
            )
        assertEquals(listOf("13", "12", "11", "14"), TvFeedRanker.rank(items, pref).map { it.id })
    }

    @Test
    fun completedHistoryContributesLessThanUnfinishedAndWatchedCandidatesSink() {
        val now = 10 * 86_400_000L
        val finished = TvFeedRanker.preference(
            history = listOf(progress(series("1", "奇幻"), completed = true, updatedAt = now)),
            favorites = emptyList(),
            now = now,
        )
        val unfinished = TvFeedRanker.preference(
            history = listOf(progress(series("1", "奇幻"), completed = false, updatedAt = now)),
            favorites = emptyList(),
            now = now,
        )
        assertTrue(
            (finished.tagWeights["奇幻"] ?: 0.0) < (unfinished.tagWeights["奇幻"] ?: 0.0)
        )

        val ranked =
            TvFeedRanker.rank(
                listOf(
                    series("21", "奇幻"),
                    series("22", "奇幻"),
                    series("23", "都市"),
                ),
                unfinished.copy(watchedIds = setOf("22")),
            )
        assertEquals(listOf("21", "23", "22"), ranked.map { it.id })
    }

    @Test
    fun hiddenCandidatesStayInListButMoveLastAndTiesKeepOriginalOrder() {
        val pref = TvFeedRanker.Preference(hiddenIds = setOf("31"), watchedIds = setOf("33"))
        val items =
            listOf(
                series("31"),
                series("32"),
                series("33"),
                series("34"),
            )
        assertEquals(listOf("32", "34", "33", "31"), TvFeedRanker.rank(items, pref).map { it.id })
    }

    @Test
    fun reorderUpcomingKeepsCurrentAndPreviouslyViewedItemsPinned() {
        val state = DramaFeedState()
        state.append(
            CatalogPage(
                listOf(
                    series("41", vertical = true),
                    series("42", vertical = true),
                    series("44", vertical = true),
                    series("43", vertical = false),
                ),
                hasMore = false,
            ),
            1,
        )
        state.move(1)
        val before = state.items.take(2).map { it.id }
        state.reorderUpcoming { upcoming ->
            upcoming.sortedBy { if (it.vertical) 1 else 0 }
        }
        assertEquals(before, state.items.take(2).map { it.id })
        assertEquals(listOf("43", "44"), state.items.drop(2).map { it.id })
        assertEquals("42", state.current?.id)
    }
}

class TvFeedRankerHideVerticalTest {
    private fun series(id: String, tags: String = "", vertical: Boolean = false) =
        Series(id, "作品$id", tags = tags, vertical = vertical)

    @Test
    fun hideVerticalDropsVerticalCandidatesAndReturnsEmptyWhenAllVertical() {
        val items =
            listOf(
                series("11", "都市", vertical = true),
                series("12", "悬疑", vertical = false),
                series("13", "言情", vertical = true),
                series("14", "古装", vertical = false),
            )
        val pref = TvFeedRanker.Preference(hideVertical = true)
        assertEquals(listOf("12", "14"), TvFeedRanker.rank(items, pref).map { it.id })

        // 全部是竖屏时同样剔除（返回空列表），由推荐流续读下一页，不再回退把竖屏放出来。
        val allVertical = listOf(series("21", "都市", vertical = true), series("22", "悬疑", vertical = true))
        assertEquals(emptyList<String>(), TvFeedRanker.rank(allVertical, pref).map { it.id })

        // 默认偏好不过滤，只排序。
        assertEquals(listOf("12", "14", "11", "13"), TvFeedRanker.rank(items, TvFeedRanker.Preference.EMPTY).map { it.id })
    }

    @Test
    fun hideVerticalScopeCoversRecommendAndComicButExemptsRealDrama() {
        assertTrue(TvFeedRanker.appliesHideVertical(null))
        assertTrue(TvFeedRanker.appliesHideVertical(DramaCategory.COMIC))
        assertFalse(TvFeedRanker.appliesHideVertical(DramaCategory.REAL))
        assertFalse(TvFeedRanker.appliesHideVertical(DramaCategory.AI))
    }
}
