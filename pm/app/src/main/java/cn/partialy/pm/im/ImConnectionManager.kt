package cn.partialy.pm.im

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * PM 客户端 `/im` 连接释放状态机：
 *
 * 1. **冷启动不主动建连**：在用户首次进入 IM 模块（[enterImModule]）前，绝不触发 [ImSocketTransport.connect]；
 * 2. **进入模块建连**：采用引用计数管理消息列表 / 聊天详情 / 历史归档页面，进入时取消延迟释放定时器并确保建连；
 * 3. **离开模块释放**：
 *    - `autoReleaseEnabled == false`：首次建连后保持连接至进程退出、退出登录、切换账号或服务端关闭 IM；
 *    - `autoReleaseEnabled == true` 且 `releaseDelaySeconds == 0`：离开模块（计数归零）立即断开；
 *    - `autoReleaseEnabled == true` 且 `releaseDelaySeconds > 0`：启动固定倒计时，**期间收到消息不续期**，到期断开；
 * 4. **策略热更新**：响应服务端下发的 `im:config_changed`，实时取消或补排释放倒计时。
 */
fun interface ImReleaseScheduler {
    fun schedule(delayMs: Long, onFire: () -> Unit): () -> Unit
}

class CoroutineImReleaseScheduler(
    private val scope: CoroutineScope,
) : ImReleaseScheduler {
    override fun schedule(delayMs: Long, onFire: () -> Unit): () -> Unit {
        val job: Job = scope.launch {
            delay(delayMs.coerceAtLeast(0L))
            onFire()
        }
        return { job.cancel() }
    }
}

