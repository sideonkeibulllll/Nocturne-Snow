package com.nocturne.snow

import com.nocturne.snow.data.Content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ContentTest {

    @Test
    fun `conversation previews follow kind`() {
        assertEquals("晚上好", Content.Text("晚上好").preview())
        assertEquals("[图片]", Content.Image(File("a.jpg")).preview())
        assertEquals("[语音] 3″", Content.Voice(File("a.m4a"), 2500).preview())
        assertEquals("[语音] 1″", Content.Voice(File("a.m4a"), 1).preview())
        assertEquals("[文件] 报告.pdf", Content.File(File("a.bin"), "报告.pdf").preview())
        assertEquals("[表情]", Content.Sticker(builtinId = "moon").preview())
        assertEquals("[表情]", Content.Sticker(file = File("stickers/a.jpg")).preview())
    }

    @Test
    fun `builtin sticker id round trips through message text`() {
        val text = Content.builtinStickerText("snow")
        assertEquals("builtin:snow", text)
        assertEquals("snow", Content.builtinStickerId(text))
        assertEquals("night", Content.builtinStickerId(Content.builtinStickerText("night")))
    }

    @Test
    fun `plain text is not a builtin sticker`() {
        assertNull(Content.builtinStickerId(""))
        assertNull(Content.builtinStickerId("你好"))
        assertNull(Content.builtinStickerId("builtin:"))
    }
}
