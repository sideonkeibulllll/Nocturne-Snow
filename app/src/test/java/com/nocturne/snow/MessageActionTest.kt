package com.nocturne.snow

import com.nocturne.snow.data.Message
import com.nocturne.snow.data.Vault
import com.nocturne.snow.ui.canRecallNow
import com.nocturne.snow.ui.messagePreviewText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageActionTest {

    private val now = 1_000_000_000L

    @Test
    fun `own message can be recalled within five minutes`() {
        assertTrue(canRecallNow(fromMe = true, actorMemberId = null, activeId = 7L, createdAt = now - 60_000L, now = now))
        assertTrue(
            canRecallNow(
                fromMe = true,
                actorMemberId = null,
                activeId = 7L,
                createdAt = now - Vault.RECALL_WINDOW_MS,
                now = now,
            ),
        )
    }

    @Test
    fun `own message cannot be recalled after five minutes`() {
        assertFalse(
            canRecallNow(
                fromMe = true,
                actorMemberId = null,
                activeId = 7L,
                createdAt = now - Vault.RECALL_WINDOW_MS - 1L,
                now = now,
            ),
        )
        assertEquals(5L * 60 * 1000, Vault.RECALL_WINDOW_MS)
    }

    @Test
    fun `impersonated message is recallable only by the real sender account`() {
        // 账号 7 以别人身份发的消息：在 7 醒着时可以撤回
        assertTrue(canRecallNow(fromMe = false, actorMemberId = 7L, activeId = 7L, createdAt = now - 1_000L, now = now))
        assertTrue(canRecallNow(fromMe = true, actorMemberId = 7L, activeId = 7L, createdAt = now - 1_000L, now = now))
        // 换到被代发的账号 8 醒着时：不能撤回账号 7 代发的消息
        assertFalse(canRecallNow(fromMe = true, actorMemberId = 7L, activeId = 8L, createdAt = now - 1_000L, now = now))
    }

    @Test
    fun `message from another contact or AI is not recallable`() {
        assertFalse(canRecallNow(fromMe = false, actorMemberId = null, activeId = 7L, createdAt = now - 1_000L, now = now))
        assertFalse(canRecallNow(fromMe = false, actorMemberId = null, activeId = 7L, createdAt = 0L, now = now))
    }

    @Test
    fun `preview text matches message kind`() {
        assertEquals("你好", messagePreviewText(Message.KIND_TEXT, "你好"))
        assertEquals("[图片]", messagePreviewText(Message.KIND_IMAGE, ""))
        assertEquals("[视频] 12″", messagePreviewText(Message.KIND_VIDEO, "", 11_500))
        assertEquals("[语音] 3″", messagePreviewText(Message.KIND_VOICE, "", 2_100))
        assertEquals("[表情]", messagePreviewText(Message.KIND_STICKER, "builtin:wan"))
        assertEquals("[文件] 报告.pdf", messagePreviewText(Message.KIND_FILE, "报告.pdf"))
    }
}
