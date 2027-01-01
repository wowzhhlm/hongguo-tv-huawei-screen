// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** One official website login session; its CSRF cookies survive send/verify/poll. */
class WebLogin(http: OkHttpClient) {
    /** 诊断日志钩子：core 是纯 JVM 不依赖 android.util.Log，由 UI 层注入输出通道。 */
    var debugLog: ((String) -> Unit)? = null
    private fun dlog(msg: String) {
        debugLog?.invoke(msg.take(600))
    }

    private val cookies = mutableListOf<Cookie>()
    private val client =
        http
            .newBuilder()
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    @Volatile private var activeCall: Call? = null

    fun cancel() {
        activeCall?.cancel()
    }

    private fun execute(request: Request): Response {
        val matching =
            cookies.filter { it.matches(request.url) && it.expiresAt > System.currentTimeMillis() }
        val scoped =
            request
                .newBuilder()
                .apply {
                    if (matching.isNotEmpty())
                        header("Cookie", matching.joinToString("; ") { "${it.name}=${it.value}" })
                }
                .build()
        val call = client.newCall(scoped)
        activeCall = call
        val response =
            try {
                call.execute()
            } finally {
                if (activeCall === call) activeCall = null
            }
        for (cookie in Cookie.parseAll(request.url, response.headers)) {
            cookies.removeAll {
                it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
            }
            if (cookie.expiresAt > System.currentTimeMillis()) cookies += cookie
        }
        response.header("x-tt-token")?.takeIf { it.isNotBlank() }?.let { xTtToken = it }
        return response
    }

    @Volatile private var xTtToken = ""

    private var token = ""
    private var mobile = ""
    private var sent = false

    data class Qr(val image: ByteArray, val expiresIn: Int, val appUrl: String = "")

    /** 官网 web 短信接口的回执（手机遥控网页端登录用），[maskedMobile] 为平台回显的打码号码。 */
    data class Sent(val maskedMobile: String, val retrySeconds: Int)

    /** 扫码轮询结果；REFRESH 表示服务端要求换一张二维码（桌面版 status=4）。 */
    enum class PollState { WAITING, SCANNED, REFRESH, CONFIRMED }

    private fun call(
        path: String,
        data: Map<String, String>? = null,
        params: Map<String, String> = emptyMap(),
    ): JSONObject {
        val url = (BASE + path).toHttpUrl().newBuilder()
        (mapOf(
                "aid" to "513755",
                // 对齐桌面版已验证成功的官网登录 SDK 版本；3.4.10 在部分鸿蒙客户端不被识别。
                "passport_jssdk_version" to "2.4.13",
                "passport_jssdk_type" to "normal",
                "account_sdk_source" to "web",
                "is_from_ttaccountsdk" to "1",
                "language" to "zh",
            ) + params)
            .forEach { (k, v) -> url.addQueryParameter(k, v) }
        val requestUrl = url.build()
        val request =
            Request.Builder()
                .url(requestUrl)
                .header("User-Agent", UA)
                .header("Referer", "$BASE/")
                .header("Origin", BASE)
                .header("Accept", "application/json, text/javascript")
        cookies
            .firstOrNull { it.name == "passport_csrf_token" && it.matches(requestUrl) }
            ?.let { request.header("x-tt-passport-csrf-token", it.value) }
        if (data != null)
            request.post(FormBody.Builder().apply { data.forEach { (k, v) -> add(k, v) } }.build())
        return execute(request.build()).use { response ->
            val body = cloudResponse(response)
            dlog(
                "$path http=${response.code} " +
                    "setCookie=${Cookie.parseAll(requestUrl, response.headers).map { cookie -> cookie.name }} body=$body"
            )
            JSONObject(body)
        }
    }

    private fun checked(reply: JSONObject): JSONObject {
        val data = reply.optJSONObject("data") ?: throw IOException("官网登录返回格式异常")
        if (reply.optString("message") != "success") {
            val code = data.optInt("error_code", -1)
            val verify = data.has("verify_center_decision_conf")
            val message =
                if (verify) "红果要求完成滑块验证，请改用扫码登录"
                else data.optString("description").ifBlank { "官网登录失败" }
            throw PassportFailure(
                "$message（错误码 $code）",
                code,
                needsVerify = verify,
            )
        }
        return data
    }

