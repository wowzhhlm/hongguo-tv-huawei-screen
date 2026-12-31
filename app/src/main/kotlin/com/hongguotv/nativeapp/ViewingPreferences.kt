// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

/** Local viewing preferences; unknown persisted values fall back to safe defaults. */
internal data class ViewingPreferences(
    // 出厂默认：启动即随心看（tab 8），播放时钟始终显示（2）。
    val startupPage: Int = 8,
    val homeAutoplay: Boolean = true,
    val clockMode: Int = 2,
    val seasonAutoplay: Boolean = false,
    /** 推荐/漫剧屏蔽竖屏短剧（对齐桌面版"不想看的类型"体验）；默认开启。 */
    val hideVerticalFeed: Boolean = true,
    /** 首页推荐模式：default（官方推荐）/ hot（按热度）/ new（按最新上架）。 */
    val homeFeedMode: String = "default",
    /** 首页推荐玄幻优先，少推家庭/家族/都市/青春/综艺（无其他内容时补充）；默认开启。 */
    val suppressEverydayThemes: Boolean = true,
) {
    fun initialTab(): Int = startupPage
    companion object {
        fun decode(values: Map<String, *>): ViewingPreferences {
            fun number(key: String, range: IntRange, fallback: Int) =
                (values[key] as? Int)?.takeIf { it in range } ?: fallback
            return ViewingPreferences(
                number("startupTab", 0..8, if (values["startupPage"] == 1) 4 else 8),
                values["homeAutoplay"] as? Boolean ?: true, number("clockMode", 0..2, 2),
                values["seasonAutoplay"] as? Boolean ?: false,
                values["hideVerticalFeed"] as? Boolean ?: true,
                (values["homeFeedMode"] as? String)?.takeIf { it in setOf("default", "hot", "new") }
                    ?: "default",
                values["suppressEverydayThemes"] as? Boolean ?: true,
            )
        }
    }
}
