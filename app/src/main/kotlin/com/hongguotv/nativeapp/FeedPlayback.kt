// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

// 首页试播的数据与播放器适配：将内容接口和 Media3 播放实现接入试播组件。

import android.content.Context
import android.view.View
import androidx.media3.common.*
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.hongguotv.core.*
import java.io.Closeable
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

internal data class TrialClip(
    val detail: Detail,
    val video: RemoteVideo,
    val episodeCount: Int = detail.episodes.size,
    val track: VideoTracks.Track? = null,
    // 实际试播集的集内序号（1 起）：bytevc2 锁定集后移换集后 >1，界面据此改文案。
    val trialEpisodeIndex: Int = 1,
    val rendition: Rendition? = null,
    val tiers: List<Rendition> = emptyList(),
) : Closeable {
    val episodeId
        get() = detail.episodes.first()

    override fun close() = video.close()
}

internal interface FeedBackend : Closeable {
    fun catalog(category: DramaCategory, page: Int): CatalogPage

    fun categoryRecommendations(
        category: DramaCategory,
        page: Int,
        cursor: RecommendationCursor,
    ): CatalogPage = catalog(category, page)

    fun recommendations(page: Int, cursor: RecommendationCursor): CatalogPage =
        catalog(DramaCategory.COMIC, page)

    /** 仅供无新推荐后的主动恢复；category=null 表示推荐来源。 */
    fun resetRecommendations(category: DramaCategory? = null) = Unit

    fun related(series: Series): List<RelatedWork>? = null

    fun detail(series: Series): Detail

    fun prepare(detail: Detail): TrialClip

    fun prefetch(detail: Detail): TrialClip = prepare(detail)

    fun trial(series: Series): TrialClip = prepare(detail(series))

    /** Open an exact episode for uninterrupted homepage watching. */
    fun episode(series: Series, index: Int): TrialClip {
        val full = detail(series)
        require(index in full.episodes.indices) { "该集暂不可用" }
        val prepared = prepare(full.copy(episodes = listOf(full.episodes[index])))
        return prepared.copy(episodeCount = full.episodes.size, trialEpisodeIndex = index + 1)
    }

    fun preload(series: Series): TrialClip = prefetch(detail(series))

    fun shouldDeferPlaybackPrefetch(): Boolean = false

    fun prefetchEpisode(series: Series, index: Int): TrialClip = episode(series, index)

    /** 首页展示过一部作品时通知后端，供下次冷启动跳过重复内容。 */
    fun noteDisplayed(
        series: Series,
        cursor: RecommendationCursor,
        category: DramaCategory? = null,
    ) = Unit

    /** 首页播放控制：切换清晰度后同步更新取流清晰度。默认 no-op。 */
    fun setQuality(quality: Int) {}
}

