package com.roottimer.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object AutoRootNotif {
    private const val CHANNEL = "auto_root"
    private var channelReady = false

    fun post(context: Context, id: Int, title: String, text: String, ongoing: Boolean = false) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!channelReady) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL, context.getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            channelReady = true
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return // silently dropped on 13+ without the grant; the run still happens
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { nm.notify(id, n) }
    }
}

private fun modulesHasKsu(): Boolean = try {
    File("/proc/modules").useLines { lines -> lines.any { it.startsWith("kernelsu ") } }
} catch (_: Exception) {
    false
}

/** Phase 1: wait until Shizuku's binder is up (its own boot receiver starts it). */
class ShizukuWaitWorker(ctx: Context, params: WorkerParameters) :
    Worker(ctx, params) {

    override fun doWork(): Result {
        if (modulesHasKsu()) return Result.success() // already rooted, next worker no-ops
        val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(8)
        while (System.currentTimeMillis() < deadline) {
            if (Shizuku.pingBinder()) return Result.success()
            Thread.sleep(10_000)
        }
        AutoRootNotif.post(
            applicationContext, 1,
            applicationContext.getString(R.string.notif_skip),
            applicationContext.getString(R.string.notif_skip_text)
        )
        // Not a run failure: leave the toggle on for the next boot.
        return Result.failure()
    }
}

/** Phase 2: run the exploit chain through the Shizuku UserService. */
class AutoRootWorker(ctx: Context, params: WorkerParameters) :
    Worker(ctx, params) {

    private fun disableAutoRoot() {
        applicationContext.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(Prefs.AUTO_ROOT, false).apply()
    }

    private fun fail(title: String, text: String): Result {
        AutoRootNotif.post(applicationContext, 1, title, text)
        disableAutoRoot()
        return Result.failure()
    }

    override fun doWork(): Result {
        if (modulesHasKsu()) {
            AutoRootNotif.post(
                applicationContext, 1,
                applicationContext.getString(R.string.notif_already),
                applicationContext.getString(R.string.notif_already_text)
            )
            return Result.success()
        }
        val safeMode = applicationContext
            .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
            .getBoolean(Prefs.SAFE_MODE, false)
        if (Shizuku.getVersion() < 11 ||
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
        ) {
            val msg = applicationContext.getString(R.string.notif_no_perm)
            RunHistoryStore.recordCompleted(
                context = applicationContext,
                source = RunSource.AUTO,
                status = RunStatus.ERROR,
                safeMode = safeMode,
                note = msg,
            )
            return fail(applicationContext.getString(R.string.notif_fail), msg)
        }

        val runId = RunHistoryStore.startRun(applicationContext, RunSource.AUTO, safeMode)
        val runLogs = java.util.Collections.synchronizedList(mutableListOf<String>())
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val outcome = AtomicReference<Pair<Int, Boolean>?>(null)
        val errorNote = AtomicReference<String?>(null)

        val args = Shizuku.UserServiceArgs(
            ComponentName(applicationContext.packageName, RootService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("roottimer")
            .debuggable(false)
            .version(2)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder?.pingBinder() != true) return
                val service = IRootService.Stub.asInterface(binder)
                val cb = object : IRootCallback.Stub() {
                    override fun onLog(line: String) {
                        synchronized(runLogs) {
                            if (runLogs.size < 4000) runLogs.add(line)
                        }
                        if (line.contains("KSU control verified") ||
                            line.contains("PARKED_AFTER_SUCCESS") ||
                            line.contains("[ksu]")
                        ) {
                            AutoRootNotif.post(
                                applicationContext, 1,
                                applicationContext.getString(R.string.notif_auto_started),
                                line, ongoing = true
                            )
                        }
                    }

                    override fun onComplete(exitCode: Int, ksuLoaded: Boolean) {
                        if (completed.compareAndSet(false, true)) {
                            outcome.set(exitCode to ksuLoaded)
                            latch.countDown()
                        }
                    }
                }
                runCatching { service.runExploit(cb) }
                    .onFailure {
                        synchronized(runLogs) {
                            if (runLogs.size < 4000) runLogs.add("error: ${it.message}")
                        }
                        if (completed.compareAndSet(false, true)) {
                            errorNote.set(it.message)
                            outcome.set(-1 to false)
                            latch.countDown()
                        }
                    }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (completed.compareAndSet(false, true)) {
                    errorNote.set("service disconnected")
                    outcome.set(-1 to false)
                    latch.countDown()
                }
            }
        }

        AutoRootNotif.post(
            applicationContext, 1,
            applicationContext.getString(R.string.notif_auto_started),
            applicationContext.getString(R.string.notif_binding), ongoing = true
        )
        runCatching { Shizuku.bindUserService(args, conn) }
            .onFailure {
                RunHistoryStore.finishRun(
                    context = applicationContext,
                    runId = runId,
                    status = RunStatus.ERROR,
                    exitCode = null,
                    ksuLoaded = false,
                    note = it.message,
                    logs = synchronized(runLogs) { runLogs.toList() },
                )
                return fail(
                    applicationContext.getString(R.string.notif_fail),
                    applicationContext.getString(R.string.notif_bind_fail_fmt, it.message ?: "?")
                )
            }

        if (!latch.await(9, TimeUnit.MINUTES)) {
            runCatching { Shizuku.unbindUserService(args, conn, true) }
            val timeoutMsg = applicationContext.getString(R.string.notif_timeout)
            RunHistoryStore.finishRun(
                context = applicationContext,
                runId = runId,
                status = RunStatus.FAILED,
                exitCode = 4,
                ksuLoaded = false,
                note = timeoutMsg,
                logs = synchronized(runLogs) { runLogs.toList() },
            )
            return fail(applicationContext.getString(R.string.notif_fail), timeoutMsg)
        }
        runCatching { Shizuku.unbindUserService(args, conn, true) }

        val (code, loaded) = outcome.get() ?: (-1 to false)
        val note = errorNote.get()
        val status = when {
            loaded -> RunStatus.SUCCESS
            note != null -> RunStatus.ERROR
            code == 0 -> RunStatus.UNVERIFIED
            else -> RunStatus.FAILED
        }
        RunHistoryStore.finishRun(
            context = applicationContext,
            runId = runId,
            status = status,
            exitCode = if (note != null && code == -1) null else code,
            ksuLoaded = loaded,
            note = note,
            logs = synchronized(runLogs) { runLogs.toList() },
        )
        return if (loaded) {
            AutoRootNotif.post(
                applicationContext, 1,
                applicationContext.getString(R.string.notif_success),
                applicationContext.getString(R.string.notif_success_text)
            )
            Result.success()
        } else {
            fail(
                applicationContext.getString(R.string.notif_fail_exit_fmt, code),
                applicationContext.getString(R.string.notif_disabled_hint)
            )
        }
    }
}
