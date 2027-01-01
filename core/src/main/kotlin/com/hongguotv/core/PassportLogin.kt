// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/**
 * 平台拒绝或警告时的可读原因，界面直接显示 [message]。
 * - [retrySeconds] > 0：平台提示操作过于频繁（错误码 7），冷却结束前不应再发请求。
 * - [needsVerify]：平台要求滑块 / 安全验证（`verify_center_decision_conf` 等）。TV 没有触屏
 *   WebView，调用方应直接引导改用扫码登录，不得停在无法继续的流程里。
 */
class PassportFailure(
    message: String,
    val errorCode: Int? = null,
    val retrySeconds: Int = 0,
    val needsVerify: Boolean = false,
    /** 2046 二次验证中「发短信验证」挑战（见 [UpSmsChallenge]），其余安全验证为 null。 */
    val upSms: UpSmsChallenge? = null,
) : Exception(message)

/**
 * 2046 二次验证（MFA）里的「上行短信验证」挑战（`verify_way=mobile_up_sms_verify`）。
 *
 * 2027-01-02 实测 `sms_login` 2046 响应原文（`data.verify_ways` / `event_params` / `biz_params`）：
 * 服务端要求用绑定手机号 [mobile] 发送内容为 [smsContent] 的短信到 [channelMobile]
 * （示例：180******55 发送「YZ」到 9576611003）。用户发出后轮询
 * [PassportLogin.pollUpSmsVerify] 取 ticket，再带凭据重试 [PassportLogin.verifyWithTicket]。
 */
class UpSmsChallenge(
    val verifyScene: String,
    val verifyReason: String,
    val encryptUid: String,
    val mobile: String,
    val channelMobile: String,
    val smsContent: String,
    val mobileTicket: String,
    val smsCodeKey: String,
    val bizParams: Map<String, String>,
)

/** 字节 passport 请求的公共部分：host、XOR、Cookie 合并与签名发包。 */
internal object PassportWire {
    /**
     * 2027-01-02 鸿蒙版 7.4.9.32 抓包（HttpShark1-2 HAR，手机号登录全程无滑块）证实：
     * passport 全部端点（send_code/sms_login/beat/account_info/logout）走番茄自有域
     * `api5-normal-lq.fqnovel.com`，与 reading 业务接口同生态；旧口径 security.snssdk.com
     * 在同一设备画像下发码即触发 1105 滑块，换域后风控口径不同。
     */
    const val HOST = "https://api5-normal-lq.fqnovel.com"
    const val SDK_VERSION = "5051455"
    const val APP_SOURCE = "app"
    private val FORM = "application/x-www-form-urlencoded".toMediaType()

    /** `StringUtils.encryptWithXor`：UTF-8 逐字节 `^ 0x05`，小写十六进制（每字节两位）。 */
    fun xor(value: String): String =
        value.toByteArray(Charsets.UTF_8).joinToString("") {
            ((it.toInt() and 255) xor 5).toString(16).padStart(2, '0')
        }

    fun signedPost(
        http: OkHttpClient,
        path: String,
        query: Map<String, String>,
        fields: Map<String, String>,
        headers: Map<String, String>,
        device: Map<String, String> = VendorConstants.device,
    ): Response {
        val payload = Signer.encode(fields).toByteArray(Charsets.UTF_8)
        val signed = Signer(device = device).sign(HOST + path, query, payload)
        val builder = Request.Builder().url(signed.url).post(payload.toRequestBody(FORM))
        signed.headers.forEach { (k, v) -> builder.header(k, v) }
        builder.header("Content-Type", "application/x-www-form-urlencoded")
        builder.header("passport-sdk-version", SDK_VERSION)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return http.newCall(builder.build()).execute()
    }

    fun signedGet(
        http: OkHttpClient,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        device: Map<String, String> = VendorConstants.device,
    ): Response {
        val signed = Signer(device = device).sign(HOST + path, query, null)
        val builder = Request.Builder().url(signed.url).get()
        signed.headers.forEach { (k, v) -> builder.header(k, v) }
        builder.header("passport-sdk-version", SDK_VERSION)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return http.newCall(builder.build()).execute()
    }