internal class PublicFeedBackend(
    private val quality: Int,
    private val http: OkHttpClient =
        OkHttpClient.Builder()
            .connectionPool(feedPool)
            .cookieJar(com.hongguotv.core.MemoryCookies())
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build(),
    account: AccountCredentials? = null,
    private val startupCache: FeedStartupCache? = null,
    private val playbackSession: PlaybackDeviceSession = PlaybackDeviceSession.shared,
    private val recentSources: PlaybackSourceCache = PlaybackSourceCache(),
    /**
     * 推荐流专用注册身份：xiaomi14 Android 画像 → 服务端下发横屏剧流（桌面版同款）。
     * 播放/详情仍走 [playbackSession]（openHarmony 真机画像，video_tab 取址可用）。
     */
    private val feedSession: PlaybackDeviceSession? = null,
    /** 隐藏竖屏（推荐/漫剧 tab）：请求层直接按 accept 过滤，整页竖屏会自动续读下一页。 */
    private val hideVerticalFeed: () -> Boolean = { false },
    /** 首页推荐模式：default / hot（热度）/ new（上新）。 */
    private val homeMode: () -> String = { "default" },
    /** 首页推荐少推家庭/家族/都市/青春/综艺；关闭后回到服务端原始热度顺序。 */
    private val suppressEverydayThemes: () -> Boolean = { true },
) : FeedBackend {
    companion object {
        // Reuse idle public TLS connections across homepage visits. Dispatchers remain per backend,
        // so cancelling an old page cannot cancel its replacement page's requests.
        private val feedPool = okhttp3.ConnectionPool(3, 2, TimeUnit.MINUTES)
    }

    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val repository = ContentRepository(http, playbackSession = playbackSession)
    @Volatile private var currentQuality: Int = quality

    override fun setQuality(value: Int) { currentQuality = value }
    override fun related(series: Series) = RelatedWorks.ordered(series, repository.related(series.id))

    private val recommendationAccount = account
    private val cacheIdentity =
        account?.let {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(it.cookie.toByteArray(Charsets.UTF_8))
                .joinToString("") { b -> "%02x".format(b.toInt() and 255) }
        } ?: "guest"
    private data class CachedTrialHint(val hint: TrialHint, val verifiedAt: Long? = null)
    private val trialHints = linkedMapOf<String, CachedTrialHint>()
    /** 试看校验时拿到的完整详情 Series（带收藏/播放/热度），首页卡片据此补齐热度行。 */
    private val detailSeries = linkedMapOf<String, Series>()
    private val startupPages = mutableMapOf<String, CatalogPage>()
    private val discoveryCursors = mutableMapOf<String, DiscoveryCursor>()

    private fun rememberHints(page: CatalogPage): CatalogPage {
        synchronized(trialHints) {
            for ((id, hint) in page.trialHints) {
                val previous = trialHints[id]
                val verifiedAt = previous?.verifiedAt?.takeIf { previous.hint.episodeId == hint.episodeId }
                trialHints[id] = CachedTrialHint(hint, verifiedAt)
            }
            while (trialHints.size > 72) trialHints.remove(trialHints.keys.first())
        }
        return page
    }

    private fun <T> timed(stage: String, action: () -> T): T {
        val start = android.os.SystemClock.elapsedRealtime()
        try {
            return action()
        } finally {
            android.util.Log.i(
                "HongguoTV",
                "Home $stage elapsedMs=${android.os.SystemClock.elapsedRealtime()-start}",
            )
        }
    }

    private fun page(
        source: String,
        page: Int,
        cursor: RecommendationCursor,
        fetch: () -> CatalogPage,
    ): CatalogPage {
        if (page == 1) {
            // 冷启动先接上次的分页游标：服务端在没有 session_id 时永远返回同一批冷启动内容，
            // 只有把会话和 offset 带过去才能「下次进来接着刷」。
            if (!cursor.hasProgress) {
                startupCache?.loadCursor(cacheIdentity, source)?.let { saved ->
                    val ok = cursor.restore(saved)
                    android.util.Log.i("HongguoTV", "Home cursor-restore ok=$ok snapshotChars=${saved.length}")
                }
            }
            val resumed = cursor.hasProgress
            android.util.Log.i("HongguoTV", "Home cursor resumed=$resumed")
            if (!resumed)
                startupCache?.load(cacheIdentity, source)?.let { cached ->
                    // 旧版本/旧偏好写入的首屏缓存可能含多条家庭/家族/都市/青春/综艺；
                    // 少推开关开启时跳过，避免升级后冷启动第一屏仍是旧题材分布。
                    val themeMatches =
                        !suppressEverydayThemes() ||
                            source != "recommend" ||
                            cached.items.count(ThemePreference::isSuppressed) <= 1
                    if (themeMatches && cursor.restoreStarter(cached)) {
                        synchronized(trialHints) { startupPages[source] = cached }
                        android.util.Log.i("HongguoTV", "Home starter-cache hit")
                        return rememberHints(cached)
                    }
                }
        }
        val result = rememberHints(fetch())
        if (page == 1) {
            synchronized(trialHints) { startupPages[source] = result }
            startupCache?.save(cacheIdentity, source, result)
        }
        startupCache?.saveCursor(cacheIdentity, source, cursor.snapshot())
        android.util.Log.i("HongguoTV", "Home cursor-save bytes=${cursor.snapshot().length}")
        return result
    }

    /** 默认推荐的新题材策略是否生效（游客 + 玄幻优先开关开启）。 */
    private fun xuanhuanDiscoveryActive(): Boolean =
        suppressEverydayThemes() && recommendationAccount == null && feedSession != null

    /**
     * 默认推荐：官方找剧筛选 `genre=comic_series`（漫剧池，每页 24 条）。
     * 实测 72 条中玄幻 30 条、竖屏仅 2 条、家庭/家族/都市/青春/综艺仅 2 条，分页不重复；
     * 每页做稳定分档：玄幻/仙侠置顶（同档保持服务端顺序），五类题材每批最多补 1 条垫底，
     * 每批输出 6 条（一页候选玄幻通常 8 条以上，首屏 6 条基本全为玄幻）。
     *
     * 游标挂在 [RecommendationCursor.discovery] 上：翻页/「换一批」/冷启动续刷沿用同一
     * 找剧游标前进；策略升级（[ThemePreference.POLICY] 不匹配）时清空游标从第一页重来。
     */
    private fun xuanhuanRecommendations(page: Int, cursor: RecommendationCursor): CatalogPage {
        if (page == 1 && !cursor.hasProgress && cursor.discovery == null) {
            // 冷启动恢复上次的找剧游标，接着上次的批次继续刷。
            startupCache?.loadCursor(cacheIdentity, "recommend")?.let { saved ->
                val ok = cursor.restore(saved)
                if (ok && cursor.policy != ThemePreference.POLICY) {
                    cursor.restartForPolicy(ThemePreference.POLICY)
                    android.util.Log.i("HongguoTV", "Home cursor-policy-reset policy=${ThemePreference.POLICY}")
                }
                android.util.Log.i("HongguoTV", "Home cursor-restore ok=$ok snapshotChars=${saved.length}")
            }
            // 恢复后仍无找剧游标时，只有前 6 条至少 4 条玄幻/仙侠且抑制题材不超过 1 条才复用首屏缓存。
            startupCache?.load(cacheIdentity, "recommend")?.let { cached ->
                if (cursor.discovery == null &&
                    ThemePreference.isPreferredStarter(cached.items) &&
                    cursor.restoreStarter(cached)
                ) {
                    synchronized(trialHints) { startupPages["recommend"] = cached }
                    android.util.Log.i("HongguoTV", "Home starter-cache hit")
                    return rememberHints(cached)
                }
            }
        }
        val selection = DiscoverySelection(mapOf("genre" to "comic_series"))
        var discoveryCursor = cursor.discovery
        val seen = cursor.seenSnapshot()
        val candidates = mutableListOf<Series>()
        var next: DiscoveryCursor? = null
        var pulls = 0
        while (pulls < 3) {
            val found = repository.filteredDiscovery(selection, discoveryCursor)
            // 对齐手机端「最近已展示滑窗」：已展示过的作品本批不再重复出现。
            candidates += found.items.filter(horizontalOnly(null)).filter { it.id !in seen }
            next = found.next
            discoveryCursor = next
            pulls++
            // 核心玄幻/仙侠够 3 条即可出批；不足时续读下一页补足。
            if (ThemePreference.arrange(candidates).count { ThemePreference.tier(it) == 0 } >= 3 ||
                next == null
            )
                break
        }
        cursor.discovery = next
        cursor.policy = ThemePreference.POLICY
        val ordered = ThemePreference.arrange(candidates).take(6)
        ordered.forEach { cursor.markSeen(it.id) }
        val result = rememberHints(CatalogPage(ordered, next != null))
        if (page == 1) {
            synchronized(trialHints) { startupPages["recommend"] = result }
            startupCache?.save(cacheIdentity, "recommend", result)
        }
        startupCache?.saveCursor(cacheIdentity, "recommend", cursor.snapshot())
        android.util.Log.i(
            "HongguoTV",
            "HGFEED theme=suppressEverydayThemes=true source=discovery-comic pulls=$pulls " +
                "candidates=${candidates.size} in=${ordered.size} " +
                "core=${ordered.count { ThemePreference.tier(it) == 0 }} " +
                "xuanhuan=${ordered.count(ThemePreference::isXuanhuan)} " +
                "suppressed=${ordered.count(ThemePreference::isSuppressed)}",
        )
        return result
    }

    override fun resetRecommendations(category: DramaCategory?) {
        if (closed.get()) return
        val source = category?.route ?: "recommend"
        synchronized(trialHints) { startupPages.remove(source) }
        synchronized(discoveryCursors) { discoveryCursors.clear() }
        startupCache?.clearSource(cacheIdentity, source)
    }

    /**
     * 竖屏内容的请求层过滤：推荐/漫剧 tab 且开关开启时剔除 vertical 条目，整页竖屏由
     * [RecommendationFeed] 的 accept 过滤自动续读下一页；真人剧 tab 例外（本身以竖屏为主）。
     */
    private fun horizontalOnly(category: DramaCategory?): (Series) -> Boolean =
        if (hideVerticalFeed() && TvFeedRanker.appliesHideVertical(category)) { series: Series -> !series.vertical }
        else { _: Series -> true }

    override fun recommendations(page: Int, cursor: RecommendationCursor) =
        timed("recommendations") {
            // 热度/上新模式走官方找剧筛选通道（sort=hot_score / online_time），
            // 与默认 tab36 推荐池隔离，能持续引入新剧；沿用同一横屏过滤口径。
            val mode = homeMode()
            if (mode == "hot" || mode == "new") {
                val sort = if (mode == "hot") "hot_score" else "online_time"
                val selection = DiscoverySelection(mapOf("sort" to sort))
                var discoveryCursor =
                    if (page == 1) null else synchronized(discoveryCursors) { discoveryCursors[mode] }
                var found = repository.filteredDiscovery(selection, discoveryCursor)
                // 上新筛选中竖屏占比可能较高；整页被横屏过滤清空时自动续读，避免空页打断连续播放。
                var extraAttempts = 0
                while (found.items.filter(horizontalOnly(null)).isEmpty() && found.next != null && extraAttempts < 3) {
                    discoveryCursor = found.next
                    found = repository.filteredDiscovery(selection, discoveryCursor)
                    extraAttempts++
                }
                val nextCursor = found.next
                synchronized(discoveryCursors) {
                    if (nextCursor != null) discoveryCursors[mode] = nextCursor
                    else discoveryCursors.remove(mode)
                }
                // 热度/上新模式维持服务端原热度顺序与内容，不做题材过滤或重排。
                return@timed rememberHints(
                    CatalogPage(found.items.filter(horizontalOnly(null)), found.next != null)
                )
            }
            if (xuanhuanDiscoveryActive()) return@timed xuanhuanRecommendations(page, cursor)
            val result =
                page("recommend", page, cursor) {
                    // 实测（2026-12-18）：未登录游客的 tab_type=16 匿名推荐首屏 3 条里 2 条竖屏；
                    // 同一注册画像（xiaomi14-73932）下 tab_type=36 的横屏漫剧流匿名 14 条全横屏。
                    // 有登录 Cookie 时仍走桌面版同款 tab_type=16（实测全横屏）。
                    val tabType =
                        if (recommendationAccount == null && feedSession != null) "36" else "16"
                    val horizontal = horizontalOnly(null)
                    val themeAccept =
                        if (suppressEverydayThemes()) ThemePreference.suppressEverydayAccept()
                        else { _: Series -> true }
                    RecommendationFeed(
                        http, recommendationAccount, cursor,
                        playbackSession = feedSession ?: playbackSession,
                        tabType = tabType,
                        accept = { series -> horizontal(series) && themeAccept(series) },
                    ).page(page)
                }
            android.util.Log.i(
                "HongguoTV",
                "HGFEED theme=suppressEverydayThemes=${suppressEverydayThemes()} " +
                    "in=${result.items.size} xuanhuan=${result.items.count(ThemePreference::isXuanhuan)} " +
                    "suppressed=${result.items.count(ThemePreference::isSuppressed)}",
            )
            result
        }

    override fun categoryRecommendations(
        category: DramaCategory,
        page: Int,
        cursor: RecommendationCursor,
    ) =
        timed("category") {
            page(category.route, page, cursor) {
                if (category == DramaCategory.COMIC) {
                    // 2026-12-18 桌面版实抓：漫剧不是分类 landpage，而是推荐流的 tab_type=36；
                    // 匿名 landpage 每页仍混竖屏（实测 5/24），走 signed feed 后匿名 14 条全横屏。
                    RecommendationFeed(
                        http, recommendationAccount, cursor,
                        playbackSession = feedSession ?: playbackSession,
                        tabType = "36",
                        accept = horizontalOnly(DramaCategory.COMIC),
                    ).page(page)
                } else {
                    RecommendationFeed(
                        http, recommendationAccount, cursor,
                        playbackSession = feedSession ?: playbackSession,
                        tabType = categoryFeedTabType(category),
                    ).page(page)
                }
            }
        }

    private fun categoryFeedTabType(category: DramaCategory): String =
        when (category) {
            DramaCategory.COMIC -> "36"
            DramaCategory.REAL -> "39"
            DramaCategory.AI -> "16"
        }

    override fun catalog(category: DramaCategory, page: Int) =
        repository.discover(category, page = page)

    override fun noteDisplayed(
        series: Series,
        cursor: RecommendationCursor,
        category: DramaCategory?,
    ) {
        if (closed.get()) return
        cursor.markSeen(series.id)
        // Update the shared snapshot immediately; disk persistence must not block D-pad input.
        startupCache?.saveCursor(cacheIdentity, category?.route ?: "recommend", cursor.snapshot())
    }

    override fun detail(series: Series) = timed("detail") { repository.detail(series.id) }

    private fun open(id: String, speculative: Boolean = false): OpenedStream =
        openStream(
            http,
            repository,
            id,
            currentQuality,
            CodecCapabilities::supports,
            recentSources,
            initialBytes = 32 * 1024,
            speculative = speculative,
            resilient = !speculative,
        ) {
            it == null || CodecCapabilities.supports(it)
        } ?: throw java.io.IOException("该作品暂时没有可试播的剧集")

    /** 试播集打开结果：流 + 实际集 id + 界面展示序号（1 起）。 */
    private data class OpenedTrial(
        val opened: OpenedStream,
        val episodeId: String,
        val displayIndex: Int,
    )

    // 第一集优先；bytevc2 锁定集（该集无电视可解码档）后移，最多探到第三集并回报实际序号。
    // 全部不可解时给确定性文案，不再报「暂时没有可试播的剧集」。
    private fun openTrialEpisode(series: Series, hint: TrialHint, speculative: Boolean): OpenedTrial {
        try {
            return OpenedTrial(timed("play-address") { open(hint.episodeId, speculative) }, hint.episodeId, 1)
        } catch (problem: NoPlayableQualityException) {
            val full = detail(series)
            val found =
                firstPlayableEpisode(full.episodes, 1) { open(it, speculative) }
                    ?: throw java.io.IOException("该剧暂无电视可解码的清晰度")
            return OpenedTrial(found.first, full.episodes[found.second], found.second + 1)
        }
    }

    override fun prepare(detail: Detail): TrialClip {
        if (detail.episodes.isEmpty()) throw java.io.IOException("该作品暂时没有可试播的剧集")
        val found =
            firstPlayableEpisode(detail.episodes, 0) { open(it) }
                ?: throw java.io.IOException("该剧暂无电视可解码的清晰度")
        return found.first.toTrialClip(detail, detail.episodes.size, found.second + 1)
    }

    private fun OpenedStream.toTrialClip(detail: Detail, count: Int, index: Int) =
        TrialClip(detail, video, count, track, index, rendition, tiers)

    override fun trial(series: Series): TrialClip = trial(series, speculative = false)

    private fun verifyTrialHint(series: Series): CachedTrialHint? {
        val full = detail(series)
        val first = full.episodes.firstOrNull() ?: return null
        val hint = TrialHint(first, full.episodes.size)
        val verified = CachedTrialHint(hint, android.os.SystemClock.elapsedRealtime())
        val updates = synchronized(trialHints) {
            trialHints[series.id] = verified
            while (trialHints.size > 72) trialHints.remove(trialHints.keys.first())
            // 顺带留下完整详情的 Series，试看返回的 TrialClip 用它带上收藏/热度，首页卡片可回填。
            if (full.series.followers > 0 || full.series.plays > 0 || full.series.hotScore > 0) {
                detailSeries[series.id] = full.series
                while (detailSeries.size > 24) detailSeries.remove(detailSeries.keys.first())
            }
            startupPages.filterValues { page -> page.items.any { it.id == series.id } }
                .map { (key, page) ->
                    val updated = page.copy(trialHints = page.trialHints + (series.id to hint))
                    startupPages[key] = updated
                    key to updated
                }
        }
        updates.forEach { (source, page) -> startupCache?.save(cacheIdentity, source, page) }
        return verified
    }

    private fun trial(series: Series, speculative: Boolean): TrialClip {
        val cached = synchronized(trialHints) { trialHints[series.id] }
            ?: verifyTrialHint(series)
            ?: throw java.io.IOException("该作品暂时没有可试播的剧集")
        val hint = cached.hint
        val openedTrial = try {
            openTrialEpisode(series, hint, speculative)
        } catch (problem: EmptyPlaybackResponseException) {
            // A catalog hint can be obsolete. Verify it once within the fast recovery window.
            val now = android.os.SystemClock.elapsedRealtime()
            val recentlyVerified = cached.verifiedAt?.let { now - it in 0 until 20_000L } == true
            if (speculative || recentlyVerified) throw problem
            val verified = verifyTrialHint(series)?.hint ?: throw problem
            if (verified.episodeId == hint.episodeId) throw problem
            openTrialEpisode(series, verified, false)
        }
        val shown = synchronized(trialHints) { detailSeries[series.id] } ?: series
        return openedTrial.opened.toTrialClip(
            Detail(shown, listOf(openedTrial.episodeId)),
            synchronized(trialHints) { trialHints[series.id] }?.hint?.episodeCount ?: hint.episodeCount,
            openedTrial.displayIndex,
        )
    }

    override fun shouldDeferPlaybackPrefetch(): Boolean = repository.shouldDeferPlaybackPrefetch()

    override fun episode(series: Series, index: Int): TrialClip {
        val full = detail(series)
        val id = full.episodes.getOrNull(index) ?: throw java.io.IOException("该集暂不可用")
        val opened = open(id)
        return opened.toTrialClip(full.copy(episodes = listOf(id)), full.episodes.size, index + 1)
    }

    override fun prefetchEpisode(series: Series, index: Int): TrialClip {
        val full = detail(series)
        val id = full.episodes.getOrNull(index) ?: throw java.io.IOException("该集暂不可用")
        val opened = open(id, speculative = true)
        try {
            opened.video.warm(512 * 1024)
            return opened.toTrialClip(full.copy(episodes = listOf(id)), full.episodes.size, index + 1)
        } catch (error: Throwable) { opened.video.close(); throw error }
    }

    // 后台只轻量准备一次，不消耗前台恢复额度；成功后立即交付视频索引。
    override fun preload(series: Series): TrialClip {
        val prepared = trial(series, speculative = true)
        try {
            prepared.video.warm(512 * 1024)
            return prepared
        } catch (error: Throwable) { prepared.close(); throw error }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Idle TLS socket closure may write close_notify. Never do it on Android's UI thread.
        Thread(
                {
                    http.dispatcher.cancelAll()
                    if (http.connectionPool !== feedPool) http.connectionPool.evictAll()
                    http.dispatcher.executorService.shutdown()
                },
                "hongguotv-feed-cleanup",
            )
            .start()
    }
}

