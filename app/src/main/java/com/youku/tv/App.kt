package com.youku.tv

import android.app.Application
import android.util.Log
import com.youku.tv.auth.SessionManager
import java.io.File
import java.util.Date

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this

        // 1. 崩溃处理器必须最先安装，之后任何阶段崩溃都能落盘 + 打 logcat
        installCrashLogger()
        Log.i(TAG, "App onCreate: 崩溃处理器已安装")

        // 2. 初始化全程兜底：即使初始化挂了也不阻断启动，便于用探针日志定位
        try {
            SessionManager.init(this)
            Log.i(TAG, "App onCreate: SessionManager 初始化完成")
        } catch (t: Throwable) {
            Log.e(TAG, "SessionManager 初始化失败", t)
        }
    }

    /**
     * 崩溃日志落盘：闪退时把完整堆栈写到 App 私有目录 crash_log.txt，
     * 同时以 YoukuTV-CRASH 标签输出到 logcat（无 adb 环境也可用文件管理器查看）。
     */
    private fun installCrashLogger() {
        val systemHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                Log.e(CRASH_TAG, Log.getStackTraceString(e))
                val dir = getExternalFilesDir(null) ?: filesDir
                File(dir, "crash_log.txt").appendText(
                    "\n==== ${Date()} thread=${thread.name} ====\n" +
                        Log.getStackTraceString(e) + "\n"
                )
            } catch (t: Throwable) {
                Log.e(CRASH_TAG, "崩溃日志写入失败", t)
            }
            systemHandler?.uncaughtException(thread, e)
        }
    }

    companion object {
        const val TAG = "YoukuTV-START"
        const val CRASH_TAG = "YoukuTV-CRASH"
        lateinit var instance: App
            private set
    }
}
