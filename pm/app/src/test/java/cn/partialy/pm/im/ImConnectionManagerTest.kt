package cn.partialy.pm.im

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImConnectionManagerTest {

    private class FakeTransport : ImSocketTransport {
        var connectCount = 0
        var disconnectCount = 0
        var lastToken: String? = null
        var listener: ImSocketTransport.Listener? = null
        override var isConnected: Boolean = false

        override fun connect(token: String, listener: ImSocketTransport.Listener) {
            connectCount++
            lastToken = token
            this.listener = listener
        }

        override fun disconnect() {
            disconnectCount++
            isConnected = false
            listener = null
        }

        fun simulateConnected() {
            isConnected = true
            listener?.onConnected()
        }

        fun simulateDisconnected(reason: String = "transport close") {
            isConnected = false
            listener?.onDisconnected(reason)
        }

        fun simulateMessage(event: ImMessageEvent) {
            listener?.onMessage(event)
        }

        fun simulateConnectError(errorCode: String?, message: String, fatal: Boolean) {
            if (fatal) isConnected = false
            listener?.onConnectError(errorCode, message, fatal)
        }

        override fun emitSync(offset: Int, limit: Int, timeoutMs: Long, callback: (ImSocketAck<ImSyncAckData>) -> Unit) = Unit
        override fun emitSend(conversationId: String, clientMessageId: String, content: String, timeoutMs: Long, callback: (ImSocketAck<ImSendMessageResultDto>) -> Unit) = Unit
        override fun emitRead(conversationId: String, throughSeq: Long, timeoutMs: Long, callback: (ImSocketAck<ImMarkReadResultDto>) -> Unit) = Unit
    }

    private class FakeReleaseScheduler {
        data class Entry(
            val delayMs: Long,
            val onFire: () -> Unit,
            var cancelled: Boolean = false,
            var fired: Boolean = false,
        )

        val entries = mutableListOf<Entry>()

        val scheduler = ImReleaseScheduler { delayMs, onFire ->
            val entry = Entry(delayMs, onFire)
            entries += entry
            return@ImReleaseScheduler {
                entry.cancelled = true
            }
        }

        fun activeEntries(): List<Entry> = entries.filter { !it.cancelled && !it.fired }

        fun fireLatest() {
            val latest = activeEntries().lastOrNull() ?: error("No active timer")
            latest.fired = true
            latest.onFire()
        }
    }

    private class RecordingCallbacks : ImConnectionManager.Callbacks {
        val syncEvents = mutableListOf<Boolean>()
        val messages = mutableListOf<ImMessageEvent>()
        override fun onConnectedForSync(isReconnect: Boolean) { syncEvents += isReconnect }
        override fun onConnectError(errorCode: String?, message: String, fatal: Boolean) = Unit
        override fun onMessage(event: ImMessageEvent) { messages += event }
        override fun onConversationUpdated(event: ImConversationUpdatedEvent) = Unit
        override fun onReadUpdated(event: ImReadUpdatedEvent) = Unit
        override fun onUnreadUpdated(event: ImUnreadUpdatedEvent) = Unit
        override fun onPresence(event: ImPresenceEvent) = Unit
        override fun onConfigChanged(event: ImConfigChangedEvent) = Unit
        override fun onProfileUpdated(event: ImProfileUpdatedEvent) = Unit
        override fun onMuteUpdated(event: ImMuteUpdatedEvent) = Unit
    }

    @Test
    fun coldStart_updateConfigDoesNotConnectBeforeEnteringModule() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(RecordingCallbacks()) { "jwt-token-1" }

        manager.updateConfig(
            enabled = true,
            newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 120),
        )

        assertEquals(0, transport.connectCount)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun enterAndLeave_delayZeroDisconnectsImmediately() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(RecordingCallbacks()) { "jwt-token-1" }
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 0))

        manager.enterImModule()
        assertEquals(1, transport.connectCount)
        transport.simulateConnected()
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 嵌套页面（消息列表 -> 聊天详情）引用计数为 2，退出聊天详情回到列表不断开
        manager.enterImModule()
        assertEquals(2, manager.currentActiveModuleCount)
        manager.leaveImModule()
        assertEquals(1, manager.currentActiveModuleCount)
        assertEquals(0, transport.disconnectCount)

        // 退出消息列表后计数归零且 delay=0 -> 立即断开，不排定时器
        manager.leaveImModule()
        assertEquals(0, manager.currentActiveModuleCount)
        assertEquals(1, transport.disconnectCount)
        assertTrue(scheduler.entries.isEmpty())
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun leaveWithDelay_incomingMessageDoesNotRenewTimer_andReenterCancelsIt() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val callbacks = RecordingCallbacks()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(callbacks) { "jwt-token-1" }
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 90))

        manager.enterImModule()
        transport.simulateConnected()
        manager.leaveImModule()

        assertEquals(1, scheduler.entries.size)
        assertEquals(90_000L, scheduler.entries.first().delayMs)
        assertTrue(manager.hasPendingReleaseTimer)

        // 倒计时期间收到新消息：绝不取消或续期定时器
        transport.simulateMessage(
            ImMessageEvent(
                conversationId = "conv-1",
                authorEpoch = 1,
                message = ImMessageDto(id = "m1", conversationId = "conv-1", seq = 1, content = "hi"),
            ),
        )
        assertEquals(1, callbacks.messages.size)
        assertEquals(1, scheduler.entries.size)
        assertFalse(scheduler.entries.first().cancelled)

        // 重新进入 IM 模块 -> 取消释放定时器，复用连接不重连
        manager.enterImModule()
        assertTrue(scheduler.entries.first().cancelled)
        assertFalse(manager.hasPendingReleaseTimer)
        assertEquals(1, transport.connectCount)
        assertEquals(0, transport.disconnectCount)

        // 再次离开 -> 重新排 90s 定时器，到期后断开连接
        manager.leaveImModule()
        assertEquals(2, scheduler.entries.size)
        scheduler.fireLatest()
        assertEquals(1, transport.disconnectCount)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun autoReleaseDisabled_keepsConnectionAliveUntilForcedOrDisabled() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(RecordingCallbacks()) { "jwt-token-1" }
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = false, releaseDelaySeconds = 30))

        manager.enterImModule()
        transport.simulateConnected()
        manager.leaveImModule()

        // 自动释放关闭：离开后保活，不启动释放定时器
        assertTrue(scheduler.entries.isEmpty())
        assertEquals(0, transport.disconnectCount)
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 服务端关闭 IM -> 立刻断连
        manager.updateConfig(enabled = false, newPolicy = ImReleasePolicy(autoReleaseEnabled = false, releaseDelaySeconds = 30))
        assertEquals(1, transport.disconnectCount)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun hotUpdateReleasePolicy_adjustsActiveCountdownAndCanSwitchMode() {
        var now = 1_000L
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val manager = ImConnectionManager(
            transport = transport,
            clockMs = { now },
            releaseScheduler = scheduler.scheduler,
        )
        manager.attach(RecordingCallbacks()) { "jwt-token-1" }
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 100))

        manager.enterImModule()
        transport.simulateConnected()
        manager.leaveImModule()
        assertEquals(100_000L, scheduler.entries.last().delayMs)

        // 经过 40 秒后，服务端把 releaseDelaySeconds 调整为 60 秒 -> 剩余 20 秒
        now += 40_000L
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 60))
        assertTrue(scheduler.entries[0].cancelled)
        assertEquals(20_000L, scheduler.entries[1].delayMs)

        // 服务端关闭自动释放 -> 取消倒计时保活
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = false, releaseDelaySeconds = 60))
        assertTrue(scheduler.entries[1].cancelled)
        assertFalse(manager.hasPendingReleaseTimer)
        assertEquals(0, transport.disconnectCount)

        // 服务端重新开启自动释放且 delay=0 -> 立刻断开
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 0))
        assertEquals(1, transport.disconnectCount)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun reconnectAndFatalErrorTransitions() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val callbacks = RecordingCallbacks()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(callbacks) { "jwt-token-1" }
        manager.updateConfig(enabled = true, newPolicy = ImReleasePolicy(autoReleaseEnabled = true, releaseDelaySeconds = 60))

        manager.enterImModule()
        transport.simulateConnected()
        assertEquals(listOf(false), callbacks.syncEvents)

        // 意外掉线 -> RECONNECTING；重新连上 -> 触发 isReconnect = true 补偿
        transport.simulateDisconnected("transport close")
        assertEquals(ImConnectionState.RECONNECTING, manager.connectionState.value)
        transport.simulateConnected()
        assertEquals(listOf(false, true), callbacks.syncEvents)
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 收到致命鉴权错误 -> 立刻切 DISCONNECTED
        transport.simulateConnectError(ImErrorCodes.IM_UNAUTHORIZED, "IM_UNAUTHORIZED", fatal = true)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }

    @Test
    fun persistentWsEnabled_connectsImmediatelyOnStartupConfigAndSkipsReleaseOnLeave() {
        val transport = FakeTransport()
        val scheduler = FakeReleaseScheduler()
        val manager = ImConnectionManager(transport = transport, releaseScheduler = scheduler.scheduler)
        manager.attach(RecordingCallbacks()) { "jwt-author-token" }

        // 冷启动首页下发 persistentWsEnabled = true -> 未进入 IM 模块即自动建立连接
        manager.updateConfig(
            enabled = true,
            newPolicy = ImReleasePolicy(
                autoReleaseEnabled = true,
                releaseDelaySeconds = 60,
                persistentWsEnabled = true,
            ),
        )
        assertEquals(1, transport.connectCount)
        assertEquals("jwt-author-token", transport.lastToken)
        transport.simulateConnected()
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 进入并离开 IM 模块 -> 不启动释放定时器，不主动断开
        manager.enterImModule()
        manager.leaveImModule()
        assertTrue(scheduler.entries.isEmpty())
        assertEquals(0, transport.disconnectCount)
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 意外掉线 -> 保持自动重连态
        transport.simulateDisconnected("transport close")
        assertEquals(ImConnectionState.RECONNECTING, manager.connectionState.value)
        transport.simulateConnected()
        assertEquals(ImConnectionState.CONNECTED, manager.connectionState.value)

        // 后台热关闭长连接 -> 当前不在模块内，回落至常规释放倒计时（60s）
        manager.updateConfig(
            enabled = true,
            newPolicy = ImReleasePolicy(
                autoReleaseEnabled = true,
                releaseDelaySeconds = 60,
                persistentWsEnabled = false,
            ),
        )
        assertTrue(manager.hasPendingReleaseTimer)
        assertEquals(60_000L, scheduler.entries.last().delayMs)
        scheduler.fireLatest()
        assertEquals(1, transport.disconnectCount)
        assertEquals(ImConnectionState.DISCONNECTED, manager.connectionState.value)
    }
}
