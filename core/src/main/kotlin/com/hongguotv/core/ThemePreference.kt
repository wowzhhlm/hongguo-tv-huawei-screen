// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 首页推荐题材软抑制。
 *
 * 用户点名「家庭、家族、都市、青春、综艺」少推，没有其他内容时作为补充。服务端横屏推荐流
 * 本身按热度优先排序，因此这里只做单页软过滤、不重排，保持原有热度顺序不变；官方找剧筛选
 * 里 `genre=comic_series` 与 `category_dim_theme` 互斥，无法由服务端直接排除题材。
 *
 * 2026-12-31 真网 6 页对照：基线 22 条中抑制题材 5 条（都市 4 / 家庭 1），软抑制后 21 条中
 * 仅 2 条（均为都市），玄幻 8→9 条，耗时与基线持平，且不会耗尽服务端候选池。
 */
object ThemePreference {
    /** 取自官方筛选面板 `category_dim_theme` 的主题名，按标签子串匹配。 */
    val SUPPRESSED_THEMES = listOf("家庭", "家族", "都市", "青春", "综艺")

    fun isSuppressed(series: Series): Boolean {
        val tags = series.tags
        return SUPPRESSED_THEMES.any { it in tags }
    }

    /**
     * 单页软过滤：非抑制题材全部放行；抑制题材每页最多保留 1 条作兜底，
     * 避免推荐流为空或耗尽服务端候选池。保留下来的条目维持服务端原有热度顺序。
     */
    fun suppressEverydayAccept(): (Series) -> Boolean {
        var fallbackKept = 0
        return { series ->
            if (!isSuppressed(series)) {
                true
            } else if (fallbackKept < 1) {
                fallbackKept++
                true
            } else {
                false
            }
        }
    }
}
