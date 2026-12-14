// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

internal fun searchAppProbe(repository: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--search-app")
    val keyword = args.getOrNull(at + 1)?.takeIf { !it.startsWith("--") } ?: "总裁"
    val pages = args.getOrNull(args.indexOf("--pages") + 1)?.toIntOrNull() ?: 2
    val type = if (args.contains("--comic")) ContentType.COMIC else ContentType.SHORT
    try {
        for (page in 1..pages) {
            val result =
                try {
                    repository.search(keyword, page, type)
                } catch (e: Exception) {
                    println("search page=$page -> ${e::class.java.simpleName}: ${e.message}")
                    break
                }
            println(
                "search page=$page; items=${result.items.size}; hasMore=${result.hasMore}; " +
                    "titles=${result.items.take(5).joinToString { it.title }}"
            )
            if (!result.hasMore) break
        }
    } finally {
        repository.http.connectionPool.evictAll()
        repository.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 搜索取址诊断：逐形态打印 `search/tab` 的 HTTP 状态、字节数、`code`。
 *
 * 用法：`--search-wire <keyword> [--profile <tag>] [--site]`
 * 变体：legacy（现状：vendor 身份 + 旧签名）、profile-gorgon-cookie-ua、
 * profile-v5-cookie-ua、profile-v5-cookie、profile-v5-ua。
 */
internal fun searchWireProbe(repository: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--search-wire")
    val keyword = args.getOrNull(at + 1)?.takeIf { !it.startsWith("--") } ?: "总裁"
    val tagAt = args.indexOf("--profile")
    val tag = args.getOrNull(tagAt + 1)?.takeIf { !it.startsWith("--") }
    val tabAt = args.indexOf("--tab")
    val tabType = args.getOrNull(tabAt + 1)?.toIntOrNull()
    val variants =
        listOf(
            "legacy",
            "profile-gorgon-cookie-ua",
            "profile-v5-cookie-ua",
            "profile-v5only-cookie-ua",
            "profile-v5-cookie",
            "profile-v5-ua",
        )
    try {
        for (variant in variants) {
            val result =
                try {
                    repository.searchWire(keyword, variant, profileTag = tag, tabType = tabType)
                } catch (e: Exception) {
                    println("variant=$variant -> ${e::class.java.simpleName}: ${e.message}")
                    continue
                }
            println(
                "variant=${result.variant}; status=${result.status}; bytes=${result.bytes}; code=${result.code}; head=${result.snippet}"
            )
            if (result.body.isNotEmpty())
                java.io.File("C:/Temp/search-${result.variant}.json").writeText(result.body, Charsets.UTF_8)
        }
        if (args.contains("--site")) {
            val site = runCatching { repository.searchAll(keyword) }
            site.onSuccess { println("siteSearch=items=${it.items.size}; hasMore=${it.hasMore}") }
                .onFailure { println("siteSearch -> ${it::class.java.simpleName}: ${it.message}") }
        }
    } finally {
        repository.http.connectionPool.evictAll()
        repository.http.dispatcher.executorService.shutdown()
    }
}

/** 联想词实测：电视输入框的候选词来自官网 `incent_resource/suggestion`。 */
internal fun searchSuggestProbe(repository: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--suggest")
    val keyword = args.getOrNull(at + 1)?.takeIf { !it.startsWith("--") } ?: "总裁"
    try {
        val rows = repository.searchSuggestions(keyword)
        println("suggest keyword=$keyword; count=${rows.size}; words=${rows.joinToString("/")}")
    } catch (e: Exception) {
        println("suggest keyword=$keyword -> ${e::class.java.simpleName}: ${e.message}")
    } finally {
        repository.http.connectionPool.evictAll()
        repository.http.dispatcher.executorService.shutdown()
    }
}
