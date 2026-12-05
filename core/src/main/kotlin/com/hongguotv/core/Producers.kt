// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

data class Producer(val id: String, val name: String)
data class ProducerPage(val items: List<Series>, val hasMore: Boolean)

/** The content provider's media_id is NOT a social-profile user_id. */
object Producers {
    /** 制作方分组的展示优先级：出品方与制作方都能代表作品主体，其余分组（演员等）靠后。 */
    private fun rank(groupType: String): Int =
        when {
            "制作" in groupType -> 0
            "出品" in groupType -> 1
            groupType.isBlank() -> 3
            else -> 2
        }

    private fun creator(groups: JSONArray): Producer? {
        val ordered = groups.objects().sortedBy { rank(it.str("group_type")) }
        for (group in ordered) {
            val users = group.optJSONArray("ugc_user_infos") ?: continue
            for (user in users.objects()) {
                val base = user.optJSONObject("base_info") ?: user
                val name = base.str("user_name").trim()
                if (name.isBlank()) continue
                val id = base.str("user_id").ifEmpty { user.str("user_id") }
                return Producer(id.takeIf { it.matches(Regex("[1-9][0-9]{0,29}")) }.orEmpty(), name)
            }
        }
        return null
    }

    /**
     * 官方内容分发域的主体资料：`data[bookId].base_info.main_creator_user_groups`。
     *
     * 这是官方客户端详情页「制作方 / 出品方」的真实来源，与书稿的 `author` 字面无关，
     * 所以短剧作品在这里也稳定有值；`req_ids` 必须是数字，传字符串会被网关判 400。
     */
    fun parseCreators(raw: JSONObject): Map<String, Producer> {
        if (raw.optInt("code", -1) != 0) throw IOException("制作方资料暂不可用")
        val data = raw.optJSONObject("data") ?: throw IOException("制作方资料格式已变化")
        val rows = linkedMapOf<String, Producer>()
        for (id in data.keys()) {
            val base = data.optJSONObject(id)?.optJSONObject("base_info") ?: continue
            val groups = base.optJSONArray("main_creator_user_groups") ?: continue
            creator(groups)?.let { rows[id] = it }
        }
        return rows
    }

    /** 旧 `bookapi/multi-detail` 解析器；仅在新链路不可用时作为回退。 */
    fun parse(raw: JSONObject): Map<String, Producer> {
        if (raw.optInt("code", -1) != 0) throw IOException("制作方资料暂不可用")
        val data = raw.optJSONArray("data") ?: throw IOException("制作方资料格式已变化")
        return data.objects().mapNotNull { row ->
            val id = row.str("book_id")
            val name = row.str("author").trim()
            if (!id.matches(Regex("[0-9]{1,30}")) || name.isBlank()) return@mapNotNull null
            val media = row.str("media_id")
            id to Producer(media.takeIf { it.matches(Regex("[1-9][0-9]{0,29}")) }.orEmpty(), name)
        }.toMap()
    }

    fun matches(expected: Producer, actual: Producer): Boolean =
        if (expected.id.isNotBlank()) actual.id == expected.id
        else actual.name == expected.name

    fun verified(producer: Producer, candidates: List<Series>, credits: Map<String, Producer>): List<Series> =
        candidates.distinctBy { it.id }.filter { candidate ->
            credits[candidate.id]?.let { matches(producer, it) } == true
        }
}