internal enum class TrialStatus {
    BUFFERING,
    READY,
    ENDED,
    ERROR,
}

internal interface TrialPlayback {
    val view: View
    var status: ((TrialStatus) -> Unit)?

    fun load(clip: TrialClip, position: Long, autoplay: Boolean)

    fun setCurrentIndex(index: Int) {}

    fun queue(clip: TrialClip, index: Int) {}

    fun remove(seriesId: String) {}

    fun removeClip(clip: TrialClip) {}

    fun select(clip: TrialClip, position: Long, autoplay: Boolean): Boolean = false

    fun canPrefetch(): Boolean = true

    fun suspendPrefetch() {}

    fun pause()

    fun resume()

    fun restart()

    fun duration(): Long = 0

    fun position(): Long

    /**
     * 首页播放控制：跳转到本集指定位置（毫秒）。默认 no-op，保持既有测试替身兼容。
     */
    fun seekTo(position: Long) {}

    /**
     * 首页播放控制：即时调整倍速。默认 no-op，保持既有测试替身兼容。
     */
    fun setSpeed(speed: Float) {}

    fun clear()

    fun release()

    /** 播放器级错误（含错误码），供上层做解码经验学习；status(ERROR) 仍会触发。默认 no-op。 */
    var onError: ((PlaybackException) -> Unit)?
        get() = null
        set(_) {}
}

