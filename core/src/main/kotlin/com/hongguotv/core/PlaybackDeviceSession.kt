// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class PlaybackDeviceRegistrationException(cause: Throwable? = null) :
    IOException("播放设备注册失败，请稍后重试", cause)

/** Anonymous playback identity. Register once, then keep the same identity across repositories. */
class PlaybackDeviceSession(
    /**
     * 固定注册画像标签；null 表示随全局择优轮换。2026-12-18 实测：服务端按注册画像下发
     * 推荐内容类型 —— xiaomi14-73932（Android, channel=xiaomi_8662_64）拿横屏剧流（桌面
     * 版同款），openHarmony 真机画像拿竖屏剧流，与登录 / is_horizontal_screen 等参数无关。
     * 推荐流专用会话（[forFeedProfile]）固定 xiaomi14；播放链路默认轮换保持不变。
     */
    private val pinnedProfileTag: String? = null,
    private val register: (OkHttpClient) -> DeviceRegister.Registered? = { http ->
        // 注册 payload / UA / 版本必须与后续播放请求取自同一套画像，避免混合出矛盾设备。
        val device = PlaybackDeviceProfiles.current().values()
        val body = DeviceRegister.payload(device)
        // Registration has no account cookies. Cancellation belongs to the requesting work scope.
        val transport = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
        // 2026-12-17 实抓：klink 网关 + 全量设备 query + 新签名头是现网有效形态，优先走它。
        val klinkUrl = DeviceRegister.klinkUrl(device)
        val klinkRequest = Request.Builder().url(klinkUrl)
        DeviceRegister.klinkHeaders(body, device, klinkUrl).forEach { (key, value) ->
            klinkRequest.header(key, value)
        }
        klinkRequest.post(body.toRequestBody("application/octet-stream".toMediaType()))
        val klink = runCatching {
            RequestScope.execute(transport.newCall(klinkRequest.build())) { response ->
                val text = try { cloudResponse(response) } catch (_: EmptyAccountResponseException) {
                    throw EmptyPlaybackResponseException("stage=register-klink")
                }
                DeviceRegister.parse(text, response.headers("Set-Cookie"))
            }
        }
        RequestScope.ensureActive()
        val fromKlink = klink.getOrNull()
        if (fromKlink != null) {
            fromKlink
        } else {
            // klink 失败（HTTP 错误 / 空响应 / device_id=0）回退老接口，历史实机验证过可用。
            val legacy = Request.Builder().url(DeviceRegister.url())
            DeviceRegister.headers(body, device).forEach { (key, value) -> legacy.header(key, value) }
            legacy.post(body.toRequestBody("application/octet-stream".toMediaType()))
            RequestScope.execute(transport.newCall(legacy.build())) { response ->
                val text = try { cloudResponse(response) } catch (_: EmptyAccountResponseException) {
                    throw EmptyPlaybackResponseException("stage=register")
                }
                DeviceRegister.parse(text, response.headers("Set-Cookie"))
            }
        }
    },
) {
    companion object {
        val shared = PlaybackDeviceSession()

        /** 用指定画像完成注册的全流程（klink 优先、老接口兜底）。 */
        private fun registerWith(profile: PlaybackProfile, http: OkHttpClient): DeviceRegister.Registered? {
            val device = profile.values()
            val body = DeviceRegister.payload(device)
            val transport = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
            val klinkUrl = DeviceRegister.klinkUrl(device)
            val klinkRequest = Request.Builder().url(klinkUrl)
            DeviceRegister.klinkHeaders(body, device, klinkUrl).forEach { (key, value) ->
                klinkRequest.header(key, value)
            }
            klinkRequest.post(body.toRequestBody("application/octet-stream".toMediaType()))
            val klink = runCatching {
                RequestScope.execute(transport.newCall(klinkRequest.build())) { response ->
                    val text = try { cloudResponse(response) } catch (_: EmptyAccountResponseException) {
                        throw EmptyPlaybackResponseException("stage=register-klink")
                    }
                    DeviceRegister.parse(text, response.headers("Set-Cookie"))
                }
            }
            RequestScope.ensureActive()
            val fromKlink = klink.getOrNull()
            if (fromKlink != null) return fromKlink
            val legacy = Request.Builder().url(DeviceRegister.url())
            DeviceRegister.headers(body, device).forEach { (key, value) -> legacy.header(key, value) }
            legacy.post(body.toRequestBody("application/octet-stream".toMediaType()))
            return RequestScope.execute(transport.newCall(legacy.build())) { response ->
                val text = try { cloudResponse(response) } catch (_: EmptyAccountResponseException) {
                    throw EmptyPlaybackResponseException("stage=register")
                }
                DeviceRegister.parse(text, response.headers("Set-Cookie"))
            }
        }

        /**
         * 推荐流专用会话：固定画像注册。2026-12-18 实测服务端按注册画像下发内容类型，
         * xiaomi14-73932（Android / channel=xiaomi_8662_64）拿横屏剧流（桌面版同款）；
         * openHarmony 真机画像拿竖屏剧流。播放链路继续用 [shared]（video_tab 可用）。
         */
        fun forFeedProfile(tag: String): PlaybackDeviceSession =
            PlaybackDeviceSession(
                register = { http -> registerWith(PlaybackDeviceProfiles.pinned(tag), http) },
                pinnedProfileTag = tag,
            )
        private const val EMPTY_MODEL_PREFETCH_PAUSE_MILLIS = 5_000L
    }

    /** 画像来源；单测可替换固定画像，避免断言随全局择优状态漂移。 */
    internal var profileSource: () -> PlaybackProfile = { PlaybackDeviceProfiles.current() }

    init {
        pinnedProfileTag?.let { tag -> profileSource = { PlaybackDeviceProfiles.pinned(tag) } }
    }

    internal data class Profile(
        val values: Map<String, String>,
        val cookie: String,
        val routes: PlaybackRoutes = PlaybackRoutes(),
        /** 该身份所用的画像标签，播放成功后据此固定可用设备。 */
        val profileTag: String = "",
        /** 与注册画像一致的 UA；播放请求头必须用它们，否则版本/机型自相矛盾。 */
        val videoUa: String = VendorConstants.VIDEO_UA,
        val playerUa: String = VendorConstants.PLAYER_UA,
        /** 内容/推荐接口 UA（红果抓包 #702 为 com.phoenix.read.next/74932 ... OpenHarmony 7）。 */
        val appUa: String = VendorConstants.APP_UA,
        /** 桌面端导入身份的 device_token；请求头需要回传。 */
        val deviceToken: String = "",
    ) {
        private var playbackSigner: Signer? = null
        private var recommendationSigner: Signer? = null
        private data class Model(val entry: org.json.JSONObject, val owner: Any, val savedAt: Long)
        private val models = linkedMapOf<String, Model>()
        // Background prefetch reads only the primary model endpoint.
        @Volatile private var emptyPrimaryModelAt: Long? = null

        fun recordEmptyPrimaryModel(now: Long) { emptyPrimaryModelAt = now }

        /**
         * 本进程是否已确认 `video_tab` 取址可用。
         *
         * 2026-12 起两个 `video_model` POST 入口对本仓库匿名身份只回 `HTTP 200 + 0 字节`，
         * 而 `video_tab` 签名 GET 可用。首次播放仍按原顺序试一遍（保持既有回归契约），
         * 成功一次后置位，后续分集直接走 GET，避免每集白等两次空响应。
         */
        @Volatile
        var tabPreferred: Boolean = false
            private set

        fun recordTabPlayable() { tabPreferred = true }

        fun recordPlayablePrimaryModel() { emptyPrimaryModelAt = null }

        fun shouldDeferPlaybackPrefetch(now: Long): Boolean =
            emptyPrimaryModelAt?.let { now - it in 0 until EMPTY_MODEL_PREFETCH_PAUSE_MILLIS } == true

        // 首页进入全集可一次性交接刚取得的模型；同仓库主动重试始终重新读取，不复用旧地址。
        @Synchronized
        fun takeModel(id: String, owner: Any, now: Long): org.json.JSONObject? {
            models.entries.removeAll { now - it.value.savedAt !in 0..15_000 }
            val model = models.remove(id) ?: return null
            return if (model.owner === owner) null else org.json.JSONObject(model.entry.toString())
        }

        @Synchronized
        fun offerModel(id: String, entry: org.json.JSONObject, owner: Any, now: Long) {
            val encoded = entry.toString()
            if (encoded.toByteArray(Charsets.UTF_8).size > 256 * 1024) return
            models.entries.removeAll { now - it.value.savedAt !in 0..15_000 }
            models[id] = Model(org.json.JSONObject(encoded), owner, now)
            while (models.size > 6) models.remove(models.keys.first())
        }


        // 同一注册会话的进程 nonce 与启动时间保持一致，跨仓库实例也不重新生成。
        @Synchronized
        fun signer(clock: () -> Long, values: Map<String, String>): Signer =
            playbackSigner ?: Signer(clock, values).also { playbackSigner = it }

        // 推荐使用另一版本请求上下文，不能借用已绑定播放器版本的签名器。
        @Synchronized
        fun recommendationSigner(clock: () -> Long, values: Map<String, String>): Signer =
            recommendationSigner ?: Signer(clock, values).also { recommendationSigner = it }

        /**
         * 搜索用 v5 签名器：2026-12-14 抓包确认官方搜索请求只带 `x-helios` + `x-medusa`
         * （不含 `x-gorgon` / `x-khronos` / `x-argus` / `x-ladon`）。与播放共用同一注册身份，
         * 且进程内缓存，保证 medusa 的 nonce 与启动时间稳定。
         */
        private var searchSigner: Signer? = null

        @Synchronized
        fun v5Signer(clock: () -> Long, values: Map<String, String>): Signer =
            searchSigner ?: Signer(clock, values, mobileV5 = true).also { searchSigner = it }
    }

    private var cdid = UUID.randomUUID().toString()
    @Volatile private var ready: Profile? = null
    /** 已安装桌面端导入身份时固定它：不再匿名注册，也不参与备用设备轮换。 */
    @Volatile private var imported: Boolean = false
    /** 当前身份是否来自本机持久化；轮换/注册失败时清除存储。 */
    @Volatile private var persisted: Boolean = false
    /** 本机自注册身份的持久化存储；App 启动时注入，null 表示不持久化。 */
    @Volatile private var identityStore: PlaybackIdentityStore? = null

    /** App 启动时注入持久化存储；必须在首次 profile() 之前调用。 */
    @Synchronized
    fun installIdentityStore(store: PlaybackIdentityStore) {
        identityStore = store
    }

    /**
     * 冷启动加载本机持久化的自注册身份，跳过匿名注册。
     * 画像必须与身份保存时一致；若 profileTag 对应的画像已不存在则放弃，重新注册。
     * 返回是否成功加载。
     */
    @Synchronized
    internal fun restorePersisted(): Boolean {
        val store = identityStore ?: return false
        if (ready != null) return false
        val saved = runCatching { store.load() }.getOrNull() ?: return false
        val source = PlaybackDeviceProfiles.all.firstOrNull { it.tag == saved.profileTag }
            ?: PlaybackDeviceProfiles.current()
        cdid = saved.cdid.ifBlank { UUID.randomUUID().toString() }
        val values = buildMap {
            putAll(source.values())
            put("device_id", saved.deviceId)
            put("iid", saved.installId)
            put("cdid", cdid)
            if (saved.klinkEgdi.isNotBlank()) put("klink_egdi", saved.klinkEgdi)
        }
        val cookie = buildList {
            add("install_id=${saved.installId}")
            if (saved.ttreq.isNotBlank()) add("ttreq=${saved.ttreq}")
            if (saved.storeRegion.isNotBlank()) add("store-region=${saved.storeRegion}")
            add("store-region-src=did")
        }.joinToString("; ")
        ready = Profile(
            values = values,
            cookie = cookie,
            profileTag = source.tag,
            videoUa = source.videoUa,
            playerUa = source.playerUa,
            appUa = source.appUa,
            deviceToken = saved.deviceToken,
        )
        persisted = true
        return true
    }

    /** 注册成功后把本机身份落盘，供下次冷启动复用。 */
    @Synchronized
    private fun persist(device: DeviceRegister.Registered, profile: Profile) {
        val store = identityStore ?: return
        if (imported) return
        val saved = PersistedPlaybackIdentity(
            deviceId = device.deviceId,
            installId = device.installId,
            cdid = cdid,
            deviceToken = device.deviceToken,
            klinkEgdi = device.klinkEgdi,
            openudid = profile.values["openudid"].orEmpty(),
            ttreq = device.cookies["ttreq"].orEmpty(),
            storeRegion = device.cookies["store-region"].orEmpty(),
            profileTag = profile.profileTag,
            savedAt = System.currentTimeMillis(),
        )
        runCatching { store.save(saved) }
        persisted = true
    }

    @Synchronized
    private fun clearPersisted() {
        persisted = false
        val store = identityStore ?: return
        runCatching { store.save(null) }
    }

    /**
     * 安装桌面端已养熟的固定身份，跳过匿名注册。
     * 画像必须与身份历史一致（device.json 是 Xiaomi 14 / 73932 / xiaomi_8662_64），
     * 否则 query、UA、签名三处会写出互相矛盾的设备。
     */
    @Synchronized
    fun installImportedIdentity(identity: ImportedDeviceIdentity) {
        val source = PlaybackDeviceProfiles.all.firstOrNull { it.tag == identity.profileTag }
            ?: PlaybackDeviceProfiles.current()
        val cookie = buildList {
            add("install_id=${identity.installId}")
            if (identity.ttreq.isNotBlank()) add("ttreq=${identity.ttreq}")
            if (identity.storeRegion.isNotBlank()) add("store-region=${identity.storeRegion}")
            add("store-region-src=did")
        }.joinToString("; ")
        val values = buildMap {
            putAll(source.values())
            put("device_id", identity.deviceId)
            put("iid", identity.installId)
            put("cdid", identity.cdid)
            if (identity.openudid.isNotBlank()) put("openudid", identity.openudid)
        }
        ready = Profile(
            values = values,
            cookie = cookie,
            profileTag = source.tag,
            videoUa = source.videoUa,
            playerUa = source.playerUa,
            appUa = source.appUa,
            deviceToken = identity.deviceToken,
        )
        imported = true
        clearPersisted()
    }

    @Synchronized
    internal fun profile(http: OkHttpClient): Profile {
        ready?.let { return it }
        // 冷启动优先复用本机持久化身份（对齐桌面版长期养熟设备），失败再匿名注册。
        if (restorePersisted()) return checkNotNull(ready)
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("播放请求已取消")
        val device = registerDevice(http)
        return toProfile(device).also {
            ready = it
            persist(device, it)
        }
    }

    internal fun shouldDeferPlaybackPrefetch(now: Long): Boolean =
        ready?.shouldDeferPlaybackPrefetch(now) == true

    @Synchronized
    internal fun existing(): Profile? = ready

    @Synchronized
    internal fun takeModel(id: String, owner: Any, now: Long) = ready?.takeModel(id, owner, now)

    /**
     * 在调用方的失败期限制内尝试替换匿名身份，部分历史采样有效，但不保证恢复。
     * 若其他仓库实例已替换 [expected]，直接复用替代身份，不重复注册。
     * 替代身份就绪时返回 true；失败时保留原身份。
     */
    @Synchronized
    internal fun rotate(http: OkHttpClient, expected: Profile? = null): Boolean {
        if (Thread.currentThread().isInterrupted) return false
        // 固定身份是为验证服务端放行而导入的养熟设备；轮换会丢掉它，故禁用。
        if (imported) return false
        // 共享会话的其他仓库实例已替换该失败身份，直接复用。
        if (expected != null && ready !== expected && ready != null) return true
        // 桌面端 v1.2.32：本机设备取不到播放地址时换用下一套备用设备画像（PickCustomIID）。
        // 必须在注册前轮换，让注册 payload 与后续的 toProfile 取自同一套画像，避免自相矛盾。
        val previousIndex = PlaybackDeviceProfiles.currentIndex()
        PlaybackDeviceProfiles.advance()
        // 注册失败不能消耗一套备用画像：回退尝试游标，下次仍可从这套设备重试。
        fun failed(): Boolean {
            PlaybackDeviceProfiles.rewind(previousIndex)
            return false
        }
        val device =
            try {
                register(http)
            } catch (error: InterruptedIOException) {
                // 网络超时也可能使用此异常类型，不能据此把正常工作线程标为已取消。
                null
            } catch (error: IOException) {
                null
            } ?: return failed()
        if (!validDevice(device)) return failed()
        // 持久化身份被判定失效，清除存储，避免下次冷启动复用坏身份。
        clearPersisted()
        cdid = UUID.randomUUID().toString()
        val profile = toProfile(device)
        ready = profile
        persist(device, profile)
        return true
    }

    /**
     * 切到指定画像重新注册，用于主源失败后的备份源取址（如红果 8662 → 番茄 1967）。
     * 失败时回退游标，不破坏当前已就绪的身份。
     */
    @Synchronized
    internal fun rotateTo(http: OkHttpClient, tag: String): Boolean {
        if (Thread.currentThread().isInterrupted || imported) return false
        val index = PlaybackDeviceProfiles.all.indexOfFirst { it.tag == tag }
        if (index < 0) return false
        val previousIndex = PlaybackDeviceProfiles.currentIndex()
        PlaybackDeviceProfiles.selectForProbe(tag)
        val device =
            try {
                register(http)
            } catch (_: IOException) {
                PlaybackDeviceProfiles.rewind(previousIndex)
                return false
            } ?: run {
                PlaybackDeviceProfiles.rewind(previousIndex)
                return false
            }
        if (!validDevice(device)) {
            PlaybackDeviceProfiles.rewind(previousIndex)
            return false
        }
        clearPersisted()
        cdid = UUID.randomUUID().toString()
        val profile = toProfile(device)
        ready = profile
        persist(device, profile)
        return true
    }

    /**
     * 播放取址成功后固定**这次实际使用**的画像（对应桌面端 playback_device.json）。
     * 不能读全局游标：并发轮换时它可能已被其他线程推进，导致记住错误的设备。
     */
    @Synchronized
    internal fun rememberWorkingProfile(profile: Profile) {
        val index = PlaybackDeviceProfiles.all.indexOfFirst { it.tag == profile.profileTag }
        if (index >= 0) PlaybackDeviceProfiles.rememberWorking(index)
    }

    private fun registerDevice(http: OkHttpClient): DeviceRegister.Registered {
        val device =
            try {
                register(http) ?: throw PlaybackDeviceRegistrationException()
            } catch (error: InterruptedIOException) {
                throw error
            } catch (error: IOException) {
                throw PlaybackDeviceRegistrationException(error)
            }
        if (!validDevice(device)) throw PlaybackDeviceRegistrationException()
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("播放请求已取消")
        return device
    }

    private fun validDevice(device: DeviceRegister.Registered) =
        validId.matches(device.deviceId) && validId.matches(device.installId)

    private fun toProfile(device: DeviceRegister.Registered): Profile {
        // 注册 payload、播放 query、UA 与 medusa 必须来自同一套自洽画像。
        // 旧实现固定用 VendorConstants.device，而注册已改用画像池，导致身份自相矛盾。
        val source = profileSource()
        return Profile(
            source.values() +
                buildMap {
                    put("device_id", device.deviceId)
                    put("iid", device.installId)
                    put("cdid", cdid)
                    // 2026-12-15：注册响应下发的 klink_egdi 是设备身份的一部分，后续请求必须回传；
                    // 画像里写死的旧值属于别的设备，不能覆盖注册下发的新值。
                    if (device.klinkEgdi.isNotBlank()) put("klink_egdi", device.klinkEgdi)
                },
            device.cookies
                .filterKeys {
                    it in setOf("install_id", "ttreq", "store-region", "store-region-src")
                }
                .entries
                .joinToString("; ") { (name, value) -> "$name=$value" },
            profileTag = source.tag,
            videoUa = source.videoUa,
            playerUa = source.playerUa,
            appUa = source.appUa,
            // 注册响应下发的 device_token 必须随播放请求回传（旧实现丢弃了它，所有请求 token 为空）。
            deviceToken = device.deviceToken,
        )
    }
}

private val validId = Regex("[1-9][0-9]{0,29}")