    /** 把 `Set-Cookie` 行并入 name→value 表；空值视为服务端清除该 cookie。 */
    fun collect(setCookies: List<String>, target: MutableMap<String, String>) {
        for (line in setCookies) {
            val pair = line.substringBefore(';').trim()
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=', "").trim()
            if (name.isEmpty()) continue
            if (value.isEmpty()) target.remove(name) else target[name] = value
        }
    }

    /** 合并已有 Cookie 串与本次 `Set-Cookie`，返回新的 `name=value; ...` 串。 */
    fun mergeCookies(existing: String, setCookies: List<String>): String {
        val jar = linkedMapOf<String, String>()
        existing.split(';').forEach { part ->
            val kv = part.trim()
            if (kv.isEmpty()) return@forEach
            val name = kv.substringBefore('=').trim()
            val value = kv.substringAfter('=', "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) jar[name] = value
        }
        collect(setCookies, jar)
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}

/**
 * 手机号 + 验证码登录。契约以 2027-01-02 鸿蒙版 7.4.9.32 抓包成功样本为准
 * （全程无滑块；此前 APK 反编译口径在 TV 画像下发码即 1105）：
 * - host `api5-normal-lq.fqnovel.com`（与 reading 业务接口同生态）；
 * - 发码 `POST /passport/mobile/send_code/v1/`：body 仅 `mobile` / `type=24`（XOR）/
 *   `mix_mode=1` / `is6Digits=1`；
 * - 验码 `POST /passport/mobile/sms_login/`：body 仅 `mobile` / `code`（XOR）/ `mix_mode=1`；
 * - 公共参数带完整设备表放 query（device_id/iid 不过滤），`account_sdk_source=app` 在 query；
 * - 请求头 `passport-sdk-version`，带 `Cookie` 与 `x-tt-passport-csrf-token`（有则带）；
 * - 公共参数沿用 [VendorConstants.device] 与 [Signer]，不硬编码旧版本号；
 * - 不再有旧实现的多端点兜底：主端点失败即报错，按错误语义给出可重试或引导扫码的提示。
 *
 * 一个实例对应一次登录；调用方应在重新打开登录面板时复用 [RetryGate]，避免连续重试。
 */
class PassportLogin(
    private val http: OkHttpClient,
    private val retryGate: RetryGate = RetryGate(),
    /**
     * 登录请求使用的设备画像（query 公共参数与签名共用）。
     * 默认静态画像；2046 风控下应传 [loginDevice] 产出的注册身份（见 companion 注释）。
     */
    private val device: Map<String, String> = VendorConstants.device,
    /**
     * 注册接口（`/service/2/device_register/`）`Set-Cookie` 下发的身份 Cookie
     * （`install_id` / `ttreq` / `store-region`）。send 时随请求带上，让 passport
     * 看到的 Cookie 身份与 query 里的设备身份自洽（真机抓包两者就是一对）。
     */
    private val seedCookies: Map<String, String> = emptyMap(),
) {
    var deviceId = ""
        private set
    var installId = ""
        private set
    var mobile = ""
        private set

    /** 诊断日志钩子（与 [WebLogin.debugLog] 同型）：core 纯 JVM，不依赖 android.util.Log。 */
    var debugLog: ((String) -> Unit)? = null
    private var expired = false
    @Volatile private var xTtToken = ""
    private var multiSids = ""
    private var sessionSign = ""
    private var userId = 0L
    private var secUserId = ""
    private var sessionKey = ""
    private val cookies = linkedMapOf<String, String>()

    /** 当前会话 Cookie 串（调试与测试用；不包含验证码）。 */
    internal val cookieHeader: String
        get() = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /** 平台拒绝时的可读原因，界面直接显示 [PassportFailure.message]。 */
    class RetryGate(private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 }) {
        @Volatile private var until = 0L

        fun remainingSeconds(): Int =
            ((until - nowMillis()).coerceAtLeast(0).let { (it + 999) / 1000 })
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        internal fun reject(seconds: Int): Nothing {
            until = nowMillis() + seconds.coerceAtLeast(60).toLong() * 1000
            check()
            error("rate limit deadline must be in the future")
        }

        internal fun check() {
            val seconds = remainingSeconds()
            if (seconds > 0) throw PassportFailure(
                "平台提示操作过于频繁（错误码 7）。请至少等待 ${seconds} 秒后手动重试；倒计时不代表平台限制已解除。如仍失败，可稍后再试或改用扫码登录。",
                errorCode = 7,
                retrySeconds = seconds,
            )
        }
    }

    /** [maskedMobile] 是平台回显的打码号码（如 `138******00`），[retrySeconds] 以响应 `retry_time` 为准。 */
    data class Sent(val maskedMobile: String, val retrySeconds: Int)

    private class Reply(val message: String, val data: JSONObject, val headers: okhttp3.Headers)

    fun send(mobile: String): Sent {
        retryGate.check()
        deviceId = device.getValue("device_id")
        installId = device.getValue("iid")
        cookies.clear()
        cookies.putAll(seedCookies)
        xTtToken = ""
        multiSids = ""
        sessionSign = ""
        userId = 0L
        secUserId = ""
        sessionKey = ""
        expired = false
        this.mobile = mobile
        val data =
            checked(
                post(
                    "/passport/mobile/send_code/v1/",
                    linkedMapOf(
                        "mobile" to PassportWire.xor(mobile),
                        "type" to PassportWire.xor(LOGIN_CODE_TYPE),
                        "mix_mode" to "1",
                        "is6Digits" to "1",
                    ),
                )
            )
        return Sent(
            data.optString("mobile").ifBlank { mobile },
            data.optInt("retry_time", 60).coerceIn(1, 300),
        )
    }

    fun verify(code: String): AccountCredentials {
        retryGate.check()
        if (expired) throw PassportFailure("本次登录会话已失效，请重新获取验证码", 1)
        check(mobile.isNotEmpty()) { "请先获取验证码" }
        val reply =
            post(
                "/passport/mobile/sms_login/",
                linkedMapOf(
                    "mobile" to PassportWire.xor(mobile),
                    "code" to PassportWire.xor(code),
                    "mix_mode" to "1",
                ),
            )
        return finishVerify(reply)
    }

    /**
     * 2046 二次验证轮询（对齐官方二次验证页 passport-second-verification.html 的
     * `POST /passport/upsms/verify/`）：用户用绑定手机号发出 [UpSmsChallenge] 指定的上行短信后，
     * 服务端查到该短信即返回 `data.ticket`。尚未查到返回 null，调用方按自己的节奏继续轮询。
     */
    fun pollUpSmsVerify(challenge: UpSmsChallenge): String? {
        val fields =
            linkedMapOf(
                "encrypt_uid" to challenge.encryptUid,
                "verify_ticket" to "",
                "verify_scene" to challenge.verifyScene,
                "std_verify_scene" to challenge.verifyScene,
                "verify_reason" to challenge.verifyReason,
                "verify_way" to UP_SMS_WAY,
                "std_verify_way" to UP_SMS_WAY,
                "new_authn_sdk_version" to "1.1.0",
            )
        val reply = post("/passport/upsms/verify/", fields)
        if (reply.message != "success") return null
        return reply.data.optString("ticket").takeIf { it.isNotBlank() }
    }

    /**
     * 二次验证通过后重试 `sms_login`。字段以官方 SDK 桥接为准（TwiceVerifyManager `mk1.c`
     * + `w.a`）：把 2046 的 `biz_params`（`passport_mfa_retry_tag` / `sms_code_key`）与页面
     * `extraBizParams`（`mobile_ticket` / `std_verify_way`，见官方二验页 successCallback）合并进
     * 原始 sms_login body（`mobile`/`code` XOR、`mix_mode=1`）后原样重发。
     * - `mix_mode=1` 时 `sms_code_key` 与 `mobile`/`code` 一样必须 XOR（`mk1.c` 显式再 XOR 一次）；
     * - 桥接层不使用 verifyTicket（`mk1.g.a` 的第 1、2 参未落入重试参数），重试 body 不带
     *   `verify_ticket` / `verify_way` / `encrypt_uid` / `verify_scene` / `verify_reason`。
     *   [ticket] 仅为调用对称保留，不提交。
     */
    @Suppress("UNUSED_PARAMETER")
    fun verifyWithTicket(code: String, challenge: UpSmsChallenge, ticket: String): AccountCredentials {
        retryGate.check()
        if (expired) throw PassportFailure("本次登录会话已失效，请重新获取验证码", 1)
        check(mobile.isNotEmpty()) { "请先获取验证码" }
        val fields =
            linkedMapOf(
                "mobile" to PassportWire.xor(mobile),
                "code" to PassportWire.xor(code),
                "mix_mode" to "1",
            )
        challenge.bizParams.forEach { (key, value) ->
            if (key.isBlank() || value.isBlank() || key == "sms_code_key") return@forEach
            fields[key] = value
        }
        val smsCodeKey = challenge.smsCodeKey.ifBlank { challenge.bizParams["sms_code_key"].orEmpty() }
        if (smsCodeKey.isNotBlank()) fields["sms_code_key"] = PassportWire.xor(smsCodeKey)
        if (challenge.mobileTicket.isNotBlank()) fields["mobile_ticket"] = challenge.mobileTicket
        fields["std_verify_way"] = UP_SMS_WAY
        return finishVerify(post("/passport/mobile/sms_login/", fields))
    }

    private fun finishVerify(reply: Reply): AccountCredentials {
        if (reply.message != "success") {
            // 1203 = 错误次数过多或验证码过期：本次会话作废，继续提交只会更糟。
            if (reply.data.optInt("error_code", 0) == 1203) {
                expired = true
                cookies.clear()
                xTtToken = ""
                multiSids = ""
                sessionSign = ""
            }
            checked(reply)
        }
        // 官方 SDK（hx7/h0.java + me8/d.a()）：sms_login 的 `data` 按账号资料解析，
        // `user_id` 缺失时按失败 1013 处理（"success but without user_id"），不能当作登录成功。
        val user = reply.data.optLong("user_id", 0L)
        if (user <= 0L)
            throw PassportFailure("登录没有成功：平台返回缺少账号标识（user_id），请重试或改用扫码登录", 1013)
        // 官方 SDK（impl/x.java）：只要 `Set-Cookie` 含 sessionid（sessionid/sessionid_ss）即视为会话落地。
        if (!hasSessionCookie())
            throw PassportFailure("登录没有成功，平台没有下发登录态（错误码 0）")
        userId = user
        secUserId = reply.data.optString("sec_user_id")
        sessionKey = reply.data.optString("session_key")
        return credentials()
    }

    private fun hasSessionCookie() = "sessionid" in cookies || "sessionid_ss" in cookies

    /** 用登录会话组装业务层凭据：完整 Cookie 串 + 本设备 device_id/iid + passport 会话信息。 */
    fun credentials(): AccountCredentials {
        check(cookieHeader.isNotEmpty()) { "请先完成登录" }
        return AccountCredentials(
            cookie = cookieHeader,
            deviceId = deviceId.ifEmpty { device.getValue("device_id") },
            installId = installId.ifEmpty { device.getValue("iid") },
            device =
                mapOf("device_id" to deviceId, "iid" to installId) +
                    device["klink_egdi"]?.takeIf { it.isNotBlank() }
                        ?.let { mapOf("klink_egdi" to it) }
                        .orEmpty(),
            xTtToken = xTtToken,
            firstBeat = true,
            userId = userId,
            secUserId = secUserId,
            sessionKey = sessionKey,
            multiSids = multiSids,
            sessionSign = sessionSign,
        )
    }

    private fun post(path: String, fields: Map<String, String>): Reply {
        // HAR 实抓（鸿蒙 7.4.9.32 成功样本）：passport 请求的公共参数带完整设备表放在
        // query（device_id/iid 在 query 里，设备识别同时靠 query 与 Cookie）；body 只放
        // 业务字段；`account_sdk_source=app` 在 query 不在 body。设备画像用构造时传入的
        // [device]（注册身份），不是静态画像。
        val query = device + mapOf("account_sdk_source" to PassportWire.APP_SOURCE)
        val body = LinkedHashMap(fields)
        val headers = linkedMapOf("Accept" to "application/json")
        if (cookies.isNotEmpty()) headers["Cookie"] = cookieHeader
        (cookies["passport_csrf_token"] ?: cookies["passport_csrf_token_default"])
            ?.takeIf { it.isNotEmpty() }
            ?.let { headers["x-tt-passport-csrf-token"] = it }
        return PassportWire.signedPost(http, path, query, body, headers, device).use { response ->
            PassportWire.collect(response.headers("Set-Cookie"), cookies)
            response.header("x-tt-token")?.takeIf { it.isNotBlank() }?.let { xTtToken = it }
            response.header("x-tt-multi-sids")?.takeIf { it.isNotBlank() }?.let { multiSids = it }
            response.header("x-tt-session-sign")?.takeIf { it.isNotBlank() }?.let { sessionSign = it }
            val text = response.body?.string().orEmpty()
            // 诊断：2046/1105 等风控响应的关键在 data 里的 verify_center_decision_conf 等
            // 字段，TV 侧必须留档；body 不含验证码与完整手机号，可直接落日志。
            debugLog?.invoke("$path http=${response.code} body=${text.take(2000)}")
            val raw =
                runCatching { JSONObject(text) }.getOrElse {
                    throw PassportFailure(
                        if (response.isSuccessful) "登录服务返回格式异常（HTTP ${response.code}）"
                        else "登录服务请求失败（HTTP ${response.code}）",
                        errorCode = response.code,
                    )
                }
            Reply(raw.optString("message"), raw.optJSONObject("data") ?: JSONObject(), response.headers)
        }
    }

    private fun checked(reply: Reply): JSONObject {
        if (reply.message == "success") return reply.data
        val data = reply.data
        val code = data.optInt("error_code", 0)
        if (code == 7) {
            cookies.clear()
            xTtToken = ""
            retryGate.reject(data.optInt("retry_time", 60))
        }
        // 1066「长时间未操作，验证已过期」：2046 二次验证会话已作废（实测：拿到 ticket
        // 后重试 sms_login 约 48 秒才回 1066，继续拿同一会话重试只会持续失败），
        // 本次登录会话作废，必须重新获取验证码。
        if (code == 1066) {
            expired = true
            cookies.clear()
            xTtToken = ""
            multiSids = ""
            sessionSign = ""
        }
        val upSms = if (code == 2046) parseUpSmsChallenge(data) else null
        val needsVerify =
            upSms != null ||
                code == 2046 ||
                data.has("verify_center_decision_conf") ||
                data.has("shark_ticket") ||
                data.optString("captcha").isNotBlank()
        val description = data.optString("description").trim().ifBlank { data.optString("message").trim() }
        val message =
            when {
                code == 1066 ->
                    "红果二次验证超时已过期：长时间未操作，验证已过期（错误码 1066）。请重新获取验证码后再试。"
                upSms != null -> "红果要求先完成安全验证（发送短信验证）。" + description.ifBlank { "登录失败" } + "（错误码 $code）"
                needsVerify ->
                    "红果要求先完成安全验证（滑块/二次验证），电视上无法完成，请改用扫码登录。" +
                        description.ifBlank { "登录失败" } + "（错误码 $code）"
                else -> description.ifBlank { "登录失败" } + "（错误码 $code）"
            }
        throw PassportFailure(
            message,
            errorCode = code.takeIf { it != 0 },
            retrySeconds = if (code == 7) data.optInt("retry_time", 60).coerceAtLeast(60) else 0,
            needsVerify = needsVerify,
            upSms = upSms,
        )
    }

    /**
     * 从 2046 的 `data` 里解析上行短信验证挑战：读 `verify_ways[]` 中
     * `verify_way == mobile_up_sms_verify` 的条目（mobile / channel_mobile / sms_content），
     * 以及 `event_params`（verify_scene / verify_reason）、`encrypt_uid`、`biz_params`、
     * `mobile_ticket` / `sms_code_key`。没有该验证方式返回 null（按普通 needsVerify 处理）。
     */
    private fun parseUpSmsChallenge(data: JSONObject): UpSmsChallenge? {
        val ways = data.optJSONArray("verify_ways") ?: return null
        val event = data.optJSONObject("event_params") ?: JSONObject()
        val biz = data.optJSONObject("biz_params") ?: JSONObject()
        val bizMap = linkedMapOf<String, String>()
        biz.keys().forEach { key ->
            val value = biz.optString(key)
            if (key.isNotBlank() && value.isNotBlank()) bizMap[key] = value
        }
        for (i in 0 until ways.length()) {
            val way = ways.optJSONObject(i) ?: continue
            if (way.optString("verify_way") != UP_SMS_WAY) continue
            val mobile = way.optString("mobile")
            val channel = way.optString("channel_mobile")
            val content = way.optString("sms_content")
            if (mobile.isBlank() || channel.isBlank() || content.isBlank()) continue
            return UpSmsChallenge(
                verifyScene = event.optString("verify_scene").ifBlank { "sms_login" },
                verifyReason = event.optString("verify_reason"),
                encryptUid = data.optString("encrypt_uid"),
                mobile = mobile,
                channelMobile = channel,
                smsContent = content,
                mobileTicket = data.optString("mobile_ticket"),
                smsCodeKey = data.optString("sms_code_key"),
                bizParams = bizMap,
            )
        }
        return null
    }

    companion object {
        /**
         * 发码场景：HAR 实抓（鸿蒙 7.4.9.32 成功样本，无滑块）为 `type=24`
         * （XOR 编码 `3731`）；此前按 APK 反编译取的 34 是抖音侧场景。body 只有
         * `mobile/type/mix_mode/is6Digits`，无 `unbind_exist` / `auto_read`。
         */
        const val LOGIN_CODE_TYPE = "24"

        /** 2046 二次验证里「绑定手机号发短信」的验证方式（verify_ways[].verify_way）。 */
        const val UP_SMS_WAY = "mobile_up_sms_verify"

        /**
         * 登录设备身份（2046 风控缓解）。
         *
         * 2027-01-02 实测：发码走通后 `sms_login` 回 2046「为保证账号安全，暂不支持此操作」
         * 并附安全验证配置。鸿蒙真机抓包全程无验证，其与 TV 最大的剩余差异是设备信任度：
         * TV 此前用静态画像里的 device_id（来源是公开仓库的抓包值），在服务端视角早被
         * 无数客户端复用，属于「未注册 + 高风险」设备。登录前先走 `/service/2/device_register/`
         * 匿名注册（无需账号、无需短信），用平台下发的新 device_id/iid/klink_egdi 全程
         * 签名与组 query，注册 Cookie 一并带上。
         *
         * [registered] 为 null（注册接口失败）时回退静态画像，不让登录被注册接口阻断。
         */
        fun loginDevice(registered: DeviceRegister.Registered?): Map<String, String> {
            if (registered == null) return VendorConstants.device
            return VendorConstants.device +
                linkedMapOf(
                    "device_id" to registered.deviceId,
                    "iid" to registered.installId,
                ) +
                registered.klinkEgdi.takeIf { it.isNotBlank() }
                    ?.let { mapOf("klink_egdi" to it) }
                    .orEmpty()
        }

        /**
         * 区号 + 本地号码 → 平台认的手机号；不合格时抛 [IllegalArgumentException]，[Throwable.message] 可直接显示。
         * * 大陆（86）：1 开头 11 位，原样发（实测可用）；
         * * 境外：`+区号 号码`（区号后一个空格，去掉本地开头的 0），passport 的惯用写法； 长度按 E.164——区号 1–3 位，区号 + 号码合计不超过 15
         *   位，号码至少 4 位。
         *
         * 号码里的空格、横线等非数字字符一律忽略。
         */
        fun format(countryCode: String, number: String): String {
            val cc = countryCode.filter(Char::isDigit)
            val digits = number.filter(Char::isDigit).removePrefix("0")
            if (cc == "86") {
                require(digits.matches(Regex("1\\d{10}"))) { "大陆手机号是 1 开头的 11 位数字" }
                return digits
            }
            require(cc.matches(Regex("[1-9]\\d{0,2}"))) { "区号是 1–3 位数字" }
            require(digits.length >= 4 && cc.length + digits.length <= 15) { "号码长度不对：区号加号码最多 15 位" }
            return "+$cc $digits"
        }

        /** 一整串的写法：`13800138000`（大陆），或 `+区号-号码` / `+区号 号码`（如 `+886-0912345678`）。 */
        fun parse(raw: String): String {
            val text = raw.trim()
            if (!text.startsWith("+")) return format("86", text)
            val cc = text.drop(1).takeWhile(Char::isDigit)
            val rest = text.drop(1 + cc.length)
            require(rest.firstOrNull() == '-' || rest.firstOrNull() == ' ') {
                "境外号码写成 +区号 号码，如 +886 0912345678"
            }
            return format(cc, rest)
        }
    }
}

/**
 * passport 会话维护（P0-A §1.4/§2.1）：心跳、账号信息、登出。
 * - 心跳 `GET /passport/token/beat/v2/?scene=boot|polling&first_beat=true|false`：登录后立即
 *   `scene=boot, first_beat=true`，之后每 60 秒 `scene=polling, first_beat=false`；
 * - 账号信息 `GET /passport/account/info/v2/?scene=boot`；
 * - 登出 `POST /passport/user/logout/`，参数 `logout_from`。
 * 三者都带登录会话的 Cookie 与 `x-tt-token`，签名与验证码登录同一套公共参数。
 */
object PassportSession {
    fun beat(http: OkHttpClient, credentials: AccountCredentials): AccountCredentials {
        val first = credentials.firstBeat
        val query =
            mapOf(
                "scene" to if (first) "boot" else "polling",
                "first_beat" to first.toString(),
            )
        return request(http, credentials, "GET", "/passport/token/beat/v2/", query, null).use { r ->
            val text = r.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            val code = json?.optJSONObject("data")?.optInt("error_code", 0) ?: 0
            if (!r.isSuccessful || json?.optString("message") == "error" || code != 0)
                throw PassportFailure("会话心跳失败（HTTP ${r.code}）")
            val cookie =
                PassportWire.mergeCookies(credentials.cookie, r.headers("Set-Cookie"))
                    .ifEmpty { credentials.cookie }
            val token =
                r.header("x-tt-token")?.takeIf { it.isNotBlank() } ?: credentials.xTtToken
            val multiSids =
                r.header("x-tt-multi-sids")?.takeIf { it.isNotBlank() } ?: credentials.multiSids
            val sessionSign =
                r.header("x-tt-session-sign")?.takeIf { it.isNotBlank() } ?: credentials.sessionSign
            credentials.copy(
                cookie = cookie,
                xTtToken = token,
                firstBeat = false,
                multiSids = multiSids,
                sessionSign = sessionSign,
            )
        }
    }

