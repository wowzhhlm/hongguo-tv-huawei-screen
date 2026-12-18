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
 *  - 系统解析抛错或返回空列表时，再用 doh.pub 的 JSON API 兜底，同时查 A 与 AAAA；
 *  - DoH 客户端解析 doh.pub 本身时优先用固定 IP 种子，避免兜底逻辑反过来依赖系统 DNS；
 *  - DoH 也失败时，对更新/公告用到的已知域名回退到内置固定 IP 种子；
 *  - 成功结果短缓存（系统 60 秒 / DoH、种子 5 分钟），失败不缓存；
 *  - 仅用于普通域名，IP 字面量与 localhost 直接走系统解析；
 *  - 不发送 Cookie/凭据，不改变证书校验。
 */
class DohDns(
    private val system: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    private val doh: (String) -> List<InetAddress> = ::queryDohPub,
    private val clock: () -> Long = System::currentTimeMillis,
    private val seeds: (String) -> List<InetAddress> = ::seedAddresses,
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
        val seedResult = runCatching { seeds(hostname) }.getOrNull()?.filter { it.address.size <= 16 }
        if (!seedResult.isNullOrEmpty()) {
            cache[key] = Entry(seedResult, now + SEED_CACHE_MS)
            return seedResult
        }
        throw UnknownHostException("$hostname: 系统 DNS、DoH 与固定 IP 种子均解析失败")
    }

    companion object {
        private const val SYSTEM_CACHE_MS = 60_000L
        private const val DOH_CACHE_MS = 5 * 60_000L
        private const val SEED_CACHE_MS = 5 * 60_000L
        private const val DOH_URL = "https://doh.pub/dns-query"
        private val IPV4 = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")
        private val IPV6 = Regex("^[0-9A-Fa-f:]{2,45}$")

        /**
         * 终端完全无法解析 DNS 时的固定 IP 种子（仅兜底，不替代正常解析）。
         * 覆盖更新器 / 公告会用到的公开域名与镜像节点；服务器 IP 变化时可由新版本更新。
         */
        private val SEED_ADDRESSES: Map<String, List<String>> =
            mapOf(
                "doh.pub" to listOf("1.12.12.12", "120.53.53.53"),
                "github.com" to
                    listOf("140.82.112.3", "140.82.113.3", "140.82.114.3", "140.82.116.3", "20.205.243.166"),
                "api.github.com" to listOf("140.82.112.5", "140.82.112.6", "140.82.113.6", "20.205.243.168"),
                "objects.githubusercontent.com" to
                    listOf("185.199.108.133", "185.199.109.133", "185.199.110.133", "185.199.111.133"),
                "release-assets.githubusercontent.com" to
                    listOf("185.199.108.133", "185.199.109.133", "185.199.110.133", "185.199.111.133"),
                "raw.githubusercontent.com" to
                    listOf("185.199.108.133", "185.199.109.133", "185.199.110.133", "185.199.111.133"),
                "gh-proxy.net" to listOf("64.31.3.236"),
                "gh-proxy.com" to
                    listOf("104.18.33.196", "104.18.40.152", "104.18.42.163", "104.18.42.54", "172.64.145.202", "172.64.147.104"),
            )

        private fun isIpLiteral(host: String): Boolean =
            IPV4.matches(host) || (host.contains(':') && IPV6.matches(host))

        /** 固定种子解析：只接受内置表中的域名，按字面量构造地址，不触发 DNS。 */
        internal fun seedAddresses(hostname: String): List<InetAddress> =
            SEED_ADDRESSES[hostname.lowercase()]
                .orEmpty()
                .mapNotNull { literal -> runCatching { InetAddress.getByName(literal) }.getOrNull() }
                .filter { it.address.size <= 16 }

        /** DoH 客户端自身解析：doh.pub 优先用固定种子，避免“DoH 靠系统 DNS 解析 doh.pub”的死锁。 */
        private val bootstrapDns =
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname.equals("doh.pub", ignoreCase = true))
                        seedAddresses(hostname).ifEmpty { Dns.SYSTEM.lookup(hostname) }
                    else Dns.SYSTEM.lookup(hostname)
            }

        /** 进程级默认实例：初始化的 http 客户端挂它即可，无需各层改构造参数。 */
        val DEFAULT: DohDns = DohDns()

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .dns(bootstrapDns)
                .build()
        }

        /** DoH JSON 查询 URL：A 与 AAAA 各一条，解析结果合并去重。 */
        internal fun dohQueryUrls(hostname: String, base: String = DOH_URL): List<String> {
            val encoded = URLEncoder.encode(hostname, "UTF-8")
            return listOf("A", "AAAA").map { type -> "$base?name=$encoded&type=$type" }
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

        private fun queryDohUrl(url: String): List<InetAddress> {
            val request =
                Request.Builder()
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

        private fun queryDohPub(hostname: String): List<InetAddress> {
            val merged = mutableListOf<InetAddress>()
            for (url in dohQueryUrls(hostname)) {
                val rows = runCatching { queryDohUrl(url) }.getOrNull() ?: continue
                for (address in rows) if (address !in merged) merged += address
            }
            return merged
        }
    }
}
