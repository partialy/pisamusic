package cn.partialy.pm.utils

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.widget.Toast
import cn.partialy.pm.R
import cn.partialy.pm.fault.PlaybackFaultRecorder
import cn.partialy.pm.fault.PlaybackFaultSanitizer
import cn.partialy.pm.logging.LogCategory
import cn.partialy.pm.logging.LogLevel
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.crash.CrashSpool
import cn.partialy.pm.logging.crash.CrashSpoolRecord
import cn.partialy.pm.logging.privacy.LogSanitizer
import cn.partialy.pm.logging.trace.TraceContext
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object GlobalExceptionHandler : Thread.UncaughtExceptionHandler {
    private const val TAG = "CrashHandler"
    private const val STACK_DIALOG_MAX_HEIGHT_DP = 280
    private const val MAIN_LOOP_BREAKER_WINDOW_MS = 2_000L
    private const val MAIN_LOOP_BREAKER_MAX_ERRORS = 5
    private const val RELEASE_TOAST_COOLDOWN_MS = 5_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val dialogShowing = AtomicBoolean(false)
    private val lastReleaseNoticeAtMs = AtomicLong(0L)

    @Volatile
    private var installed = false

    @Volatile
    private var debugMode = false

    @Volatile
    private var defaultHandler: Thread.UncaughtExceptionHandler? = null

    @Volatile
    private var currentActivityRef: WeakReference<Activity>? = null

    private lateinit var appContext: Context

    fun init(application: Application, isDebug: Boolean) {
        if (installed) return
        installed = true
        debugMode = isDebug
        appContext = application.applicationContext
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        application.registerActivityLifecycleCallbacks(ActivityTracker)
        Thread.setDefaultUncaughtExceptionHandler(this)
        // Debug 与 Release 均启用主线程防闪退保护（对 OOM/SOF 或短时死循环崩溃保留熔断放行）。
        installMainThreadGuard()
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        val isMainThread = thread == Looper.getMainLooper().thread
        report(thread, throwable, isMainThread)

        if (isMainThread) {
            if (isUnrecoverableJvmError(throwable)) {
                defaultHandler?.uncaughtException(thread, throwable)
            }
            return
        }

        Log.w(TAG, "Background thread exception intercepted: ${thread.name}", throwable)
    }

    private fun isUnrecoverableJvmError(throwable: Throwable): Boolean =
        throwable is OutOfMemoryError || throwable is StackOverflowError

    private fun installMainThreadGuard() {
        mainHandler.post {
            var windowStartMs = 0L
            var errorCountInWindow = 0
            while (true) {
                try {
                    Looper.loop()
                    break
                } catch (throwable: Throwable) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - windowStartMs > MAIN_LOOP_BREAKER_WINDOW_MS) {
                        windowStartMs = now
                        errorCountInWindow = 1
                    } else {
                        errorCountInWindow += 1
                    }

                    report(Thread.currentThread(), throwable, isMainThread = true)

                    // 不可恢复的 JVM 错误或主线程 2 秒内连续抛错达到熔断阈值时交还系统，避免界面假死。
                    if (isUnrecoverableJvmError(throwable) || errorCountInWindow >= MAIN_LOOP_BREAKER_MAX_ERRORS) {
                        defaultHandler?.uncaughtException(Thread.currentThread(), throwable)
                        break
                    }
                }
            }
        }
    }

    private fun report(thread: Thread, throwable: Throwable, isMainThread: Boolean) {
        val stack = throwable.stackTraceString()
        val eventName = if (isMainThread) "uncaught_main_crash" else "uncaught_bg_crash"
        val methodName = resolveCrashMethodName(throwable, thread.name)
        val eventId = UUID.randomUUID().toString()
        Log.e(TAG, "Uncaught exception in thread ${thread.name}, main=$isMainThread", throwable)

        persistCrashEvent(
            eventId = eventId,
            eventName = eventName,
            level = if (isMainThread) LogLevel.FATAL else LogLevel.ERROR,
            methodName = methodName,
            threadName = thread.name,
            isMainThread = isMainThread,
            throwable = throwable,
            writeCrashSpool = true,
        )

        if (!::appContext.isInitialized) return
        if (debugMode) {
            showExceptionDialog(
                title = appContext.getString(
                    if (isMainThread) R.string.debug_main_thread_exception else R.string.debug_background_exception,
                ),
                message = buildString {
                    appendLine(appContext.getString(R.string.debug_thread_line, thread.name))
                    appendLine(appContext.getString(R.string.debug_type_line, throwable.javaClass.name))
                    appendLine(
                        appContext.getString(
                            R.string.debug_message_line,
                            throwable.localizedMessage ?: appContext.getString(R.string.debug_empty_message),
                        ),
                    )
                    appendLine()
                    append(stack)
                },
            )
        } else if (isMainThread) {
            showReleaseRecoveryNotice()
        }
    }

    /** 记录关键业务流程中兜底捕获的异常，直接写入数据库日志中心并支持上报排查。 */
    fun recordHandledException(methodName: String, throwable: Throwable) {
        val currentThread = Thread.currentThread()
        val isMainThread = currentThread == Looper.getMainLooper().thread
        Log.e(TAG, "Handled exception in $methodName", throwable)
        val eventId = UUID.randomUUID().toString()
        val safeMethod = PlaybackFaultSanitizer.limit(methodName, 128)
        val logged = persistCrashEvent(
            eventId = eventId,
            eventName = "handled_exception",
            level = LogLevel.ERROR,
            methodName = safeMethod,
            threadName = currentThread.name,
            isMainThread = isMainThread,
            throwable = throwable,
            writeCrashSpool = false,
        )
        // 仅当 PmLogger 尚未就绪或入队失败时回退 CrashSpool，避免重启后重复入库。
        if (!logged) {
            writeCrashSpoolSync(
                eventId = eventId,
                eventName = "handled_exception",
                methodName = safeMethod,
                threadName = currentThread.name,
                isMainThread = isMainThread,
                throwable = throwable,
            )
        }
    }

    private fun persistCrashEvent(
        eventId: String,
        eventName: String,
        level: LogLevel,
        methodName: String,
        threadName: String,
        isMainThread: Boolean,
        throwable: Throwable,
        writeCrashSpool: Boolean,
    ): Boolean {
        if (!::appContext.isInitialized) return false
        val accountScope = runCatching { PmLoggerRuntime.currentAccountScope(appContext) }
            .getOrDefault(cn.partialy.pm.logging.LogEvent.ACCOUNT_SCOPE_GUEST)
        val rawMessage = throwable.localizedMessage?.takeIf { it.isNotBlank() }
            ?: throwable.message?.takeIf { it.isNotBlank() }
            ?: throwable.javaClass.simpleName
        val safeStack = LogSanitizer.sanitizeStackTrace(throwable, maxLength = 12_000)

        var enqueued = false
        val logger = PmLoggerRuntime.getOrNull()
        if (logger != null) {
            enqueued = logger.log(
                category = LogCategory.CRASH,
                level = level,
                eventName = eventName,
                message = LogSanitizer.sanitizeText(rawMessage, 1024),
                fields = mapOf(
                    "scene" to PlaybackFaultRecorder.SCENE_APP_CRASH,
                    "method_name" to methodName,
                    "thread" to threadName,
                    "is_main_thread" to isMainThread,
                    "error_type" to throwable.javaClass.name,
                    "stack_trace" to safeStack,
                ),
                trace = TraceContext(traceId = eventId, spanId = eventId),
                outcome = if (eventName == "handled_exception") "handled" else "crashed",
                errorCode = PlaybackFaultSanitizer.limit(throwable.javaClass.simpleName, 128),
                accountScope = accountScope,
                eventId = eventId,
            )
        }

        if (writeCrashSpool) {
            writeCrashSpoolSync(
                eventId = eventId,
                eventName = eventName,
                methodName = methodName,
                threadName = threadName,
                isMainThread = isMainThread,
                throwable = throwable,
            )
        }
        return enqueued
    }

    private fun writeCrashSpoolSync(
        eventId: String,
        eventName: String,
        methodName: String,
        threadName: String,
        isMainThread: Boolean,
        throwable: Throwable,
    ) {
        if (!::appContext.isInitialized) return
        runCatching {
            val message = throwable.localizedMessage?.takeIf { it.isNotBlank() }
                ?: throwable.message?.takeIf { it.isNotBlank() }
                ?: throwable.javaClass.simpleName
            val spool = CrashSpool(File(appContext.filesDir, CrashSpool.SPOOL_DIR_NAME))
            spool.writeCrashSync(
                CrashSpoolRecord(
                    eventId = eventId,
                    occurredAt = System.currentTimeMillis(),
                    elapsedMs = SystemClock.elapsedRealtime(),
                    scene = PlaybackFaultRecorder.SCENE_APP_CRASH,
                    errorType = PlaybackFaultSanitizer.limit(throwable.javaClass.name, 256),
                    errorMessage = LogSanitizer.sanitizeText(message, 1024),
                    stackTrace = LogSanitizer.sanitizeStackTrace(throwable, maxLength = 12_000),
                    accountScope = PmLoggerRuntime.currentAccountScope(appContext),
                    eventName = eventName,
                    threadName = threadName,
                    isMainThread = isMainThread,
                    methodName = methodName,
                    traceId = eventId,
                ),
            )
        }.onFailure { error ->
            Log.e(TAG, "Persist crash spool failed", error)
        }
    }

    private fun showReleaseRecoveryNotice() {
        val now = SystemClock.elapsedRealtime()
        val prev = lastReleaseNoticeAtMs.get()
        if (now - prev < RELEASE_TOAST_COOLDOWN_MS) return
        if (!lastReleaseNoticeAtMs.compareAndSet(prev, now)) return
        mainHandler.post {
            val activity = currentActivityRef?.get()
            if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                runCatching {
                    PmMessage.error(activity, R.string.log_center_crash_recovered_notice)
                }
            }
        }
    }

    private fun resolveCrashMethodName(throwable: Throwable, threadName: String): String {
        val frames = throwable.stackTrace
        val appFrame = frames.firstOrNull { it.className.startsWith("cn.partialy.pm") } ?: frames.firstOrNull()
        val raw = if (appFrame != null) {
            val simpleClass = appFrame.className.substringAfterLast('.')
            "$simpleClass.${appFrame.methodName}:${appFrame.lineNumber}"
        } else {
            "Thread:$threadName"
        }
        return PlaybackFaultSanitizer.limit(raw, 128)
    }

    private fun showExceptionDialog(title: String, message: String) {
        mainHandler.post {
            val activity = currentActivityRef?.get()
            if (activity == null || activity.isFinishing || activity.isDestroyed) {
                dialogShowing.set(false)
                return@post
            }
            if (!dialogShowing.compareAndSet(false, true)) return@post

            runCatching {
                val dialog: Dialog = PmMinimalDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message)
                    .setMessageGravity(Gravity.START)
                    .setMessageSelectable(true)
                    .setMessageMaxHeightDp(STACK_DIALOG_MAX_HEIGHT_DP)
                    .setCancelButton(appContext.getString(R.string.debug_close))
                    .setConfirmButton(appContext.getString(R.string.debug_copy)) {
                        copyErrorStack(activity, message)
                    }
                    .setDismissOnConfirm(false)
                    .setCancelable(true)
                    .show()
                dialog.setOnDismissListener {
                    dialogShowing.set(false)
                }
            }.onFailure { error ->
                dialogShowing.set(false)
                Log.e(TAG, "Show exception dialog failed", error)
            }
        }
    }

    private fun copyErrorStack(context: Context, message: String) {
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(context.getString(R.string.debug_stack_clipboard_label), message),
            )
            if (android.os.Build.VERSION.SDK_INT < 33) {
                Toast.makeText(context, R.string.debug_stack_copied, Toast.LENGTH_SHORT).show()
            }
        }.onFailure {
            Log.e(TAG, "Copy exception stack failed", it)
        }
    }

    private fun Throwable.stackTraceString(): String {
        val writer = StringWriter()
        PrintWriter(writer).use { printWriter ->
            printStackTrace(printWriter)
        }
        return writer.toString()
    }

    private object ActivityTracker : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) {
            currentActivityRef = WeakReference(activity)
        }

        override fun onActivityResumed(activity: Activity) {
            currentActivityRef = WeakReference(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) {
            if (currentActivityRef?.get() === activity) {
                currentActivityRef = null
            }
        }
    }
}