    /** 读取 passport 账号信息（`data`）；响应不是 success 时返回 null。 */
    fun accountInfo(http: OkHttpClient, credentials: AccountCredentials): JSONObject? {
        val query = mapOf("scene" to "boot")
        return request(http, credentials, "GET", "/passport/account/info/v2/", query, null).use { r ->
            if (!r.isSuccessful) throw PassportFailure("账号信息读取失败（HTTP ${r.code}）")
            val json = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
            if (json?.optString("message") != "success") null else json.optJSONObject("data")
        }
    }

    /** 通知平台登出；网络失败不抛出，本地清理由调用方无条件执行。 */
    fun logout(http: OkHttpClient, credentials: AccountCredentials, reason: String = "user_logout"): Boolean =
        runCatching {
                request(
                        http,
                        credentials,
                        "POST",
                        "/passport/user/logout/",
                        emptyMap(),
                        mapOf("logout_from" to reason),
                    )
                    .use { it.isSuccessful }
            }
            .getOrDefault(false)

    private fun request(
        http: OkHttpClient,
        credentials: AccountCredentials,
        method: String,
        path: String,
        query: Map<String, String>,
        fields: Map<String, String>?,
    ): Response {
        val device =
            VendorConstants.device.toMutableMap().apply {
                credentials.deviceId.takeIf { it.isNotBlank() }?.let { put("device_id", it) }
                credentials.installId.takeIf { it.isNotBlank() }?.let { put("iid", it) }
                putAll(credentials.device)
            }
        val headers = linkedMapOf("Accept" to "application/json")
        if (credentials.cookie.isNotBlank()) headers["Cookie"] = credentials.cookie
        if (credentials.xTtToken.isNotBlank()) headers["x-tt-token"] = credentials.xTtToken
        val signer = Signer(device = device)
        val payload = fields?.let { Signer.encode(it).toByteArray(Charsets.UTF_8) }
        // HAR 成功样本：GET/POST 的 query 都带完整设备表（device_id/iid 不过滤）。
        val values = device + query
        val signed = signer.sign(PassportWire.HOST + path, values, payload)
        val builder = Request.Builder().url(signed.url)
        if (payload != null) {
            builder.post(payload.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        } else builder.get()
        signed.headers.forEach { (k, v) -> builder.header(k, v) }
        if (payload != null) builder.header("Content-Type", "application/x-www-form-urlencoded")
        builder.header("passport-sdk-version", PassportWire.SDK_VERSION)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return http.newCall(builder.build()).execute()
    }
}
