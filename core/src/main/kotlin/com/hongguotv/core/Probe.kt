package com.hongguotv.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

fun main(args: Array<String>) {
    FeedTrace.sink = { println(it) }
    // 诊断开关：--imported-identity 复现「安装旧桌面导入身份」的共享会话；
    // --profile-tag <tag> 固定画像跑对照组。
    val sharedImported = args.contains("--imported-identity")
    if (sharedImported) DesktopDeviceIdentity.install()
    args.indexOf("--profile-tag").takeIf { it >= 0 }?.let { at ->
        args.getOrNull(at + 1)?.let { PlaybackDeviceProfiles.selectForProbe(it) }
    }
    val repository = if (sharedImported) ContentRepository(playbackSession = PlaybackDeviceSession.shared)
    else if (args.contains("--http1")) ContentRepository(http = OkHttpClient.Builder()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build()) else ContentRepository()
    if (args.contains("--search-wire")) {
        searchWireProbe(repository, args)
        return
    }
    if (args.contains("--search-app")) {
        searchAppProbe(repository, args)
        return
    }
    if (args.contains("--suggest")) {
        searchSuggestProbe(repository, args)
        return
    }
    if (args.contains("--verify-series")) {
        verifySeries(repository, args)
        return
    }
    if (args.contains("--verify-fix")) {
        verifyFix(repository, args)
        return
    }
    if (args.contains("--play-tab")) {
        playTab(args)
        return
    }
    if (args.contains("--feed-scan")) {
        feedScan(repository, args)
        return
    }
    if (args.contains("--feed-series-scan")) {
        feedSeriesScan(repository, args)
        return
    }
    if (args.contains("--play-scan")) {
        playScan(args)
        return
    }
    if (args.contains("--producer-probe")) {
        producerProbe(args)
        return
    }
    if (args.contains("--play-dump")) {
        playDump(args)
        return
    }
    if (args.contains("--play-fetch")) {
        playFetch(repository, args)
        return
    }
    if (args.contains("--play-consist")) {
        playConsist(args)
        return
    }
    if (args.contains("--play-license")) {
        playLicense(args)
        return
    }
    if (args.contains("--play-android")) {
        playAndroid(args)
        return
    }
    if (args.contains("--play-matrix")) {
        playMatrix(args)
        return
    }
    if (args.contains("--feed-probe")) {
        feedProbe()
        return
    }
    if (args.contains("--feed-tab")) {
        val at = args.indexOf("--feed-tab")
        feedProbe(args.getOrNull(at + 1) ?: "16")
        return
    }
    if (args.contains("--feed-matrix")) {
        val at = args.indexOf("--feed-matrix")
        val cap = args.getOrNull(at + 1)?.takeIf { !it.startsWith("--") }
            ?: "C:/Temp/hgcap/run_baseline/cap.jsonl"
        feedMatrix(cap)
        return
    }
    if (args.contains("--feed-login")) {
        val at = args.indexOf("--feed-login")
        val har = args.getOrNull(at + 1)?.takeIf { !it.startsWith("--") }
            ?: "C:/Users/wowzh/Desktop/HttpShark12-3_18_49_42.har"
        feedLoginProbe(har)
        return
    }
    if (args.contains("--model-probe")) {
        modelProbe(args)
        return
    }
    if (args.contains("--v6-model")) {
        // 判定 V6 播放取址在匿名身份下是否真的可用（推荐页能否播放取决于这条）。
        val at = args.indexOf("--v6-model")
        val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --v6-model <videoId>")
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val identity = session.profile(repo.http)
            val profile = PlaybackDeviceProfiles.desktopV6
            val values = identity.values.toMap() + profile.fields
            val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
            val base = DesktopLinkV6.singleRequest(
                videoId, values, values.getValue("device_id"), System.currentTimeMillis(),
                cookie = identity.cookie, deviceToken = identity.deviceToken,
            )
            val request = when {
                args.contains("--no-medusa") -> base.newBuilder().removeHeader("x-medusa").build()
                args.contains("--no-helios") -> base.newBuilder().removeHeader("x-helios").build()
                else -> base
            }
            println(
                "v6-model headers; heliosLen=${request.header("x-helios")?.length}; " +
                    "medusaLen=${request.header("x-medusa")?.length}; " +
                    "stubLen=${request.header("x-ss-stub")?.length}; queryParams=${request.url.querySize}"
            )
            val line = runCatching {
                RequestScope.execute(client.newCall(request)) { response ->
                    val text = response.body?.string().orEmpty()
                    val renditions = runCatching { DesktopLinkV6.parse(text, videoId) }.getOrElse { emptyList() }
                    "http=${response.code}; bytes=${text.length}; renditions=${renditions.size}; " +
                        "codecs=${renditions.map { it.codec }.distinct().joinToString(",")}"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(80)}" }
            println("v6-model result; token=${identity.deviceToken.isNotBlank()}; $line")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--v6-detail-hybrid")) {
        // 头部混合实验：完全沿用抓包的头（含 token/cookie/trace-id），只把
        // x-helios/x-medusa/x-ss-stub 换成本进程生成的签名，判定空包来自「缺头」还是「签名」。
        val at = args.indexOf("--v6-detail-hybrid")
        val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --v6-detail-hybrid <seriesId>")
        val root = org.json.JSONObject(
            java.io.File("C:/Users/wowzh/Desktop/HttpShark12-3_18_49_42.har").readText()
        )
        val entries = root.getJSONObject("log").getJSONArray("entries")
        var capturedUrl = ""
        var capturedBody = ""
        val capturedHeaders = linkedMapOf<String, String>()
        for (i in 0 until entries.length()) {
            val request = entries.optJSONObject(i)?.optJSONObject("request") ?: continue
            if (!request.optString("url").contains("/novel/player/video_detail/v1/")) continue
            capturedUrl = request.optString("url")
            capturedBody = request.optJSONObject("postData")?.optString("text").orEmpty()
            val headers = request.optJSONArray("headers") ?: continue
            for (h in 0 until headers.length()) {
                val row = headers.optJSONObject(h) ?: continue
                val name = row.optString("name")
                if (name.lowercase() in setOf("host", "content-length", "connection", "accept-encoding")) continue
                capturedHeaders[name] = row.optString("value")
            }
            break
        }
        val query = capturedUrl.substringAfter('?', "").substringBefore('#')
        val values = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val key = java.net.URLDecoder.decode(pair.substringBefore('='), "UTF-8")
            values[key] = java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
        }
        val repo = ContentRepository()
        try {
            val signed = Signer(
                clock = { System.currentTimeMillis() },
                device = values,
                mobileV5 = false,
                desktopV6 = true,
            ).signPlayback("https://${DesktopLinkV6.HOST}/novel/player/video_detail/v1/", values,
                capturedBody.toByteArray(), now = System.currentTimeMillis())
            val builder = okhttp3.Request.Builder().url(signed.url)
            for ((k, v) in capturedHeaders) builder.header(k, v)
            signed.headers.forEach { (k, v) -> builder.header(k, v) }
            builder.post(capturedBody.toByteArray()
                .toRequestBody("application/json".toMediaType()))
            val line = runCatching {
                RequestScope.execute(repo.http.newCall(builder.build())) { response ->
                    val text = response.body?.string().orEmpty()
                    "http=${response.code}; bytes=${text.length}"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(80)}" }
            println("v6-detail-hybrid result; bodyMatch=${capturedBody.contains(seriesId)}; $line")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--v6-detail-login")) {
        // 判定详情接口是否强制登录：复用抓包里的 x-tt-token 与 Cookie（仅本机验证，
        // 不打印任何凭据），签名仍由本进程生成。返回非空即证明空包是登录态导致。
        val at = args.indexOf("--v6-detail-login")
        val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --v6-detail-login <seriesId>")
        val har = java.io.File("C:/Users/wowzh/Desktop/HttpShark12-3_18_49_42.har")
        val root = org.json.JSONObject(har.readText())
        val entries = root.getJSONObject("log").getJSONArray("entries")
        var token = ""
        var cookie = ""
        val captured = linkedMapOf<String, String>()
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val request = entry.optJSONObject("request") ?: continue
            val url = request.optString("url")
            if (!url.contains("/novel/player/video_detail/v1/")) continue
            val query = url.substringAfter('?', "").substringBefore('#')
            for (pair in query.split('&')) {
                val key = pair.substringBefore('=').let { java.net.URLDecoder.decode(it, "UTF-8") }
                val value = pair.substringAfter('=', "").let { java.net.URLDecoder.decode(it, "UTF-8") }
                if (key in setOf("device_id", "iid", "cdid", "oaid", "density_dpi")) captured[key] = value
            }
            val headers = request.optJSONArray("headers") ?: continue
            for (h in 0 until headers.length()) {
                val row = headers.optJSONObject(h) ?: continue
                when (row.optString("name").lowercase()) {
                    "x-tt-token" -> token = row.optString("value")
                    "cookie" -> cookie = row.optString("value")
                }
            }
            break
        }
        println("v6-detail-login creds; tokenPresent=${token.isNotBlank()}; cookiePresent=${cookie.isNotBlank()}")
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val identity = session.profile(repo.http)
            val profile = PlaybackDeviceProfiles.desktopV6
            // 登录 Cookie 由抓包提供；query 里的 device 字段仍用本机注册身份，避免身份串台。
            // 完整复刻抓包身份：token 与 device_id 必须同源，否则服务端按异常客户端回空包。
            val values = identity.values.toMap() + profile.fields + captured
            val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
            val request = DesktopLinkV6.detailRequest(
                seriesId, values, values.getValue("device_id"), System.currentTimeMillis(),
                cookie = cookie, deviceToken = token,
            )
            println("v6-detail-login identity; capturedDevice=${captured["device_id"]?.take(4)}…")
            val line = runCatching {
                RequestScope.execute(client.newCall(request)) { response ->
                    val text = response.body?.string().orEmpty()
                    val code = runCatching { org.json.JSONObject(text).optInt("code", -1) }.getOrDefault(-1)
                    val count = runCatching {
                        org.json.JSONObject(text).optJSONObject("data")
                            ?.optJSONObject("video_data")?.optJSONArray("video_list")?.length() ?: 0
                    }.getOrDefault(0)
                    "http=${response.code}; bytes=${text.length}; code=$code; videoList=$count"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(80)}" }
            println("v6-detail-login result; $line")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--detail-matrix2")) {
        // 版本族 × license 组合矩阵：社区实现（73932 + Android v5）能否在匿名身份下
        // 取到 multi_video_detail 的全量分集。body 用抓包/社区的 preload 形态。
        val at = args.indexOf("--detail-matrix2")
        val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --detail-matrix2 <seriesId>")
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val identity = session.profile(repo.http)
            val shrink = "W3siaW1hZ2VfdHlwZSI6MywiaW1hZ2Vfd2lkdGgiOjkwMCwic2hyaW5rX3R5cGUiOjN9LHsiaW1hZ2VfdHlwZSI6NCwiaW1hZ2Vfd2lkdGgiOjU0LCJzaHJpbmtfdHlwZSI6NH1d"
            val body = """{"biz_param":{"detail_page_version":0,"disable_digg_stat":false,""" +
                """"image_shrink_datas_str":"$shrink","need_all_video_definition":false,""" +
                """"need_mp4_align":false,"screen_width_px":"900","source":7,""" +
                """"use_os_player":false,"use_server_dns":false},"dr_scene":"preload","series_id":"$seriesId"}"""
            val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
            val forms = listOf(
                Triple("73932-v5", VendorConstants.device + mapOf(
                    "version_code" to "73932", "version_name" to "7.3.9.32",
                    "manifest_version_code" to "73932", "update_version_code" to "73932",
                    "pv_player" to "73932"), true),
                Triple("73932-desktopV6", VendorConstants.device + PlaybackDeviceProfiles.desktopV6.fields +
                    mapOf("version_code" to "73932", "version_name" to "7.3.9.32",
                        "manifest_version_code" to "73932", "update_version_code" to "73932",
                        "pv_player" to "73932"), false),
            )
            for ((label, base, mobile) in forms) {
                val values = LinkedHashMap(identity.values.toMap() + base)
                val protocol = LinkedHashMap<String, String>()
                for (key in listOf("need_personal_recommend","compliance_status","klink_egdi","device_type",
                    "channel","device_model","resolution","density_dpi","cdid","rom_version","app_name",
                    "app_version","os_version","language","version_code","version_name","iid","os_api",
                    "os","aid","update_version_code","device_id","device_platform","package",
                    "display_name","ssmix","device_brand","dragon_device_type","oaid")) {
                    values[key]?.let { protocol[key] = it }
                }
                protocol.putIfAbsent("density_dpi", values["dpi"] ?: "500")
                protocol.putIfAbsent("oaid", "")
                val signed = Signer(
                    clock = { System.currentTimeMillis() },
                    device = protocol,
                    mobileV5 = mobile,
                    desktopV6 = !mobile && label.contains("desktopV6"),
                ).signPlayback("https://${DesktopLinkV6.HOST}/novel/player/multi_video_detail/v1/",
                    protocol, body.toByteArray(), now = System.currentTimeMillis())
                val builder = okhttp3.Request.Builder().url(signed.url)
                signed.headers.forEach { (k, v) -> builder.header(k, v) }
                builder.header("User-Agent", VendorConstants.DESKTOP_V6_UA)
                builder.header("Content-Type", "application/json")
                builder.header("sdk-version", "2")
                builder.header("x-xs-from-web", "0")
                builder.header("x-vc-bdturing-sdk-version", "1.0.6")
                builder.header("passport-sdk-version", "1")
                if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
                builder.post(body.toByteArray().toRequestBody("application/json".toMediaType()))
                val line = runCatching {
                    RequestScope.execute(client.newCall(builder.build())) { response ->
                        val text = response.body?.string().orEmpty()
                        val code = runCatching { org.json.JSONObject(text).optInt("code", -1) }.getOrDefault(-1)
                        val count = runCatching {
                            val data = org.json.JSONObject(text).optJSONObject("data")
                            data?.optJSONObject(seriesId)?.optJSONObject("video_data")
                                ?.optJSONArray("video_list")?.length() ?: 0
                        }.getOrDefault(0)
                        "http=${response.code}; bytes=${text.length}; code=$code; videoList=$count"
                    }
                }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(80)}" }
                println("detail-matrix2 form=$label; $line")
                Thread.sleep(500)
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--v6-detail-matrix")) {
        // 详情接口形态矩阵：video_detail / multi_video_detail 两条匿名路径各发一次，
        // 打印 HTTP 码、正文长度与业务码，用于区分「签名不过」与「必须登录」。
        val at = args.indexOf("--v6-detail-matrix")
        val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --v6-detail-matrix <seriesId>")
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val identity = session.profile(repo.http)
            val profile = PlaybackDeviceProfiles.desktopV6
            val values = identity.values.toMap() + profile.fields
            val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
            val shrink = "W3siaW1hZ2VfdHlwZSI6MywiaW1hZ2Vfd2lkdGgiOjkwMCwic2hyaW5rX3R5cGUiOjN9LHsiaW1hZ2VfdHlwZSI6NCwiaW1hZ2Vfd2lkdGgiOjU0LCJzaHJpbmtfdHlwZSI6NH1d"
            val preloadBody = """{"biz_param":{"detail_page_version":0,"disable_digg_stat":false,""" +
                """"image_shrink_datas_str":"$shrink","need_all_video_definition":false,""" +
                """"need_mp4_align":false,"screen_width_px":"900","source":7,""" +
                """"use_os_player":false,"use_server_dns":false},"dr_scene":"preload","series_id":"$seriesId"}"""
            val bodies = listOf(
                "/novel/player/multi_video_detail/v1/" to preloadBody,
                "/novel/player/video_detail/v1/" to
                    """{"series_id":"$seriesId","biz_param":{"source":4,"from_video_id":"","video_id_type":1,"detail_page_version":1}}""",
            ) + (args.getOrNull(at + 2)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }?.let { albumId ->
                listOf("/novel/player/album_detail/v1/" to
                    """{"album_id":"$albumId","biz_param":{"source":4},"need_video_detail_info":true}""")
            } ?: emptyList()) + listOf(
                "/novel/player/multi_video_detail/v1/" to
                    """{"series_id":"$seriesId","biz_param":{"source":7}}""",
                "/novel/player/album_detail/v1/" to
                    """{"album_id":"$seriesId","biz_param":{"source":4},"need_video_detail_info":true}""",
            )
            for ((path, body) in bodies) {
                val request = DesktopLinkV6.request(
                    path, body.toByteArray(), values, values.getValue("device_id"),
                    System.currentTimeMillis(), cookie = identity.cookie,
                    deviceToken = identity.deviceToken,
                )
                val line = runCatching {
                    RequestScope.execute(client.newCall(request)) { response ->
                        val text = response.body?.string().orEmpty()
                        val code = runCatching { org.json.JSONObject(text).optInt("code", -1) }.getOrDefault(-1)
                        val videoList = runCatching {
                            org.json.JSONObject(text).optJSONObject("data")
                                ?.optJSONObject("video_data")?.optJSONArray("video_list")?.length() ?: 0
                        }.getOrDefault(0)
                        "http=${response.code}; bytes=${text.length}; code=$code; videoList=$videoList"
                    }
                }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(80)}" }
                println("v6-matrix path=$path; token=${identity.deviceToken.isNotBlank()}; $line")
                Thread.sleep(400)
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--detail-check")) {
        val at = args.indexOf("--detail-check")
        val id = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) } ?: error("用法: --detail-check <seriesId>")
        val started = System.currentTimeMillis()
        try {
            val detail = repository.detail(id)
            println("detail-check ok; episodes=${detail.episodes.size}; title=${detail.series.title.take(24)}; first=${detail.episodes.firstOrNull()}; ms=${System.currentTimeMillis() - started}")
        } catch (error: Exception) {
            println("detail-check FAIL; ${error.javaClass.simpleName}: ${error.message}")
        }
        return
    }
    if (args.contains("--detail-v138")) {
        val at = args.indexOf("--detail-v138")
        val ids = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9,]{1,200}")) } ?: error("用法: --detail-v138 <seriesId[,seriesId]>")
        val session = PlaybackDeviceSession()
        val base = ContentRepository(playbackSession = session)
        val identity = session.profile(base.http)
        val start = System.currentTimeMillis()
        val request = DesktopDetailV38.request(identity, ids.split(","), start,
            withCookie = !args.contains("--nocookie"))
        val http = okhttp3.OkHttpClient.Builder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
        val line = runCatching {
            RequestScope.execute(http.newCall(request)) { resp ->
                val text = resp.body?.string().orEmpty()
                val parsed = runCatching { DesktopLinkV6.parseDetail(text, ids.split(",").first()) }
                val d = parsed.getOrNull()
                "http=${resp.code}; bytes=${text.length}; episodes=${d?.episodes?.size}; title=${d?.title?.take(20)}; err=${parsed.exceptionOrNull()?.message}"
            }
        }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(120)}" }
        println("detail-v138; $line")
        return
    }
    if (args.contains("--v6-detail")) {
        // V6 详情接口探针：验证 openHarmony/74732 画像 + 279266862 license 的签名能否
        // 取到全量分集（视频详情 `POST /novel/player/video_detail/v1/`）。
        // 输出仅含集数与首集长度，不打印地址、签名或凭据。
        val at = args.indexOf("--v6-detail")
        val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
            ?: error("用法: --v6-detail <seriesId>")
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val identity = session.profile(repo.http)
            val profile = PlaybackDeviceProfiles.desktopV6
            val values = identity.values.toMap() + profile.fields
            val request = DesktopLinkV6.detailRequest(
                seriesId, values, values.getValue("device_id"), System.currentTimeMillis(),
                cookie = identity.cookie, deviceToken = identity.deviceToken,
            )
            val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
            val text = DesktopLinkV6.fetch(client, request)
            val detail = DesktopLinkV6.parseDetail(text, seriesId)
            println(
                "v6-detail ok; bytes=${text.length}; title=${detail.title}; " +
                    "episodes=${detail.episodes.size}; episodeCnt=${detail.episodeCount}; " +
                    "firstLen=${detail.episodes.firstOrNull()?.length ?: 0}; " +
                    "firstIndex=${detail.episodes.firstOrNull()?.take(4)}"
            )
        } catch (problem: Exception) {
            println("v6-detail error=${problem.javaClass.simpleName}: ${problem.message?.take(160)}")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--issue61")) {
        try {
            for (keyword in listOf("无限白粥", "朕可是忠臣", "无限白粥")) {
                val found = repository.searchAll(keyword)
                println("keyword=$keyword; matches=${found.items.map { it.title to it.id }}")
                for (series in found.items.take(1)) {
                    val detail = repository.detail(series.id)
                    println("series=${series.title}; episodes=${detail.episodes.size}")
                    for (id in detail.episodes.take(2)) {
                        try {
                            val ladder = repository.streamLadderWithCompatibility(id)
                            println("episode=$id; renditions=${ladder.renditions.size}")
                            val stream = ladder.renditions.first().toStreamInfo()
                            RemoteVideo(repository.http, stream).use { video ->
                                video.prepare()
                                println("episode=$id; bytes=${video.read(0, 65536).size}")
                            }
                        } catch (e: Exception) {
                            println("episode=$id; error=${e.javaClass.simpleName}; message=${e.message?.replace(Regex("https?://[^\\s]+"), "[url]")}")
                        }
                    }
                }
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--registered-model")) {
        // 2026-11-23：--signmatrix 只测过「带完整签名(含 x-helios/x-medusa)的详情页 POST」
        // 与「无签名 GET video_tab」；GitHub 多方(aquanstudy 3.9 / sunnysky123 /
        // miaoxiaohu 0.9.70 / zhenguojian)记录 2026-10-27 起的有效形态是
        // 「已注册匿名设备 + 详情页批量 POST multi_video_model/v1(无 dr_scene、query 无 ts)
        //   + 无签名或仅 4 头(x-gorgon/khronos/ladon/argus)签名」。本形态此前从未实测。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val ids = args.filter { it.matches(Regex("[0-9]{1,30}")) }
            val episodes =
                if (ids.isNotEmpty()) ids else {
                    listOfNotNull(
                        repo.home().items.getOrNull(0)?.id?.let { repo.detail(it).episodes.firstOrNull() },
                        repo.home().items.getOrNull(1)?.id?.let { repo.detail(it).episodes.firstOrNull() },
                    )
                }
            check(episodes.isNotEmpty()) { "用法: --registered-model [episodeId...]" }
            // 0) 注册身份诊断：GitHub 多方强调「device_register 成功」是能出模型的前提。
            val profile = session.profile(repo.http)
            println(
                "registered-model identity; device_id=${profile.values["device_id"]?.take(4)}…; " +
                    "iid=${profile.values["iid"]?.take(4)}…; cookieKeys=${profile.cookie.split(";").map { it.trim().substringBefore("=") }.filter { it.isNotBlank() }}",
            )
            val forms = listOf("unsigned", "unsigned_nocookie", "unsigned_newver", "unsigned_level3", "four_header", "full_signed", "unsigned_random")
            for (host in PlayRetryPlan.hosts) {
                for (form in forms) {
                    Thread.sleep(350)
                    println(
                        "registered-model host=${PlayRetryPlan.tag(host)}; form=$form; episode=${episodes.first()}; " +
                            registeredModelProbe(repo.http, session, host, form, episodes.first()),
                    )
                }
            }
            // 1) 项目自带 legacy 详情页批量链路（PHOENIX_URL，无 dr_scene，PlayerSigner 四头，
            //    已注册设备）——与 GitHub 验证形态最接近，验证它当前能否直接出档位。
            Thread.sleep(350)
            val legacy =
                try {
                    val ladder = repo.legacyStreamLadderWithCompatibility(episodes.first())
                    "renditions=${ladder.renditions.size}; codecs=${ladder.renditions.map { it.codec }.distinct()}"
                } catch (problem: Exception) {
                    "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
                }
            println("registered-model legacy_chain; episode=${episodes.first()}; $legacy")
            // 2) 2026-11-23 桌面端 v1.2.32 对照结论（已用同时刻 PC 探针验证，不再重复发请求）：
            //    桌面端 device.json = Xiaomi14/73932/xiaomi_8662_64/Android14 且带登录 Cookie；
            //    TV 固定画像 = Redmi/71332/update_64/Android16。两者连同「桌面登录 Cookie +
            //    device_token + 当天真实 video_id + default/v1/player/v1/详情批量」共 24 种组合，
            //    在本机出口全部 HTTP 200 / 0B。即放行开关是「设备身份 + TLS 指纹 + 完整签名」，
            //    不是单一端点或参数。故生产修复改为 BackupPlayback 的备用设备池 + 多端点 +
            //    多签名模式（真机指纹不同才有命中机会），而非在此无限枚举形态。
        } finally {
            repo.http.connectionPool.evictAll(); repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll(); repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--verify-tv-playback")) {
        var failures = 0
        var verified = 0
        try {
            val home = repository.home()
            for ((seriesIndex, series) in home.items.take(2).withIndex()) {
                val detail = repository.detail(series.id)
                println("tv series=${detail.series.title}; episodes=${detail.episodes.size}")
                for ((index, id) in detail.episodes.take(2).withIndex()) {
                    try {
                        val ladder = repository.streamLadderWithCompatibility(id)
                        val rendition = ladder.playbackOrder(720) { it.codec.lowercase() in listOf("h264", "h265", "avc", "hevc") }.first()
                        RemoteVideo(repository.http, rendition.toStreamInfo()).use { remote ->
                            remote.prepare()
                            val file = java.io.File("/tmp/hongguo-tv-$seriesIndex-$index.mp4")
                            file.outputStream().use { output ->
                                var offset = 0L
                                while (offset < remote.total) {
                                    val bytes = remote.read(offset, minOf(1024 * 1024L, remote.total - offset).toInt())
                                    check(bytes.isNotEmpty())
                                    output.write(bytes)
                                    offset += bytes.size
                                }
                            }
                            println("tv episode=${index + 1}; quality=${rendition.quality}; codec=${rendition.codec}; bytes=${remote.total}; file=$file")
                            verified++
                        }
                    } catch (error: Exception) {
                        failures++
                        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
                        fun report(problem: Throwable) {
                            if (!seen.add(problem) || seen.size > 20) return
                            println("tv failure=${problem.javaClass.simpleName}; trace=" + when (problem) {
                                is EmptyPlaybackResponseException -> problem.detail
                                is PlaybackDiagnosticException -> problem.detail
                                else -> "unavailable"
                            })
                            problem.cause?.let(::report)
                            problem.suppressed.forEach(::report)
                        }
                        report(error)
                        if (args.contains("--fail-fast")) throw error
                    }
                }
            }
            println("tv summary verified=$verified; failed=$failures")
            check(verified > 0 && failures == 0) { "TV playback verification failed ($failures failures)" }
        } finally { repository.http.connectionPool.evictAll(); repository.http.dispatcher.executorService.shutdown() }
        return
    }
    if (args.contains("--verify-playback")) {
        val at = args.indexOf("--verify-playback")
        val seriesId = args.getOrNull(at + 1) ?: error("用法: --verify-playback <seriesId> [count]")
        val count = args.getOrNull(at + 2)?.toIntOrNull()?.coerceIn(1, 5) ?: 2
        try {
            val detail = repository.detail(seriesId)
            println("verify title=${detail.series.title}; episodes=${detail.episodes.size}")
            detail.episodes.take(count).forEachIndexed { index, id ->
                val stream = repository.stream(id, 720)
                RemoteVideo(repository.http, stream).use { remote ->
                    remote.prepare()
                    val first = remote.read(0, minOf(remote.total, 1024 * 1024).toInt())
                    val tail = remote.read((remote.total - 65536).coerceAtLeast(0), minOf(remote.total, 65536).toInt())
                    check(first.size > 8 && String(first, 4, 4) == "ftyp" && tail.isNotEmpty())
                    println("verify episode=${index + 1}; quality=${stream.quality}; mediaBytes=${remote.total}; head=${first.size}; tail=${tail.size}; mp4=true")
                }
            }
        } finally { repository.http.connectionPool.evictAll(); repository.http.dispatcher.executorService.shutdown() }
        return
    }
    if (args.contains("--category-recommendations")) {
        try {
            for (category in listOf(DramaCategory.COMIC, DramaCategory.REAL)) {
                val cursor = RecommendationCursor()
                val feed = RecommendationFeed(repository.http, cursor = cursor, category = category)
                val first = feed.page(1)
                val second = feed.page(2)
                val fresh = second.items.count { row -> first.items.none { it.id == row.id } }
                check(first.items.isNotEmpty() && fresh > 0)
                val detail = repository.detail(first.items.first().id)
                check(detail.episodes.isNotEmpty())
                first.trialHints[first.items.first().id]?.let {
                    check(it.episodeId == detail.episodes.first())
                    check(it.episodeCount == detail.episodes.size)
                }
                println("category=${category.name}; directTrialHints=${first.trialHints.size}")
                if (args.contains("--prepare-video")) {
                    val remote =
                        RemoteVideo(
                            repository.http,
                            repository.stream(detail.episodes.first(), 720),
                        )
                    try {
                        remote.prepare()
                        check(remote.total > 0)
                        println("category=${category.name}; videoPrepared=true")
                    } finally {
                        remote.close()
                    }
                }
                println(
                    "category=${category.name}; first=${first.items.size}; second=${second.items.size}; new=$fresh; detailEpisodes=${detail.episodes.size}"
                )
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--feed-heat")) {
        feedHeat(repository)
        return
    }
    if (args.contains("--recommendations")) {
        try {
            val cursor = RecommendationCursor()
            val feed = RecommendationFeed(repository.http, cursor = cursor)
            val first = feed.page(1)
            val second = feed.page(2)
            val new = second.items.count { row -> first.items.none { it.id == row.id } }
            check(first.items.isNotEmpty() && second.items.isNotEmpty() && new > 0)
            val refreshed = RecommendationFeed(repository.http, cursor = cursor.nextBatch()).page(1)
            val initial = first.items.first()
            val hint = first.trialHints[initial.id]
            if (hint != null) {
                val detail = repository.detail(initial.id)
                check(hint.episodeId == detail.episodes.first())
                check(hint.episodeCount == detail.episodes.size)
            }
            println("recommendationDirectTrialHints=${first.trialHints.size}")
            println(
                "officialFeed=true; first=${first.items.size}; second=${second.items.size}; new=$new; firstMore=${first.hasMore}; secondMore=${second.hasMore}; refreshed=${refreshed.items.size}; authenticated=false"
            )
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--discovery")) {
        try {
            for (category in DramaCategory.entries) {
                val first = repository.discover(category)
                val info = checkNotNull(first.discovery)
                check(first.items.isNotEmpty() && info.topics.isNotEmpty())
                val topic = info.topics.first()
                val filtered = repository.discover(category, topic.id)
                val second = repository.discover(category, topic.id, 2)
                check(filtered.items.isNotEmpty() && second.items.isNotEmpty())
                check(filtered.items.map { it.id } != second.items.map { it.id })
                println(
                    "category=${category.route}; topics=${info.topics.joinToString { it.label }}; first=${first.items.size}; filtered=${filtered.items.size}; secondPage=${second.items.size}; totalPages=${info.totalPages}"
                )
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--tv-rankings")) {
        try {
            for (board in RankBoard.entries) {
                val snapshot = repository.rankSnapshot(board)
                check(snapshot.items.isNotEmpty()) { "Empty ${board.name} board" }
                println(
                    "board=${board.name}; items=${snapshot.items.size}; topics=${snapshot.topics.joinToString(",")}; ranks=${snapshot.ranking.positions.values.mapNotNull { it.rank }.minOrNull()}..${snapshot.ranking.positions.values.mapNotNull { it.rank }.maxOrNull()}"
                )
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--issue38")) {
        // 复现 issue #38「播放信息接口返回空响应」：同一请求构造下对比设备身份、device_level、
        // 备选 host 与时钟偏差。输出仅含计数与档位元数据，不打印地址与凭据。
        val sessionA = PlaybackDeviceSession()
        val sessionB = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = sessionB)
        try {
            val keyword =
                args.getOrNull(args.indexOf("--issue38") + 1)?.takeIf { !it.startsWith("--") }
                    ?: "美人替嫁祁王"
            val found =
                runCatching { repo.search(keyword) }.getOrElse { repo.searchAll(keyword) }
            val series =
                found.items.firstOrNull { it.title == "春色韫韫，美人替嫁祁王" }
                    ?: found.items.firstOrNull { "美人替嫁祁王" in it.title }
            checkNotNull(series) { "search=${found.items.size}; no match for $keyword" }
            println("issue38 series=${series.title}; id=${series.id}")
            val detail = repo.detail(series.id)
            println("issue38 episodes=${detail.episodes.size}")
            val episode8 = detail.episodes.getOrNull(7) ?: detail.episodes.first()
            val targets =
                listOfNotNull(
                    detail.episodes.getOrNull(0)?.let { "ep1" to it },
                    "ep8" to episode8,
                )
            val identityA = sessionA.profile(repo.http)
            println(
                "issue38 identity=A; storeRegion=${Regex("store-region=([^;]+)").find(identityA.cookie)?.groupValues?.get(1) ?: "none"}"
            )
            for ((label, episodeId) in targets) {
                for (level in listOf(1, 3)) {
                    println(
                        "issue38 probe=$label; level=$level; ${playerProbe(repo.http, sessionA, episodeId, level, PLAYER_HOST_PRIMARY)}"
                    )
                }
            }
            // 失效分集 id 假设：收藏/历史里可能保存着下架或重发前的旧 id。
            println(
                "issue38 probe=bogus; level=1; ${playerProbe(repo.http, sessionA, "1", 1, PLAYER_HOST_PRIMARY)}"
            )
            for (host in PLAYER_HOST_FALLBACKS) {
                println(
                    "issue38 host=$host; ${playerProbe(repo.http, sessionA, episode8, 1, host)}"
                )
            }
            // 端到端：与线上 streamLadder 完全一致（repository 自持身份 B，含三次退避重试）。
            try {
                val ladder = repo.streamLadder(episode8)
                println(
                    "issue38 e2e=ok; tiers=${ladder.renditions.size}; codecs=${ladder.renditions.joinToString { it.codec }}"
                )
            } catch (problem: Exception) {
                println(
                    "issue38 e2e=FAILED; ${problem.javaClass.simpleName}; ${problem.message?.take(120)}"
                )
            }
            // 身份标记实验：被标记身份是否持续失败、新身份是否立即恢复。
            println(
                "issue38 again=B1; ${playerProbe(repo.http, sessionB, episode8, 1, PLAYER_HOST_PRIMARY)}"
            )
            println(
                "issue38 again=B2; ${playerProbe(repo.http, sessionB, episode8, 1, PLAYER_HOST_PRIMARY)}"
            )
            val sessionC = PlaybackDeviceSession()
            println(
                "issue38 again=C1; ${playerProbe(repo.http, sessionC, episode8, 1, PLAYER_HOST_PRIMARY)}"
            )
            val identityC = sessionC.profile(repo.http)
            println(
                "issue38 identity=C; storeRegion=${Regex("store-region=([^;]+)").find(identityC.cookie)?.groupValues?.get(1) ?: "none"}"
            )
            println(
                "issue38 again=B3; ${playerProbe(repo.http, sessionB, episode8, 1, PLAYER_HOST_PRIMARY)}"
            )
            // 窗口捕捉：2 分钟内每 ~4 秒轮询三条路径（主 host 复用连接 / 主 host 新连接 /
            // 备 host 新连接）。空响应窗口出现时，当场可见哪条路径能逃出去。
            val deadline = System.currentTimeMillis() + 120_000
            var cycle = 0
            var empties = 0
            while (System.currentTimeMillis() < deadline) {
                cycle++
                val marks =
                    listOf(
                            playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_PRIMARY),
                            playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_PRIMARY, fresh = true),
                            playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_FALLBACKS.first(), fresh = true),
                        )
                        .map { if (it.contains("EMPTY")) "E" else "." }
                empties += marks.count { it == "E" }
                if (marks.any { it == "E" })
                    println(
                        "issue38 window; cycle=$cycle; pooled=${marks[0]}; fresh=${marks[1]}; altHost=${marks[2]}"
                    )
                Thread.sleep(3000)
            }
            println("issue38 windowSummary; cycles=$cycle; empties=$empties")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--tab-matrix")) {
        // 2026-11-02 video_tab 切换后续（方案 C）：官方现行 GET /reading/bookapi/video_tab/
        // multi_video_model/v1/ 现状只给 bytevc2 低档 + bytevc1 1080P，竖屏 1080x1920 超出
        // 电视解码上限且降无可降。跑请求参数矩阵（use_os_player / need_mp4_align / source /
        // video_id_type / device_level 等），目标找回低档 bytevc1 供给。可选位置参数指定集 id；
        // 命中可解档（* = max(w,h)≤1088）的非 base 变体用其余样本复核。输出仅含档位元数据，
        // 不打印地址与凭据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val explicit = args.firstOrNull { it.matches(Regex("[0-9]{1,30}")) }
            val samples =
                if (explicit != null) {
                    listOf("explicit" to explicit)
                } else {
                    repo.home().items.take(3).mapNotNull { item ->
                        runCatching { repo.detail(item.id).episodes.firstOrNull() }
                            .getOrNull()
                            ?.let { item.id to it }
                    }
                }
            check(samples.isNotEmpty()) { "no samples" }
            val firstEpisode = samples.first().second
            val base = tabBaseParams()
            val variants: List<Pair<String, Map<String, String>>> =
                listOf(
                    "base" to base,
                    "use_os_player=1" to base + ("use_os_player" to "1"),
                    "need_mp4_align=1" to base + ("need_mp4_align" to "1"),
                    "os1+mp4a1" to base + mapOf("use_os_player" to "1", "need_mp4_align" to "1"),
                    "use_os_player=true" to base + ("use_os_player" to "true"),
                    "need_all=0" to base + ("need_all_video_definition" to "0"),
                    "device_level=0" to base + ("device_level" to "0"),
                    "device_level=3" to base + ("device_level" to "3"),
                    "source=1" to base + ("source" to "1"),
                    "source=2" to base + ("source" to "2"),
                    "video_id_type=1" to base + ("video_id_type" to "1"),
                    "from_video_id=self" to base + ("from_video_id" to firstEpisode),
                )
            val results = mutableListOf<Pair<String, List<String>>>()
            var matrixIndex = 0
            for ((name, extra) in variants) {
                if (matrixIndex > 0) Thread.sleep(400)
                val line = tabProbe(repo.http, session, firstEpisode, extra)
                results += name to listOf(line)
                println("tab-matrix variant=$name; episode=$firstEpisode; $line")
                matrixIndex++
            }
            val winners =
                results
                    .filter { (_, lines) -> lines.any { row -> row.substringAfter("renditions=").split(",").any { it.endsWith("*") } } }
                    .map { it.first }
            for ((label, episode) in samples.drop(1)) {
                Thread.sleep(400)
                println("tab-matrix confirm=base; label=$label; episode=$episode; ${tabProbe(repo.http, session, episode, base)}")
                for (name in winners.take(3)) {
                    Thread.sleep(400)
                    val extra = variants.first { it.first == name }.second
                    println(
                        "tab-matrix confirm=$name; label=$label; episode=$episode; ${tabProbe(repo.http, session, episode, extra)}"
                    )
                }
            }
            println(
                "tab-matrix bookapiOldPath; episode=$firstEpisode; ${tabOldPathProbe(repo.http, session, firstEpisode)}"
            )
            println("tab-matrix winners=$winners")
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--tab-fallback")) {
        // 2026-11-02 探针后续：video_tab 的低档编码供给按内容决定（部分剧集低档只发 bytevc2，
        // 参数无法改变）。验证两条候选出路：① 全新设备身份是否改变该内容的编码供给；
        // ② 模型内 fallback_api 遗留端点（历史上供系统播放器的兼容供给）现在的档位与编码。
        // 输出仅含档位元数据与 fallback URL 的 host/path 形状，不含查询与凭据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val ids = args.filter { it.matches(Regex("[0-9]{1,30}")) }
            val targets =
                if (ids.isNotEmpty()) {
                    ids
                } else {
                    listOfNotNull(
                        repo.home().items.firstOrNull()?.id?.let { repo.detail(it).episodes.firstOrNull() },
                    )
                }
            check(targets.isNotEmpty()) { "no targets" }
            for (episode in targets) {
                println("tab-fallback episode=$episode; tab=${tabProbe(repo.http, session, episode, tabBaseParams())}")
                val model = tabModelRaw(repo.http, session, episode)
                val fallback = model?.fallbackUrl()
                println(
                    "tab-fallback fallbackApi=" +
                        (fallback?.let { Regex("https://([^/]+)(/[^?]*)").find(it)?.let { m -> "${m.groupValues[1]}${m.groupValues[2]}" } } ?: "MISSING"),
                )
                if (fallback != null && fallback.startsWith("https://"))
                    println("tab-fallback legacy=${legacyProbe(repo.http, fallback)}")
            }
            val sessionB = PlaybackDeviceSession()
            println(
                "tab-fallback freshIdentity; episode=${targets.first()}; ${tabProbe(repo.http, sessionB, targets.first(), tabBaseParams())}"
            )
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--tab-episodes")) {
        // 2026-11-02 探针后续：编码供给按内容锁定（bytevc1 剧集全档 bytevc1，bytevc2 剧集低档
        // bytevc2 + bytevc1 1080P）。验证锁定粒度是剧还是集：同剧前 N 集逐集探 base 参数。
        // 输出仅含档位元数据，不含地址与凭据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val seriesId =
                args.firstOrNull { it.matches(Regex("[0-9]{1,30}")) }
                    ?: error("用法: --tab-episodes <seriesId> [count]")
            val count =
                args.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 4
            val detail = repo.detail(seriesId)
            println("tab-episodes series=$seriesId; title=${detail.series.title}; episodes=${detail.episodes.size}")
            for (episode in detail.episodes.take(count)) {
                Thread.sleep(400)
                println("tab-episodes episode=$episode; ${tabProbe(repo.http, session, episode, tabBaseParams())}")
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--ladder")) {
        // 正式链路探针：streamLadder = GET video_tab 失效时回退签名 POST multi_video_model。
        // 输出仅含档位元数据，不含地址与凭据。
        val idx = args.indexOf("--ladder")
        val episodeId = args.getOrNull(idx + 1) ?: error("用法: --ladder <episodeId>")
        val repository = ContentRepository()
        try {
            val ladder = repository.streamLadder(episodeId)
            if (ladder.renditions.isEmpty()) {
                println("ladder episode=$episodeId; result=EMPTY")
            } else {
                for (r in ladder.renditions) {
                    println(
                        "ladder episode=$episodeId; q=${r.quality}; codec=${r.codec}; " +
                            "${r.width}x${r.height}"
                    )
                }
            }
        } catch (e: Exception) {
            println("ladder episode=$episodeId; error=${e.message?.take(150)}; trace=${(e as? EmptyPlaybackResponseException)?.detail.orEmpty()}")
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--signmatrix")) {
        // 2026-11-06 结论仲裁：main 注释称旧 POST 接口「带完整签名头也全空」，2026-11-05 实测
        // 却是「带 x-gorgon/x-helios/x-medusa 签名 POST 恢复五档」，且 0.1.22 线上仍偶发空响应。
        // 四形态同窗口交织对照（轮次按 form 展开使同一时间窗覆盖全部形态，避免时段波动误判）：
        // get_unsigned（无签名 GET，2026-11-05 起被验签短路）/ get_signed（官方 0.1.22 主路径）/
        // post_signed（官方 playbackRequest 形态，带 Cookie 与 x-ss-stub）/ post_playback
        // （fork 备用形态，无 Cookie/stub，带 store-region 头）。末轮换全新身份复测，
        // 区分「形态差异」与「身份屏蔽」。输出仅含档位元数据，不含地址与凭据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        val forms =
            listOf(
                "get_unsigned", "get_signed", "post_signed", "post_playback",
                "post_nocookie", "post_nostub", "post_playback_v",
            )
        try {
            val ids = args.filter { it.matches(Regex("[0-9]{1,30}")) }
            val episodes =
                if (ids.isNotEmpty()) {
                    ids
                } else {
                    listOfNotNull(
                        repo.home().items.getOrNull(0)?.id?.let { repo.detail(it).episodes.firstOrNull() },
                        repo.home().items.getOrNull(1)?.id?.let { repo.detail(it).episodes.firstOrNull() },
                    )
                }
            check(episodes.isNotEmpty()) { "用法: --signmatrix [episodeId...]（缺省取首页前两部剧的首集）" }
            for (round in 1..3) {
                val episode = episodes[(round - 1) % episodes.size]
                for (form in forms) {
                    println(
                        "signmatrix round=$round; form=$form; episode=$episode; " +
                            signedProbe(repo.http, session, form, episode),
                    )
                    Thread.sleep(2000)
                }
            }
            val fresh = PlaybackDeviceSession()
            for (form in forms) {
                println(
                    "signmatrix fresh; form=$form; episode=${episodes.first()}; " +
                        signedProbe(repo.http, fresh, form, episodes.first()),
                )
                Thread.sleep(2000)
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--novel-batch")) {
        // 2026-11-02 逆向发现（红果 7.3.9.32 classes8）：官方 PlayerApiService.getVideoModelRx
        // 现行使用 `POST /novel/player/video_model/v1/`（KMP 批量 body：biz_param +
        // mixed_video_id_map），与已死的 multi_video_model 同族但从未实测。逐 host 探该路径
        // 在 bytevc2 样本集上的供给，device_level 1/3 各一发。输出仅含档位元数据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val episodes = args.filter { it.matches(Regex("[0-9]{1,30}")) }
            check(episodes.isNotEmpty()) { "用法: --novel-batch <episodeId> [episodeId2...]" }
            for (level in listOf(1, 3)) {
                for (host in PlayRetryPlan.hosts) {
                    Thread.sleep(400)
                    println(
                        "novel-batch level=$level; host=${PlayRetryPlan.tag(host)}; " +
                            novelBatchProbe(repo.http, session, host, level, episodes.take(1))
                    )
                }
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--tab-ua")) {
        // 2026-11-02 探针后续：bytevc2 供给按集锁定且参数无法改变。最后一条线索——服务端可能
        // 按 UA 版本号推断客户端 VVC 能力（71532=7.3.5.32 自带 VVC 解码器），旧版本 UA 可能
        // 回退 bytevc1 供给。逐个 UA 探同一集。输出仅含档位元数据，不含地址与凭据。
        val session = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = session)
        try {
            val episode =
                args.firstOrNull { it.matches(Regex("[0-9]{1,30}")) }
                    ?: error("用法: --tab-ua <episodeId>")
            val uas =
                listOf(
                    "71532" to
                        "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
                    "65532" to
                        "com.phoenix.read/65532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
                    "62117" to
                        "com.phoenix.read/62117 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
                    "65532-old-ok" to
                        "com.phoenix.read/65532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.12)",
                )
            for ((label, ua) in uas) {
                Thread.sleep(400)
                println("tab-ua ua=$label; episode=$episode; ${tabProbe(repo.http, session, episode, tabBaseParams(), ua)}")
            }
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--soak")) {
        // 长时间采样空响应窗口（issue #38/#41 后续观测）：每约 5 秒一轮 × 3 条路径（主 host
        // 池化连接 / 主 host 新连接 / 备用 host hl 新连接），与线上重试策略及 --issue38 窗口
        // 捕捉一致。统计窗口簇数、簇时长、簇内路径分歧与总空响应率，为恢复预算判据提供数据。
        // 输出仅含计数与 host 代号，不打印地址与凭据。
        val minutes =
            args.getOrNull(args.indexOf("--soak") + 1)?.takeIf { !it.startsWith("--") }?.toIntOrNull()
                ?: 45
        val sessionA = PlaybackDeviceSession()
        val repo = ContentRepository(playbackSession = sessionA)
        try {
            val keyword = "美人替嫁祁王"
            val found = runCatching { repo.search(keyword) }.getOrElse { repo.searchAll(keyword) }
            val series =
                found.items.firstOrNull { it.title == "春色韫韫，美人替嫁祁王" }
                    ?: found.items.firstOrNull { "美人替嫁祁王" in it.title }
            checkNotNull(series) { "search=${found.items.size}; no match for $keyword" }
            val detail = repo.detail(series.id)
            val episode8 = detail.episodes.getOrNull(7) ?: detail.episodes.first()
            println(
                "soak series=${series.title}; id=${series.id}; episodes=${detail.episodes.size}; minutes=$minutes"
            )
            val deadline = System.currentTimeMillis() + minutes * 60_000L
            var cycle = 0
            var probes = 0
            var empties = 0
            var clusters = 0
            var inCluster = false
            var clusterStart = 0L
            var clusterLast = 0L
            var longestSpan = 0L
            var escape = ""
            while (System.currentTimeMillis() < deadline) {
                cycle++
                val marks =
                    listOf(
                            "pooled" to
                                playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_PRIMARY),
                            "fresh" to
                                playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_PRIMARY, fresh = true),
                            "altHost" to
                                playerProbe(repo.http, sessionA, episode8, 1, PLAYER_HOST_FALLBACKS.first(), fresh = true),
                        )
                        .map { (label, result) -> label to result.contains("EMPTY") }
                probes += marks.size
                val now = System.currentTimeMillis()
                val bad = marks.filter { it.second }.map { it.first }
                val good = marks.filterNot { it.second }.map { it.first }
                empties += bad.size
                if (bad.isNotEmpty()) {
                    if (!inCluster) {
                        inCluster = true
                        clusterStart = now
                        escape = ""
                        clusters++
                    }
                    clusterLast = now
                    // 同一轮内「部分路径空、部分路径通」即路径分歧：记下第一条逃逸路径。
                    if (good.isNotEmpty() && escape.isEmpty()) escape = good.first()
                    println(
                        "soak window; cycle=$cycle; empty=${bad.joinToString(",")}; ok=${good.joinToString(",")}"
                    )
                } else if (inCluster) {
                    inCluster = false
                    val span = clusterLast - clusterStart
                    if (span > longestSpan) longestSpan = span
                    println(
                        "soak windowEnd; cluster=$clusters; spanMs=$span; escape=${escape.ifEmpty { "none-observed" }}"
                    )
                }
                if (cycle % 10 == 0)
                    println("soak progress; cycle=$cycle; clusters=$clusters; empty=$empties/$probes")
                Thread.sleep(3000)
            }
            val spanText =
                if (inCluster) "ongoingSpanMs=${System.currentTimeMillis() - clusterStart}"
                else "longestSpanMs=$longestSpan"
            val rate = if (probes > 0) "%.1f%%".format(java.util.Locale.US, empties * 100.0 / probes) else "n/a"
            println(
                "soak summary; minutes=$minutes; cycles=$cycle; probes=$probes; empty=$empties; rate=$rate; clusters=$clusters; $spanText"
            )
        } finally {
            repo.http.connectionPool.evictAll()
            repo.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--official-qr-login")) {
        try {
            val login = WebLogin(repository.http)
            val qr = login.qr()
            java.io.File("/tmp/hongguotv-official-login.png").writeBytes(qr.image)
            println(
                "officialQrReady=true; image=/tmp/hongguotv-official-login.png; expiresIn=${qr.expiresIn}"
            )
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(3000)
                if (!login.poll()) continue
                println("officialWebLogin=true")
                val web = login.credentials()
                val client = CloudAccountClient(repository.http)
                val device = checkNotNull(client.registerDevice()) { "Device registration failed" }
                val account = web.copy(deviceId = device.deviceId, installId = device.installId)
                val profile = client.profile(account)
                println("mobileAccountVerified=true; idPresent=${profile.id.isNotBlank()}")
                val history = client.history(account)
                println("cloudHistoryLoaded=true; items=${history.size}")
                return
            }
            println("qrExpired=true")
        } catch (error: Exception) {
            println("loginTestFailed=${error.message?.take(180)}")
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--account-register")) {
        try {
            val registered = CloudAccountClient(repository.http).registerDevice()
            check(registered != null) { "Account device registration rejected" }
            println("accountDeviceRegistered=true; credentialsRequested=false; smsSent=false")
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--search-all")) {
        try {
            val keyword = args.getOrNull(args.indexOf("--search-all") + 1) ?: "大佬"
            for (page in 1..2) {
                val result = repository.searchAll(keyword, page)
                println(
                    "allSearchPage=$page; items=${result.items.size}; hasMore=${result.hasMore}; titles=${result.items.take(5).joinToString { it.title }}"
                )
                if (!result.hasMore) break
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    if (args.contains("--ranking")) {
        try {
            val first = repository.comicRanking()
            val metadata = checkNotNull(first.ranking)
            check(first.items.isNotEmpty())
            val seen = mutableSetOf<String>()
            for (pageNumber in
                listOf(1, 2, metadata.totalPages).distinct().filter { it <= metadata.totalPages }) {
                val result = if (pageNumber == 1) first else repository.comicRanking(pageNumber)
                val ranking = checkNotNull(result.ranking)
                check(result.items.isNotEmpty() && result.items.none { it.id in seen })
                seen.addAll(result.items.map { it.id })
                val ranks = result.items.map { checkNotNull(ranking.positions[it.id]).rank }
                check(
                    ranks.all { it != null && it > 0 } &&
                        ranks.filterNotNull().zipWithNext().all { (a, b) -> a < b }
                )
                check(result.items.all { ranking.positions[it.id]!!.heat.isNotBlank() })
                check(result.hasMore == (pageNumber < ranking.totalPages))
                println(
                    "rankingPage=$pageNumber/${ranking.totalPages}; items=${result.items.size}; ranks=${ranks.first()}..${ranks.last()}; firstHeat=${ranking.positions[result.items.first().id]!!.heat}; updated=${ranking.updatedText}"
                )
            }
        } finally {
            repository.http.connectionPool.evictAll()
            repository.http.dispatcher.executorService.shutdown()
        }
        return
    }
    val type = if (args.contains("--comic")) ContentType.COMIC else ContentType.SHORT
    val keyword = if (type == ContentType.COMIC) "修仙" else "总裁"
    val search = repository.search(keyword, type = type)
    println("search=${search.items.size}; hasMore=${search.hasMore}")
    if (type == ContentType.COMIC && search.hasMore) {
        val next = repository.search(keyword, 2, type)
        println(
            "searchPage2=${next.items.size}; overlap=${search.items.map { it.id }.intersect(next.items.map { it.id }.toSet()).size}"
        )
    }
    val home = repository.home(type = type)
    println("type=${type.label}; home=${home.items.size}; hasMore=${home.hasMore}")
    if (type == ContentType.COMIC) {
        val next = repository.home(2, type)
        println(
            "homePage2=${next.items.size}; overlap=${home.items.map { it.id }.intersect(next.items.map { it.id }.toSet()).size}"
        )
    }
    val detail =
        repository.detail(
            args.firstOrNull { it.matches(Regex("[0-9]{1,30}")) } ?: home.items.first().id
        )
    println("detail=${detail.series.title}; episodes=${detail.episodes.size}")
    val stream = repository.stream(detail.episodes.first())
    RemoteVideo(repository.http, stream).use { remote ->
        remote.prepare()
        val first = remote.read(0, 1024 * 1024)
        val tail = remote.read((remote.total - 65536).coerceAtLeast(0), 65536)
        println(
            "quality=${stream.quality}; total=${remote.total}; first=${first.size}; tail=${tail.size}; header=${String(first,4,4)}"
        )
        if (args.contains("--save")) java.io.File("/tmp/hongguo-kotlin-first.mp4").writeBytes(first)
    }
    repository.http.connectionPool.evictAll()
    repository.http.dispatcher.executorService.shutdown()
}

private const val PLAYER_HOST_PRIMARY = "api5-normal-sinfonlineb.fqnovel.com"

private val PLAYER_HOST_FALLBACKS =
    listOf(
        "api5-normal-hl.fqnovel.com",
        "api5-normal-lf.fqnovel.com",
        "api5-normal-sinfonlinec.fqnovel.com",
    )

/**
 * 播放信息接口单发探测：请求构造与 ContentRepository.streamLadder 完全一致，但不做内部重试。
 * 输出仅含 HTTP 状态、错误码、档位元数据与本机时钟偏差，不打印签名查询、Cookie 或媒体地址。
 */
private fun playerProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    episodeId: String,
    level: Int,
    host: String,
    fresh: Boolean = false,
): String {
    val identity = session.profile(http)
    val payload =
        """{"biz_param":{"detail_page_version":0,"device_level":$level,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":${org.json.JSONArray(listOf(episodeId))}}}"""
            .toByteArray()
    val query =
        Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString()))
    val request =
        okhttp3.Request.Builder()
            .url("https://$host/novel/player/multi_video_model/v1/?$query")
            .header(
                "User-Agent",
                "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
            )
            .header("Accept", "application/json; charset=utf-8,application/x-protobuf")
            .apply {
                if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie)
                // 强制每发新建 TCP+TLS，避免连接池把重试粘在同一个后端节点上。
                if (fresh) header("Connection", "close")
            }
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val skew =
                response.header("Date")?.let {
                    val format =
                        java.text.SimpleDateFormat(
                            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
                            java.util.Locale.US,
                        )
                    format.timeZone = java.util.TimeZone.getTimeZone("GMT")
                    format.parse(it)?.let { parsed -> (System.currentTimeMillis() - parsed.time) / 1000 }
                }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY; skewSec=$skew"
            val json = org.json.JSONObject(body)
            val code = json.optInt("Code", json.optInt("code", 0))
            val data = json.optJSONObject("data")
            val row = data?.optJSONObject(episodeId)
            val model =
                row?.opt("video_model")?.let { value ->
                    runCatching {
                        (value as? org.json.JSONObject) ?: org.json.JSONObject(value.toString())
                    }
                        .getOrNull()
                }
            val renditions =
                model?.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { entry ->
                    val meta = entry.optJSONObject("video_meta") ?: return@mapNotNull null
                    "${meta.optString("codec_type")}/${meta.optString("definition")}/${meta.optInt("vwidth")}x${meta.optInt("vheight")}"
                }
            "http=${response.code}; code=$code; rows=${data?.length() ?: 0}; renditions=${renditions.joinToString(",")}; skewSec=$skew"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/**
 * video_tab 接口单发探测：请求构造与 ContentRepository.tabVideoModel 一致，仅 extra 参数可变。
 * 档位行格式 codec/definition/wxh，电视可解档（max(w,h)≤1088）追加 * 标记。输出不含地址与凭据。
 */
private fun tabProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    episodeId: String,
    extra: Map<String, String>,
    ua: String = "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
): String {
    val identity = session.profile(http)
    val query = Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString()))
    val tail = extra.entries.joinToString("&") { (key, value) -> "$key=$value" }
    val request =
        okhttp3.Request.Builder()
            .url(
                "https://${PlayRetryPlan.hosts.first()}/reading/bookapi/video_tab/multi_video_model/v1/" +
                    "?$query&video_id=$episodeId&$tail",
            )
            .header("User-Agent", ua)
            .header("Accept", "application/json; charset=utf-8")
            .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
            .get()
            .build()
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return@execute "http=${response.code}; body=NOT_JSON(${body.length})"
            val code = json.optInt("code", json.optInt("Code", -1))
            if (code != 0)
                return@execute "http=${response.code}; code=$code; message=${json.optString("message").take(50)}"
            val data = json.optJSONObject("data")
            val rows = data?.optJSONObject("video_model_data") ?: data
            val row =
                rows?.optJSONObject(episodeId)
                    ?: rows?.keys()?.asSequence()?.mapNotNull { rows.optJSONObject(it) }?.firstOrNull()
                    ?: return@execute "http=${response.code}; code=$code; row=MISSING"
            val model =
                row.opt("video_model")?.let { value ->
                    runCatching {
                        (value as? org.json.JSONObject) ?: org.json.JSONObject(value.toString())
                    }
                        .getOrNull()
                }
                    ?: return@execute "http=${response.code}; code=$code; model=MISSING"
            val tiers =
                model.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { entry ->
                    val meta = entry.optJSONObject("video_meta") ?: return@mapNotNull null
                    val codec = meta.optString("codec_type")
                    val w = meta.optInt("vwidth")
                    val h = meta.optInt("vheight")
                    "${codec}/${meta.optString("definition")}/${w}x${h}${if (maxOf(w, h) in 1..1088) "*" else ""}"
                }
            "http=${response.code}; code=$code; renditions=${tiers.joinToString(",")}"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/** 与 ContentRepository.tabVideoModel 相同的 base 参数；供 --tab-matrix / --tab-fallback 复用。 */
private fun tabBaseParams() =
    linkedMapOf(
        "video_id_type" to "0",
        "device_level" to "1",
        "need_all_video_definition" to "1",
        "need_mp4_align" to "0",
        "use_os_player" to "0",
        "video_platform" to "1024",
        "source" to "0",
        "from_video_id" to "",
    )

/** --signmatrix 单发请求：四种请求形态各按其线上实现复刻，返回仅含元数据的摘要行。 */
private fun signedProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    form: String,
    episodeId: String,
): String {
    val identity = session.profile(http)
    val host = PlayRetryPlan.hosts.first()
    // 官方 playbackRequest 的版本字段覆盖；fork 备用形态按其原始实现不带覆盖。
    val overrides =
        mapOf(
            "version_code" to "73932", "manifest_version_code" to "73932",
            "update_version_code" to "73932", "pv_player" to "73932",
            "version_name" to "7.3.9.32",
        )
    val getExtra = tabBaseParams() + ("video_id" to episodeId)
    val payload =
        """{"biz_param":{"detail_page_version":0,"device_level":1,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":${org.json.JSONArray(listOf(episodeId))}}}"""
            .toByteArray()
    fun fromSigned(signed: Signer.Request): okhttp3.Request.Builder {
        val builder = okhttp3.Request.Builder().url(signed.url)
        for ((key, value) in signed.headers) builder.header(key, value)
        return builder
    }
    val request =
        when (form) {
            "get_unsigned" ->
                okhttp3.Request.Builder()
                    .url(
                        "https://$host/reading/bookapi/video_tab/multi_video_model/v1/?" +
                            Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString())) +
                            "&" + getExtra.entries.joinToString("&") { (key, value) -> "${Signer.encode(key)}=${Signer.encode(value)}" },
                    )
                    .header("User-Agent", VendorConstants.PLAYER_UA)
                    .header("Accept", "application/json; charset=utf-8")
                    .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
                    .get()
                    .build()
            "get_signed" -> {
                val profile = identity.values + overrides
                val signed =
                    Signer(device = profile).signPlayback(
                        "https://$host/reading/bookapi/video_tab/multi_video_model/v1/",
                        profile + getExtra, null,
                    )
                fromSigned(signed)
                    .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
                    .get()
                    .build()
            }
            "post_signed" -> {
                val profile = identity.values + overrides
                val signed =
                    Signer(device = profile).signPlayback(
                        "https://$host/novel/player/multi_video_model/v1/", profile, payload,
                    )
                fromSigned(signed)
                    .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            "post_playback" -> {
                val signed =
                    Signer().sign(
                        "https://$host/novel/player/multi_video_model/v1/",
                        identity.values, payload, identity = identity.values, playback = true,
                    )
                fromSigned(signed)
                    .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                    .build()
            }
            "post_nocookie" -> {
                // 二分：官方形态去掉 Cookie，验证 Cookie 是否为现行必需项。
                val profile = identity.values + overrides
                val signed =
                    Signer(device = profile).signPlayback(
                        "https://$host/novel/player/multi_video_model/v1/", profile, payload,
                    )
                fromSigned(signed)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            "post_nostub" -> {
                // 二分：官方形态去掉 x-ss-stub，验证签名体摘要是否为现行必需项。
                val profile = identity.values + overrides
                val signed =
                    Signer(device = profile).signPlayback(
                        "https://$host/novel/player/multi_video_model/v1/", profile, payload,
                    )
                fromSigned(signed)
                    .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
                    .removeHeader("x-ss-stub")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            "post_playback_v" -> {
                // 二分：fork 形态补上 version_code 73932 覆盖，验证版本字段是否为被拒原因。
                val profile = identity.values + overrides
                val signed =
                    Signer().sign(
                        "https://$host/novel/player/multi_video_model/v1/",
                        profile, payload, identity = profile, playback = true,
                    )
                fromSigned(signed)
                    .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                    .build()
            }
            else -> error("unknown form $form")
        }
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return@execute "http=${response.code}; body=NOT_JSON(${body.length})"
            val code = json.optInt("code", json.optInt("Code", -1))
            if (code != 0)
                return@execute "http=${response.code}; code=$code; message=${json.optString("message").take(50)}"
            val data = json.optJSONObject("data")
            val rows = data?.optJSONObject("video_model_data") ?: data
            val row =
                rows?.optJSONObject(episodeId)
                    ?: rows?.keys()?.asSequence()?.mapNotNull { rows.optJSONObject(it) }?.firstOrNull()
                    ?: return@execute "http=${response.code}; code=$code; row=MISSING"
            val model =
                row.opt("video_model")?.let { value ->
                    runCatching {
                        (value as? org.json.JSONObject) ?: org.json.JSONObject(value.toString())
                    }.getOrNull()
                }
            val renditions =
                model?.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { entry ->
                    val meta = entry.optJSONObject("video_meta") ?: return@mapNotNull null
                    "${meta.optString("codec_type")}/${meta.optString("definition")}/${meta.optInt("vwidth")}x${meta.optInt("vheight")}"
                }
            "http=${response.code}; renditions=${renditions.joinToString(",")}; bytes=${body.length}"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/**
 * --registered-model：GitHub 多方验证的「已注册匿名设备 + 详情页批量 POST」形态矩阵。
 * 全部 query 不带 ts（zhenguojian 明确「多一个 ts= 时取流稳定回 200 空 body」）。
 * body 不带 dr_scene（详情页场景；player/preload 场景被记录为稳定空包）。
 * 输出仅含 HTTP 码、业务码与档位元数据，不含地址、密钥或身份。
 */
private fun registeredModelProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    host: String,
    form: String,
    episodeId: String,
): String {
    val identity = session.profile(http)
    val now = System.currentTimeMillis()
    val base = "https://$host/novel/player/multi_video_model/v1/"
    val newerVersion =
        mapOf(
            "version_code" to "74332", "version_name" to "7.4.3.32",
            "manifest_version_code" to "74332", "update_version_code" to "74332",
            "pv_player" to "74332", "device_type" to "PGT-AN10", "os_version" to "12",
            "channel" to "vivo_8662_64",
        )
    val values =
        when (form) {
            "unsigned_newver" -> identity.values + newerVersion
            "unsigned_random" ->
                VendorConstants.device + mapOf(
                    "device_id" to "1905892595378490", "iid" to "1905892595382586",
                    "cdid" to java.util.UUID.randomUUID().toString(),
                )
            else -> identity.values
        }
    // 详情页批量 body：无 dr_scene，direct video_model.video_list 优先。
    val level = if (form == "unsigned_level3") 3 else 1
    val payload =
        """{"biz_param":{"detail_page_version":0,"device_level":$level,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":["$episodeId"]}}"""
            .toByteArray()
    // 无签名形态：只有设备字段 + _rticket，绝不带 ts、不带任何 x-gorgon/x-helios/x-medusa。
    val plainQuery = Signer.encode(values + ("_rticket" to now.toString()))
    val request =
        okhttp3.Request.Builder()
            .url("$base?$plainQuery")
            .header("User-Agent", VendorConstants.PLAYER_UA)
            .header("Accept", "application/json; charset=utf-8")
            .header("Content-Type", "application/json; charset=UTF-8")
            .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
    if (form != "unsigned_nocookie" && form != "unsigned_random" && identity.cookie.isNotBlank())
        request.header("Cookie", identity.cookie)
    if (form == "four_header" || form == "full_signed") {
        // 精简签名：只带 x-gorgon/x-khronos/x-ladon/x-argus 四头（zhenguojian：
        // 播放类多带 x-helios/x-medusa 会触发风控空包）。full_signed 为对照。
        val signed = Signer(device = values).signPlayback(base, values, payload, now)
        request.url(signed.url)
        for ((k, v) in signed.headers) {
            if (k !in setOf("x-khronos", "x-ladon", "x-argus", "x-gorgon", "x-helios", "x-medusa")) continue
            if (form == "four_header" && k in setOf("x-helios", "x-medusa")) continue
            request.header(k, v)
        }
    }
    return try {
        RequestScope.execute(http.newCall(request.build())) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return@execute "http=${response.code}; body=NOT_JSON(${body.length})"
            val code = json.optInt("code", json.optInt("Code", -1))
            if (code != 0) return@execute "http=${response.code}; code=$code; msg=${json.optString("message").take(50)}"
            val data = json.optJSONObject("data")
            val row =
                data?.optJSONObject(episodeId)
                    ?: data?.keys()?.asSequence()?.mapNotNull { data.optJSONObject(it) }?.firstOrNull()
                    ?: return@execute "http=${response.code}; code=$code; row=MISSING"
            val model =
                row.opt("video_model")?.let { value ->
                    (value as? org.json.JSONObject) ?: runCatching { org.json.JSONObject(value.toString()) }.getOrNull()
                }
            val renditions =
                model?.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { entry ->
                    val meta = entry.optJSONObject("video_meta") ?: return@mapNotNull null
                    "${meta.optString("codec_type")}/${meta.optString("definition")}"
                }
            "http=${response.code}; renditions=${renditions.joinToString(",")}; bytes=${body.length}"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/** 取 video_tab 原始 video_model 对象（对象或字符串两种形态都兼容），失败返回 null。 */
private fun tabModelRaw(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    episodeId: String,
): org.json.JSONObject? {
    val identity = session.profile(http)
    val query = Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString()))
    val request =
        okhttp3.Request.Builder()
            .url(
                "https://${PlayRetryPlan.hosts.first()}/reading/bookapi/video_tab/multi_video_model/v1/" +
                    "?$query&video_id=$episodeId&${tabBaseParams().entries.joinToString("&") { (k, v) -> "$k=$v" }}",
            )
            .header(
                "User-Agent",
                "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
            )
            .header("Accept", "application/json; charset=utf-8")
            .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
            .get()
            .build()
    return runCatching {
        RequestScope.execute(http.newCall(request)) { response ->
            val root = runCatching { org.json.JSONObject(response.body?.string().orEmpty()) }.getOrNull()
                ?: return@execute null
            if (root.optInt("code", root.optInt("Code", -1)) != 0) return@execute null
            val data = root.optJSONObject("data")
            val rows = data?.optJSONObject("video_model_data") ?: data
            val row =
                rows?.optJSONObject(episodeId)
                    ?: rows?.keys()?.asSequence()?.mapNotNull { rows.optJSONObject(it) }?.firstOrNull()
                    ?: return@execute null
            val raw = row.opt("video_model") ?: return@execute null
            (raw as? org.json.JSONObject) ?: runCatching { org.json.JSONObject(raw.toString()) }.getOrNull()
        }
    }.getOrNull()
}

/** 提取模型内 fallback_api 完整地址（对象/数组/字符串三种形态都兼容），缺失返回 null。 */
private fun org.json.JSONObject.fallbackUrl(): String? {
    val raw = opt("fallback_api") ?: return null
    val url =
        when (raw) {
            is org.json.JSONObject -> raw.optString("fallback_api")
            is org.json.JSONArray -> raw.optString(0)
            else ->
                runCatching { org.json.JSONObject(raw.toString()).optString("fallback_api") }
                    .getOrDefault(raw.toString())
        }
    return url.takeIf { it.startsWith("https://") }
}

/** 遗留 fallback 端点单发探测：解析 video_info.data.video_list 的档位元数据，电视可解档加 *。 */
private fun legacyProbe(http: OkHttpClient, url: String): String {
    val request =
        okhttp3.Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
            )
            .header("Accept", "application/json; charset=utf-8")
            .get()
            .build()
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return@execute "http=${response.code}; body=NOT_JSON(${body.length})"
            val code = json.optInt("code", json.optInt("Code", 0))
            val info = json.optJSONObject("video_info")?.optJSONObject("data")
            val videoList = info?.optJSONObject("video_list")
                ?: return@execute "http=${response.code}; code=$code; video_list=MISSING"
            val tiers =
                videoList.keys().asSequence().mapNotNull { key ->
                    val row = videoList.optJSONObject(key) ?: return@mapNotNull null
                    val codec = row.optString("codec_type")
                    val w = row.optInt("vwidth", row.optInt("width", 0))
                    val h = row.optInt("vheight", row.optInt("height", 0))
                    "${codec}/${row.optString("quality_desc").ifEmpty { row.optString("definition") }}/${w}x${h}${if (maxOf(w, h) in 1..1088) "*" else ""}"
                }
            "http=${response.code}; code=$code; renditions=${tiers.joinToString(",")}"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/** 旧批量家族子路径单发探测：POST /novel/player/<sub>，body 与线上批量请求一致。 */
private fun novelBatchProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    host: String,
    deviceLevel: Int,
    episodes: List<String>,
): String {
    val identity = session.profile(http)
    val query = Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString()))
    val payload =
        """{"biz_param":{"detail_page_version":0,"device_level":$deviceLevel,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":${org.json.JSONArray(episodes)}}}"""
            .toByteArray()
    val request =
        okhttp3.Request.Builder()
            .url("https://$host/novel/player/video_model/v1/?$query")
            .header(
                "User-Agent",
                "com.phoenix.read/73932 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
            )
            .header("Accept", "application/json; charset=utf-8,application/x-protobuf")
            .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
                ?: return@execute "http=${response.code}; body=NOT_JSON(${body.length})"
            val code = json.optInt("code", json.optInt("Code", -1))
            if (code != 0)
                return@execute "http=${response.code}; code=$code; message=${json.optString("message").take(50)}"
            val data = json.optJSONObject("data")
            val row = data?.optJSONObject(episodes.first())
            val model =
                row?.opt("video_model")?.let { value ->
                    runCatching {
                        (value as? org.json.JSONObject) ?: org.json.JSONObject(value.toString())
                    }
                        .getOrNull()
                }
                    ?: return@execute "http=${response.code}; code=$code; model=MISSING"
            val tiers =
                model.optJSONArray("video_list")?.objects().orEmpty().mapNotNull { entry ->
                    val meta = entry.optJSONObject("video_meta") ?: return@mapNotNull null
                    val codec = meta.optString("codec_type")
                    val w = meta.optInt("vwidth")
                    val h = meta.optInt("vheight")
                    "${codec}/${meta.optString("definition")}/${w}x${h}${if (maxOf(w, h) in 1..1088) "*" else ""}"
                }
            "http=${response.code}; code=$code; renditions=${tiers.joinToString(",")}"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/** 旧批量路径换 bookapi 前缀的一次性验证（原 /novel/player 前缀八个域名已实测全空）。 */
private fun tabOldPathProbe(
    http: OkHttpClient,
    session: PlaybackDeviceSession,
    episodeId: String,
): String {
    val identity = session.profile(http)
    val query = Signer.encode(identity.values + ("_rticket" to System.currentTimeMillis().toString()))
    val payload =
        """{"biz_param":{"detail_page_version":0,"device_level":1,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":${org.json.JSONArray(listOf(episodeId))}}}"""
            .toByteArray()
    val request =
        okhttp3.Request.Builder()
            .url(
                "https://${PlayRetryPlan.hosts.first()}/reading/bookapi/novel/player/multi_video_model/v1/?$query",
            )
            .header(
                "User-Agent",
                "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)",
            )
            .header("Accept", "application/json; charset=utf-8,application/x-protobuf")
            .apply { if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie) }
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    return try {
        RequestScope.execute(http.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@execute "http=${response.code}; body=EMPTY"
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
            val code = json?.optInt("code", json.optInt("Code", -1)) ?: -1
            "http=${response.code}; body=${body.length}B; code=$code"
        }
    } catch (problem: Exception) {
        "error=${problem.javaClass.simpleName}: ${problem.message?.take(80)}"
    }
}

/**
 * 播放取址身份矩阵：判定 `/novel/player/video_model/v1/` 返回 HTTP 200 + 0 字节
 * 是「签名不被接受」还是「身份不被接受」。
 *
 * 四个变体共用同一份单集请求体与同一个签名实现，只换身份与版本族：
 *  1. anon-74732   —— 本仓库匿名注册身份 + 桌面画像（现网降级链路用的就是这套）；
 *  2. har-74732    —— 抓包 query 的原样身份 + 抓包 token/Cookie（签名仍本进程生成），
 *                     能返回正文明签名可复现，失败则说明必须登录态；
 *  3. anon-74732+token —— 匿名身份 + 抓包 token/Cookie，判定空包是否只卡登录态；
 *  4. anon-73932   —— 匿名身份 + Android 7.3.9.32 版本族（详情接口已验证可用），
 *                     判定播放是否也吃这一族。
 */
private fun playMatrix(args: Array<String>) {
    val at = args.indexOf("--play-matrix")
    val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-matrix <videoId>")
    val har = java.io.File("C:/Users/wowzh/Desktop/HttpShark12-3_18_49_42.har")
    val entries = org.json.JSONObject(har.readText()).getJSONObject("log").getJSONArray("entries")
    val captured = LinkedHashMap<String, String>()
    var token = ""
    var cookie = ""
    var capturedBytes = 0
    for (i in 0 until entries.length()) {
        val request = entries.optJSONObject(i)?.optJSONObject("request") ?: continue
        val url = request.optString("url")
        if (!url.contains("/novel/player/video_model/v1/")) continue
        for (pair in url.substringAfter('?', "").substringBefore('#').split('&')) {
            if (pair.isBlank()) continue
            val key = java.net.URLDecoder.decode(pair.substringBefore('='), "UTF-8")
            val value = java.net.URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            captured[key] = value
        }
        val headers = request.optJSONArray("headers") ?: continue
        for (h in 0 until headers.length()) {
            val row = headers.optJSONObject(h) ?: continue
            when (row.optString("name").lowercase()) {
                "x-tt-token" -> token = row.optString("value")
                "cookie" -> cookie = row.optString("value")
            }
        }
        capturedBytes = (entries.optJSONObject(i)?.optJSONObject("response")
            ?.optJSONObject("content")?.optString("text") ?: "").length
        break
    }
    println("play-matrix har; token=${token.length}; cookie=${cookie.length}; " +
        "identity=${captured["device_id"]?.take(4)}…; responseBytes=$capturedBytes")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val identity = session.profile(repo.http)
        val desktop = PlaybackDeviceProfiles.desktopV6.fields
        val android73932 = VendorConstants.device + mapOf(
            "version_code" to "73932", "version_name" to "7.3.9.32",
            "manifest_version_code" to "73932", "update_version_code" to "73932",
            "pv_player" to "73932",
        )
        val anon = identity.values.toMap()
        val variants = listOf(
            Quad("anon-74732", anon + desktop, "", "", false),
            Quad("har-74732", LinkedHashMap(captured), cookie, token, false),
            Quad("anon-74732+token", anon + desktop, cookie, token, false),
            Quad("anon-73932", anon + android73932, identity.cookie, identity.deviceToken, true),
        )
        for (variant in variants) {
            val values = LinkedHashMap(variant.values)
            val request = DesktopLinkV6.singleRequest(
                videoId, values, values["device_id"] ?: "", System.currentTimeMillis(),
                cookie = variant.cookie, deviceToken = variant.token, androidV5 = variant.androidV5,
            )
            val line = runCatching {
                RequestScope.execute(client.newCall(request)) { response ->
                    val text = response.body?.string().orEmpty()
                    val code = runCatching {
                        org.json.JSONObject(text).optInt("code", -1)
                    }.getOrDefault(-1)
                    val renditions = runCatching { DesktopLinkV6.parse(text, videoId) }
                        .getOrElse { emptyList() }
                    "http=${response.code}; bytes=${text.length}; code=$code; " +
                        "renditions=${renditions.size}; codecs=${renditions.map { it.codec }.distinct()}"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(90)}" }
            println("play-matrix form=${variant.label}; $line")
            Thread.sleep(400)
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

private data class Quad(
    val label: String,
    val values: Map<String, String>,
    val cookie: String,
    val token: String,
    val androidV5: Boolean,
)

/**
 * Android v5 单集取址探针：复刻社区在跑的现网形态（`reading.snssdk.com` +
 * 明文单集正文 + v5 Medusa/Helios/Khronos 签名 + 注册身份），用于判定
 * 「搜索/排行榜不能播放」是版本族问题还是头集合问题。
 *
 * 请求参数与社区一致：query 用 73932 / 7.3.9.32 一族，UA 用 71332，
 * 正文 `content_type=1` + `video_platform=1024`（与桌面版 content_type=1004 不同）。
 */
private fun playAndroid(args: Array<String>) {
    val at = args.indexOf("--play-android")
    val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-android <videoId>")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    val body = ("""{"video_id":"$videoId","content_type":1,"biz_param":{"detail_page_version":0,""" +
        """"device_level":3,"disable_digg_stat":false,"need_all_video_definition":true,""" +
        """"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024}}""")
        .toByteArray()
    try {
        val identity = session.profile(repo.http)
        println("play-android identity; device=${identity.values["device_id"]?.take(4)}…; " +
            "tag=${identity.profileTag}; uaVersion=${identity.videoUa.substringAfter('/').substringBefore(' ')}")
        val families = listOf(
            Triple("73932", "7.3.9.32", "https://reading.snssdk.com/novel/player/video_model/v1/"),
            Triple("74332", "7.4.3.32", "https://reading.snssdk.com/novel/player/video_model/v1/"),
            Triple("73932", "7.3.9.32",
                "https://api5-normal-sinfonlineb.fqnovel.com/novel/player/video_model/v1/"),
        )
        for ((code, name, base) in families) {
            val values = LinkedHashMap(identity.values.toMap() + VendorConstants.device + mapOf(
                "version_code" to code, "version_name" to name,
                "manifest_version_code" to code, "update_version_code" to code,
                "pv_player" to code,
            ))
            val now = System.currentTimeMillis()
            val signed = runCatching {
                Signer(clock = { now }, device = values, mobileV5 = true)
                    .signPlayback(base, values, body, now = now)
            }.getOrNull()
            if (signed == null) {
                println("play-android form=$code; signError=签名分支抖动失败")
                continue
            }
            val builder = okhttp3.Request.Builder().url(signed.url)
            signed.headers.forEach { (k, v) -> if (k != "User-Agent") builder.header(k, v) }
            builder.header("User-Agent", VendorConstants.VIDEO_UA)
            builder.header("x-tt-request-tag", "t=0;n=0")
            builder.header("passport-sdk-version", "50561")
            builder.header("x-vc-bdturing-sdk-version", "3.7.2.cn")
            builder.header("x-tt-dt", "")
            if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            builder.post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            val line = runCatching {
                RequestScope.execute(client.newCall(builder.build())) { response ->
                    val text = response.body?.string().orEmpty()
                    val code2 = runCatching {
                        org.json.JSONObject(text).let { it.optInt("code", it.optInt("Code", -1)) }
                    }.getOrDefault(-1)
                    val renditions = runCatching { DesktopLinkV6.parse(text, videoId) }
                        .getOrElse { emptyList() }
                    "http=${response.code}; bytes=${text.length}; code=$code2; " +
                        "renditions=${renditions.size}; codecs=${renditions.map { it.codec }.distinct()}"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(90)}" }
            println("play-android form=$code host=${base.substringAfter("//").substringBefore("/")}; $line")
            Thread.sleep(500)
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * license × 头集合 × 画像 对照：判定播放空包是哪一维被拒。
 *
 * 背景：同一套 v5 签名在 `multi_video_detail` 上能取回 859 集，但换成
 * `video_model` 一律 HTTP 200 + 0 字节。三个候选变量——
 *  1. license（旧 646637794 是否已被播放接口作废，需要 279266862）；
 *  2. 头集合（是否必须像桌面抓包那样只带 helios + medusa）；
 *  3. 设备画像（Android 7.3.9.32 还是桌面 openHarmony 7.4.7.32）。
 * 每个变体只改一维，其余保持与已经跑通的详情请求一致。
 */
private fun playLicense(args: Array<String>) {
    val at = args.indexOf("--play-license")
    val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-license <videoId>")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    val androidBody = ("""{"video_id":"$videoId","content_type":1,"biz_param":{"detail_page_version":0,""" +
        """"device_level":3,"disable_digg_stat":false,"need_all_video_definition":true,""" +
        """"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024}}""")
        .toByteArray()
    val desktopBody = DesktopLinkV6.singleBody(videoId)
    try {
        val identity = session.profile(repo.http)
        val android73932 = VendorConstants.device + mapOf(
            "version_code" to "73932", "version_name" to "7.3.9.32",
            "manifest_version_code" to "73932", "update_version_code" to "73932",
            "pv_player" to "73932",
        )
        data class Form(
            val label: String,
            val base: String,
            val values: Map<String, String>,
            val body: ByteArray,
            val license: String?,
            val onlyHeliosMedusa: Boolean,
            val ua: String,
        )
        val forms = listOf(
            Form("android-old-license",
                "https://reading.snssdk.com/novel/player/video_model/v1/",
                identity.values.toMap() + android73932, androidBody, null, false, VendorConstants.VIDEO_UA),
            Form("android-new-license",
                "https://reading.snssdk.com/novel/player/video_model/v1/",
                identity.values.toMap() + android73932, androidBody, V5Constants.licenseDesktop, false,
                VendorConstants.VIDEO_UA),
            Form("android-new-license-helios-only",
                "https://reading.snssdk.com/novel/player/video_model/v1/",
                identity.values.toMap() + android73932, androidBody, V5Constants.licenseDesktop, true,
                VendorConstants.VIDEO_UA),
            Form("desktop-hdr-android-license",
                "https://${DesktopLinkV6.HOST}/novel/player/video_model/v1/",
                identity.values.toMap() + PlaybackDeviceProfiles.desktopV6.fields + mapOf(
                    "version_code" to "73932", "version_name" to "7.3.9.32",
                    "manifest_version_code" to "73932", "update_version_code" to "73932",
                    "pv_player" to "73932"),
                desktopBody, null, false, VendorConstants.DESKTOP_V6_UA),
        )
        for (form in forms) {
            val now = System.currentTimeMillis()
            val values = LinkedHashMap(form.values)
            val signed = runCatching {
                Signer(
                    clock = { now }, device = values, mobileV5 = true,
                    licenseOverride = form.license,
                ).signPlayback(form.base, values, form.body, now = now)
            }.getOrNull()
            if (signed == null) {
                println("play-license form=${form.label}; signError=分支抖动失败")
                continue
            }
            val builder = okhttp3.Request.Builder().url(signed.url)
            val keep = if (form.onlyHeliosMedusa) setOf("x-helios", "x-medusa", "Content-Type", "x-ss-stub")
            else signed.headers.keys
            signed.headers.forEach { (k, v) -> if (k in keep) builder.header(k, v) }
            builder.header("User-Agent", form.ua)
            builder.header("sdk-version", "2")
            builder.header("x-xs-from-web", "0")
            builder.header("x-vc-bdturing-sdk-version", "1.0.6")
            builder.header("passport-sdk-version", "1")
            builder.header("x-tt-request-tag", "t=0;n=0")
            builder.header("x-tt-dt", "")
            if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            if (identity.deviceToken.isNotBlank()) builder.header("x-tt-token", identity.deviceToken)
            builder.post(form.body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            val line = runCatching {
                RequestScope.execute(client.newCall(builder.build())) { response ->
                    val text = response.body?.string().orEmpty()
                    val code = runCatching {
                        org.json.JSONObject(text).let { it.optInt("code", it.optInt("Code", -1)) }
                    }.getOrDefault(-1)
                    "http=${response.code}; bytes=${text.length}; code=$code"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(90)}" }
            println("play-license form=${form.label}; $line")
            Thread.sleep(600)
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 身份自洽性对照：query 设备字段、UA、注册身份三者必须同源（社区实测结论）。
 * 前面的探针把 `VendorConstants.device` 叠到注册身份上，机型/版本与注册时不一致，
 * 服务端会按异常客户端回空包。这里四个变体只用注册画像本身的字段，只换接口。
 */
private fun playConsist(args: Array<String>) {
    val at = args.indexOf("--play-consist")
    val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-consist <videoId>")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val identity = session.profile(repo.http)
        val values = LinkedHashMap(identity.values)
        println("play-consist identity; tag=${identity.profileTag}; " +
            "device=${values["device_id"]?.take(4)}…; model=${values["device_type"]}; " +
            "vc=${values["version_code"]}; token=${identity.deviceToken.isNotBlank()}")
        val androidBody = ("""{"video_id":"$videoId","content_type":1,"biz_param":{"detail_page_version":0,""" +
            """"device_level":3,"disable_digg_stat":false,"need_all_video_definition":true,""" +
            """"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024}}""")
            .toByteArray()
        val single = "https://reading.snssdk.com/novel/player/video_model/v1/"
        val desktop = "https://${DesktopLinkV6.HOST}/novel/player/video_model/v1/"
        suspend fun unused() = Unit
        val cases = listOf(
            Case("reading-single", single, values, androidBody, false, identity.videoUa),
            Case("b-single-desktopbody", desktop, values, DesktopLinkV6.singleBody(videoId), false,
                VendorConstants.DESKTOP_V6_UA),
            Case("b-multi-desktopbody", "https://${DesktopLinkV6.HOST}/novel/player/multi_video_model/v1/",
                values, DesktopLinkV6.multiBody(listOf(videoId)), false, VendorConstants.DESKTOP_V6_UA),
        )
        for (case in cases) {
            val now = System.currentTimeMillis()
            val signed = runCatching {
                Signer(clock = { now }, device = case.values, mobileV5 = true)
                    .signPlayback(case.base, case.values, case.body, now = now)
            }.getOrNull()
            if (signed == null) {
                println("play-consist form=${case.label}; signError=分支抖动失败")
                continue
            }
            val builder = okhttp3.Request.Builder().url(signed.url)
            signed.headers.forEach { (k, v) -> if (k != "User-Agent") builder.header(k, v) }
            builder.header("User-Agent", case.ua)
            builder.header("x-tt-request-tag", "t=0;n=0")
            builder.header("passport-sdk-version", "50561")
            builder.header("x-vc-bdturing-sdk-version", "3.7.2.cn")
            builder.header("x-tt-dt", "")
            if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            builder.post(case.body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            val line = runCatching {
                RequestScope.execute(client.newCall(builder.build())) { response ->
                    val text = response.body?.string().orEmpty()
                    val code = runCatching {
                        org.json.JSONObject(text).let { it.optInt("code", it.optInt("Code", -1)) }
                    }.getOrDefault(-1)
                    "http=${response.code}; bytes=${text.length}; code=$code"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(90)}" }
            println("play-consist form=${case.label}; $line")
            Thread.sleep(600)
        }
        // video_tab：签名 GET、无正文，社区把它当空响应后的恢复路径。
        val tabValues = LinkedHashMap(values + mapOf(
            "video_id" to videoId, "video_id_type" to "0", "device_level" to "1",
            "need_all_video_definition" to "1", "need_mp4_align" to "0", "use_os_player" to "0",
            "video_platform" to "1024", "source" to "0", "from_video_id" to "",
        ))
        val tabBase = "https://${DesktopLinkV6.HOST}/reading/bookapi/video_tab/multi_video_model/v1/"
        val now = System.currentTimeMillis()
        val tab = runCatching {
            Signer(clock = { now }, device = tabValues, mobileV5 = true)
                .signPlayback(tabBase, tabValues, null, now = now)
        }.getOrNull()
        if (tab != null) {
            val builder = okhttp3.Request.Builder().url(tab.url)
            tab.headers.forEach { (k, v) -> if (k != "User-Agent") builder.header(k, v) }
            builder.header("User-Agent", identity.videoUa)
            if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            builder.get()
            val line = runCatching {
                RequestScope.execute(client.newCall(builder.build())) { response ->
                    val text = response.body?.string().orEmpty()
                    val code = runCatching {
                        org.json.JSONObject(text).let { it.optInt("code", it.optInt("Code", -1)) }
                    }.getOrDefault(-1)
                    "http=${response.code}; bytes=${text.length}; code=$code"
                }
            }.getOrElse { "error=${it.javaClass.simpleName}: ${it.message?.take(90)}" }
            println("play-consist form=video-tab; $line")
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

private data class Case(
    val label: String,
    val base: String,
    val values: Map<String, String>,
    val body: ByteArray,
    val androidV5: Boolean,
    val ua: String,
)

/**
 * `video_tab` 取址结果结构探针：确认这条唯一跑通的路径是否带本集 `video_model`，
 * 以及片源是内联 `video_list` 还是只给 `encrypt_info`（需要 CENC 派生）。
 */
private fun playTab(args: Array<String>) {
    val at = args.indexOf("--play-tab")
    val videoId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-tab <videoId>")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val identity = session.profile(repo.http)
        val values = LinkedHashMap(identity.values + mapOf(
            "video_id" to videoId, "video_id_type" to "0", "device_level" to "1",
            "need_all_video_definition" to "1", "need_mp4_align" to "0", "use_os_player" to "0",
            "video_platform" to "1024", "source" to "0", "from_video_id" to "",
        ))
        val base = "https://${DesktopLinkV6.HOST}/reading/bookapi/video_tab/multi_video_model/v1/"
        val now = System.currentTimeMillis()
        val signed = Signer(clock = { now }, device = values, mobileV5 = true)
            .signPlayback(base, values, null, now = now)
        val builder = okhttp3.Request.Builder().url(signed.url)
        signed.headers.forEach { (k, v) -> if (k != "User-Agent") builder.header(k, v) }
        builder.header("User-Agent", identity.videoUa)
        if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
        builder.get()
        val text = RequestScope.execute(client.newCall(builder.build())) { response ->
            response.body?.string().orEmpty()
        }
        println("play-tab bytes=${text.length}")
        val root = org.json.JSONObject(text)
        val data = root.optJSONObject("data") ?: org.json.JSONObject()
        println("play-tab data.keys=${data.keys().asSequence().toList()}")
        val inner = data.optJSONObject("video_model_data")
        if (inner != null) {
            println("play-tab video_model_data.keys=${inner.keys().asSequence().take(10).toList()}")
            val first = inner.optJSONObject(videoId)
                ?: inner.keys().asSequence().mapNotNull { inner.optJSONObject(it) }.firstOrNull()
            println("play-tab first.keys=${first?.keys()?.asSequence()?.toList()}")
            val nested = first?.opt("video_model")
            val nestedObj = when (nested) {
                is org.json.JSONObject -> nested
                is String -> runCatching { org.json.JSONObject(nested) }.getOrNull()
                else -> null
            }
            println("play-tab nestedModel.keys=${nestedObj?.keys()?.asSequence()?.toList()}")
            val rows = nestedObj?.optJSONArray("video_list")
            println("play-tab nestedModel.video_list=${rows?.length() ?: -1}")
            if (rows != null) for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                println("play-tab row[$i].keys=${row.keys().asSequence().toList()}")
                if (i == 0) println("play-tab row[0]=${row.toString().take(700)}")
            }
        }
        val group = data.optJSONObject("1004") ?: data
        println("play-tab group.keys=${group.keys().asSequence().take(10).toList()}")
        val entry = group.optJSONObject(videoId) ?: group.optJSONObject("video_model")
        println("play-tab entry.keys=${entry?.keys()?.asSequence()?.toList()}")
        val modelRaw = entry?.opt("video_model") ?: entry
        val model = when (modelRaw) {
            is org.json.JSONObject -> modelRaw
            is String -> runCatching { org.json.JSONObject(modelRaw) }.getOrNull()
            else -> null
        }
        println("play-tab model.keys=${model?.keys()?.asSequence()?.toList()}")
        val list = model?.optJSONArray("video_list")
        println("play-tab video_list.size=${list?.length() ?: -1}")
        if (list != null) for (i in 0 until list.length()) {
            val row = list.optJSONObject(i) ?: continue
            val main = row.optString("main_url").take(60)
            val backupCount = row.optJSONArray("backup_url")?.length() ?: 0
            val info = row.optJSONObject("encrypt_info")
            println("play-tab [$i] codec=${row.optString("codec_type")}; q=${row.optString("definition")}; " +
                "w=${row.optInt("width")}x${row.optInt("height")}; encrypt=${info?.optBoolean("encrypt")}; " +
                "main=$main…; backups=$backupCount; size=${row.optLong("size")}")
        }
        val renditions = runCatching { PlaybackModels.renditions(model ?: org.json.JSONObject()) }
            .getOrElse { emptyList() }
        println("play-tab renditions=${renditions.size}; codecs=${renditions.map { it.codec }.distinct()}; " +
            "qualities=${renditions.map { it.quality }.distinct().sorted()}")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 端到端验收：详情（分集列表）+ 首集取址，走的都是生产代码路径。
 * 用于替换真实设备上的「全集打不开 / 搜索排行榜不能播放」两项复现。
 */
private fun verifyFix(repo: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--verify-fix")
    val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --verify-fix <seriesId> [videoId]")
    val forcedVideo = args.getOrNull(at + 2)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
    try {
        val detail = runCatching { repo.detail(seriesId) }
        detail.exceptionOrNull()?.let {
            println("verify-fix detail; error=${it.javaClass.simpleName}: ${it.message?.take(120)}")
        }
        val episodes = detail.getOrNull()?.episodes.orEmpty()
        if (detail.isSuccess) {
            println("verify-fix detail; title=${detail.getOrThrow().series.title}; episodes=${episodes.size}; " +
                "first=${episodes.firstOrNull()?.take(6)}…; last=${episodes.lastOrNull()?.take(6)}…")
        }
        val target = forcedVideo ?: episodes.firstOrNull() ?: return
        val started = System.currentTimeMillis()
        val ladder = runCatching { repo.streamLadderWithBackup(target) }
        val cost = System.currentTimeMillis() - started
        ladder.exceptionOrNull()?.let {
            println("verify-fix ladder; target=${target.take(6)}…; cost=${cost}ms; " +
                "error=${it.javaClass.simpleName}: ${it.message?.take(120)}")
            return
        }
        val rows = ladder.getOrThrow().renditions
        println("verify-fix ladder; target=${target.take(6)}…; cost=${cost}ms; tiers=${rows.size}; " +
            "qualities=${rows.map { it.quality }}; codecs=${rows.map { it.codec }}; " +
            "keyed=${rows.count { it.key != null }}")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 连续取址验收：第一集走完「主模型 → default → video_tab」全链路，
 * 第二集应命中 video_tab 快速路径（耗时明显下降），验证会话内标记生效。
 */
private fun verifySeries(repo: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--verify-series")
    val seriesId = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --verify-series <seriesId> [--limit N]")
    // 默认扫全集：只抽前几集看不出「放一半失败」，失败往往落在中后段某一集。
    val limit = args.getOrNull(args.indexOf("--limit") + 1)?.toIntOrNull() ?: Int.MAX_VALUE
    try {
        val detail = repo.detail(seriesId)
        println("verify-series detail; title=${detail.series.title}; episodes=${detail.episodes.size}")
        var ok = 0
        val failed = mutableListOf<String>()
        for ((index, video) in detail.episodes.take(limit).withIndex()) {
            val started = System.currentTimeMillis()
            val outcome = runCatching { repo.streamLadderWithBackup(video) }
            val cost = System.currentTimeMillis() - started
            outcome.exceptionOrNull()?.let {
                failed += "ep${index + 1}/$video"
                println("verify-series ep${index + 1} id=$video; cost=${cost}ms; " +
                    "error=${it.javaClass.simpleName}: ${it.message?.take(100)}")
                it.suppressed.forEach { cause ->
                    if (cause is PlaybackDiagnosticException) println("    diag: ${cause.detail}")
                }
                return@let
            }
            ok++
            val rows = outcome.getOrThrow().renditions
            println("verify-series ep${index + 1} id=$video; cost=${cost}ms; tiers=${rows.size}; " +
                "quality=${rows.map { it.quality }}; codec=${rows.map { it.codec }}")
        }
        println("verify-series result ok=$ok failed=${failed.size} ${failed.joinToString(" ")}")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 推荐流热度字段验收：确认 `video_detail.followed_cnt` / `series_play_cnt`
 * 已被解析进 `Series`，且不是全 0（全 0 说明字段名或层级已变，界面会整行隐藏）。
 */
private fun feedHeat(repo: ContentRepository) {
    try {
        val feed = RecommendationFeed(repo.http, cursor = RecommendationCursor())
        val page = feed.page(1)
        val rows = page.items
        println("feed-heat total=${rows.size}; withFollowers=${rows.count { it.followers > 0 }}; " +
            "withPlays=${rows.count { it.plays > 0 }}")
        rows.take(8).forEach {
            println("feed-heat ${it.id.take(6)}… followers=${it.followers}; plays=${it.plays}; title=${it.title.take(14)}")
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 批量取址扫描：同一身份对多个 `videoId` 依次打 `video_tab`，逐个打印档位数与编码。
 *
 * 用于定位「少量短剧提示没有可播放的视频资源」：区分是
 * ① 服务端没有回本集模型（空包）、② 回了模型但档位全被过滤（bytevc2）、
 * ③ 只有部分档位可解。`--platform` 可切换 `video_platform`（1024 为默认，
 * 官方单集 `video_model` 用 0），验证不同取值是否影响下发档位。
 */
private fun playScan(args: Array<String>) {
    val at = args.indexOf("--play-scan")
    val ids = (args.getOrNull(at + 1) ?: "").split(',').map(String::trim)
        .filter { it.matches(Regex("[0-9]{1,30}")) }
    require(ids.isNotEmpty()) { "用法: --play-scan <id1,id2,...> [--platform 1024]" }
    val platform = args.getOrNull(args.indexOf("--platform") + 1)?.takeIf { it.matches(Regex("\\d{1,4}")) } ?: "1024"
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    var ok = 0
    try {
        val identity = session.profile(repo.http)
        for (id in ids) {
            val values = LinkedHashMap<String, String>(identity.values)
            values.putAll(mapOf(
                "video_id" to id, "video_id_type" to "0", "device_level" to "1",
                "need_all_video_definition" to "1", "need_mp4_align" to "0", "use_os_player" to "0",
                "video_platform" to platform, "source" to "0", "from_video_id" to "",
            ))
            val base = "https://${DesktopLinkV6.HOST}/reading/bookapi/video_tab/multi_video_model/v1/"
            val now = System.currentTimeMillis()
            val signed = Signer(clock = { now }, device = values, mobileV5 = true)
                .signPlayback(base, values, null, now = now)
            val builder = okhttp3.Request.Builder().url(signed.url)
            signed.headers.forEach { (k, v) -> if (k != "User-Agent") builder.header(k, v) }
            builder.header("User-Agent", identity.videoUa)
            if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
            val text = runCatching {
                RequestScope.execute(client.newCall(builder.get().build())) { r -> r.body?.string().orEmpty() }
            }.getOrElse { "ERR:${it.javaClass.simpleName}" }
            if (text.startsWith("ERR:")) {
                println("scan[$platform] $id FAIL ${text}")
                continue
            }
            val renditions = runCatching { VideoTabLink.parse(text, id) }.getOrElse { emptyList() }
            val rawCodecs = runCatching {
                val root = org.json.JSONObject(text)
                val data = root.optJSONObject("data") ?: org.json.JSONObject()
                val group = data.optJSONObject("video_model_data") ?: data
                val entry = group.optJSONObject(id) ?: return@runCatching emptyList<String>()
                val model = when (val raw = entry.opt("video_model")) {
                    is org.json.JSONObject -> raw
                    is String -> org.json.JSONObject(raw)
                    else -> null
                } ?: return@runCatching emptyList<String>()
                val list = model.opt("video_list")
                when (list) {
                    is org.json.JSONArray -> (0 until list.length()).mapNotNull { i ->
                        list.optJSONObject(i)?.let { row ->
                            (row.optString("codec_type").ifEmpty { row.optJSONObject("video_meta")?.optString("codec_type").orEmpty() })
                                .ifEmpty { "?" } + "/" + (row.optInt("vwidth", 0)) + "x" + (row.optInt("vheight", 0))
                        }
                    }
                    is org.json.JSONObject -> list.keys().asSequence().map { key ->
                        val row = list.optJSONObject(key)
                        key + "/" + (row?.optInt("vwidth", 0) ?: 0) + "x" + (row?.optInt("vheight", 0) ?: 0)
                    }.toList()
                    else -> emptyList()
                }
            }.getOrElse { emptyList() }
            if (renditions.isNotEmpty()) ok++ else runCatching {
                val root = org.json.JSONObject(text)
                println("scan[$platform] $id FAIL code=${root.optInt("code")} msg=${root.optString("message").take(40)}")
            }
            println(
                "scan[$platform] $id bytes=${text.length} renditions=${renditions.size} " +
                    "codecs=${renditions.map { it.codec }.distinct()} qualities=${renditions.map { it.quality }.sorted()} " +
                    "raw=${rawCodecs}"
            )
        }
        println("scan[$platform] ok=$ok/${ids.size}")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 制作方资料双路对照探针。
 *
 * 旧路径 `reading/bookapi/multi-detail/v1/`（book_id + book_type=2）取的是书稿的
 * `author` 字段，短剧作品常常没有作者署名或直接返回业务错误，界面就落到
 * 「制作方资料读取失败 · 重试」。官方客户端的制作方来自内容分发域的
 * `book_pack_fields/inner_feed_detail/v1/`：`main_creator_users_group` 里按
 * `group_type`（出品方 / 制作方 / 演员）分组，`ugc_user_infos[].base_info.user_name`
 * 是名称、`user_id` 是主体 id。
 *
 * 这里两条都打一遍，只用于确认现行上游的可用性与字段形态。
 */
private fun producerProbe(args: Array<String>) {
    val at = args.indexOf("--producer-probe")
    val id = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --producer-probe <seriesId>")
    val http = OkHttpClient()
    val values = VendorConstants.device
    fun dump(label: String, request: okhttp3.Request) {
        val (code, text) = try {
            RequestScope.execute(http.newCall(request)) { r -> r.code to r.body?.string().orEmpty() }
        } catch (e: Exception) {
            -1 to "ERR:${e.javaClass.simpleName}:${e.message}"
        }
        println("== $label http=$code bytes=${text.toByteArray().size}")
        println(text.take(600))
        println()
    }
    fun builder(signed: Signer.Request): okhttp3.Request.Builder {
        val b = okhttp3.Request.Builder().url(signed.url)
        for ((k, v) in signed.headers) b.header(k, v)
        return b
    }
    try {
        val legacy = Signer().sign(
            "https://api5-normal-sinfonlinec.fqnovel.com/reading/bookapi/multi-detail/v1/",
            values + mapOf("book_id" to id, "book_type" to "2"),
        )
        dump("legacy multi-detail", builder(legacy).build())

        val payload =
            org.json.JSONObject()
                .put("req_ids", org.json.JSONArray().put(id.toLong()))
                .put(
                    "req_fields",
                    org.json.JSONArray().put("main_creator_users_group").put("video_origin_book"),
                )
                .toString()
                .toByteArray()
        val feed = Signer().sign(
            "https://api5-normal-sinfonlinea.fqnovel.com/reading/distribution/book_pack_fields/inner_feed_detail/v1/",
            values,
            payload,
        )
        dump(
            "inner_feed_detail",
            builder(feed).post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .build(),
        )
        val series = Signer().sign(
            "https://api5-normal-sinfonlinea.fqnovel.com/reading/distribution/book_pack_fields/series_detail_info/v1/",
            values,
            org.json.JSONObject()
                .put("book_pack_channel", "series_detail_info")
                .put("req_ids", org.json.JSONArray().put(id.toLong()))
                .put(
                    "req_fields",
                    org.json.JSONArray().put("video_tag_info").put("announcement_info"),
                )
                .toString()
                .toByteArray(),
        )
        val body = series.body ?: ByteArray(0)
        dump(
            "series_detail_info",
            builder(series).post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .build(),
        )
    } finally {
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }
    val repo = ContentRepository()
    try {
        println("repository.producer(id=$id) = ${repo.producer(id)}")
    } catch (e: Exception) {
        println("repository.producer(id=$id) failed: ${e.javaClass.simpleName}: ${e.message}")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 取址响应原文探针：定位「返回了 200 + 非空正文，但解析不出本集模型」的真实结构。
 *
 * 生产链路只把 `stage=video-tab-*` 这一层带进诊断，看不到上游到底回了什么；
 * 这里按三台接入点各打一次 video_tab，打印 code / data 键 / video_model_data 的键
 * 与条目内字段，并抽样片源字段，用来区分「id 不匹配」「结构改版」「本集未下发」。
 *
 * `--matrix` 追加参数矩阵：把 device_level / use_os_player / need_mp4_align 逐组合扫一遍，
 * 用于判断「本集只有 bytevc2」是上游固定下发，还是能被某个协商参数换出 bytevc1。
 */
private fun playDump(args: Array<String>) {
    val at = args.indexOf("--play-dump")
    val id = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-dump <videoId> [--raw] [--matrix]")
    val raw = args.contains("--raw")
    val matrix = args.contains("--matrix")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val identity = session.profile(repo.http)
        for (host in PlayRetryPlan.hosts) {
            val now = System.currentTimeMillis()
            val request = VideoTabLink.request(id, identity.values, now, identity.videoUa, identity.cookie, host)
            val (code, text) = runCatching {
                RequestScope.execute(client.newCall(request)) { r -> r.code to r.body?.string().orEmpty() }
            }.getOrElse { -1 to "ERR:${it.javaClass.simpleName}:${it.message}" }
            println("== video_tab [${PlayRetryPlan.tag(host)}] http=$code bytes=${text.toByteArray().size}")
            describeTabPayload(text, id, raw)
        }
        if (matrix) {
            val variants = buildList {
                for (level in listOf("0", "1", "2", "3")) {
                    for (osPlayer in listOf("0", "1")) {
                        for (align in listOf("0", "1")) {
                            add(mapOf(
                                "device_level" to level,
                                "use_os_player" to osPlayer,
                                "need_mp4_align" to align,
                            ))
                        }
                    }
                }
            }
            println("== matrix variants=${variants.size} host=b")
            for (variant in variants) {
                val now = System.currentTimeMillis()
                val request = tabRequest(identity, id, now, variant)
                val text = runCatching {
                    RequestScope.execute(client.newCall(request)) { r -> r.body?.string().orEmpty() }
                }.getOrElse { "" }
                val codecs = runCatching {
                    VideoTabLink.parse(text, id).groupingBy { it.codec.ifEmpty { "?" } }.eachCount()
                }.getOrElse { mapOf("ERR:${it.javaClass.simpleName}" to 1) }
                println("  ${variant.entries.joinToString(",") { "${it.key}=${it.value}" }} bytes=${text.length} codecs=$codecs")
            }
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/** 与 [VideoTabLink.request] 同构，但允许覆盖业务参数，仅供参数矩阵探针使用。 */
private fun tabRequest(
    identity: PlaybackDeviceSession.Profile,
    id: String,
    now: Long,
    overrides: Map<String, String>,
): okhttp3.Request {
    val values = LinkedHashMap(identity.values).apply {
        put("video_id", id)
        put("video_id_type", "0")
        put("device_level", "1")
        put("need_all_video_definition", "1")
        put("need_mp4_align", "0")
        put("use_os_player", "0")
        put("video_platform", "1024")
        put("source", "0")
        put("from_video_id", "")
        putAll(overrides)
    }
    val base = "https://${VideoTabLink.HOST}/reading/bookapi/video_tab/multi_video_model/v1/"
    val signed = Signer(clock = { now }, device = values, mobileV5 = true)
        .signPlayback(base, values, null, now = now)
    val builder = okhttp3.Request.Builder().url(signed.url)
    signed.headers.forEach { (key, value) -> if (key != "User-Agent") builder.header(key, value) }
    builder.header("User-Agent", identity.videoUa)
    if (identity.cookie.isNotBlank()) builder.header("Cookie", identity.cookie)
    return builder.get().build()
}

private fun describeTabPayload(text: String, id: String, raw: Boolean) {
    if (text.startsWith("ERR:")) {
        println("   $text")
        return
    }
    if (text.isBlank()) {
        println("   <empty body>")
        return
    }
    val root = runCatching { org.json.JSONObject(text) }.getOrNull() ?: run {
        println("   not-json head=${text.take(240)}")
        return
    }
    println("   code=${root.optInt("code")} message=${root.optString("message").take(60)}")
    println("   root.keys=${root.keys().asSequence().toList()}")
    val data = root.optJSONObject("data") ?: run {
        println("   no data object")
        return
    }
    println("   data.keys=${data.keys().asSequence().toList()}")
    val group = data.optJSONObject("video_model_data")
    if (group == null) {
        println("   no video_model_data; data.head=${data.toString().take(400)}")
        return
    }
    val keys = group.keys().asSequence().toList()
    println("   video_model_data.keys=$keys containsRequested=${keys.contains(id)}")
    for (key in keys.take(2)) {
        val entry = group.optJSONObject(key) ?: continue
        println("   [$key] entry.keys=${entry.keys().asSequence().toList()}")
        val model = when (val value = entry.opt("video_model") ?: entry.opt("video_model_data")) {
            is org.json.JSONObject -> value
            is String -> runCatching { org.json.JSONObject(value) }.getOrNull()
            else -> null
        } ?: entry
        println("   [$key] model.keys=${model.keys().asSequence().toList()}")
        // 标量字段（fallback_api / media_type / status / version / url_expire）是判断
        // 「本集只有 bytevc2」时还有没有第二条取址通道的唯一线索，逐项打出来。
        val scalars = model.keys().asSequence().filter { field ->
            model.opt(field) !is org.json.JSONObject && model.opt(field) !is org.json.JSONArray
        }.map { field -> "$field=${model.optString(field).take(160)}" }.toList()
        if (scalars.isNotEmpty()) println("   [$key] model.scalars=$scalars")
        // fallback_api 是官方给的第二条取址通道（vas fplay），带 codec_type 协商位；
        // 本集只有 bytevc2 时它是唯一还能换出 HEVC 的入口，完整打印便于逐个 codec_type 试。
        PlaybackModels.fallback(model)?.let { println("   [$key] fallback_api=$it") }
        val list = model.opt("video_list")
        when (list) {
            is org.json.JSONArray -> {
                val rows = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                println("   [$key] video_list(n=${rows.size})=" + rows.take(6).map { row ->
                    val meta = row.optJSONObject("video_meta")
                    val codec = row.optString("codec_type").ifEmpty { meta?.optString("codec_type").orEmpty() }
                    val quality = row.optString("quality").ifEmpty { meta?.optString("quality").orEmpty() }
                    "$codec/$quality/${row.optInt("vwidth")}x${row.optInt("vheight")}/url=${row.optString("main_url").take(28)}"
                })
            }
            is org.json.JSONObject -> println("   [$key] video_list(object).keys=${list.keys().asSequence().toList()}")
            else -> println("   [$key] video_list missing")
        }
    }
    if (raw) println("   raw=${text.take(3000)}")
}

/**
 * 取址结果可播性验证：取一集的档位表，并对最高档发 Range 请求，
 * 确认解密后的地址真能出字节（而不是只有 URL 没有内容）。
 */
private fun playFetch(repo: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--play-fetch")
    val id = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --play-fetch <videoId>")
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val ladder = repo.streamLadderVideoTab(id)
        val rows = ladder.renditions
        println("fetch id=$id tiers=${rows.size} " +
            "quality=${rows.map { it.quality }} codecs=${rows.map { it.codec }}")
        val best = rows.maxByOrNull { it.quality.toInt() } ?: run { println("fetch no-tier"); return }
        val response = RequestScope.execute(client.newCall(
            okhttp3.Request.Builder().url(best.url)
                .header("Range", "bytes=0-65535")
                .header("User-Agent", "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)")
                .get().build()
        )) { r -> Triple(r.code, r.header("Content-Range"), r.body?.bytes()?.size ?: 0) }
        println("fetch best=${best.quality}P codec=${best.codec} http=${response.first} " +
            "range=${response.second} bytes=${response.third} keyed=${best.key != null}")
    } catch (problem: IOException) {
        println("fetch FAIL ${problem.javaClass.simpleName}: ${problem.message}")
        problem.suppressed.forEach { if (it is PlaybackDiagnosticException) println("    diag: ${it.detail}") }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 推荐流多集取址回归：对推荐页前 N 部作品，各取前 M 集走生产取址链路，
 * 命中失败时打印该集 id 与整条诊断链，用于复现「前几集正常、中途某集取不到」。
 */
private fun feedSeriesScan(repo: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--feed-series-scan")
    val series = args.getOrNull(at + 1)?.toIntOrNull()?.coerceIn(1, 40) ?: 6
    val perSeries = args.getOrNull(args.indexOf("--limit") + 1)?.toIntOrNull()?.coerceIn(1, 200) ?: 12
    val feed = RecommendationFeed(repo.http, cursor = RecommendationCursor())
    val items = feed.page(1).items.take(series)
    println("feed-series-scan series=${items.size} perSeries=$perSeries")
    var ok = 0
    var fail = 0
    val failures = mutableListOf<String>()
    try {
        for (item in items) {
            val episodes = runCatching { repo.detail(item.id).episodes }.getOrElse { emptyList() }
            if (episodes.isEmpty()) {
                failures += "${item.id}:no-episode"
                continue
            }
            for ((index, video) in episodes.take(perSeries).withIndex()) {
                val result = runCatching { repo.streamLadderWithBackup(video) }
                val error = result.exceptionOrNull()
                if (error == null) {
                    ok++
                    continue
                }
                fail++
                failures += "${item.id}#${index + 1}:$video"
                println(
                    "feed-series-scan FAIL ${item.title.take(12)} series=${item.id} ep=${index + 1} id=$video " +
                        "error=${error.javaClass.simpleName}: ${error.message?.take(80)}"
                )
                error.suppressed.forEach { cause ->
                    if (cause is PlaybackDiagnosticException) println("    diag: ${cause.detail}")
                }
            }
        }
        println("feed-series-scan result ok=$ok fail=$fail failures=$failures")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 推荐流取址成功率扫描：对推荐页前 N 部作品走「详情首集 → video_tab 取址」，
 * 逐部打印成功/失败与失败原因，用于定位「少量短剧提示没有可播放的视频资源」。
 *
 * 走的是生产代码路径（[ContentRepository.detail] + [ContentRepository.streamLadderVideoTab]），
 * 失败项会同时打印上游是否给出了分集、模型里有哪些编码，便于区分「上游无源」与「解析过滤」。
 */
/** 真实注册身份的首页推荐逐页诊断：核对与手机端一致的条数、字段与续页游标。 */
/**
 * 登录态推荐流对照：复用抓包（HAR 或 mitm 代理写出的 cap.jsonl）里的登录 Cookie，
 * 走推荐流专用画像（xiaomi14-73932），校验 TV 端推荐请求在登录态下与桌面抓包一致
 * （全横屏、非 110 回退）。不打印凭据。
 */
private fun feedLoginProbe(capturePath: String) {
    val file = java.io.File(capturePath)
    var cookie = ""
    var cookieKeys = emptyList<String>()
    var capturedUrl = ""
    if (file.readText().trimStart().startsWith("{\"log\"")) {
        val root = org.json.JSONObject(file.readText())
        val entries = root.getJSONObject("log").getJSONArray("entries")
        for (i in 0 until entries.length()) {
            val request = entries.optJSONObject(i)?.optJSONObject("request") ?: continue
            val url = request.optString("url")
            if (!url.contains("/reading/bookapi/bookmall/")) continue
            val headers = request.optJSONArray("headers") ?: continue
            for (h in 0 until headers.length()) {
                val row = headers.optJSONObject(h) ?: continue
                if (row.optString("name").equals("cookie", ignoreCase = true)) {
                    cookie = row.optString("value")
                }
            }
            if (cookie.isNotBlank()) {
                capturedUrl = url.substringBefore('?')
                break
            }
        }
    } else {
        for (line in file.readLines()) {
            if (line.isBlank()) continue
            val entry = runCatching { org.json.JSONObject(line) }.getOrNull() ?: continue
            val target = entry.optString("target")
            if (!target.contains("/bookapi/bookmall/")) continue
            val headers = entry.optJSONObject("req_headers") ?: continue
            val value = headers.keys().asSequence()
                .firstOrNull { it.equals("cookie", ignoreCase = true) }
                ?.let { headers.optString(it) }
                .orEmpty()
            if (value.isNotBlank()) {
                cookie = value
                capturedUrl = target.substringBefore('?')
                break
            }
        }
    }
    if (cookie.isNotBlank()) {
        cookieKeys = cookie.split(";").map { it.trim().substringBefore("=") }.filter { it.isNotBlank() }
    }
    println(
        "feed-login capture; cookiePresent=${cookie.isNotBlank()}; keys=${cookieKeys.size}; " +
            "endpoint=${capturedUrl.substringAfter("/bookapi/", "")}"
    )
    if (cookie.isBlank()) {
        println("feed-login abort; 抓包中没有带 Cookie 的推荐流请求")
        return
    }
    val http =
        OkHttpClient.Builder()
            .dns(DohDns.DEFAULT)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .cookieJar(MemoryCookies())
            .build()
    val session = PlaybackDeviceSession.forFeedProfile("xiaomi14-73932")
    val cursor = RecommendationCursor()
    val feed =
        RecommendationFeed(
            http,
            account = AccountCredentials(cookie),
            cursor = cursor,
            playbackSession = session,
            tabType = "16",
        )
    try {
        for (p in 1..3) {
            val page = feed.page(p)
            val vertical = page.items.count { it.vertical }
            println(
                "feed-login page=$p items=${page.items.size} vertical=$vertical " +
                    "horizontal=${page.items.size - vertical} hasMore=${page.hasMore} " +
                    "unsignedFallback=${cursor.unsignedFallback} " +
                    "flow=${cursor.cellFlow?.let { "${it.cellId}/${it.planId}" }} nextOffset=${cursor.offset}"
            )
            println(
                "  titles=" +
                    page.items.take(4).joinToString(" | ") {
                        it.title.take(18) + if (it.vertical) " [V]" else " [H]"
                    }
            )
            if (!page.hasMore) break
        }
    } catch (e: Exception) {
        println("feed-login failed: ${e::class.java.simpleName}: ${e.message}")
    } finally {
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }
}

/** 对照矩阵：匿名/登录 × 画像 × tab/分类路径，定位 TV 端各状态下真正拿到的内容。 */
private fun feedMatrix(capturePath: String) {
    val file = java.io.File(capturePath)
    var cookie = ""
    for (line in file.readLines()) {
        if (line.isBlank()) continue
        val entry = runCatching { org.json.JSONObject(line) }.getOrNull() ?: continue
        val target = entry.optString("target")
        if (!target.contains("/bookapi/bookmall/tab/v")) continue
        val headers = entry.optJSONObject("req_headers") ?: continue
        val value = headers.keys().asSequence()
            .firstOrNull { it.equals("cookie", ignoreCase = true) }
            ?.let { headers.optString(it) }.orEmpty()
        if (value.isNotBlank()) { cookie = value; break }
    }
    val http = OkHttpClient.Builder()
        .dns(DohDns.DEFAULT)
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .cookieJar(MemoryCookies())
        .build()
    fun run(label: String, account: AccountCredentials?, session: PlaybackDeviceSession,
            tabType: String, category: DramaCategory?, pages: Int = 2) {
        val cursor = RecommendationCursor()
        val feed = RecommendationFeed(http, account, cursor, category, session, tabType)
        try {
            for (p in 1..pages) {
                val page = feed.page(p)
                val v = page.items.count { it.vertical }
                println("[$label] p=$p items=${page.items.size} V=$v fallback=${cursor.unsignedFallback} " +
                    "flow=${cursor.cellFlow?.let { "${it.cellId}/${it.planId}" }} next=${cursor.offset}")
                println("[$label]  " + page.items.take(4).joinToString(" | ") {
                    it.title.take(9) + "[" + it.tags.replace(" ", "").take(10) + "]" + if (it.vertical) "V" else "H"
                })
            }
        } catch (e: Exception) {
            println("[$label] ERR ${e::class.java.simpleName}: ${e.message?.take(160)}")
        }
    }
    val login = AccountCredentials(cookie)
    val xiaomi = PlaybackDeviceSession.forFeedProfile("xiaomi14-73932")
    println("feed-matrix cookie=${cookie.isNotBlank()}")
    run("anon+xi14 tab16", null, xiaomi, "16", null, pages = 3)
    run("anon+xi14 tab36-feed", null, xiaomi, "36", null, pages = 3)
    run("anon+xi14 comic-landpage", null, xiaomi, "36", DramaCategory.COMIC, pages = 2)
    run("anon+xi14 real-landpage", null, xiaomi, "39", DramaCategory.REAL, pages = 1)
    run("anon+default tab16", null, PlaybackDeviceSession(), "16", null, pages = 1)
    run("anon+default tab36-feed", null, PlaybackDeviceSession(), "36", null, pages = 1)
    http.connectionPool.evictAll()
    http.dispatcher.executorService.shutdown()
}

private fun feedProbe(tabType: String = "16") {
    val http =
        OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .cookieJar(MemoryCookies())
            .build()
    val session = PlaybackDeviceSession()
    val cursor = RecommendationCursor()
    val feed = RecommendationFeed(http, cursor = cursor, playbackSession = session, tabType = tabType)
    try {
        for (p in 1..3) {
            val page = feed.page(p)
            val flow = cursor.cellFlow
            println(
                "feed page=$p items=${page.items.size} hasMore=${page.hasMore} " +
                    "flow=${flow?.let { "${it.cellId}/${it.planId}/${it.versionTag}" }} " +
                    "nextOffset=${cursor.offset} session=${cursor.session.take(16)}"
            )
            println(
                "  titles=" +
                    page.items.take(4).joinToString(" | ") {
                        it.title.take(18) + if (it.vertical) " [V]" else " [H]"
                    }
            )
            println("  covers=" + page.items.take(2).joinToString(" | ") { it.cover.take(110) })
            if (!page.hasMore) break
        }
    } catch (e: Exception) {
        println("feed-probe failed: ${e::class.java.simpleName}: ${e.message}")
    } finally {
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }
}

private fun feedScan(repo: ContentRepository, args: Array<String>) {
    val at = args.indexOf("--feed-scan")
    val limit = args.getOrNull(at + 1)?.toIntOrNull()?.coerceIn(1, 40) ?: 10
    val feed = RecommendationFeed(repo.http, cursor = RecommendationCursor())
    val items = feed.page(1).items.take(limit)
    println("feed-scan items=${items.size}")
    var ok = 0
    val failures = mutableListOf<String>()
    try {
        for (series in items) {
            val episodes = runCatching { repo.detail(series.id).episodes }.getOrElse { emptyList() }
            if (episodes.isEmpty()) {
                println("feed-scan FAIL no-episode series=${series.id} title=${series.title.take(12)}")
                failures += "${series.id}:no-episode"
                continue
            }
            val first = episodes.first()
            val result = runCatching { repo.streamLadderVideoTab(first) }
            result.fold(
                onSuccess = {
                    ok++
                    println(
                        "feed-scan OK series=${series.id} ep=$first n=${it.renditions.size} " +
                            "codecs=${it.renditions.map { r -> r.codec }.distinct()} " +
                            "q=${it.renditions.map { r -> r.quality }.sorted()} title=${series.title.take(12)}"
                    )
                },
                onFailure = { error ->
                    failures += "${series.id}:${error.javaClass.simpleName}"
                    println(
                        "feed-scan FAIL series=${series.id} ep=$first title=${series.title.take(12)} " +
                            "error=${error.javaClass.simpleName}: ${error.message?.take(60)}"
                    )
                },
            )
        }
        println("feed-scan result ok=$ok/${items.size} failures=$failures")
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}

/**
 * 2026-12-15 新协议探针：按最新抓包打 `POST /novel/player/video_model/v1/`。
 *
 * 抓包请求体只带 `video_id` + `biz_param.need_all_video_definition/video_platform` +
 * `content_type=1004`；签名头只有 x-helios/x-medusa/x-ss-stub（无 gorgon/khronos）。
 */
private fun modelProbe(args: Array<String>) {
    val at = args.indexOf("--model-probe")
    val id = args.getOrNull(at + 1)?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
        ?: error("用法: --model-probe <videoId>")
    val session = PlaybackDeviceSession()
    val repo = ContentRepository(playbackSession = session)
    val client = repo.http.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    try {
        val identity = session.profile(repo.http)
        for (host in listOf("api5-normal-sinfonlineb.fqnovel.com", "api5-normal-sinfonlinea.fqnovel.com")) {
            for (vp in listOf("3", "0", "1024")) {
                val now = System.currentTimeMillis()
                val params = linkedMapOf(
                    "aid" to "8662", "app_name" to "novelread",
                    "version_code" to (identity.values["version_code"] ?: "73932"),
                    "version_name" to (identity.values["version_name"] ?: "7.3.9.32"),
                    "channel" to (identity.values["channel"] ?: "xiaomi_8662_64"),
                    "device_platform" to "android",
                    "device_type" to (identity.values["device_type"] ?: "23127PN0CC"),
                    "os_version" to (identity.values["os_version"] ?: "14"),
                    "update_version_code" to (identity.values["update_version_code"] ?: "73932"),
                    "iid" to identity.values.getValue("iid"),
                    "cdid" to identity.values.getValue("cdid"),
                    "device_id" to identity.values.getValue("device_id"),
                    "_rticket" to now.toString(),
                )
                val body = """{"video_id":"$id","biz_param":{"need_all_video_definition":true,"video_platform":$vp},"content_type":1004}""".toByteArray(Charsets.UTF_8)
                val url = "https://$host/novel/player/video_model/v1/"
                    .toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
                val signed = MobilePlayback.signer.sign(url.toString(), body, identity.values)
                val req = okhttp3.Request.Builder().url(signed.url)
                    .header("User-Agent", identity.videoUa)
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .apply {
                        signed.headers.forEach { (k, v) -> header(k, v) }
                        if (identity.cookie.isNotBlank()) header("Cookie", identity.cookie)
                        if (identity.deviceToken.isNotBlank()) header("x-tt-token", identity.deviceToken)
                    }
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val line = runCatching {
                    RequestScope.execute(client.newCall(req)) { r ->
                        val text = r.body?.string().orEmpty()
                        val rends = runCatching { DesktopLinkV6.parse(text, id) }.getOrNull()
                        "http=${r.code}; bytes=${text.length}; variants=${rends?.size}; codecs=${rends?.map { it.codec }?.distinct()}"
                    }
                }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message?.take(80)}" }
                println("model-probe host=${host.substring(17, 18)} vp=$vp $line")
            }
        }
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}
