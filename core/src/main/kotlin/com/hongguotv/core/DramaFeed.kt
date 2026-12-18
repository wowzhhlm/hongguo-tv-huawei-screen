// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

// 首页连续播放的数据状态与选择规则，供界面层驱动作品切换。

/** Homepage feed navigation and in-session episode position. Deliberately has no library, account or progress-upload dependency. */
class DramaFeedState {
    var recommendationCursor = RecommendationCursor()
        private set

    private val sourceCursors = mutableMapOf("recommend" to recommendationCursor)

    private data class SourcePage(
        val items: List<Series>,
        val index: Int,
        val page: Int,
        val hasMore: Boolean,
        val offset: Int,
    )

    private val sourcePages = mutableMapOf<String, SourcePage>()

    private fun sourceKey() = if (recommendation) "recommend" else category.route

    var recommendation = true
        private set

    var category = DramaCategory.COMIC
        private set

    var items: List<Series> = emptyList()
        private set

    var index = 0
        private set

    var page = 0
        private set

    var hasMore = true
        private set

    var episodeIndex = 0
    var position = 0L
    var userPaused = false
    var ended = false
    var offset = 0
        private set

    val current
        get() = items.getOrNull(index)

    val next
        get() = items.getOrNull(index + 1)

    private fun rememberSource() {
        sourceCursors[sourceKey()] = recommendationCursor
        if (items.isNotEmpty())
            sourcePages[sourceKey()] = SourcePage(items, index, page, hasMore, offset)
    }

    private fun restoreSource() {
        val saved = sourcePages[sourceKey()]
        if (saved == null) {
            refresh()
            return
        }
        recommendationCursor = checkNotNull(sourceCursors[sourceKey()])
        items = saved.items
        index = saved.index
        page = saved.page
        hasMore = saved.hasMore
        offset = saved.offset
        resetPlayback()
    }

    fun select(category: DramaCategory) {
        require(category in listOf(DramaCategory.COMIC, DramaCategory.REAL))
        rememberSource()
        this.category = category
        recommendation = false
        restoreSource()
    }

    fun refresh(resetRecommendations: Boolean = false, restartCurrentSource: Boolean = false) {
        if (resetRecommendations) {
            sourceCursors.clear()
            sourcePages.clear()
        } else {
            sourcePages.remove(sourceKey())
        }
        // 用户主动「换一批」重置去重：连同 seen 一起丢掉（与界面提示“重置去重”一致），
        // 否则看过几十部后 seen 里的冷启动旧内容会把每页都判成重复。普通刷新保留现有游标。
        recommendationCursor =
            if (restartCurrentSource) RecommendationCursor()
            else sourceCursors[sourceKey()]?.nextBatch(restartSession = false) ?: RecommendationCursor()
        sourceCursors[sourceKey()] = recommendationCursor
        items = emptyList()
        index = 0
        page = 0
        hasMore = true
        offset = 0
        resetPlayback()
    }

    fun recommend() {
        rememberSource()
        recommendation = true
        restoreSource()
    }

    fun append(result: CatalogPage, requestedPage: Int) {
        require(requestedPage == page + 1)
        val before = items.size
        items = (items + result.items).distinctBy { it.id }
        hasMore = result.hasMore && items.size > before
        page = requestedPage
        if (items.size > 72) {
            val drop = minOf(items.size - 72, index)
            items = items.drop(drop)
            index -= drop
            offset += drop
        }
    }

    /**
     * 重排当前作品之后尚未展示的候选，已浏览项与当前播放位置保持不变。
     * 排序结果必须仍是同一批作品，防止候选被意外丢弃。
     */
    fun reorderUpcoming(transform: (List<Series>) -> List<Series>) {
        if (index + 1 >= items.size) return
        val upcoming = items.drop(index + 1)
        val reordered = transform(upcoming)
        if (reordered.size != upcoming.size || reordered.map { it.id }.toSet() != upcoming.map { it.id }.toSet()) return
        items = items.take(index + 1) + reordered
    }

    /** Start another recommendation batch without clearing the visible carousel or playback. */
    fun continueBatch() {
        // 隐式换批同样重置去重：长会话里 seen 持续累积会让后续冷启动批次全部被判重复。
        recommendationCursor = RecommendationCursor()
        sourceCursors[sourceKey()] = recommendationCursor
        page = 0
        hasMore = true
    }

    fun move(delta: Int): Boolean {
        val next = index + delta
        if (next !in items.indices) return false
        index = next
        resetPlayback()
        return true
    }

    private fun resetPlayback() {
        episodeIndex = 0
        position = 0
        userPaused = false
        ended = false
    }
}
