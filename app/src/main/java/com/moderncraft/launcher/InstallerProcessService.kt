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
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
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
        private const val KEY_LINE = "line"

        suspend fun runJvmTask(
            context: Context,
            javaHome: File,
            workingDir: File,
            jvmArgs: List<String>,
            onLog: (String) -> Unit
        ): Int = suspendCancellableCoroutine { cont ->
            val appCtx = context.applicationContext
            val resumed = AtomicBoolean(false)
            val unbound = AtomicBoolean(false)
            lateinit var connection: ServiceConnection

            fun safeUnbind() {
                if (unbound.compareAndSet(false, true)) {
                    runCatching { appCtx.unbindService(connection) }
                }
            }

            fun finishWithResult(code: Int) {
                safeUnbind()
                if (resumed.compareAndSet(false, true) && cont.isActive) {
                    cont.resume(code)
                }
            }

            fun finishWithError(error: Throwable) {
                safeUnbind()
                if (resumed.compareAndSet(false, true) && cont.isActive) {
                    cont.resumeWithException(error)
                }
            }

            val clientMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
                when (msg.what) {
                    MSG_LOG -> {
                        val line = msg.data?.getString(KEY_LINE)
                        if (line != null) onLog(line)
                        true
                    }
                    MSG_EXIT -> {
                        finishWithResult(msg.arg1)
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
                        finishWithError(IllegalStateException("无法向安装器子进程发送任务: ${e.message}", e))
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    finishWithError(IllegalStateException("安装器子进程异常断开或崩溃"))
                }

                override fun onBindingDied(name: ComponentName?) {
                    finishWithError(IllegalStateException("安装器子进程绑定已失效"))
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
                safeUnbind()
            }
        }
    }

    private val taskStarted = AtomicBoolean(false)

    private val serviceMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what != MSG_START_TASK) return@Handler false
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
            sendLog(replyTo, "[Installer ERROR] 安装器子进程已有正在运行的 JVM 任务")
            sendExit(replyTo, -1)
            return@Handler true
        }

        startHeadlessJvm(javaHomePath, workDirPath, jvmArgs, replyTo)
        true
    })

    override fun onBind(intent: Intent?): IBinder = serviceMessenger.binder

    override fun onDestroy() {
        super.onDestroy()
        // Ensure any in-flight headless JVM in the isolated :installer process terminates on cancel/unbind
        Process.killProcess(Process.myPid())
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
                try { Thread.sleep(150) } catch (_: InterruptedException) {}
                Process.killProcess(Process.myPid())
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
                try { Thread.sleep(150) } catch (_: InterruptedException) {}
                Process.killProcess(Process.myPid())
            }
        }, "MCL-Installer-JVM").start()
    }
}
