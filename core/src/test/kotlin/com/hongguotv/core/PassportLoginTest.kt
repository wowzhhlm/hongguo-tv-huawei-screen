// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.net.URLDecoder
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 手机号 + 验证码登录（对齐 7.5.2.32 字节账号 SDK：/passport/mobile/send_code/v1/、
 * /passport/mobile/sms_login/）与会话维护（/passport/token/beat/v2/、/passport/user/logout/）。
 * 用例只验证请求构造、XOR、响应解析与错误分类；真实验证码与 sessionid 需实机验收。
 */
class PassportLoginTest {

    private data class Fixture(
        val code: Int = 200,
        val body: String,
        val headers: List<Pair<String, String>> = emptyList(),
    )

    private fun form(body: RequestBody?): Map<String, String> {
        val buffer = Buffer()
        body?.writeTo(buffer)
        val text = buffer.readUtf8()
        if (text.isEmpty()) return emptyMap()
        return text.split('&').filter { it.isNotEmpty() }.associate {
            val rawKey = it.substringBefore('=')
            val rawValue = it.substringAfter('=', "")
            URLDecoder.decode(rawKey, "UTF-8") to URLDecoder.decode(rawValue, "UTF-8")
        }
    }

    private fun client(respond: (Request, Map<String, String>) -> Fixture): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val fixture = respond(request, form(request.body))
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(fixture.code)
                    .message("fixture")
                    .apply { fixture.headers.forEach { (k, v) -> addHeader(k, v) } }
                    .body(fixture.body.toResponseBody())
                    .build()
            }
            .build()

    private val sentOk =
        Fixture(
            body =
                """{"message":"success","data":{"mobile":"138******00","retry_time":60,"mobile_ticket":"tk"}}"""
        )

    /** 对齐官方 SDK：`message=success` 的 `data` 按账号资料解析，含 `user_id` 等字段（me8.d.a()）。 */
    private val verifiedData =
        """{"user_id":123456789,"sec_user_id":"MS4wSEC","session_key":"sk-1","new_user":0,"mobile":"138******00"}"""

    private fun successWithSession(
        setCookies: List<String> = listOf("sessionid=abc; Path=/"),
        token: String? = "xtt-1",
    ) =
        Fixture(
            body = """{"message":"success","data":$verifiedData}""",
            headers =
                setCookies.map { "Set-Cookie" to it } +
                    listOfNotNull(
                        token?.let { "x-tt-token" to it },
                        "x-tt-multi-sids" to "ms-1",
                        "x-tt-session-sign" to "ss-1",
                    ),
        )

    @Test
    fun xorMatchesStringUtilsEncryptWithXorVector() {
        // UTF-8 字节 ^ 0x05 后转小写十六进制，每字节两位。
        assertEquals("34363d353534363d353535", PassportWire.xor("13800138000"))
        assertEquals("3631", PassportWire.xor("34"))
        // HAR 成功样本：发码 type=24 → 3731。
        assertEquals("3731", PassportWire.xor("24"))
        assertEquals("35", PassportWire.xor("0"))
        assertEquals("", PassportWire.xor(""))
    }

    @Test
    fun sendPostsXorFieldsToAppEndpointWithPassportHeaders() {
        var captured: Request? = null
        var fields: Map<String, String> = emptyMap()
        val login =
            PassportLogin(
                client { request, body ->
                    captured = request
                    fields = body
                    sentOk
                }
            )
        val sent = login.send("13800138000")
        assertEquals("138******00", sent.maskedMobile)
        assertEquals(60, sent.retrySeconds)
        val request = checkNotNull(captured)
        // HAR 实抓（鸿蒙 7.4.9.32 成功样本）：passport 走番茄自有域，与 /reading/* 同生态。
        assertEquals("api5-normal-lq.fqnovel.com", request.url.host)
        assertEquals("https", request.url.scheme)
        assertEquals("/passport/mobile/send_code/v1/", request.url.encodedPath)
        assertEquals("POST", request.method)
        // 公共参数带完整设备表放 query（device_id/iid 不过滤）；account_sdk_source 也在 query。
        assertEquals(VendorConstants.device.getValue("device_id"), request.url.queryParameter("device_id"))
        assertEquals(VendorConstants.device.getValue("iid"), request.url.queryParameter("iid"))
        assertEquals("8662", request.url.queryParameter("aid"))
        assertEquals("app", request.url.queryParameter("account_sdk_source"))
        assertEquals("5051455", request.header("passport-sdk-version"))
        assertTrue(request.header("Content-Type").orEmpty().startsWith("application/x-www-form-urlencoded"))
        assertEquals(PassportWire.xor("13800138000"), fields["mobile"])
        assertEquals("3731", fields["type"])
        assertEquals("1", fields["mix_mode"])
        assertEquals("1", fields["is6Digits"])
        assertNull(fields["unbind_exist"])
        assertNull(fields["auto_read"])
        assertNull(fields["account_sdk_source"])
    }

    @Test
    fun sendReportsVerifyCenterAsNeedsVerifyAndPointsToQrLogin() {
        val login =
            PassportLogin(
                client { _, _ ->
                    Fixture(
                        body =
                            """{"message":"error","data":{"error_code":1109,"description":"请完成验证","verify_center_decision_conf":"{}"}}"""
                    )
                }
            )
        try {
            login.send("13800138000")
            fail("expected needsVerify")
        } catch (failure: PassportFailure) {
            assertTrue(failure.needsVerify)
            assertTrue(failure.message.orEmpty().contains("扫码登录"))
            assertEquals(1109, failure.errorCode)
        }
    }

    @Test
    fun sendPreservesRateLimitAndStopsImmediateRetry() {
        var calls = 0
        val login =
            PassportLogin(
                client { _, _ ->
                    calls++
                    Fixture(
                        body =
                            """{"message":"error","data":{"error_code":7,"description":"操作过于频繁，请稍后再试","retry_time":120}}"""
                    )
                }
            )
        repeat(2) {
            try {
                login.send("13800138000")
                fail("expected rate limit")
            } catch (failure: PassportFailure) {
                assertEquals(7, failure.errorCode)
                assertEquals(120, failure.retrySeconds)
            }
        }
        assertEquals("a retry during cooldown must not contact passport", 1, calls)
    }

    @Test
    fun cooldownSurvivesNewLoginInstanceAndExpiresWithoutAutomaticRequests() {
        var now = 1000L
        val gate = PassportLogin.RetryGate { now }
        var calls = 0
        val http =
            client { _, _ ->
                calls++
                Fixture(body = """{"message":"error","data":{"error_code":7,"retry_time":120}}""")
            }
        fun rejected(login: PassportLogin): PassportFailure {
            try {
                login.send("13800138000")
                fail("expected rejection")
            } catch (failure: PassportFailure) {
                return failure
            }
            error("unreachable")
        }
        assertEquals(120, rejected(PassportLogin(http, gate)).retrySeconds)
        now += 119_001
        assertEquals(1, rejected(PassportLogin(http, gate)).retrySeconds)
        assertEquals(1, calls)
        now += 999
        assertEquals(0, gate.remainingSeconds())
        assertEquals(1, calls)
        rejected(PassportLogin(http, gate))
        assertEquals(2, calls)
    }

    @Test
    fun verifyPostsXorCodeAndReusesCsrfCookie() {
        val requests = mutableListOf<Request>()
        val fields = mutableListOf<Map<String, String>>()
        val login =
            PassportLogin(
                client { request, body ->
                    requests += request
                    fields += body
                    if (request.url.encodedPath.contains("/send_code/"))
                        Fixture(
                            body = """{"message":"success","data":{"mobile":"138******00","retry_time":60}}""",
                            headers = listOf("Set-Cookie" to "passport_csrf_token=csrf1; Path=/; Domain=.snssdk.com"),
                        )
                    else successWithSession()
                }
            )
        login.send("13800138000")
        val credentials = login.verify("123456")
        assertEquals(2, requests.size)
        val second = requests[1]
        assertEquals("/passport/mobile/sms_login/", second.url.encodedPath)
        assertEquals("5051455", second.header("passport-sdk-version"))
        assertEquals("csrf1", second.header("x-tt-passport-csrf-token"))
        assertTrue(second.header("Cookie").orEmpty().contains("passport_csrf_token=csrf1"))
        assertEquals(PassportWire.xor("13800138000"), fields[1]["mobile"])
        assertEquals(PassportWire.xor("123456"), fields[1]["code"])
        assertEquals("1", fields[1]["mix_mode"])
        assertEquals("app", second.url.queryParameter("account_sdk_source"))
        assertNull(fields[1]["account_sdk_source"])
        assertTrue(credentials.cookie.contains("sessionid=abc"))
        assertEquals(VendorConstants.device.getValue("device_id"), credentials.deviceId)
        assertEquals(VendorConstants.device.getValue("iid"), credentials.installId)
        assertEquals("xtt-1", credentials.xTtToken)
        assertTrue(credentials.firstBeat)
        // 成功响应解析补齐（对齐官方 SDK）：账号标识、会话密钥与 passport 会话头。
        assertEquals(123456789L, credentials.userId)
        assertEquals("MS4wSEC", credentials.secUserId)
        assertEquals("sk-1", credentials.sessionKey)
        assertEquals("ms-1", credentials.multiSids)
        assertEquals("ss-1", credentials.sessionSign)
    }

    @Test
    fun verifySuccessWithoutUserIdIsRejectedLikeOfficialSdk() {
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else
                        Fixture(
                            body = """{"message":"success","data":{}}""",
                            headers = listOf("Set-Cookie" to "sessionid=abc; Path=/"),
                        )
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected missing user_id rejection")
        } catch (failure: PassportFailure) {
            assertEquals(1013, failure.errorCode)
            assertFalse(failure.needsVerify)
            assertTrue(failure.message.orEmpty().contains("user_id"))
        }
    }

    @Test
    fun verifiedCredentialsSurviveJsonRoundTrip() {
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk else successWithSession()
                }
            )
        login.send("13800138000")
        val credentials = login.verify("123456")
        val restored = AccountCredentials.fromJson(credentials.toJson())
        assertEquals(credentials, restored)
        // 旧版本落盘的凭据（无新字段）仍可读取，新字段取默认值。
        val legacy =
            AccountCredentials.fromJson(
                """{"cookie":"sessionid=old","deviceId":"d","installId":"i","device":{},"xTtToken":"t","firstBeat":false}"""
            )
        assertEquals(0L, legacy.userId)
        assertEquals("", legacy.secUserId)
        assertEquals("", legacy.sessionKey)
        assertEquals("", legacy.multiSids)
        assertEquals("", legacy.sessionSign)
        assertFalse(legacy.firstBeat)
    }

    @Test
    fun verifyWithoutSessionCookieFails() {
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else
                        Fixture(
                            body = """{"message":"success","data":$verifiedData}"""
                        )
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected missing session")
        } catch (failure: PassportFailure) {
            assertTrue(failure.message.orEmpty().contains("登录态"))
        }
    }

    /** 验证码错误直接报错，不再像旧实现那样轮询五个端点兜底。 */
    @Test
    fun wrongCodeStopsWithSingleRequest() {
        var verifyCalls = 0
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else {
                        verifyCalls++
                        Fixture(
                            body = """{"message":"error","data":{"error_code":1102,"description":"验证码错误"}}"""
                        )
                    }
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected rejected code")
        } catch (failure: PassportFailure) {
            assertEquals(1102, failure.errorCode)
            assertFalse(failure.needsVerify)
            assertEquals(0, failure.retrySeconds)
            assertTrue(failure.message.orEmpty().contains("验证码错误"))
        }
        assertEquals(1, verifyCalls)
    }

    /** 1203 = 错误次数过多或验证码过期：本次会话作废，再提交不再打网络。 */
    @Test
    fun tooManyAttemptsExpiresTheSession() {
        var calls = 0
        val login =
            PassportLogin(
                client { request, _ ->
                    calls++
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else
                        Fixture(
                            body =
                                """{"message":"error","data":{"error_code":1203,"description":"错误次数过多或验证码过期，请稍后重试"}}"""
                        )
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected exhausted session")
        } catch (failure: PassportFailure) {
            assertEquals(1203, failure.errorCode)
            assertTrue(failure.message.orEmpty().contains("错误次数过多"))
        }
        val afterFailure = calls
        try {
            login.verify("123456")
            fail("expected expired session")
        } catch (failure: PassportFailure) {
            assertTrue(failure.message.orEmpty().contains("已失效"))
        }
        assertEquals("expired session must not contact passport again", afterFailure, calls)
    }

    @Test
    fun formatAcceptsMainlandAndOverseasNumbers() {
        assertEquals("13800138000", PassportLogin.format("86", "138 0013 8000"))
        assertEquals("+886 912345678", PassportLogin.format("886", "0912345678"))
        assertEquals("13800138000", PassportLogin.parse("13800138000"))
        assertEquals("+886 912345678", PassportLogin.parse("+886 0912345678"))
        try {
            PassportLogin.format("86", "12345")
            fail("expected invalid mainland number")
        } catch (problem: IllegalArgumentException) {
            assertTrue(problem.message.orEmpty().contains("11 位"))
        }
    }

    @Test
    fun beatStartsWithBootFirstBeatThenPollsEveryPeriod() {
        val requests = mutableListOf<Request>()
        val http =
            client { request, _ ->
                requests += request
                if (requests.size == 1)
                    Fixture(
                        body = """{"message":"success","data":{}}""",
                        headers =
                            listOf(
                                "Set-Cookie" to "sessionid=abc2; Path=/",
                                "x-tt-token" to "xtt-2",
                                "x-tt-multi-sids" to "ms-2",
                                "x-tt-session-sign" to "ss-2",
                            ),
                    )
                else Fixture(body = """{"message":"success","data":{}}""")
            }
        val initial =
            AccountCredentials(
                cookie = "sessionid=abc",
                deviceId = VendorConstants.device.getValue("device_id"),
                installId = VendorConstants.device.getValue("iid"),
                xTtToken = "xtt-1",
            )
        val next = PassportSession.beat(http, initial)
        val first = requests[0]
        assertEquals("api5-normal-lq.fqnovel.com", first.url.host)
        assertEquals("/passport/token/beat/v2/", first.url.encodedPath)
        assertEquals("GET", first.method)
        assertEquals("boot", first.url.queryParameter("scene"))
        assertEquals("true", first.url.queryParameter("first_beat"))
        assertTrue(first.header("Cookie").orEmpty().contains("sessionid=abc"))
        assertEquals("xtt-1", first.header("x-tt-token"))
        assertEquals("5051455", first.header("passport-sdk-version"))
        assertFalse(next.firstBeat)
        assertEquals("xtt-2", next.xTtToken)
        assertEquals("ms-2", next.multiSids)
        assertEquals("ss-2", next.sessionSign)
        assertTrue(next.cookie.contains("sessionid=abc2"))
        assertTrue(next.cookie.contains("sessionid=abc"))
        PassportSession.beat(http, next)
        val second = requests[1]
        assertEquals("polling", second.url.queryParameter("scene"))
        assertEquals("false", second.url.queryParameter("first_beat"))
    }

    @Test
    fun logoutPostsLogoutFromWithSessionCookies() {
        var request: Request? = null
        var fields: Map<String, String> = emptyMap()
        val http =
            client { r, body ->
                request = r
                fields = body
                Fixture(body = """{"message":"success","data":{}}""")
            }
        val credentials =
            AccountCredentials(
                cookie = "sessionid=abc",
                deviceId = VendorConstants.device.getValue("device_id"),
                installId = VendorConstants.device.getValue("iid"),
            )
        assertTrue(PassportSession.logout(http, credentials, "user_logout"))
        val sent = checkNotNull(request)
        assertEquals("/passport/user/logout/", sent.url.encodedPath)
        assertEquals("POST", sent.method)
        assertEquals("user_logout", fields["logout_from"])
        assertTrue(sent.header("Cookie").orEmpty().contains("sessionid=abc"))
    }

    @Test
    fun logoutNetworkFailureReturnsFalseInsteadOfThrowing() {
        val http = client { _, _ -> Fixture(code = 500, body = """{"message":"error"}""") }
        val credentials = AccountCredentials(cookie = "sessionid=abc")
        assertFalse(PassportSession.logout(http, credentials))
    }

    @Test
    fun mergeCookiesReplacesNamesAndDropsClearedOnes() {
        val merged =
            PassportWire.mergeCookies(
                "sessionid=old; odin_tt=x",
                listOf("sessionid=new; Path=/", "odin_tt=; Max-Age=0", "passport_csrf_token=csrf; Path=/"),
            )
        assertEquals("sessionid=new; passport_csrf_token=csrf", merged)
    }

    /** 2046 缓解：登录设备换成匿名注册身份，注册 Cookie 随发码请求带上。 */
    @Test
    fun loginDeviceUsesRegisteredIdentityAndFallsBackToStaticTable() {
        val registered = DeviceRegister.Registered("999", "888", klinkEgdi = "k-egdi-1")
        val device = PassportLogin.loginDevice(registered)
        assertEquals("999", device.getValue("device_id"))
        assertEquals("888", device.getValue("iid"))
        assertEquals("k-egdi-1", device.getValue("klink_egdi"))
        assertEquals("8662", device.getValue("aid"))
        assertEquals(
            "非身份字段必须沿用静态画像，保持签名与画像自洽",
            VendorConstants.device.getValue("device_type"),
            device.getValue("device_type"),
        )
        assertEquals(VendorConstants.device, PassportLogin.loginDevice(null))
    }

    @Test
    fun sendUsesProvidedDeviceTableAndSeedsRegistrationCookies() {
        var captured: Request? = null
        val device =
            VendorConstants.device +
                linkedMapOf("device_id" to "999", "iid" to "888", "klink_egdi" to "k-egdi-1")
        val login =
            PassportLogin(
                client { request, _ ->
                    captured = request
                    sentOk
                },
                device = device,
                seedCookies = mapOf("install_id" to "888", "ttreq" to "t1"),
            )
        val sent = login.send("13800138000")
        assertEquals("138******00", sent.maskedMobile)
        val request = checkNotNull(captured)
        assertEquals("999", request.url.queryParameter("device_id"))
        assertEquals("888", request.url.queryParameter("iid"))
        assertEquals("k-egdi-1", request.url.queryParameter("klink_egdi"))
        val cookie = request.header("Cookie").orEmpty()
        assertTrue(cookie.contains("install_id=888"))
        assertTrue(cookie.contains("ttreq=t1"))
    }

    /** 注册身份要随凭据落盘（含 klink_egdi），后续业务请求沿用同一设备。 */
    @Test
    fun verifiedCredentialsCarryRegisteredDeviceIdentity() {
        val device =
            VendorConstants.device +
                linkedMapOf("device_id" to "999", "iid" to "888", "klink_egdi" to "k-egdi-1")
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk else successWithSession()
                },
                device = device,
            )
        login.send("13800138000")
        val credentials = login.verify("123456")
        assertEquals("999", credentials.deviceId)
        assertEquals("888", credentials.installId)
        assertEquals("k-egdi-1", credentials.device.getValue("klink_egdi"))
    }

    /** debugLog 钩子要收到 passport 响应体（2046 风控响应的关键在 data 字段）。 */
    @Test
    fun passportResponsesAreMirroredToDebugLog() {
        val lines = mutableListOf<String>()
        val login =
            PassportLogin(
                client { _, _ ->
                    Fixture(
                        body =
                            """{"message":"error","data":{"error_code":2046,"description":"为保证账号安全，暂不支持此操作","verify_center_decision_conf":"{}"}}"""
                    )
                }
            )
        login.debugLog = { lines += it }
        try {
            login.send("13800138000")
            fail("expected verify failure")
        } catch (ignored: PassportFailure) {
        }
        assertTrue(lines.any { it.contains("/send_code/") && it.contains("2046") })
    }

    /** 2046 实拍响应：sms_login 失败时解析上行短信验证挑战（verify_ways / event_params / biz_params）。 */
    private val verify2046 =
        """{"message":"error","data":{"biz_params":{"passport_mfa_retry_tag":"1","sms_code_key":"key-1"},"captcha":"","desc_url":"","description":"为保证账号安全，暂不支持此操作","encrypt_uid":"enc-1","error_code":2046,"event_params":{"log_id":"log-1","verify_reason":"ato","verify_scene":"sms_login"},"extra_params":{},"mobile_ticket":"mobile_ticket_1","pack_verify_way":true,"passport_scene":"login","sms_code_key":"key-1","verify_ways":[{"channel_mobile":"9576611003","mobile":"180******55","sms_content":"YZ","verify_way":"mobile_up_sms_verify"}]}}"""

    @Test
    fun smsLogin2046ExposesUpSmsChallenge() {
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else Fixture(body = verify2046)
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected up-sms challenge")
        } catch (failure: PassportFailure) {
            assertEquals(2046, failure.errorCode)
            assertTrue(failure.needsVerify)
            assertTrue(failure.message.orEmpty().contains("发送短信验证"))
            val challenge = checkNotNull(failure.upSms)
            assertEquals("sms_login", challenge.verifyScene)
            assertEquals("ato", challenge.verifyReason)
            assertEquals("enc-1", challenge.encryptUid)
            assertEquals("180******55", challenge.mobile)
            assertEquals("9576611003", challenge.channelMobile)
            assertEquals("YZ", challenge.smsContent)
            assertEquals("mobile_ticket_1", challenge.mobileTicket)
            assertEquals("key-1", challenge.smsCodeKey)
            assertEquals("1", challenge.bizParams["passport_mfa_retry_tag"])
        }
    }

    /** 无上行短信验证方式的 2046（只有滑块/其它验证）仍按旧口径引导扫码登录，不产生 upSms。 */
    @Test
    fun smsLogin2046WithoutUpSmsWayKeepsQrFallbackMessage() {
        val login =
            PassportLogin(
                client { request, _ ->
                    if (request.url.encodedPath.contains("/send_code/")) sentOk
                    else
                        Fixture(
                            body =
                                """{"message":"error","data":{"error_code":2046,"description":"为保证账号安全，暂不支持此操作","captcha":"","verify_ways":[{"verify_way":"mobile_sms_verify"}]}}"""
                        )
                }
            )
        login.send("13800138000")
        try {
            login.verify("123456")
            fail("expected verify failure")
        } catch (failure: PassportFailure) {
            assertTrue(failure.needsVerify)
            assertNull(failure.upSms)
            assertTrue(failure.message.orEmpty().contains("扫码登录"))
        }
    }

    /** 上行短信验证链路：轮询 /passport/upsms/verify/ 取 ticket → 带凭据重试 sms_login 成功。 */
    @Test
    fun upSmsVerifyPollsTicketAndRetriesSmsLoginWithCredentials() {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<Map<String, String>>()
        var polls = 0
        val login =
            PassportLogin(
                client { request, body ->
                    requests += request
                    bodies += body
                    when {
                        request.url.encodedPath.contains("/send_code/") -> sentOk
                        request.url.encodedPath.contains("/upsms/verify/") -> {
                            polls++
                            if (polls < 2)
                                Fixture(
                                    body =
                                        """{"message":"error","data":{"error_code":1300,"description":"尚未收到短信"}}"""
                                )
                            else Fixture(body = """{"message":"success","data":{"ticket":"vt-1"}}""")
                        }
                        request.url.encodedPath.contains("/sms_login/") ->
                            if (body.containsKey("sms_code_key")) successWithSession()
                            else Fixture(body = verify2046)
                        else -> Fixture(body = """{"message":"error","data":{}}""")
                    }
                }
            )
        login.send("13800138000")
        var challenge: UpSmsChallenge? = null
        try {
            login.verify("123456")
            fail("expected challenge")
        } catch (failure: PassportFailure) {
            challenge = checkNotNull(failure.upSms)
        }
        val parseChallenge = checkNotNull(challenge)

        assertNull(login.pollUpSmsVerify(parseChallenge))
        assertEquals("vt-1", login.pollUpSmsVerify(parseChallenge))

        val pollRequest = requests[requests.indexOfFirst { it.url.encodedPath.contains("/upsms/verify/") }]
        val pollFields = bodies[requests.indexOfFirst { it.url.encodedPath.contains("/upsms/verify/") }]
        assertEquals("api5-normal-lq.fqnovel.com", pollRequest.url.host)
        assertEquals("POST", pollRequest.method)
        assertEquals("enc-1", pollFields["encrypt_uid"])
        assertEquals("sms_login", pollFields["verify_scene"])
        assertEquals("ato", pollFields["verify_reason"])
        assertEquals("mobile_up_sms_verify", pollFields["verify_way"])
        assertEquals("mobile_up_sms_verify", pollFields["std_verify_way"])
        assertEquals("", pollFields["verify_ticket"])
        assertEquals("1.1.0", pollFields["new_authn_sdk_version"])

        val credentials = login.verifyWithTicket("123456", parseChallenge, "vt-1")
        assertTrue(credentials.cookie.contains("sessionid=abc"))
        assertEquals(123456789L, credentials.userId)

        val retryIndex = requests.indexOfLast { it.url.encodedPath.contains("/sms_login/") }
        val retryFields = bodies[retryIndex]
        assertEquals(PassportWire.xor("13800138000"), retryFields["mobile"])
        assertEquals(PassportWire.xor("123456"), retryFields["code"])
        assertEquals("1", retryFields["mix_mode"])
        // 官方 SDK mk1.c：mix_mode=1 时 sms_code_key 必须 XOR；桥接层不提交 verify_ticket。
        assertEquals(PassportWire.xor("key-1"), retryFields["sms_code_key"])
        assertEquals("mobile_ticket_1", retryFields["mobile_ticket"])
        assertEquals("mobile_up_sms_verify", retryFields["std_verify_way"])
        assertEquals("1", retryFields["passport_mfa_retry_tag"])
        assertFalse(retryFields.containsKey("verify_ticket"))
        assertFalse(retryFields.containsKey("verify_way"))
        assertFalse(retryFields.containsKey("encrypt_uid"))
        assertFalse(retryFields.containsKey("verify_scene"))
        assertFalse(retryFields.containsKey("verify_reason"))
    }

    /**
     * 实拍 1066：带 ticket 重试 sms_login 时服务端回「长时间未操作，验证已过期」
     * （data.captcha 为空串）。它不表示要滑块/扫码，只表示本次二次验证会话已过期：
     * needsVerify 必须为 false、本次会话作废、提示重新获取验证码。
     */
    @Test
    fun expiredSecondVerification1066MarksSessionExpiredWithoutQrPrompt() {
        val real1066 =
            """{"data":{"captcha":"","desc_url":"","description":" 长时间未操作，验证已过期","error_code":1066,"mobile_ticket":"mobile_ticket_VX4HT8YAX9JDHFE6WC45K9NWTAQEA2A6"},"message":"error"}"""
        var smsLogins = 0
        val login =
            PassportLogin(
                client { request, _ ->
                    when {
                        request.url.encodedPath.contains("/send_code/") -> sentOk
                        request.url.encodedPath.contains("/sms_login/") -> {
                            smsLogins++
                            if (smsLogins == 1) Fixture(body = verify2046) else Fixture(body = real1066)
                        }
                        else -> Fixture(body = """{"message":"error","data":{}}""")
                    }
                }
            )
        login.send("13800138000")
        var challenge: UpSmsChallenge? = null
        try {
            login.verify("123456")
            fail("expected 2046 challenge")
        } catch (failure: PassportFailure) {
            challenge = failure.upSms
        }
        try {
            login.verifyWithTicket("123456", checkNotNull(challenge), "vt-1")
            fail("expected 1066")
        } catch (failure: PassportFailure) {
            assertEquals(1066, failure.errorCode)
            assertFalse(failure.needsVerify)
            assertNull(failure.upSms)
            assertTrue(failure.message.orEmpty().contains("验证已过期"))
            assertTrue(failure.message.orEmpty().contains("重新获取验证码"))
            assertFalse(failure.message.orEmpty().contains("扫码登录"))
        }
        // 1066 后本次会话作废：继续重试直接报会话失效，不再打网络。
        val before = smsLogins
        try {
            login.verify("123456")
            fail("expected expired session")
        } catch (failure: PassportFailure) {
            assertTrue(failure.message.orEmpty().contains("会话已失效"))
        }
        assertEquals(before, smsLogins)
    }
}
