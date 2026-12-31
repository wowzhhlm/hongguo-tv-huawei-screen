// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 首页推荐题材偏好：按手机端爽剧口径分档，玄幻/仙侠优先，古装史诗与爽文设定次之，
 * 家庭/家族/都市/青春/综艺少推。
 *
 * 手机端未登录推荐抓包（2026-12-31）显示：官方把「玄幻仙侠 + 古装/古代/架空/异界 +
 * 大男主/系统/升级流/隐藏实力/时空穿梭/穿书」整体当作一类爽剧来推，真正现代都市/家庭
 * 只占少数。默认推荐池仍用官方找剧筛选 `genre=comic_series`（漫剧池一页 24 条、竖屏少、
 * 分页不重复），客户端按手机端口径做稳定分档排序：
 *
 * - 0 玄幻/仙侠/修仙/修真/洪荒/修仙问道
 * - 1 古装/古代/古风/架空/异界/朝堂谋略/江湖武侠/征战（古风史诗，排除纯古风爱情）
 * - 2 爽文设定：系统/升级流/隐藏实力/时空穿梭/穿书/奇幻脑洞/大男主/无敌/副本等
 * - 3 其他题材
 * - 4 抑制题材（家庭/家族/都市/青春/综艺，先判抑制，避免「都市玄幻」误归玄幻）
 *
 * 同档内保持服务端返回顺序；五类抑制题材每批最多补 1 条垫底，其余不足时兜底。
 * [POLICY] 写入续刷游标快照：策略或数据源变化后旧快照自动失效，避免升级后仍展示旧题材。
 */
object ThemePreference {
    /** 当前推荐策略标识；变更后旧游标/首屏缓存自动失效。 */
    const val POLICY = "xuanhuan-v5-mobile-mix"

    /** 取自官方筛选面板 `category_dim_theme` 的主题名，按标签子串匹配。 */
    val SUPPRESSED_THEMES = listOf("家庭", "家族", "都市", "青春", "综艺")

    /** 核心玄幻仙侠标签（手机端抓包主分类口径）。先判抑制再判玄幻，避免「都市玄幻」被当成玄幻。 */
    val XUANHUAN_THEMES = listOf("玄幻", "仙侠", "修仙", "修真", "洪荒", "修仙问道")

    /** 古装/架空史诗标签：手机端抓包里的第二大类，与玄幻同属古风爽剧。 */
    val EPIC_THEMES =
        listOf(
            "古装",
            "古代",
            "古风",
            "架空",
            "异界",
            "朝堂谋略",
            "江湖武侠",
            "宫廷谋略",
            "征战",
            "权谋",
            "乱世",
            "王朝",
            "江湖恩怨",
            "侠客",
        )

    /** 爽文设定标签：手机端抓包高频命中（系统/升级流/隐藏实力/时空穿梭/穿书/大男主等）。 */
    val COOL_THEMES =
        listOf(
            "系统",
            "升级流",
            "隐藏实力",
            "时空穿梭",
            "穿书",
            "奇幻脑洞",
            "战力觉醒",
            "御兽",
            "天赋成长",
            "大男主",
            "大女主",
            "扮猪吃虎",
            "无敌",
            "逆袭",
            "重生",
            "穿越",
            "副本",
            "游戏世界",
            "召唤",
            "签到",
            "全民",
            "末世",
        )

    /** 首屏缓存命中要求：前 6 条里至少 4 条爽剧题材且抑制题材不超过 1 条。 */
    const val STARTER_LOOK = 6
    const val STARTER_MIN_XUANHUAN = 4

    fun isSuppressed(series: Series): Boolean {
        val tags = series.tags
        return SUPPRESSED_THEMES.any { it in tags }
    }

    /** 是否归为玄幻/爽剧优先层（核心玄幻、古装史诗、爽文设定）。 */
    fun isXuanhuan(series: Series): Boolean = tier(series) <= 2

    /** 排序层级：0 玄幻仙侠，1 古装史诗，2 爽文设定，3 其他，4 五类抑制题材。 */
    fun tier(series: Series): Int {
        if (isSuppressed(series)) return 4
        val tags = series.tags
        if (XUANHUAN_THEMES.any { it in tags }) return 0
        // 古风爱情（如「爱情 · 古风爱情 · 古代」）不当作古装史诗，留在其他层。
        if ("爱情" !in tags && EPIC_THEMES.any { it in tags }) return 1
        if (COOL_THEMES.any { it in tags }) return 2
        return 3
    }

    /**
     * 稳定分档：玄幻/仙侠 → 古装史诗 → 爽文设定 → 其他，同档内保持服务端返回顺序；
     * 五类抑制题材最多留 1 条垫底，其余内容不足时兜底，不让推荐页变空。
     */
    fun arrange(items: List<Series>): List<Series> {
        val distinct = items.distinctBy { it.id }
        val ranked = (0..3).flatMap { level -> distinct.filter { tier(it) == level } }
        val fallback = distinct.firstOrNull { tier(it) == 4 }
        return ranked + listOfNotNull(fallback)
    }

    /** 首屏缓存是否仍符合玄幻优先口径；不符合则跳过缓存重新拉取。 */
    fun isPreferredStarter(items: List<Series>, look: Int = STARTER_LOOK): Boolean {
        val head = items.take(look)
        if (head.isEmpty()) return false
        val xuanhuan = head.count { tier(it) <= 2 }
        val suppressed = head.count { tier(it) == 4 }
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
