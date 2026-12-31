// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 首页推荐题材偏好：玄幻/仙侠优先，家庭/家族/都市/青春/综艺少推。
 *
 * 服务端 tab36 推荐流每页仅 3 条且题材混杂（实测 21 条中玄幻 8 条），单靠过滤看不出
 * 玄幻为主的分布。默认推荐改用官方找剧筛选 `genre=comic_series`（漫剧池，一页 24 条，
 * 实测 72 条中玄幻 30 条、竖屏仅 2 条、五类抑制仅 2 条，分页不重复）作为候选池，
 * 客户端做稳定排序：玄幻/仙侠置顶，同层内保持服务端返回顺序；五类抑制题材每批最多
 * 补 1 条垫底，其余内容不足时兜底，不会让推荐页变空。
 *
 * [POLICY] 写入续刷游标快照：策略或数据源变化后旧快照自动失效，避免升级后仍展示旧题材。
 */
object ThemePreference {
    /** 当前推荐策略标识；变更后旧游标/首屏缓存自动失效。 */
    const val POLICY = "xuanhuan-v4-discovery-comic"

    /** 取自官方筛选面板 `category_dim_theme` 的主题名，按标签子串匹配。 */
    val SUPPRESSED_THEMES = listOf("家庭", "家族", "都市", "青春", "综艺")

    /** 玄幻向标签。先判抑制再判玄幻，避免「都市玄幻」被当成玄幻。 */
    val XUANHUAN_THEMES = listOf("玄幻", "仙侠", "修仙", "修真", "洪荒")

    /** 首屏缓存命中要求：前 6 条里至少 4 条玄幻且抑制题材不超过 1 条。 */
    const val STARTER_LOOK = 6
    const val STARTER_MIN_XUANHUAN = 4

    fun isSuppressed(series: Series): Boolean {
        val tags = series.tags
        return SUPPRESSED_THEMES.any { it in tags }
    }

    fun isXuanhuan(series: Series): Boolean {
        if (isSuppressed(series)) return false
        val tags = series.tags
        return XUANHUAN_THEMES.any { it in tags }
    }

    /** 排序层级：0 玄幻/仙侠，1 其他非抑制题材，2 五类抑制题材。 */
    fun tier(series: Series): Int =
        when {
            isSuppressed(series) -> 2
            isXuanhuan(series) -> 0
            else -> 1
        }

    /**
     * 稳定分档：玄幻/仙侠在前，其余题材保持服务端热度顺序，五类抑制题材最多留 1 条垫底。
     * 同档内不重排，因此「热度优先」的原有顺序在每档内部完整保留。
     */
    fun arrange(items: List<Series>): List<Series> {
        val distinct = items.distinctBy { it.id }
        val xuanhuan = distinct.filter { tier(it) == 0 }
        val others = distinct.filter { tier(it) == 1 }
        val fallback = distinct.firstOrNull { tier(it) == 2 }
        return xuanhuan + others + listOfNotNull(fallback)
    }

    /** 首屏缓存是否仍符合玄幻优先口径；不符合则跳过缓存重新拉取。 */
    fun isPreferredStarter(items: List<Series>, look: Int = STARTER_LOOK): Boolean {
        val head = items.take(look)
        if (head.isEmpty()) return false
        val xuanhuan = head.count { tier(it) == 0 }
        val suppressed = head.count { tier(it) == 2 }
        return xuanhuan >= STARTER_MIN_XUANHUAN && suppressed <= 1
    }

    /**
     * 旧版单页软过滤（保留兼容旧调用与回归测试）：非抑制题材放行，抑制题材每页最多 1 条。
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
