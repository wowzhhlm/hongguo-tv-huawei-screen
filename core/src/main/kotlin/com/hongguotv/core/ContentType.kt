// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

enum class ContentType(val storedValue: String, val label: String, val searchTab: Int) {
    COMIC("comic", "漫剧", 19),

    // 2026-12-14 实测：官方 `search/tab` 的 29 号 tab 是「剧集」，一页 20 行（19 条剧集）；
    // 11 号「综合」只有 6 条混排，作为搜索首屏条目过少。
    SHORT("short", "短剧", 29);

    companion object {
        fun fromStored(value: String?) = entries.firstOrNull { it.storedValue == value } ?: COMIC
    }
}
