// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * 系统 DNS 失败时的 DoH（DNS over HTTPS）兜底，对齐桌面版 `pkg/netx` + `pkg/dohdial`
 * 的做法（doh.pub），帮助电视在 DNS 污染 / 劫持 / 运营商解析异常的网络下仍能解析
 * 接口域名。策略：
 *  - 先走系统解析（保持原有行为，最快最简单）；
 *  - 系统解析抛错或返回空列表时，再用 doh.pub 的 JSON API 兜底；
 *  - 成功结果短缓存（系统 60 秒 / DoH 5 分钟），失败不缓存；
 *  - 仅用于普通域名，IP 字面量与 localhost 直接走系统解析；
 *  - 只解析 A/AAAA 记录，不发送 Cookie/凭据，不改变证书校验。
 */
class DohDns(
    private val system: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    private val doh: (String) -> List<InetAddress> = ::queryDohPub,
    private val clock: () -> Long = System::currentTimeMillis,
) : Dns {
    private data class Entry(val addresses: List<InetAddress>, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    override fun lookup(hostname: String): List<InetAddress> {
        if (isIpLiteral(hostname) || hostname.equals("localhost", ignoreCase = true)) {
            return Dns.SYSTEM.lookup(hostname)
        }
        val key = hostname.lowercase()
        val now = clock()
        cache[key]?.let { if (it.expiresAt > now) return it.addresses }

        val systemResult = runCatching { system(hostname) }.getOrNull()?.filter { it.address.size <= 16 }
        if (!systemResult.isNullOrEmpty()) {
            cache[key] = Entry(systemResult, now + SYSTEM_CACHE_MS)
            return systemResult
        }
        val dohResult = runCatching { doh(hostname) }.getOrNull()?.filter { it.address.size <= 16 }
        if (!dohResult.isNullOrEmpty()) {
            cache[key] = Entry(dohResult, now + DOH_CACHE_MS)
            return dohResult
        }
        throw UnknownHostException("$hostname: 系统 DNS 与 DoH 均解析失败")
    }

    companion object {
        private const val SYSTEM_CACHE_MS = 60_000L
        private const val DOH_CACHE_MS = 5 * 60_000L
        private const val DOH_URL = "https://doh.pub/dns-query"
        private val IPV4 = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")
        private val IPV6 = Regex("^[0-9A-Fa-f:]{2,45}$")

        private fun isIpLiteral(host: String): Boolean =
            IPV4.matches(host) || (host.contains(':') && IPV6.matches(host))

        /** 进程级默认实例：初始化的 http 客户端挂它即可，无需各层改构造参数。 */
        val DEFAULT: DohDns = DohDns()

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .dns(Dns.SYSTEM)
                .build()
        }

        /** doh.pub JSON API：`{"Status":0,"Answer":[{"name":..,"type":1,"TTL":..,"data":"1.2.3.4"}]}`。 */
        internal fun parseDohJson(raw: String): List<InetAddress> {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
            val answers = root.optJSONArray("Answer") ?: return emptyList()
            val result = mutableListOf<InetAddress>()
            for (i in 0 until minOf(answers.length(), 32)) {
                val row = answers.optJSONObject(i) ?: continue
                val type = row.optInt("type", 0)
                if (type != 1 && type != 28) continue
                val data = row.optString("data")
                if (data.isEmpty() || data.length > 64) continue
                val address = runCatching { InetAddress.getByName(data) }.getOrNull() ?: continue
                if (address.address.size <= 16 && address !in result) result += address
            }
            return result
        }

        private fun queryDohPub(hostname: String): List<InetAddress> {
            val encoded = URLEncoder.encode(hostname, "UTF-8")
            val url = "$DOH_URL?name=$encoded&type=A"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .header("User-Agent", "HongguoTV-DoH")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val body = response.body?.string() ?: return emptyList()
                if (body.length > 64 * 1024) return emptyList()
                return parseDohJson(body)
            }
        }
    }
}
