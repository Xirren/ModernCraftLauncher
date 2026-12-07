package com.moderncraft.launcher

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.moderncraft.runtime.JvmRunner
import com.moderncraft.runtime.RuntimeBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Isolated :installer process service for running headless JVM installer tasks
 * (such as NeoForge BinaryPatcher / InstallerTools processors) without affecting MainActivity.
 */
class InstallerProcessService : Service() {
    companion object {
        private const val EXTRA_JAVA_HOME = "java_home"
        private const val EXTRA_WORK_DIR = "work_dir"
        private const val EXTRA_JVM_ARGS = "jvm_args"

        private const val MSG_START_TASK = 1
        private const val MSG_LOG = 2
        private const val MSG_EXIT = 3
        private const val MSG_SHUTDOWN = 4
        private const val MSG_STARTED = 5
        private const val MSG_BUSY_DYING = 6
        private const val KEY_LINE = "line"

        private const val MAX_BIND_RETRIES = 10
        private const val RETRY_DELAY_MS = 50L
        private const val DEATH_WAIT_TIMEOUT_MS = 2000L
        private const val BUSY_DEATH_WAIT_TIMEOUT_MS = 300L
        private const val SERVICE_SHUTDOWN_FALLBACK_MS = 500L

        private val taskMutex = Mutex()

        private sealed class AttemptResult {
            data class Completed(val exitCode: Int) : AttemptResult()
            data object RetryOldProcess : AttemptResult()
        }

        suspend fun runJvmTask(
            context: Context,
            javaHome: File,
            workingDir: File,
            jvmArgs: List<String>,
            onLog: (String) -> Unit
        ): Int = taskMutex.withLock {
            val appCtx = context.applicationContext
            for (attempt in 1..MAX_BIND_RETRIES) {
                when (val result = runSingleAttempt(appCtx, javaHome, workingDir, jvmArgs, onLog)) {
                    is AttemptResult.Completed -> return@withLock result.exitCode
                    AttemptResult.RetryOldProcess -> {
                        if (attempt == MAX_BIND_RETRIES) {
                            throw IllegalStateException("安装器子进程正忙，无法启动新的 JVM 任务")
                        }
                        delay(RETRY_DELAY_MS)
                    }
                }
            }
            throw IllegalStateException("无法启动安装器子进程")
        }

        private suspend fun runSingleAttempt(
            appCtx: Context,
            javaHome: File,
            workingDir: File,
            jvmArgs: List<String>,
            onLog: (String) -> Unit
        ): AttemptResult = suspendCancellableCoroutine { cont ->
            val mainHandler = Handler(Looper.getMainLooper())
            val resumed = AtomicBoolean(false)
            val unbound = AtomicBoolean(false)
            val taskAccepted = AtomicBoolean(false)
            val exitReceived = AtomicBoolean(false)
            val completedExitCode = AtomicInteger(0)
            val serviceBinderRef = AtomicReference<IBinder?>(null)
            val timeoutRunnableRef = AtomicReference<Runnable?>(null)
            lateinit var connection: ServiceConnection
            lateinit var deathRecipient: IBinder.DeathRecipient

            fun cancelTimeout() {
                timeoutRunnableRef.getAndSet(null)?.let { mainHandler.removeCallbacks(it) }
            }

            fun safeUnbind() {
                if (unbound.compareAndSet(false, true)) {
                    runCatching { appCtx.unbindService(connection) }
                }
            }

            fun cleanup() {
                cancelTimeout()
                serviceBinderRef.getAndSet(null)?.let { binder ->
                    runCatching { binder.unlinkToDeath(deathRecipient, 0) }
                }
                safeUnbind()
            }

            fun sendShutdown(binder: IBinder?) {
                if (binder != null) {
                    runCatching { Messenger(binder).send(Message.obtain(null, MSG_SHUTDOWN)) }
                }
            }

            fun finishWithResult(result: AttemptResult) {
                cleanup()
                if (resumed.compareAndSet(false, true) && cont.isActive) {
                    cont.resume(result)
                }
            }

            fun finishWithError(error: Throwable) {
                cleanup()
                if (resumed.compareAndSet(false, true) && cont.isActive) {
                    cont.resumeWithException(error)
                }
            }

            fun scheduleFallbackFinish(delayMs: Long, result: AttemptResult) {
                val r = Runnable { finishWithResult(result) }
                timeoutRunnableRef.getAndSet(r)?.let { mainHandler.removeCallbacks(it) }
                mainHandler.postDelayed(r, delayMs)
            }

            fun onProcessDied(errorMessage: String) {
                when {
                    exitReceived.get() -> finishWithResult(AttemptResult.Completed(completedExitCode.get()))
                    !taskAccepted.get() -> finishWithResult(AttemptResult.RetryOldProcess)
                    else -> finishWithError(IllegalStateException(errorMessage))
                }
            }

            deathRecipient = IBinder.DeathRecipient {
                onProcessDied("安装器子进程异常断开或崩溃")
            }

            val clientMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
                when (msg.what) {
                    MSG_LOG -> {
                        val line = msg.data?.getString(KEY_LINE)
                        if (line != null) onLog(line)
                        true
                    }
                    MSG_STARTED -> {
                        taskAccepted.set(true)
                        true
                    }
                    MSG_BUSY_DYING -> {
                        val binder = serviceBinderRef.get()
                        sendShutdown(binder)
                        safeUnbind()
                        if (binder == null || !binder.isBinderAlive) {
                            finishWithResult(AttemptResult.RetryOldProcess)
                        } else {
                            scheduleFallbackFinish(BUSY_DEATH_WAIT_TIMEOUT_MS, AttemptResult.RetryOldProcess)
                        }
                        true
                    }
                    MSG_EXIT -> {
                        if (!exitReceived.get()) {
                            completedExitCode.set(msg.arg1)
                            if (exitReceived.compareAndSet(false, true)) {
                                val binder = serviceBinderRef.get()
                                sendShutdown(binder)
                                safeUnbind()
                                if (binder == null || !binder.isBinderAlive) {
                                    finishWithResult(AttemptResult.Completed(msg.arg1))
                                } else {
                                    scheduleFallbackFinish(
                                        DEATH_WAIT_TIMEOUT_MS,
                                        AttemptResult.Completed(msg.arg1)
                                    )
                                }
                            }
                        }
                        true
                    }
                    else -> false
                }
            })

            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (resumed.get() || !cont.isActive) {
                        safeUnbind()
                        return
                    }
                    if (service == null) {
                        finishWithError(IllegalStateException("安装器子进程未返回有效 Binder"))
                        return
                    }
                    serviceBinderRef.set(service)
                    try {
                        service.linkToDeath(deathRecipient, 0)
                    } catch (_: RemoteException) {
                        onProcessDied("安装器子进程已退出")
                        return
                    }
                    val startMsg = Message.obtain(null, MSG_START_TASK).apply {
                        replyTo = clientMessenger
                        data = Bundle().apply {
                            putString(EXTRA_JAVA_HOME, javaHome.absolutePath)
                            putString(EXTRA_WORK_DIR, workingDir.absolutePath)
                            putStringArrayList(EXTRA_JVM_ARGS, ArrayList(jvmArgs))
                        }
                    }
                    try {
                        Messenger(service).send(startMsg)
                    } catch (e: RemoteException) {
                        onProcessDied("无法向安装器子进程发送任务: ${e.message}")
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    onProcessDied("安装器子进程异常断开或崩溃")
                }