    /**
     * 桌面版在申请二维码时会附带一份 WebView 指纹（hardwareConcurrency / plugins /
     * innerWidth / innerHeight / outerWidth / outerHeight）。部分鸿蒙客户端只接受带
     * 指纹的扫码会话，这里按电视屏幕与 CPU 构造等价参数，尽量对齐桌面版行为。
     */
    internal fun qrFingerprint(): String =
        JSONObject()
            .put("hardwareConcurrency", Runtime.getRuntime().availableProcessors())
            .put("plugins", 0)
            .put("innerWidth", 1920)
            .put("innerHeight", 1080)
            .put("outerWidth", 1920)
            .put("outerHeight", 1080)
            .toString()

    fun qr(app: QrApp = QrApp.HONGGUO): Qr {
        // 桌面版已验证成功的实现不带 fp 指纹：该字段是浏览器 WebView 指纹，电视构造的
        // 等价参数对官网无意义，且实测两种参数生成的二维码内容完全一致。去掉以避免
        // 服务端把电视会话当成异常浏览器环境。
        val data =
            checked(call("/passport/web/get_qrcode/", params = mapOf("next" to "$BASE/")))
        token = data.getString("token")
        val encoded = data.getString("qrcode").substringAfter("base64,")
        val expiry = data.optLong("expire_time", 180)
        val seconds =
            if (expiry > 1_000_000_000)
                (expiry - System.currentTimeMillis() / 1000)
                    .coerceAtLeast(0)
                    .coerceAtMost(600)
                    .toInt()
            else expiry.coerceIn(0, 600).toInt()
        return Qr(decode64(encoded), seconds, authorizationAppUrl(data.optString("qrcode_index_url"), token, app))
    }

    /**
     * 官网扫码轮询，对齐桌面版状态机：
     * - 1/new：等待扫码
     * - 2/scanned：已扫待确认
     * - 4：服务端要求换一张二维码（桌面版会刷新二维码图片并重置 token）
     * - 3/confirmed：手机已确认，完成授权跳转
     * - 5/expired、6/cancelled：终止
     *
     * REFRESH 时调用方应重新展示 [latestQr] 并重置轮询；CONFIRMED 后 [credentials] 可用。
     */
    fun pollState(): PollState {
        check(token.isNotBlank()) { "请先获取二维码" }
        val reply =
            call(
                "/passport/web/check_qrconnect/",
                params = mapOf("next" to "$BASE/", "token" to token),
            )
        val data = checked(reply)
        val status = data.optString("status")
        if (status in listOf("5", "expired")) throw IOException("二维码已过期，请重新获取")
        if (status in listOf("6", "cancelled", "rejected")) throw IOException("已取消扫码登录，请重新获取二维码")
        if (status == "4") {
            // 桌面版：用新 token 与新二维码替换当前会话；调用方需刷新显示。
            val newToken = data.optString("token")
            if (newToken.isBlank()) throw IOException("扫码服务要求刷新二维码但未返回新令牌")
            token = newToken
            val encoded = data.optString("qrcode").substringAfter("base64,")
            if (encoded.isBlank()) throw IOException("扫码服务要求刷新二维码但未返回新图片")
            latestQrImage = decode64(encoded)
            return PollState.REFRESH
        }
        if (status in listOf("2", "scanned")) return PollState.SCANNED
        if (status in listOf("3", "confirmed")) {
            val redirect = data.optString("redirect_url")
            dlog("confirmed redirect=$redirect cookies=${cookies.map { it.name }}")
            if (redirect.isNotBlank()) finishRedirect(redirect)
            dlog("after-redirect cookies=${cookies.map { it.name }} hasSession=${hasSession()}")
            return PollState.CONFIRMED
        }
        return PollState.WAITING
    }

    /** status=4 刷新后的最新二维码图片；未刷新时为 null。 */
    @Volatile private var latestQrImage: ByteArray? = null
    fun refreshedQr(): ByteArray? = latestQrImage

    /** Returns false while awaiting the user's scan/confirmation. */
    fun poll(): Boolean = when (pollState()) {
        PollState.CONFIRMED -> hasSession()
        else -> false
    }

