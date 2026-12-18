// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import com.hongguotv.core.AppNotice
import com.hongguotv.core.AppNotices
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
    private val idle: () -> Boolean,
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = activity.getSharedPreferences("app_notices", Activity.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var active = false
    @Volatile private var busy = false
    private var dialog: AlertDialog? = null
    private var pendingId: String? = null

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
        dialog?.let { if (it.isShowing) it.dismiss() }
        dialog = null
        pendingId = null
    }

    fun destroy() {
        pause()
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
        if (cached == null || now - last >= FETCH_INTERVAL_MS || now < last) fetch()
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
        if (!notice.force) builder.setNegativeButton("关闭", null).setCancelable(true)
        val next = builder.create()
        dialog = next
        pendingId = notice.id
        next.setOnDismissListener {
            if (dialog === next) {
                dialog = null
                pendingId = null
            }
            if (notice.force && !seen().contains(notice.id)) {
                // 强公告不可取消：按钮点击已标记；若被系统关闭则下一次仍会提示。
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
                val raw = AppNotices.fetch(http, NoticeUrls.urls, timeoutSeconds = 12)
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
