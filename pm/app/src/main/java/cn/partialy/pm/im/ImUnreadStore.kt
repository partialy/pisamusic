package cn.partialy.pm.im

import android.content.Context
import cn.partialy.pm.utils.localdata.AppConfigStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 持久化当前登录账号的 IM 未读汇总、配置摘要与入口气泡消除版本，按 userId 严格隔离。
 */
data class ImUnreadSnapshot(
    val userId: String = "",
    val available: Boolean = false,
    val enabled: Boolean = false,
    val role: String = ImRole.GUEST,
    val authorEpoch: Int = 0,
    val configRevision: Int = 0,
    val autoReleaseEnabled: Boolean = true,
    val releaseDelaySeconds: Int = 120,
    val maxTextLength: Int = 2000,
    val persistentWsEnabled: Boolean = false,
    val systemNotificationEnabled: Boolean? = true,
    val systemNotificationStyle: String? = ImSystemNotificationStyle.HEADS_UP,
    val systemNotificationBadgeEnabled: Boolean? = true,
    val systemNotificationHideContent: Boolean? = false,
    val attachmentPolicy: ImAttachmentPolicyDto? = null,
    val author: ImPeerProfile? = null,
    val unreadCount: Int = 0,
    val activeUnreadCount: Int = 0,
    val archivedUnreadCount: Int = 0,
    val unreadVersion: Long = 0L,
    /**
     * 侧栏「联系作者」入口气泡消除版本号：
     * - 展开侧栏不消气泡；
     * - 成功打开消息列表时将该值推进至当前 [unreadVersion]，消除本次入口气泡但保留列表内真实未读；
     * - 之后收到新消息导致 [unreadVersion] 递增时，入口气泡自动重新亮起。
     */
    val entryBadgeDismissedVersion: Long = 0L,
    val mute: ImMuteInfo = ImMuteInfo(),
) {
    val isAuthorRole: Boolean
        get() = role == ImRole.AUTHOR

    val hasValidAuthor: Boolean
        get() = author != null && author.userId.isNotBlank() && authorEpoch > 0

    val releasePolicy: ImReleasePolicy
        get() = ImReleasePolicy(
            autoReleaseEnabled = autoReleaseEnabled,
            releaseDelaySeconds = releaseDelaySeconds,
            persistentWsEnabled = enabled && hasValidAuthor && persistentWsEnabled,
        )

    val notificationConfig: ImSystemNotificationConfig
        get() = ImSystemNotificationConfig(
            enabled = systemNotificationEnabled ?: true,
            style = ImSystemNotificationStyle.normalize(systemNotificationStyle),
            badgeEnabled = systemNotificationBadgeEnabled ?: true,
            hideContent = systemNotificationHideContent ?: false,
        )

    val effectiveAttachmentPolicy: ImAttachmentPolicyDto
        get() = (attachmentPolicy ?: ImAttachmentPolicyDto()).sanitized()

    /** 侧栏带尾数字气泡与右上角「≡」合并红点是否应当展示。 */
    val showEntryBubble: Boolean
        get() = enabled && hasValidAuthor && unreadCount > 0 && unreadVersion > entryBadgeDismissedVersion

    /**
     * 客户端侧栏「联系作者」入口实际可见性：
     * 必须同时满足：已登录 ∧ IM 启用 ∧ 有效作者 ∧ 侧栏内置项 contact_author 开启。
     */
    fun isEffectiveEntryVisible(loggedIn: Boolean, sidebarBuiltinEnabled: Boolean): Boolean {
        return loggedIn && userId.isNotBlank() && enabled && hasValidAuthor && sidebarBuiltinEnabled
    }
}

interface ImUnreadPersistence {
    fun readSnapshotJson(userId: String): String?
    fun writeSnapshotJson(userId: String, json: String)
    fun deleteSnapshot(userId: String)
}

class InMemoryImUnreadPersistence : ImUnreadPersistence {
    private val map = LinkedHashMap<String, String>()

    @Synchronized
    override fun readSnapshotJson(userId: String): String? = map[userId]

    @Synchronized
    override fun writeSnapshotJson(userId: String, json: String) {
        map[userId] = json
    }

    @Synchronized
    override fun deleteSnapshot(userId: String) {
        map.remove(userId)
    }
}

private class AppConfigImUnreadPersistence(context: Context) : ImUnreadPersistence {
    private val store = AppConfigStore.shared(context.applicationContext)

    override fun readSnapshotJson(userId: String): String? {
        if (userId.isBlank()) return null
        return store.read(keyFor(userId))?.valueJson
    }

    override fun writeSnapshotJson(userId: String, json: String) {
        if (userId.isBlank()) return
        store.write(
            key = keyFor(userId),
            valueJson = json,
            namespace = NAMESPACE,
            schemaVersion = SCHEMA_VERSION,
        )
    }

