package cn.partialy.pm.ui.im

import cn.partialy.pm.im.ImMessageDto
import cn.partialy.pm.im.ImMessageSendStatus

sealed class ImChatRow {
    abstract val stableId: String

    data class TimeDivider(
        val timestampMs: Long,
        val anchorKey: String,
    ) : ImChatRow() {
        override val stableId: String = "time:$anchorKey"
    }

    data class MessageItem(
        val message: ImMessageDto,
        val isSelf: Boolean,
        val resolvedStatus: ImMessageSendStatus,
    ) : ImChatRow() {
        override val stableId: String = "msg:${ImChatTimeline.identityKey(message)}"
    }
}

/**
 * 纯 Kotlin 聊天消息合并、去重、Telegram 四态解析与时间分组构建器（便于 JVM 单测）。
 */
object ImChatTimeline {
    const val TIME_DIVIDER_GAP_MS = 5L * 60_000L

    fun identityKey(msg: ImMessageDto): String = when {
        msg.clientMessageId.isNotBlank() -> "cid:${msg.clientMessageId}"
        msg.id.isNotBlank() -> "id:${msg.id}"
        else -> "seq:${msg.seq}:${msg.createdAt}"
    }

    fun unicodeLength(text: String): Int = text.codePointCount(0, text.length)

    /**
     * 计算己方消息 Telegram 四态：
     * - 发送中 / 发送失败优先保留本地状态；
     * - 服务端已持久化的消息（seq > 0），若 seq <= peerLastReadSeq 则为已读（蓝双勾），否则为已发送（灰单勾）。
     */
    fun resolveSelfStatus(msg: ImMessageDto, peerLastReadSeq: Long): ImMessageSendStatus {
        return when (msg.effectiveSendStatus) {
            ImMessageSendStatus.SENDING -> ImMessageSendStatus.SENDING
            ImMessageSendStatus.FAILED -> ImMessageSendStatus.FAILED
            ImMessageSendStatus.READ -> ImMessageSendStatus.READ
            ImMessageSendStatus.SENT -> {
                if (msg.seq > 0L && peerLastReadSeq >= msg.seq) {
                    ImMessageSendStatus.READ
                } else {
                    ImMessageSendStatus.SENT
                }
            }
        }
    }

    /**
     * 合并并去重消息列表（优先按 clientMessageId / id 合并，服务端已确认消息覆盖本地 SENDING/FAILED 占位），
     * 并按时间线排序：服务端消息按 seq 升序，未落库本地占位按 createdAt 排在末尾。
     */
    fun mergeMessages(
        existing: List<ImMessageDto>,
        incoming: List<ImMessageDto>,
    ): List<ImMessageDto> {
        val byKey = LinkedHashMap<String, ImMessageDto>(existing.size + incoming.size)
        val idToKey = HashMap<String, String>(existing.size + incoming.size)

        fun upsert(msg: ImMessageDto) {
            val primaryKey = identityKey(msg)
            val matchedKey = when {
                byKey.containsKey(primaryKey) -> primaryKey
                msg.id.isNotBlank() && idToKey.containsKey(msg.id) -> idToKey[msg.id]!!
                else -> primaryKey
            }
            val prev = byKey[matchedKey]
            val merged = if (prev == null) {
                msg
            } else {
                pickBetterMessage(prev, msg)
            }
            byKey[matchedKey] = merged
            if (merged.id.isNotBlank()) {
                idToKey[merged.id] = matchedKey
            }
        }

        existing.forEach(::upsert)
        incoming.forEach(::upsert)

        return byKey.values.sortedWith(
            compareBy<ImMessageDto> { it.seq <= 0L }
                .thenBy { if (it.seq > 0L) it.seq else Long.MAX_VALUE }
                .thenBy { it.createdAt }
                .thenBy { it.clientMessageId },
        )
    }

    private fun pickBetterMessage(prev: ImMessageDto, next: ImMessageDto): ImMessageDto {
        // 已拿到服务端 seq 的消息永远优先于本地待发/失败占位
        if (next.seq > 0L && prev.seq <= 0L) return next.copy(localStatus = ImMessageSendStatus.SENT, failureReason = null)
        if (prev.seq > 0L && next.seq <= 0L) return prev
        if (next.seq > prev.seq) return next
        // 同为本地占位（seq == 0）或同 seq 更新（例如隐藏/取消隐藏状态变化）：采用最新
        return next
    }

    /**
     * 消费 `im:message_updated` 事件：
     * - `removeForViewer == true`：从本地时间线移除该消息；
     * - `removeForViewer == false`：若附带最新消息 DTO 则合并/恢复插入（支持取消隐藏后恢复可见），否则就地更新 visibility。
     */
    fun applyMessageUpdated(
        existing: List<ImMessageDto>,
        event: cn.partialy.pm.im.ImMessageUpdatedEvent,
    ): List<ImMessageDto> {
        if (event.removeForViewer) {
            return existing.filterNot { msg ->
                (event.messageId.isNotBlank() && msg.id == event.messageId) ||
                    (event.seq > 0L && msg.seq == event.seq)
            }
        }
        val incoming = event.message
        if (incoming != null) {
            return mergeMessages(existing, listOf(incoming))
        }
        return existing.map { msg ->
            val matched = (event.messageId.isNotBlank() && msg.id == event.messageId) ||
                (event.seq > 0L && msg.seq == event.seq)
            if (matched) msg.copy(visibility = event.visibility) else msg
        }
    }

    /**
     * 生成带 5 分钟时间分割线的展示行列表。
     */
    fun buildRows(
        messages: List<ImMessageDto>,
        selfUserId: String,
        peerLastReadSeq: Long,
    ): List<ImChatRow> {
        if (messages.isEmpty()) return emptyList()
        val result = ArrayList<ImChatRow>(messages.size + 8)
        var lastShownTime = 0L

        for (msg in messages) {
            val ts = msg.createdAt
            if (ts > 0L && (lastShownTime == 0L || ts - lastShownTime >= TIME_DIVIDER_GAP_MS)) {
                result += ImChatRow.TimeDivider(
                    timestampMs = ts,
                    anchorKey = identityKey(msg),
                )
                lastShownTime = ts
            }
            val isSelf = selfUserId.isNotBlank() && msg.senderUserId == selfUserId
            val status = if (isSelf) resolveSelfStatus(msg, peerLastReadSeq) else ImMessageSendStatus.SENT
            result += ImChatRow.MessageItem(
                message = msg,
                isSelf = isSelf,
                resolvedStatus = status,
            )
        }
        return result
    }
}
