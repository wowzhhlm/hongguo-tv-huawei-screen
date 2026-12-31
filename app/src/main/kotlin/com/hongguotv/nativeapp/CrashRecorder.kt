// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 未捕获异常落盘：安装完成页“打开”这类系统触发的启动路径崩溃往往来不及看现场，
 * 把最近一次堆栈写到 filesDir/last-crash.txt 并打印到 logcat（HongguoTV FATAL），
 * 方便真机复现后直接 adb 抓取。只记录，不吞异常，原崩溃行为保持不变。
 */
internal object CrashRecorder {
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            installed = true
            val app = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val trace = Log.getStackTraceString(error)
                    Log.e("HongguoTV", "FATAL thread=${thread.name}\n$trace")
                    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    File(app.filesDir, "last-crash.txt").writeText("$stamp\n$trace")
                }
                if (previous != null) {
                    previous.uncaughtException(thread, error)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
        }
    }
}