    override fun deleteSnapshot(userId: String) {
        if (userId.isBlank()) return
        store.delete(keyFor(userId))
    }

    private fun keyFor(userId: String): String = "im.unread.$userId"

    private companion object {
        const val NAMESPACE = "im_state"
        const val SCHEMA_VERSION = 1
    }
}

@Singleton
class ImUnreadStore(
    private val persistence: ImUnreadPersistence,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(AppConfigImUnreadPersistence(context))

    private val gson = Gson()
    private val lock = Any()

    private val _state = MutableStateFlow(ImUnreadSnapshot())
    val state: StateFlow<ImUnreadSnapshot> = _state.asStateFlow()

    val current: ImUnreadSnapshot
        get() = _state.value

    /**
     * 切换当前登录账号视图：立即加载目标 userId 的本地缓存；登出/访客则切回空态。
     */
    fun switchAccount(userId: String?) {
        val normalized = userId?.trim().orEmpty()
        synchronized(lock) {
            if (normalized.isEmpty()) {
                _state.value = ImUnreadSnapshot()
                return
            }
            if (_state.value.userId == normalized) return
            val restored = loadPersistedLocked(normalized) ?: ImUnreadSnapshot(userId = normalized)
            _state.value = restored
        }
    }

    /** 退出登录或本地模式时清空内存活跃态（不破坏其他账号持久化记录）。 */
    fun clearActiveSession() {
        synchronized(lock) {
            _state.value = ImUnreadSnapshot()
        }
    }

    /**
     * 消费 `/api/config/android-startup` 中的 `data.im` 摘要。
     * - `available == false` 时仅标记不可用，绝不把既有未读数清零；
     * - 同 `authorEpoch` 下按 `unreadVersion` 单调更新，避免旧快照倒灌刚确认的已读态。
     */
    fun applyStartupSummary(
        userId: String,
        summary: StartupImSummaryDto,
        resolveUrl: (String) -> String = { it },
    ) {
        val uid = userId.trim()
        if (uid.isEmpty()) return
        synchronized(lock) {
            val base = ensureAccountLoadedLocked(uid)
            if (!summary.available) {
                // 服务端读取异常：只标 available = false，保留本地已知未读与配置，待后续补偿
                val next = base.copy(available = false)
                _state.value = next
                persistLocked(next)
                return
            }

            val epochChanged = summary.authorEpoch > 0 && base.authorEpoch > 0 && summary.authorEpoch != base.authorEpoch
            val authorProfile = summary.author?.toPeerProfile(resolveUrl)
            val effectiveEnabled = summary.enabled && authorProfile != null && summary.authorEpoch > 0

            val incomingVersion = summary.unreadVersion ?: 0L
            val acceptUnread = when {
                !effectiveEnabled -> true
                epochChanged -> true
                summary.unreadCount == null -> false
                incomingVersion >= base.unreadVersion -> true
                else -> false
            }

            val nextUnread = if (!effectiveEnabled) {
                0
            } else if (acceptUnread) {
                (summary.unreadCount ?: 0).coerceAtLeast(0)
            } else {
                base.unreadCount
            }

            val nextActiveUnread = if (!effectiveEnabled) {
                0
            } else if (acceptUnread) {
                (summary.activeUnreadCount ?: nextUnread).coerceAtLeast(0)
            } else {
                base.activeUnreadCount
            }

            val nextArchivedUnread = if (!effectiveEnabled) {
                0
            } else if (acceptUnread) {
                (summary.archivedUnreadCount ?: 0).coerceAtLeast(0)
            } else {
                base.archivedUnreadCount
            }

            val nextVersion = if (!effectiveEnabled) {
                if (epochChanged) 0L else base.unreadVersion
            } else if (acceptUnread) {
                incomingVersion.coerceAtLeast(0L)
            } else {
                base.unreadVersion
            }

            val nextDismissedVersion = when {
                epochChanged -> 0L
                nextUnread == 0 -> nextVersion
                else -> base.entryBadgeDismissedVersion.coerceAtMost(nextVersion)
            }

            val notifyCfg = summary.notificationConfig()
            val next = base.copy(
                userId = uid,
                available = true,
                enabled = effectiveEnabled,
                role = summary.role.ifBlank { ImRole.USER },
                authorEpoch = summary.authorEpoch,
                configRevision = summary.configRevision.coerceAtLeast(base.configRevision),
                autoReleaseEnabled = summary.autoReleaseEnabled,
                releaseDelaySeconds = summary.releaseDelaySeconds.coerceIn(0, 86_400),
                maxTextLength = summary.maxTextLength.coerceIn(1, 10_000),
                persistentWsEnabled = effectiveEnabled && summary.persistentWsEnabled,
                systemNotificationEnabled = notifyCfg.enabled,
                systemNotificationStyle = notifyCfg.style,
                systemNotificationBadgeEnabled = notifyCfg.badgeEnabled,
                systemNotificationHideContent = notifyCfg.hideContent,
                attachmentPolicy = summary.attachmentPolicy?.sanitized() ?: base.attachmentPolicy,
                author = authorProfile,
                unreadCount = nextUnread,
                activeUnreadCount = nextActiveUnread,
                archivedUnreadCount = nextArchivedUnread,
                unreadVersion = nextVersion,
                entryBadgeDismissedVersion = nextDismissedVersion,
            )
            _state.value = next
            persistLocked(next)
        }
    }

    fun applyUserConfig(userId: String, config: ImUserConfigDto) {
        val uid = userId.trim()
        if (uid.isEmpty()) return
        synchronized(lock) {
            val base = ensureAccountLoadedLocked(uid)
            val epochChanged = config.authorEpoch > 0 && base.authorEpoch > 0 && config.authorEpoch != base.authorEpoch
            val effectiveEnabled = config.enabled && config.author != null && config.authorEpoch > 0
            val notifyCfg = config.notificationConfig()
            val next = base.copy(
                userId = uid,
                available = true,
                enabled = effectiveEnabled,
                role = config.role.ifBlank { ImRole.USER },
                authorEpoch = config.authorEpoch,
                configRevision = config.configRevision.coerceAtLeast(base.configRevision),
                autoReleaseEnabled = config.autoReleaseEnabled,
                releaseDelaySeconds = config.releaseDelaySeconds.coerceIn(0, 86_400),
                maxTextLength = config.maxTextLength.coerceIn(1, 10_000),
                persistentWsEnabled = effectiveEnabled && config.persistentWsEnabled,
                systemNotificationEnabled = notifyCfg.enabled,
                systemNotificationStyle = notifyCfg.style,
                systemNotificationBadgeEnabled = notifyCfg.badgeEnabled,
                systemNotificationHideContent = notifyCfg.hideContent,
                attachmentPolicy = config.attachmentPolicy?.sanitized() ?: base.attachmentPolicy,
                author = config.author,
                mute = config.mute ?: base.mute,
                unreadVersion = if (epochChanged) 0L else base.unreadVersion,
                entryBadgeDismissedVersion = if (epochChanged) 0L else base.entryBadgeDismissedVersion,
            )
            _state.value = next
            persistLocked(next)
        }
    }

    /**
     * 按 `unreadVersion` 单调更新未读汇总；当 `forceEpochReset = true` 时允许新版本基线覆盖。
     */
    fun applyUnreadSummary(
        userId: String,
        summary: ImUnreadSummaryDto,
        forceEpochReset: Boolean = false,
    ): Boolean {
        val uid = userId.trim()
        if (uid.isEmpty()) return false
        synchronized(lock) {
            val base = ensureAccountLoadedLocked(uid)
            if (!forceEpochReset && summary.unreadVersion < base.unreadVersion) {
                return false
            }
            val nextCount = summary.unreadCount.coerceAtLeast(0)
            val nextVersion = summary.unreadVersion.coerceAtLeast(0L)
            val nextDismissed = when {
                forceEpochReset -> 0L
                nextCount == 0 -> nextVersion
                else -> base.entryBadgeDismissedVersion.coerceAtMost(nextVersion)
            }
            val next = base.copy(
                userId = uid,
                available = true,
                unreadCount = nextCount,
                activeUnreadCount = summary.activeUnreadCount.coerceAtLeast(0),
                archivedUnreadCount = summary.archivedUnreadCount.coerceAtLeast(0),
                unreadVersion = nextVersion,
                entryBadgeDismissedVersion = nextDismissed,
            )
            _state.value = next
            persistLocked(next)
            return true
        }
    }

    fun applyConfigChanged(
        event: ImConfigChangedEvent,
        resolveUrl: (String) -> String = { it },
    ) {
        synchronized(lock) {
            val base = _state.value
            if (base.userId.isBlank()) return
            if (event.configRevision < base.configRevision) return
            val epochChanged = event.authorEpoch > 0 && base.authorEpoch > 0 && event.authorEpoch != base.authorEpoch
            val normalizedAuthor = event.author?.let { it.copy(avatarUrl = resolveUrl(it.avatarUrl)) }
            val nextRole = when {
                normalizedAuthor != null && normalizedAuthor.userId == base.userId -> ImRole.AUTHOR
                else -> ImRole.USER
            }
            val effectiveEnabled = event.enabled && normalizedAuthor != null && event.authorEpoch > 0
            val notifyCfg = event.notificationConfig()
            val next = base.copy(
                available = true,
                enabled = effectiveEnabled,
                role = nextRole,
                authorEpoch = event.authorEpoch,
                configRevision = event.configRevision,
                autoReleaseEnabled = event.autoReleaseEnabled,
                releaseDelaySeconds = event.releaseDelaySeconds.coerceIn(0, 86_400),
                maxTextLength = event.maxTextLength.coerceIn(1, 10_000),
                persistentWsEnabled = effectiveEnabled && event.persistentWsEnabled,
                systemNotificationEnabled = event.systemNotificationEnabled ?: base.systemNotificationEnabled ?: notifyCfg.enabled,
                systemNotificationStyle = event.systemNotificationStyle?.let(ImSystemNotificationStyle::normalize)
                    ?: base.systemNotificationStyle
                    ?: notifyCfg.style,
                systemNotificationBadgeEnabled = event.systemNotificationBadgeEnabled
                    ?: base.systemNotificationBadgeEnabled
                    ?: notifyCfg.badgeEnabled,
                systemNotificationHideContent = event.systemNotificationHideContent
                    ?: base.systemNotificationHideContent
                    ?: notifyCfg.hideContent,
                attachmentPolicy = event.attachmentPolicy?.sanitized() ?: base.attachmentPolicy,
                author = normalizedAuthor,
                unreadCount = if (!effectiveEnabled) 0 else base.unreadCount,
                activeUnreadCount = if (!effectiveEnabled) 0 else base.activeUnreadCount,
                archivedUnreadCount = if (!effectiveEnabled) 0 else base.archivedUnreadCount,
                unreadVersion = if (epochChanged) 0L else base.unreadVersion,
                entryBadgeDismissedVersion = if (epochChanged) 0L else base.entryBadgeDismissedVersion,
            )
            _state.value = next
            persistLocked(next)
        }
    }

    fun applyProfileUpdated(
        event: ImProfileUpdatedEvent,
        resolveUrl: (String) -> String = { it },
    ) {
        synchronized(lock) {
            val base = _state.value
            if (base.userId.isBlank()) return
            if (base.authorEpoch > 0 && event.authorEpoch != base.authorEpoch) return
            val currentRevision = base.author?.profileRevision ?: 0L
            if (event.profileRevision < currentRevision) return
            val updatedAuthor = event.author?.let { it.copy(avatarUrl = resolveUrl(it.avatarUrl)) } ?: return
            val next = base.copy(author = updatedAuthor)
            _state.value = next
            persistLocked(next)
        }
    }

    fun applyMuteUpdated(userId: String, mute: ImMuteInfo) {
        val uid = userId.trim()
        if (uid.isEmpty()) return
        synchronized(lock) {
            val base = _state.value
            if (base.userId != uid) return
            val next = base.copy(mute = mute)
            _state.value = next
            persistLocked(next)
        }
    }

    /**
     * 成功打开消息列表时调用：仅消除本次侧栏入口气泡与右上角合并红点，保留列表内真实未读数。
     */
    fun markEntryBadgeDismissed() {
        synchronized(lock) {
            val base = _state.value
            if (base.userId.isBlank()) return
            if (base.entryBadgeDismissedVersion >= base.unreadVersion) return
            val next = base.copy(entryBadgeDismissedVersion = base.unreadVersion)
            _state.value = next
            persistLocked(next)
        }
    }

    private fun ensureAccountLoadedLocked(uid: String): ImUnreadSnapshot {
        val cur = _state.value
        if (cur.userId == uid) return cur
        return loadPersistedLocked(uid) ?: ImUnreadSnapshot(userId = uid)
    }

    private fun loadPersistedLocked(userId: String): ImUnreadSnapshot? {
        val json = runCatching { persistence.readSnapshotJson(userId) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val parsed = gson.fromJson(json, ImUnreadSnapshot::class.java) ?: return@runCatching null
            parsed.copy(
                userId = userId,
                role = (parsed.role as String?)?.ifBlank { ImRole.USER } ?: ImRole.USER,
                mute = (parsed.mute as ImMuteInfo?) ?: ImMuteInfo(),
                unreadCount = parsed.unreadCount.coerceAtLeast(0),
                activeUnreadCount = parsed.activeUnreadCount.coerceAtLeast(0),
                archivedUnreadCount = parsed.archivedUnreadCount.coerceAtLeast(0),
                unreadVersion = parsed.unreadVersion.coerceAtLeast(0L),
                entryBadgeDismissedVersion = parsed.entryBadgeDismissedVersion.coerceAtLeast(0L),
            )
        }.getOrNull()
    }

    private fun persistLocked(snapshot: ImUnreadSnapshot) {
        if (snapshot.userId.isBlank()) return
        runCatching { persistence.writeSnapshotJson(snapshot.userId, gson.toJson(snapshot)) }
    }
}