/** 试播自愈的迭代上限：竖屏首播通常 1080P→720P→480P 两轮收敛，3 轮留出余量。 */
internal const val TRIAL_SELF_HEAL_LIMIT = 3

/**
 * 试播自愈判定：解码类失败 + 有可学习的轨道信息 + 该剧本次会话自愈次数未达上限。网络类错误
 * 与缺失轨道（无法定位学习键）不自愈。
 */
internal fun shouldSelfHealTrial(
    errorCode: Int?,
    hasTrack: Boolean,
    attempts: Int,
): Boolean =
    errorCode != null &&
        errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED &&
        hasTrack &&
        attempts < TRIAL_SELF_HEAL_LIMIT

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class Media3TrialPlayback(context: Context, private var speed: Float = 1f, private val frame: VideoFrameMode = VideoFrameMode.FIT) : TrialPlayback {
    private var currentIndex = 0
    private var preloading = false
    private val preloadBuilder =
        DefaultPreloadManager.Builder(
                context,
                TargetPreloadStatusControl<Int, DefaultPreloadManager.PreloadStatus> { index ->
                    // Keep parsed tracks and existing samples during hand-off; NOT_PRELOADED clears
                    // them.
                    if (!preloading || index == currentIndex)
                        DefaultPreloadManager.PreloadStatus.TRACKS_SELECTED
                    else
                        when (index - currentIndex) {
                            1 -> DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(3000L)
                            -1 -> DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(1000L)
                            2,
                            3 -> DefaultPreloadManager.PreloadStatus.TRACKS_SELECTED
                            else -> null
                        }
                },
            )
            .setRenderersFactory(playbackRenderers(context))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2500, 10000, 500, 1000)
                    .setTargetBufferBytes(6 * 1024 * 1024)
                    // High-bitrate clips can fill the byte budget before enough playback time
                    // is buffered. Keep loading to the minimum duration to avoid a stall.
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
    private val preloadManager = preloadBuilder.build()
    private val player = preloadBuilder.buildExoPlayer().also { it.addAnalyticsListener(PlaybackDiagnostics("feed")) }
    private val items = linkedMapOf<String, MediaItem>()
    private val surface =
        PlayerView(context).apply {
            useController = false
            isFocusable = false
            resizeMode = when (frame) {
                VideoFrameMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                VideoFrameMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                VideoFrameMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
            setKeepContentOnPlayerReset(true)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            this.player = this@Media3TrialPlayback.player
        }

    override fun canPrefetch(): Boolean {
        val allowed = player.isPlaying && player.totalBufferedDuration >= 3000
        if (allowed != preloading) {
            preloading = allowed
            preloadManager.invalidate()
        }
        return allowed
    }

    override fun suspendPrefetch() {
        if (!preloading) return
        preloading = false
        preloadManager.invalidate()
    }

    override val view: View
        get() = surface

    override var status: ((TrialStatus) -> Unit)? = null
    override var onError: ((PlaybackException) -> Unit)? = null
    private var activeId: String? = null
    private var startedAt = 0L

    init {
        player.pauseAtEndOfMediaItems = true
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(
            object : Player.Listener {
                private fun active() =
                    activeId != null && player.currentMediaItem?.mediaId == activeId

                override fun onPlaybackStateChanged(value: Int) {
                    if (!active()) return
                    when (value) {
                        Player.STATE_BUFFERING -> status?.invoke(TrialStatus.BUFFERING)
                        Player.STATE_READY ->
                            status?.invoke(
                                if (player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                                    TrialStatus.READY
                                else TrialStatus.ERROR
                            )
                        Player.STATE_ENDED -> status?.invoke(TrialStatus.ENDED)
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (
                        active() &&
                            !playWhenReady &&
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                    )
                        status?.invoke(TrialStatus.ENDED)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (active()) {
                        // 先于 status(ERROR)：上层处理错误状态时需要已拿到错误码。
                        onError?.invoke(error)
                        status?.invoke(TrialStatus.ERROR)
                    }
                }

                override fun onRenderedFirstFrame() {
                    if (active())
                        android.util.Log.i(
                            "HongguoTV",
                            "Home first-frame elapsedMs=${android.os.SystemClock.elapsedRealtime()-startedAt}",
                        )
                }
            }
        )
    }

    private fun key(clip: TrialClip) = clip.detail.series.id + ":" + clip.episodeId

    private fun source(clip: TrialClip) =
        playbackSourceFactory { VideoDataSource(clip.video) }
            .createMediaSource(
                MediaItem.Builder()
                    .setMediaId(key(clip))
                    .setUri("hongguotv://trial/${clip.episodeId}")
                    .setMimeType(MimeTypes.VIDEO_MP4)
                    .build()
            )

    override fun setCurrentIndex(index: Int) {
        currentIndex = index
        preloading = false
        preloadManager.setCurrentPlayingIndex(index)
        preloadManager.invalidate()
    }

    private fun register(clip: TrialClip, index: Int): MediaItem =
        items.getOrPut(key(clip)) {
            val source = source(clip)
            preloadManager.add(source, index)
            source.mediaItem
        }

    private fun play(clip: TrialClip, position: Long, autoplay: Boolean) {
        surface.setKeepContentOnPlayerReset(true)
        val item = register(clip, currentIndex)
        activeId = key(clip)
        startedAt = android.os.SystemClock.elapsedRealtime()
        player.setMediaSource(
            checkNotNull(preloadManager.getMediaSource(item)),
            position.coerceAtLeast(0),
        )
        player.prepare()
        player.setPlaybackSpeed(speed)
        player.playWhenReady = autoplay
    }

    override fun load(clip: TrialClip, position: Long, autoplay: Boolean) =
        play(clip, position, autoplay)

    override fun queue(clip: TrialClip, index: Int) {
        register(clip, index)
        preloadManager.invalidate()
    }

    override fun remove(seriesId: String) {
        val id = items.keys.firstOrNull { it.startsWith("$seriesId:") } ?: return
        if (id != activeId) items.remove(id)?.let { preloadManager.remove(it) }
    }

    override fun removeClip(clip: TrialClip) {
        val id = key(clip)
        if (id != activeId) items.remove(id)?.let { preloadManager.remove(it) }
    }

    override fun select(clip: TrialClip, position: Long, autoplay: Boolean): Boolean {
        if (key(clip) !in items) return false
        play(clip, position, autoplay)
        return true
    }

    override fun pause() {
        player.pause()
        preloading = false
        preloadManager.invalidate()
    }

    override fun resume() = player.play()

    override fun restart() {
        player.seekTo(0)
        player.play()
    }

    override fun duration() = player.duration.coerceAtLeast(0)

    override fun position() = player.currentPosition.coerceAtLeast(0)

    override fun seekTo(position: Long) {
        val duration = player.duration
        if (duration > 0) player.seekTo(position.coerceIn(0, duration - 1)) else player.seekTo(position.coerceAtLeast(0))
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed
        player.setPlaybackSpeed(speed)
    }

    override fun clear() {
        // Leaving a series must not leave its last frame over another title or an error.
        surface.setKeepContentOnPlayerReset(false)
        activeId = null
        preloading = false
        player.stop()
        player.clearMediaItems()
        preloadManager.reset()
        items.clear()
    }

    override fun release() {
        status = null
        surface.player = null
        player.release()
        preloadManager.release()
        items.clear()
    }
}
