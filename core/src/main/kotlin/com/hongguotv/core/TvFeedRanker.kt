// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * TV 推荐排序：横屏画面优先，其次按本地观看偏好加权，最后保持上游原始顺序。
 *
 * 只重排已经取回的候选，不改变推荐接口、分页游标或可播性判断；偏好来自本机历史、收藏与追剧。
 */
object TvFeedRanker {
    private const val FAVORITE_WEIGHT = 3.0
    private const val LATER_WEIGHT = 1.5
    private const val COMPLETED_HISTORY_FACTOR = 0.35
    private const val WATCHED_PENALTY = 1.25
    private const val RECENT_DAYS = 30.0

    /**
     * 竖屏屏蔽只作用于「推荐」（category=null）与「漫剧」tab；
     * 「真人剧」tab 本身以竖屏为主，必须保留完整内容，只做排序不做过滤。
     */
    fun appliesHideVertical(category: DramaCategory?): Boolean =
        category == null || category == DramaCategory.COMIC

    data class Preference(
        val tagWeights: Map<String, Double> = emptyMap(),
        val watchedIds: Set<String> = emptySet(),
        val hiddenIds: Set<String> = emptySet(),
        /** 对齐桌面版"不想看的类型"：true 时把竖屏剧从推荐流里直接过滤掉（不只降权）。 */
        val hideVertical: Boolean = false,
    ) {
        companion object {
            val EMPTY = Preference()
        }
    }

    /**
     * 把本机观看数据折算为标签权重：收藏 > 稍后再看 > 最近观看；已看完的观看记录降权，
     * 久远记录按时间衰减。只使用本地已有数据，不区分是否登录账号。
     */
    fun preference(
        history: List<BackupProgress>,
        favorites: List<Series>,
        later: List<Series> = emptyList(),
        watched: Set<String> = emptySet(),
        hidden: Set<String> = emptySet(),
        now: Long = 0L,
    ): Preference {
        val tagWeights = linkedMapOf<String, Double>()
        fun add(series: Series, weight: Double) {
            if (weight <= 0.0) return
            for (tag in tagsOf(series)) tagWeights[tag] = (tagWeights[tag] ?: 0.0) + weight
        }
        favorites.forEach { add(it, FAVORITE_WEIGHT) }
        later.forEach { add(it, LATER_WEIGHT) }
        val reference = if (now > 0L) now else history.maxOfOrNull { it.updatedAt } ?: 0L
        history.forEach { progress ->
            val ageDays =
                if (reference > 0L)
                    ((reference - progress.updatedAt).coerceAtLeast(0L) / 86_400_000.0)
                else 0.0
            val recency = (1.0 - ageDays / RECENT_DAYS * 0.6).coerceIn(0.25, 1.0)
            val completion = if (progress.completed) COMPLETED_HISTORY_FACTOR else 1.0
            add(progress.series, recency * completion)
        }
        val completedIds =
            history.filter { it.completed }.map { it.series.id }.toSet()
        return Preference(
            tagWeights = tagWeights,
            watchedIds = watched + completedIds,
            hiddenIds = hidden,
        )
    }

    /**
     * 横屏在前、竖屏在后（各分组内按偏好分数降序）；已隐藏作品排到最后，分数相同保持原始顺序。
     * 永远返回与输入数量一致的列表，避免候选池被清空。
     */
    fun rank(items: List<Series>, preference: Preference = Preference.EMPTY): List<Series> {
        // 桌面版同款行为：标记"不想看"的类型从推荐里消失。竖屏过滤开启时直接剔除；
        // 全部被剔除时保留原列表（降权置底），避免推荐页完全空白。
        if (preference.hideVertical && items.any { it.vertical }) {
            val horizontal = items.filterNot { it.vertical }
            if (horizontal.isNotEmpty()) return rank(horizontal, preference.copy(hideVertical = false))
        }
        if (items.size <= 1) return items
        return items
            .mapIndexed { index, series ->
                Ranked(
                    series = series,
                    index = index,
                    hidden = series.id in preference.hiddenIds,
                    vertical = series.vertical,
                    score = score(series, preference),
                )
            }
            .sortedWith(
                compareBy<Ranked> { it.hidden }
                    .thenBy { it.vertical }
                    .thenByDescending { it.score }
                    .thenBy { it.index }
            )
            .map { it.series }
    }

    private fun score(series: Series, preference: Preference): Double {
        var score = tagsOf(series).sumOf { preference.tagWeights[it] ?: 0.0 }
        if (series.id in preference.watchedIds) score -= WATCHED_PENALTY
        return score
    }

    private fun tagsOf(series: Series): List<String> =
        series.tags
            .split('·', ',', '，', '/', '|')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    private data class Ranked(
        val series: Series,
        val index: Int,
        val hidden: Boolean,
        val vertical: Boolean,
        val score: Double,
    )
}
