// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

/** Local viewing preferences; unknown persisted values fall back to safe defaults. */
internal data class ViewingPreferences(
    // 出厂默认：启动即随心看（tab 8），播放时钟始终显示（2）。
    val startupPage: Int = 8,
    val homeAutoplay: Boolean = true,
    val clockMode: Int = 2,
    val seasonAutoplay: Boolean = false,
    /** 首页推荐模式：default（官方推荐）/ hot（按热度）/ new（按最新上架）。 */
    val homeFeedMode: String = "default",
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
                (values["homeFeedMode"] as? String)?.takeIf { it in setOf("default", "hot", "new") }
                    ?: "default",
            )
        }
    }
}
