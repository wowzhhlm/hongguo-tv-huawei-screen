// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.json.JSONObject

/**
 * 服务端公告（对齐桌面版 app.Notices / CheckNotices / MarkNoticesRead）：
 * 版本范围 + 强制标记 + 过期时间，独立于更新检查；网络不可达时由调用方展示本地缓存。
 */
data class AppNotice(
    val id: String,
    val title: String,
    val body: String,
    val minVersionCode: Long = 0L,
    val maxVersionCode: Long = Long.MAX_VALUE,
    val force: Boolean = false,
    val updatedAt: Long = 0L,
    val expiresAt: Long = Long.MAX_VALUE,
)

object AppNotices {
    const val FORMAT = "hongguotv.notice"
    const val MAX_BYTES = 64 * 1024
    private const val MAX_NOTICES = 20
    private val idPattern = Regex("[A-Za-z0-9._:-]{1,64}")

    private fun clean(value: String, max: Int, allowNewline: Boolean = false): String =
        value.map { c ->
            if (c.isISOControl() && !(allowNewline && (c == '\n' || c == '\r' || c == '\t'))) ' ' else c
        }.joinToString("").trim().take(max)

    /** 解析公告文件；结构不符时抛 IllegalArgumentException，由调用方保留旧缓存。 */
    fun parse(raw: String): List<AppNotice> {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "公告内容过大" }
        val root = JSONObject(raw)
        require(root.optInt("schema", 0) == 1) { "公告版本不支持" }
        val array = root.optJSONArray("notices") ?: return emptyList()
        require(array.length() <= MAX_NOTICES) { "公告数量过多" }
        val result = mutableListOf<AppNotice>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: throw IllegalArgumentException("公告条目无效")
            val id = o.optString("id")
            require(id.matches(idPattern)) { "公告 id 无效" }
            val title = clean(o.optString("title"), 80)
            val body = clean(o.optString("body"), 1000, allowNewline = true)
            require(title.isNotEmpty() && body.isNotEmpty()) { "公告标题/正文为空" }
            val min = o.optLong("minVersionCode", 0L).coerceAtLeast(0L)
            val max = o.optLong("maxVersionCode", 0L).let { if (it <= 0L) Long.MAX_VALUE else it }
            require(max >= min) { "公告版本范围无效" }
            result += AppNotice(
                id = id,
                title = title,
                body = body,
                minVersionCode = min,
                maxVersionCode = max,
                force = o.optBoolean("force", false),
                updatedAt = o.optLong("updatedAt", 0L).coerceAtLeast(0L),
                expiresAt = o.optLong("expiresAt", 0L).let { if (it <= 0L) Long.MAX_VALUE else it },
            )
        }
        return result.distinctBy { it.id }
    }

    /** 当前版本 & 当前时间下仍然有效的公告；强制公告排前，其次按更新时间倒序。 */
    fun active(notices: List<AppNotice>, versionCode: Long, now: Long): List<AppNotice> =
        notices
            .filter { versionCode in it.minVersionCode..it.maxVersionCode && now < it.expiresAt }
            .sortedWith(compareByDescending<AppNotice> { it.force }.thenByDescending { it.updatedAt })

    /** 从未读公告中挑一条展示（已读 id 由调用方持久化）。 */
    fun pick(notices: List<AppNotice>, versionCode: Long, now: Long, seen: Set<String>): AppNotice? =
        active(notices, versionCode, now).firstOrNull { it.id !in seen }

    /** 依次尝试候选 URL（GitHub Release 资产 + 镜像），任意一个成功即返回正文。 */
    fun fetch(client: okhttp3.OkHttpClient, urls: List<String>, timeoutSeconds: Long = 15L): String {
        var failure: IOException? = null
        for (url in urls) {
            try {
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "HongguoTV-Notices")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                val call = client.newCall(request)
                call.timeout().timeout(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("公告源不可用（HTTP ${response.code}）")
                    val body = response.body?.byteStream() ?: throw IOException("公告内容为空")
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val n = body.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > MAX_BYTES) throw IOException("公告内容过大")
                        out.write(buffer, 0, n)
                    }
                    return out.toString("UTF-8")
                }
            } catch (error: IOException) {
                failure = error
            }
        }
        throw failure ?: IOException("公告源不可用")
    }
}