    /**
     * Complete only the official site's confirmation redirect, preserving domain-scoped cookies.
     */
    private fun finishRedirect(value: String) {
        var url = BASE.toHttpUrl().resolve(value) ?: throw IOException("登录确认地址无效")
        repeat(5) {
            if (url.scheme != "https" || url.host != "hongguoduanju.com")
                throw IOException("登录确认跳转到不支持的站点")
            val next =
                execute(
                        Request.Builder()
                            .url(url)
                            .header("User-Agent", UA)
                            .header("Referer", "$BASE/")
                            .build()
                    )
                    .use { response ->
                        dlog("redirect hop ${url.host}${url.encodedPath} http=${response.code} loc=${response.header("Location")}")
                        if (response.isRedirect)
                            response.header("Location")?.let { url.resolve(it) }
                        else {
                            if (!response.isSuccessful)
                                throw IOException("登录确认失败（HTTP ${response.code}）")
                            null
                        }
                    }
            if (next == null) return
            url = next
        }
        throw IOException("登录确认跳转次数过多")
    }

    fun send(number: String): Sent {
        if (cookies.none { it.name == "passport_csrf_token" }) qr()
        mobile = if (number.startsWith("+")) number else "+86 $number"
        val data =
            checked(
                call(
                    "/passport/web/send_code/",
                    mapOf(
                        "mobile" to mix(mobile),
                        "type" to mix("24"),
                        "mix_mode" to "1",
                        "fixed_mix_mode" to "1",
                    ),
                )
            )
        sent = true
        return Sent(
            data.optString("mobile").ifBlank { "你的手机" },
            data.optInt("retry_time", 60),
        )
    }

    fun verify(code: String): AccountCredentials {
        check(sent) { "请先发送验证码" }
        checked(
            call(
                "/passport/web/sms_login/",
                mapOf(
                    "mobile" to mix(mobile),
                    "code" to mix(code),
                    "login_only" to "true",
                    "mix_mode" to "1",
                    "fixed_mix_mode" to "1",
                ),
            )
        )
        return credentials()
    }

    private fun hasSession() =
        cookies.any {
            it.name in listOf("sessionid", "sessionid_ss") &&
                it.matches(BASE.toHttpUrl()) &&
                it.expiresAt > System.currentTimeMillis()
        }

    fun credentials(): AccountCredentials {
        check(hasSession()) { "官网尚未下发登录态，请先在手机确认登录" }
        checked(call("/passport/account/info/v2/"))
        return AccountCredentials(
            cookie =
                cookies
                    .filter {
                        it.matches(BASE.toHttpUrl()) && it.expiresAt > System.currentTimeMillis()
                    }
                    .joinToString("; ") { "${it.name}=${it.value}" },
            xTtToken = xTtToken,
            firstBeat = true,
        )
    }

    /**
     * 扫码引导使用的 App scheme：红果 / 抖音（字节同一 passport 体系）。
     * 鸿蒙原生抖音沿用 iOS 侧 `aweme://webview/?url=`；Android 侧的 `snssdk1128://`
     * 在鸿蒙 6/7 上被识别为红果授权码，反而提示「请用红果 App 扫码」。
     */
    enum class QrApp(val deepLinkScheme: String) {
        HONGGUO("dragon8662"),
        DOUYIN("aweme"),
    }

    companion object {
        /**
         * Only wrap the official authorization URL belonging to this QR session.
         *
         * 二维码内容是字节 passport 的通用扫码页（服务端 JS 明确识别 aweme/trill/musical_ly
         * 抖音系 UA），红果与抖音共用 passport 账号体系；因此同一二维码可引导用任一侧扫码确认，
         * 确认后下发的 sessionid 即红果账号登录态。只更换 deeplink scheme，不触碰 token 与域名校验。
         */
        internal fun authorizationAppUrl(value: String, token: String, app: QrApp = QrApp.HONGGUO): String {
            val url = runCatching { value.toHttpUrl() }.getOrNull() ?: return ""
            if (value.length > 8192 || url.scheme != "https" || url.host != "reading.snssdk.com" ||
                url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.encodedPath != "/reading_offline/novelread/page/scan-code.html" ||
                token.isBlank() || url.queryParameter("token") != token) return ""
            return app.deepLinkScheme + "://webview/?url=" + java.net.URLEncoder.encode(url.toString(), "UTF-8")
        }

        const val BASE = "https://hongguoduanju.com"
        private const val UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

        internal fun mix(value: String) =
            value.toByteArray(Charsets.UTF_8).joinToString("") {
                ((it.toInt() and 255) xor 5).toString(16).padStart(2, '0')
            }
    }
}
