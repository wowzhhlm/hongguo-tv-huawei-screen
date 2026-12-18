// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.os.Looper
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 26])
@LooperMode(LooperMode.Mode.PAUSED)
class NoticeControllerTest {
    private fun raw(force: Boolean) =
        """{"schema":1,"notices":[{"id":"n1","title":"公告","body":"正文","minVersionCode":0,"force":$force}]}"""

    @Test
    fun failedFetchWithoutCacheIsThrottledByIntervalInsteadOfRetryingEvery15Seconds() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val prefs = activity.getSharedPreferences("app_notices", 0)
        prefs.edit().clear().commit()
        val calls = AtomicInteger()
        val started = CountDownLatch(1)
        val notice =
            NoticeController(
                activity,
                versionCode = 71,
                fetchNotices = {
                    calls.incrementAndGet()
                    started.countDown()
                    throw IOException("offline")
                },
            ) { true }
        try {
            notice.resume()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val deadline = System.currentTimeMillis() + 3000
            while (prefs.getLong("last_fetch", 0L) == 0L && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, calls.get())
            // 无缓存 + 上次失败：后续多轮 15 秒 poll 不应再次请求。
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(45))
            assertEquals(1, calls.get())
            assertTrue(prefs.getLong("last_fetch", 0L) > 0L)
        } finally {
            notice.destroy()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun forceNoticeIsNotCancelableAndSurvivesActivityPause() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val prefs = activity.getSharedPreferences("app_notices", 0)
        prefs.edit().clear().putString("raw", raw(force = true))
            .putLong("last_fetch", System.currentTimeMillis()).commit()
        val notice =
            NoticeController(
                activity,
                versionCode = 71,
                fetchNotices = { error("有缓存且未到周期不应拉取") },
            ) { true }
        try {
            notice.resume()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9))
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            assertFalse("强公告不可取消", shadowOf(dialog).isCancelable)
            assertFalse("强公告点外部不可取消", shadowOf(dialog).isCancelableOnTouchOutside)

            notice.pause()
            assertTrue("切后台不应收起强公告", dialog.isShowing)

            notice.destroy()
            assertFalse(dialog.isShowing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun dismissedNormalNoticeIsMarkedSeenAndNotShownAgainByPoll() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val prefs = activity.getSharedPreferences("app_notices", 0)
        prefs.edit().clear().putString("raw", raw(force = false))
            .putLong("last_fetch", System.currentTimeMillis()).commit()
        val notice =
            NoticeController(
                activity,
                versionCode = 71,
                fetchNotices = { error("有缓存且未到周期不应拉取") },
            ) { true }
        try {
            notice.resume()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9))
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
            assertTrue("普通公告收起后应记为已读", prefs.getStringSet("seen", emptySet())!!.contains("n1"))
            assertFalse("同一普通公告不应被下一轮轮询再次弹出", ShadowAlertDialog.getLatestAlertDialog().isShowing)
        } finally {
            notice.destroy()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun normalNoticeStillCancelable() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val prefs = activity.getSharedPreferences("app_notices", 0)
        prefs.edit().clear().putString("raw", raw(force = false))
            .putLong("last_fetch", System.currentTimeMillis()).commit()
        val notice =
            NoticeController(
                activity,
                versionCode = 71,
                fetchNotices = { error("有缓存且未到周期不应拉取") },
            ) { true }
        try {
            notice.resume()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9))
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertTrue(shadowOf(dialog).isCancelable)
            notice.pause()
            assertFalse("普通公告切后台应收起", dialog.isShowing)
        } finally {
            notice.destroy()
            controller.pause().stop().destroy()
        }
    }
}
