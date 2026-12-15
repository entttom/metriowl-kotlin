package com.metriowl.sdk.support.ui

import com.metriowl.sdk.support.Conversation
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.ConversationStatus
import com.metriowl.sdk.support.Message
import com.metriowl.sdk.support.MessageAuthor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ConversationTest {
    @Test
    fun aReadReceiptIsKeyedToTheLatestUnreadTeamReplyNotTheScreenRevision() {
        val reply = Message("reply", MessageAuthor.Team, "Hello", Instant.EPOCH, emptyList())
        val conversation = Conversation(
            "c", ConversationCategory.Question, null, ConversationStatus.Open, null,
            Instant.EPOCH, Instant.EPOCH, 1, null, listOf(reply)
        )
        assertEquals("reply", conversation.unreadReplyId())
        assertNull(conversation.copy(unread = 0).unreadReplyId())
        val mine = reply.copy(id = "mine", author = MessageAuthor.User)
        assertEquals("reply", conversation.copy(messages = listOf(reply, mine)).unreadReplyId())
        assertEquals("new", conversation.copy(messages = listOf(reply, mine, reply.copy(id = "new"))).unreadReplyId())
    }

    @Test
    fun picturesCanBeSentWithoutTextButNotAnEmptyDraft() {
        assertFalse(hasDraftContent("  ", emptyList()))
        assertTrue(hasDraftContent("hello", emptyList()))
        assertTrue(hasDraftContent("", listOf(PickedImage(byteArrayOf(1)))))
    }

    @Test
    fun characterLimitsDoNotSplitSurrogatePairs() {
        val smile = "\uD83D\uDE00"
        assertEquals("a$smile", "a${smile}b".limitCodePoints(2))
        assertEquals(smile, smile.limitCodePoints(1))
        assertEquals("ab", "abc".limitCodePoints(2))
    }
}
