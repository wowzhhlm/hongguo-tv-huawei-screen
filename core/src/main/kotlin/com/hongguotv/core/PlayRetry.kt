// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException

/** 播放模型的候选域名与临时故障分类；路径顺序和总预算由会话健康度决定。 */
internal object PlayRetryPlan {
    val hosts =
        listOf(
            "api5-normal-sinfonlineb.fqnovel.com",
            "api5-normal-hl.fqnovel.com",
            "api5-normal-lf.fqnovel.com",
        )

    /**
     * 桌面版 v1.2.38 二进制中出现的扩展接入点（lq / api3 系列）。
     * 不改变既有 [hosts] 的轮换顺序与预算，只供 v1.2.38 兜底取址按需追加探测。
     */
    val extendedHosts =
        listOf(
            "api5-normal-lq.fqnovel.com",
            "api3-normal-lq.fqnovel.com",
            "api3-normal-lf.fqnovel.com",
            "api3-normal-hl.fqnovel.com",
        )

    fun host(attempt: Int) = hosts[attempt % hosts.size]

    /** 诊断行用的短代号；不暴露完整域名以外的任何信息。 */
    fun tag(host: String) =
        when (host) {
            "api5-normal-sinfonlineb.fqnovel.com" -> "b"
            "api5-normal-hl.fqnovel.com" -> "hl"
            "api5-normal-lf.fqnovel.com" -> "lf"
            "api5-normal-lq.fqnovel.com" -> "lq"
            "api3-normal-lq.fqnovel.com" -> "3lq"
            "api3-normal-lf.fqnovel.com" -> "3lf"
            "api3-normal-hl.fqnovel.com" -> "3hl"
            else -> host
        }

    /** 与 ContentRepository.text() 相同的临时故障判定：连接类故障与 5xx 值得换路重试。 */
    fun temporary(problem: IOException) =
        problem is EmptyPlaybackResponseException ||
            problem is java.net.SocketTimeoutException ||
            problem is java.net.SocketException ||
            problem is java.net.UnknownHostException ||
            (problem is ContentHttpException && problem.statusCode in setOf(500, 502, 503, 504))
}
