package cn.partialy.pm.im

import cn.partialy.pm.ui.im.ImChatRow
import cn.partialy.pm.ui.im.ImChatTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImChatTimelineTest {

    @Test
    fun mergeMessages_deduplicatesByClientMessageId_andPromotesServerSeqOverPending() {
        val cid = "11111111-1111-4111-8111-111111111111"
        val pending = ImMessageDto(
            id = "",
            conversationId = "c1",
            seq = 0L,
            senderUserId = "u1",
            clientMessageId = cid,
            content = "hello",
            createdAt = 1000L,
            localStatus = ImMessageSendStatus.SENDING,
        )
        val serverAck = ImMessageDto(
            id = "srv-1",
            conversationId = "c1",
            seq = 5L,
            senderUserId = "u1",
            clientMessageId = cid,
            content = "hello",
            createdAt = 1005L,
            localStatus = ImMessageSendStatus.SENT,
        )

        val merged = ImChatTimeline.mergeMessages(listOf(pending), listOf(serverAck))
        assertEquals(1, merged.size)
        assertEquals("srv-1", merged.first().id)
        assertEquals(5L, merged.first().seq)
        assertEquals(ImMessageSendStatus.SENT, merged.first().effectiveSendStatus)
    }

    @Test
    fun resolveSelfStatus_reflectsTelegramFourStates() {
        val sending = ImMessageDto(seq = 0L, localStatus = ImMessageSendStatus.SENDING)
        val failed = ImMessageDto(seq = 0L, localStatus = ImMessageSendStatus.FAILED)
        val sentNotRead = ImMessageDto(seq = 8L, localStatus = ImMessageSendStatus.SENT)
        val sentAndRead = ImMessageDto(seq = 6L, localStatus = ImMessageSendStatus.SENT)

        assertEquals(ImMessageSendStatus.SENDING, ImChatTimeline.resolveSelfStatus(sending, peerLastReadSeq = 10L))
        assertEquals(ImMessageSendStatus.FAILED, ImChatTimeline.resolveSelfStatus(failed, peerLastReadSeq = 10L))
        assertEquals(ImMessageSendStatus.SENT, ImChatTimeline.resolveSelfStatus(sentNotRead, peerLastReadSeq = 6L))
        assertEquals(ImMessageSendStatus.READ, ImChatTimeline.resolveSelfStatus(sentAndRead, peerLastReadSeq = 6L))
    }

    @Test
    fun buildRows_insertsTimeDividersOnlyWhenGapExceedsFiveMinutes() {
        val base = 1_700_000_000_000L
        val msgs = listOf(
            ImMessageDto(id = "m1", seq = 1L, senderUserId = "u1", clientMessageId = "c1", content = "a", createdAt = base),
            ImMessageDto(id = "m2", seq = 2L, senderUserId = "author", clientMessageId = "c2", content = "b", createdAt = base + 60_000L),
            ImMessageDto(id = "m3", seq = 3L, senderUserId = "u1", clientMessageId = "c3", content = "c", createdAt = base + 6L * 60_000L),
        )
        val rows = ImChatTimeline.buildRows(msgs, selfUserId = "u1", peerLastReadSeq = 1L)

        // 预期：[TimeDivider(m1), Msg(m1, READ), Msg(m2, peer), TimeDivider(m3), Msg(m3, SENT)]
        assertEquals(5, rows.size)
        assertTrue(rows[0] is ImChatRow.TimeDivider)
        assertEquals(ImMessageSendStatus.READ, (rows[1] as ImChatRow.MessageItem).resolvedStatus)
        assertTrue(!(rows[2] as ImChatRow.MessageItem).isSelf)
        assertTrue(rows[3] is ImChatRow.TimeDivider)
        assertEquals(ImMessageSendStatus.SENT, (rows[4] as ImChatRow.MessageItem).resolvedStatus)
    }

    @Test
    fun unicodeLength_countsEmojiAsSingleCodePoint() {
        assertEquals(3, ImChatTimeline.unicodeLength("你好🎵"))
    }
}