class ImConnectionManager(
    private val transport: ImSocketTransport,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val releaseScheduler: ImReleaseScheduler = CoroutineImReleaseScheduler(scope),
) {
    interface Callbacks {
        fun onConnectedForSync(isReconnect: Boolean)
        fun onConnectError(errorCode: String?, message: String, fatal: Boolean)
        fun onMessage(event: ImMessageEvent)
        fun onMessageUpdated(event: ImMessageUpdatedEvent) = Unit
        fun onConversationUpdated(event: ImConversationUpdatedEvent)
        fun onReadUpdated(event: ImReadUpdatedEvent)
        fun onUnreadUpdated(event: ImUnreadUpdatedEvent)
        fun onPresence(event: ImPresenceEvent)
        fun onConfigChanged(event: ImConfigChangedEvent)
        fun onProfileUpdated(event: ImProfileUpdatedEvent)
        fun onMuteUpdated(event: ImMuteUpdatedEvent)
    }

    private val lock = Any()

    private val _connectionState = MutableStateFlow(ImConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ImConnectionState> = _connectionState.asStateFlow()

    private var callbacks: Callbacks? = null
    private var tokenProvider: (() -> String?)? = null
    private var imEnabled: Boolean = false
    private var policy: ImReleasePolicy = ImReleasePolicy()

    private var activeModuleCount: Int = 0
    private var hasConnectedOnceInSession: Boolean = false
    private var connectedToken: String? = null

    private var releaseTimerCancel: (() -> Unit)? = null
    private var releaseScheduledAtMs: Long? = null

    val currentActiveModuleCount: Int
        get() = synchronized(lock) { activeModuleCount }

    val hasPendingReleaseTimer: Boolean
        get() = synchronized(lock) { releaseTimerCancel != null }

    val currentPolicy: ImReleasePolicy
        get() = synchronized(lock) { policy }

    fun attach(callbacks: Callbacks, tokenProvider: () -> String?) {
        synchronized(lock) {
            this.callbacks = callbacks
            this.tokenProvider = tokenProvider
        }
    }

    /**
     * 更新服务端开关与连接/释放策略：
     * - 未开启长连接（`persistentWsEnabled == false`）时，冷启动未进入模块绝不主动建连；
     * - 开启长连接（`persistentWsEnabled == true`）且 IM 启用时，立即建立并维持连接，离开模块不触发自动释放；
     * - 长连接热关闭时，若当前不在 IM 模块内，立刻回落至常规释放策略。
     */
    fun updateConfig(enabled: Boolean, newPolicy: ImReleasePolicy) {
        val sanitized = newPolicy.copy(
            releaseDelaySeconds = newPolicy.sanitizedDelaySeconds,
            persistentWsEnabled = enabled && newPolicy.persistentWsEnabled,
        )
        var shouldDisconnectNow = false
        var shouldConnectNow = false
        var tokenToConnect: String? = null

        synchronized(lock) {
            imEnabled = enabled
            val previousPolicy = policy
            policy = sanitized

            if (!enabled) {
                cancelReleaseTimerLocked()
                if (_connectionState.value != ImConnectionState.DISCONNECTED) {
                    shouldDisconnectNow = true
                }
            } else if (activeModuleCount > 0 || sanitized.persistentWsEnabled) {
                // 在 IM 模块内或该账号开启了 WebSocket 长时间连接：取消释放定时器并确保建连
                cancelReleaseTimerLocked()
                if (_connectionState.value == ImConnectionState.DISCONNECTED) {
                    val token = tokenProvider?.invoke()?.trim().orEmpty()
                    if (token.isNotEmpty()) {
                        shouldConnectNow = true
                        tokenToConnect = token
                    }
                }
            } else if (_connectionState.value != ImConnectionState.DISCONNECTED) {
                // 当前不在 IM 模块内且未开启长连接，但连接仍然活着：按热更新策略动态调整释放计划
                when {
                    !sanitized.autoReleaseEnabled -> {
                        cancelReleaseTimerLocked()
                    }
                    sanitized.sanitizedDelaySeconds == 0 -> {
                        cancelReleaseTimerLocked()
                        shouldDisconnectNow = true
                    }
                    !previousPolicy.autoReleaseEnabled || previousPolicy.persistentWsEnabled || releaseScheduledAtMs == null -> {
                        scheduleReleaseTimerLocked(sanitized.sanitizedDelaySeconds * 1000L)
                    }
                    previousPolicy.sanitizedDelaySeconds != sanitized.sanitizedDelaySeconds -> {
                        val elapsed = (clockMs() - (releaseScheduledAtMs ?: clockMs())).coerceAtLeast(0L)
                        val remaining = sanitized.sanitizedDelaySeconds * 1000L - elapsed
                        cancelReleaseTimerLocked()
                        if (remaining <= 0L) {
                            shouldDisconnectNow = true
                        } else {
                            scheduleReleaseTimerLocked(remaining, preserveScheduledStart = false)
                        }
                    }
                }
            }
        }

        if (shouldDisconnectNow) {
            disconnectTransportOnly()
        } else if (shouldConnectNow) {
            tokenToConnect?.let(::connectWithToken)
        }
    }

    /**
     * 进入 IM 模块页面（消息列表 / 聊天详情 / 历史归档）时调用。
     */
    fun enterImModule() {
        var tokenToConnect: String? = null
        synchronized(lock) {
            activeModuleCount++
            cancelReleaseTimerLocked()
            if (imEnabled && _connectionState.value == ImConnectionState.DISCONNECTED) {
                val token = tokenProvider?.invoke()?.trim().orEmpty()
                if (token.isNotEmpty()) {
                    tokenToConnect = token
                }
            }
        }
        tokenToConnect?.let(::connectWithToken)
    }

    /**
     * 离开 IM 模块页面时调用。当引用计数归零时按 [policy] 执行保活或释放。
     */
    fun leaveImModule() {
        var shouldDisconnectNow = false
        synchronized(lock) {
            if (activeModuleCount > 0) {
                activeModuleCount--
            }
            if (activeModuleCount > 0) return

            if (_connectionState.value == ImConnectionState.DISCONNECTED) {
                cancelReleaseTimerLocked()
                return
            }

            if (policy.persistentWsEnabled || !policy.autoReleaseEnabled) {
                // 长连接或关闭自动释放：保持连接直至退出登录 / 切换账号 / IM 关闭 / 进程退出
                cancelReleaseTimerLocked()
                return
            }

            val delaySeconds = policy.sanitizedDelaySeconds
            if (delaySeconds <= 0) {
                cancelReleaseTimerLocked()
                shouldDisconnectNow = true
            } else if (releaseTimerCancel == null) {
                scheduleReleaseTimerLocked(delaySeconds * 1000L)
            }
        }
        if (shouldDisconnectNow) {
            disconnectTransportOnly()
        }
    }

    /**
     * 显式手动重连（仅在启用且当前已在模块内、开启长连接或仍需保活时生效）。
     */
    fun reconnectIfAllowed() {
        val tokenToConnect = synchronized(lock) {
            if (!imEnabled) return
            if (activeModuleCount <= 0 && !policy.persistentWsEnabled && policy.autoReleaseEnabled) return
            val token = tokenProvider?.invoke()?.trim().orEmpty()
            if (token.isEmpty()) return
            token
        }
        connectWithToken(tokenToConnect)
    }

    /**
     * 强制断连：用于退出登录、切换账号、本地模式或服务端致命鉴权错误。
     */
    fun forceDisconnect(resetSessionState: Boolean = true) {
        synchronized(lock) {
            cancelReleaseTimerLocked()
            if (resetSessionState) {
                activeModuleCount = 0
                hasConnectedOnceInSession = false
                connectedToken = null
                imEnabled = false
            }
            _connectionState.value = ImConnectionState.DISCONNECTED
        }
        transport.disconnect()
    }

    private fun connectWithToken(token: String) {
        synchronized(lock) {
            connectedToken = token
            _connectionState.value = ImConnectionState.CONNECTING
        }
        transport.connect(token, transportListener)
    }

    private fun disconnectTransportOnly() {
        synchronized(lock) {
            cancelReleaseTimerLocked()
            _connectionState.value = ImConnectionState.DISCONNECTED
        }
        transport.disconnect()
    }

    private fun scheduleReleaseTimerLocked(
        delayMs: Long,
        preserveScheduledStart: Boolean = false,
    ) {
        releaseTimerCancel?.invoke()
        if (!preserveScheduledStart || releaseScheduledAtMs == null) {
            releaseScheduledAtMs = clockMs()
        }
        var handle: (() -> Unit)? = null
        handle = releaseScheduler.schedule(delayMs.coerceAtLeast(0L)) {
            val shouldDisconnect = synchronized(lock) {
                if (releaseTimerCancel === handle && activeModuleCount == 0 && !policy.persistentWsEnabled && policy.autoReleaseEnabled) {
                    releaseTimerCancel = null
                    releaseScheduledAtMs = null
                    _connectionState.value = ImConnectionState.DISCONNECTED
                    true
                } else {
                    false
                }
            }
            if (shouldDisconnect) {
                transport.disconnect()
            }
        }
        releaseTimerCancel = handle
    }

    private fun cancelReleaseTimerLocked() {
        releaseTimerCancel?.invoke()
        releaseTimerCancel = null
        releaseScheduledAtMs = null
    }

    private val transportListener = object : ImSocketTransport.Listener {
        override fun onConnected() {
            val isReconnect = synchronized(lock) {
                val alreadyConnectedBefore = hasConnectedOnceInSession
                hasConnectedOnceInSession = true
                _connectionState.value = ImConnectionState.CONNECTED
                alreadyConnectedBefore
            }
            callbacks?.onConnectedForSync(isReconnect)
        }

        override fun onDisconnected(reason: String) {
            synchronized(lock) {
                if (_connectionState.value == ImConnectionState.DISCONNECTED) return
                // 若是客户端主动断开或服务端强制踢出（io server disconnect），置为 DISCONNECTED，否则等待自动重连
                val expectedKeep = imEnabled && (activeModuleCount > 0 || policy.persistentWsEnabled || !policy.autoReleaseEnabled || releaseTimerCancel != null)
                _connectionState.value = if (expectedKeep && reason != "io client disconnect") {
                    ImConnectionState.RECONNECTING
                } else {
                    ImConnectionState.DISCONNECTED
                }
            }
        }

        override fun onReconnecting() {
            synchronized(lock) {
                if (_connectionState.value != ImConnectionState.DISCONNECTED) {
                    _connectionState.value = ImConnectionState.RECONNECTING
                }
            }
        }

        override fun onConnectError(errorCode: String?, message: String, fatal: Boolean) {
            if (fatal) {
                synchronized(lock) {
                    cancelReleaseTimerLocked()
                    if (errorCode == ImErrorCodes.IM_DISABLED || errorCode == ImErrorCodes.IM_AUTHOR_UNAVAILABLE) {
                        imEnabled = false
                    }
                    _connectionState.value = ImConnectionState.DISCONNECTED
                }
            }
            callbacks?.onConnectError(errorCode, message, fatal)
        }

        // 重要：倒计时期间收到任何服务端事件（包括新消息）绝不重置/续期 releaseTimerJob
        override fun onMessage(event: ImMessageEvent) {
            callbacks?.onMessage(event)
        }

        override fun onMessageUpdated(event: ImMessageUpdatedEvent) {
            callbacks?.onMessageUpdated(event)
        }

        override fun onConversationUpdated(event: ImConversationUpdatedEvent) {
            callbacks?.onConversationUpdated(event)
        }

        override fun onReadUpdated(event: ImReadUpdatedEvent) {
            callbacks?.onReadUpdated(event)
        }

        override fun onUnreadUpdated(event: ImUnreadUpdatedEvent) {
            callbacks?.onUnreadUpdated(event)
        }

        override fun onPresence(event: ImPresenceEvent) {
            callbacks?.onPresence(event)
        }

        override fun onConfigChanged(event: ImConfigChangedEvent) {
            callbacks?.onConfigChanged(event)
        }

        override fun onProfileUpdated(event: ImProfileUpdatedEvent) {
            callbacks?.onProfileUpdated(event)
        }

        override fun onMuteUpdated(event: ImMuteUpdatedEvent) {
            callbacks?.onMuteUpdated(event)
        }
    }
}
