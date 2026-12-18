// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject

/**
 * TV 自己注册成功后持久化的设备身份（对齐桌面版 desktop-device.json 的策略）。
 *
 * 背景：TV 端此前每次冷启动都匿名重新注册，device_id / install_id 每次变化，
 * 服务端无法把观看画像累计到同一台设备；桌面版长期复用一份落盘身份，因此推荐
 * 更贴近用户偏好。这里把 TV 自己注册得到的身份（不是外部导入的固定身份）落盘，
 * 下次冷启动直接复用，跳过注册。
 *
 * 与 [ImportedDeviceIdentity] 的区别：那份是外部导入、被验证会令播放接口回 0 字节的
 * 固定设备；本类是 TV 本机 freshly 注册所得，播放失败时仍可被 rotate 清除并重新注册。
 */
data class PersistedPlaybackIdentity(
    val deviceId: String,
    val installId: String,
    val cdid: String,
    val deviceToken: String = "",
    val klinkEgdi: String = "",
    val openudid: String = "",
    val ttreq: String = "",
    val storeRegion: String = "",
    val profileTag: String = "",
    val savedAt: Long = 0L,
) {
    fun toJson(): String =
        JSONObject()
            .put("device_id", deviceId)
            .put("install_id", installId)
            .put("cdid", cdid)
            .put("device_token", deviceToken)
            .put("klink_egdi", klinkEgdi)
            .put("openudid", openudid)
            .put("ttreq", ttreq)
            .put("store_region", storeRegion)
            .put("profile_tag", profileTag)
            .put("saved_at", savedAt)
            .toString()

    companion object {
        private val validId = Regex("[1-9][0-9]{0,29}")

        fun fromJson(raw: String): PersistedPlaybackIdentity? = runCatching {
            val o = JSONObject(raw)
            val deviceId = o.optString("device_id")
            val installId = o.optString("install_id")
            if (!deviceId.matches(validId) || !installId.matches(validId)) return null
            PersistedPlaybackIdentity(
                deviceId = deviceId,
                installId = installId,
                cdid = o.optString("cdid"),
                deviceToken = o.optString("device_token"),
                klinkEgdi = o.optString("klink_egdi"),
                openudid = o.optString("openudid"),
                ttreq = o.optString("ttreq"),
                storeRegion = o.optString("store_region"),
                profileTag = o.optString("profile_tag"),
                savedAt = o.optLong("saved_at"),
            )
        }.getOrNull()
    }
}

/** 持久化存储抽象，由 App 侧用 SharedPreferences 实现。 */
interface PlaybackIdentityStore {
    fun load(): PersistedPlaybackIdentity?
    fun save(identity: PersistedPlaybackIdentity?)
}
