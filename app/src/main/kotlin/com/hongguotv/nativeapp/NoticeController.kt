// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import com.hongguotv.core.AppNotice
import com.hongguotv.core.AppNotices
import com.hongguotv.core.DohDns
import com.hongguotv.core.UpdateDownloadSources
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * 服务端公告展示（对齐桌面版 Notices）：从本仓库 Release 资产 `notice.json` 读取，
 * 独立于更新检查；下载失败时直接用本地缓存的最近一份，保证断网/更新源不可达也能看到公告。
 *
 * 只在空闲时弹窗，不打断播放；强公告不可取消，普通公告可通过返回键关闭。
 * 已读 id 保存在 SharedPreferences，同一公告不重复打扰。
 */
class NoticeController(
    private val activity: Activity,
    private val versionCode: Long = BuildConfig.VERSION_CODE.toLong(),
    private val fetchNotices: (OkHttpClient) -> String = { AppNotices.fetch(it, NoticeUrls.urls, timeoutSeconds = 12) },
    private val idle: () -> Boolean,
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences("app_notices", Activity.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .dns(DohDns.DEFAULT)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var active = false
    @Volatile private var busy = false
    private var dialog: AlertDialog? = null
    private var pendingId: String? = null
    private var pendingForce = false

    private val poll = object : Runnable {
        override fun run() {
            if (!active) return
            if (idle() && dialog == null && !busy) scheduleOrShow()
            main.postDelayed(this, 15_000)
        }
    }

    fun resume() {
        active = true
        main.removeCallbacks(poll)
        main.postDelayed(poll, 9_000)
    }

    fun pause() {
        active = false
        main.removeCallbacks(poll)
        // 强公告不因切后台而消失；只有普通公告随生命周期收起，destroy 时再统一释放窗口。
        if (!pendingForce) {
            dialog?.let { if (it.isShowing) it.dismiss() }
            dialog = null
            pendingId = null
        }
    }

    fun destroy() {
        active = false
        main.removeCallbacks(poll)
        dialog?.let { if (it.isShowing) it.dismiss() }
        dialog = null
        pendingId = null
        pendingForce = false
        worker.shutdownNow()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    private fun seen(): Set<String> = prefs.getStringSet("seen", emptySet()) ?: emptySet()

    private fun markSeen(id: String) {
        val next = seen().toMutableSet().also { it += id }
        // 只保留最近 50 条，避免 SharedPreferences 无限增长。
        val trimmed = next.toList().takeLast(50).toSet()
        prefs.edit().putStringSet("seen", trimmed).apply()
    }

    private fun scheduleOrShow() {
        val cached = prefs.getString("raw", null)
        if (cached != null && showNext(cached)) return
        val now = System.currentTimeMillis()
        val last = prefs.getLong("last_fetch", 0L)
        // 首次拉取（last==0）后，无论有没有缓存都受 FETCH_INTERVAL_MS 约束：
        // 无缓存且拉取失败时不能每轮 poll（15 秒）重试，否则会持续打 origin + 镜像。
        if (last == 0L || now - last >= FETCH_INTERVAL_MS || now < last) fetch()
    }

    private fun showNext(raw: String): Boolean {
        val notices = runCatching { AppNotices.parse(raw) }.getOrNull() ?: return false
        val notice: AppNotice =
            AppNotices.pick(notices, versionCode, System.currentTimeMillis(), seen()) ?: return false
        if (dialog?.isShowing == true) return false
        val builder = AlertDialog.Builder(activity)
            .setTitle(notice.title)
            .setMessage(notice.body)
            .setPositiveButton("知道了") { _, _ -> markSeen(notice.id) }
            .setCancelable(!notice.force)
        if (!notice.force) builder.setNegativeButton("关闭", null)
        val next = builder.create()
        // 强公告不可通过返回键、点击外部或切后台关闭；普通公告保持原有关闭方式。
        next.setCancelable(!notice.force)
        next.setCanceledOnTouchOutside(!notice.force)
        dialog = next
        pendingId = notice.id
        pendingForce = notice.force
        next.setOnDismissListener {
            if (dialog === next) {
                dialog = null
                pendingId = null
                pendingForce = false
            }
            when {
                // 普通公告无论点「关闭」还是返回键收起都记为已读，否则下一轮 poll 会再次弹出同一条。
                !notice.force && !seen().contains(notice.id) -> markSeen(notice.id)
                // 强公告只允许正按钮记为已读；若被系统强制关闭（如 Activity 销毁），15 秒后重新提示。
                notice.force && !seen().contains(notice.id) && active -> {
                    main.removeCallbacks(poll)
                    main.postDelayed(poll, 15_000)
                }
            }
        }
        next.show()
        return true
    }

    private fun fetch() {
        busy = true
        worker.execute {
            val now = System.currentTimeMillis()
            try {
                val raw = fetchNotices(http)
                AppNotices.parse(raw)
                prefs.edit().putString("raw", raw).putLong("last_fetch", now).apply()
                main.post {
                    busy = false
                    if (active && idle()) showNext(raw)
                }
            } catch (_: Exception) {
                // 保留旧缓存；记录尝试时间，避免无网络时频繁重试。
                prefs.edit().putLong("last_fetch", now).apply()
                main.post { busy = false }
            }
        }
    }

    private companion object {
        const val FETCH_INTERVAL_MS = 6 * 60 * 60 * 1000L
    }
}

/** 公告与更新使用同一 Release 资产 + 镜像白名单，避免新增不可信域名。 */
internal object NoticeUrls {
    val urls: List<String>
        get() = UpdateDownloadSources.urls("${com.hongguotv.core.AppUpdate.RELEASES}/latest/download/notice.json")
}