                override fun onBindingDied(name: ComponentName?) {
                    onProcessDied("安装器子进程绑定已失效")
                }

                override fun onNullBinding(name: ComponentName?) {
                    finishWithError(IllegalStateException("安装器子进程拒绝绑定"))
                }
            }

            val intent = Intent(appCtx, InstallerProcessService::class.java)
            val bound = runCatching {
                appCtx.bindService(intent, connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
            }.getOrElse { e ->
                finishWithError(e)
                return@suspendCancellableCoroutine
            }
            if (!bound) {
                finishWithError(IllegalStateException("无法绑定安装器子进程"))
                return@suspendCancellableCoroutine
            }

            cont.invokeOnCancellation {
                resumed.set(true)
                sendShutdown(serviceBinderRef.get())
                cleanup()
            }
        }
    }

    private val taskStarted = AtomicBoolean(false)
    private val shutdownLatch = CountDownLatch(1)

    private fun killInstallerProcess() {
        shutdownLatch.countDown()
        Process.killProcess(Process.myPid())
    }

    private fun awaitShutdownAndKill() {
        try {
            shutdownLatch.await(SERVICE_SHUTDOWN_FALLBACK_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        Process.killProcess(Process.myPid())
    }

    private val serviceMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            MSG_SHUTDOWN -> {
                killInstallerProcess()
                true
            }
            MSG_START_TASK -> {
                val replyTo = msg.replyTo ?: return@Handler true
                val data = msg.data
                val javaHomePath = data?.getString(EXTRA_JAVA_HOME)
                val workDirPath = data?.getString(EXTRA_WORK_DIR)
                val jvmArgs = data?.getStringArrayList(EXTRA_JVM_ARGS)

                if (javaHomePath == null || workDirPath == null || jvmArgs == null) {
                    sendExit(replyTo, -1)
                    return@Handler true
                }
                if (!taskStarted.compareAndSet(false, true)) {
                    sendSignal(replyTo, MSG_BUSY_DYING)
                    return@Handler true
                }

                sendSignal(replyTo, MSG_STARTED)
                startHeadlessJvm(javaHomePath, workDirPath, jvmArgs, replyTo)
                true
            }
            else -> false
        }
    })

    override fun onBind(intent: Intent?): IBinder = serviceMessenger.binder

    override fun onDestroy() {
        super.onDestroy()
        // Ensure any in-flight headless JVM in the isolated :installer process terminates on cancel/unbind
        killInstallerProcess()
    }

    private fun sendSignal(replyTo: Messenger, what: Int) {
        runCatching {
            replyTo.send(Message.obtain(null, what))
        }
    }

    private fun sendLog(replyTo: Messenger, line: String) {
        runCatching {
            val m = Message.obtain(null, MSG_LOG).apply {
                data = Bundle().apply { putString(KEY_LINE, line) }
            }
            replyTo.send(m)
        }
    }

    private fun sendExit(replyTo: Messenger, code: Int) {
        runCatching {
            val m = Message.obtain(null, MSG_EXIT, code, 0)
            replyTo.send(m)
        }
    }

    private fun startHeadlessJvm(
        javaHomePath: String,
        workDirPath: String,
        jvmArgs: List<String>,
        replyTo: Messenger
    ) {
        val reported = AtomicBoolean(false)
        fun reportExitOnce(code: Int) {
            if (reported.compareAndSet(false, true)) {
                sendExit(replyTo, code)
            }
        }

        val bridge = RuntimeBridge(
            onLogLine = { line -> sendLog(replyTo, line) },
            onExitCallback = { code ->
                reportExitOnce(code)
                awaitShutdownAndKill()
            }
        )

        Thread({
            try {
                val code = JvmRunner.launchHeadless(
                    context = applicationContext,
                    javaHome = File(javaHomePath),
                    workingDir = File(workDirPath),
                    jvmArgs = jvmArgs,
                    bridge = bridge,
                    onLog = { sendLog(replyTo, it) }
                )
                reportExitOnce(code)
            } catch (t: Throwable) {
                sendLog(replyTo, "[Installer ERROR] ${t.message}")
                reportExitOnce(-1)
            } finally {
                awaitShutdownAndKill()
            }
        }, "MCL-Installer-JVM").start()
    }
}
