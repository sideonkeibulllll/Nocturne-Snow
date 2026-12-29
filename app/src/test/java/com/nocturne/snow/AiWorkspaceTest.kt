package com.nocturne.snow

import com.nocturne.snow.data.AiClient
import com.nocturne.snow.data.AiDefaults
import com.nocturne.snow.data.AiEndpoint
import com.nocturne.snow.data.AiException
import com.nocturne.snow.data.AiFileWorkspace
import com.nocturne.snow.data.AiProfile
import com.nocturne.snow.data.AiPrompt
import com.nocturne.snow.data.AiRules
import com.nocturne.snow.data.AiToolCall
import com.nocturne.snow.data.ChatMessage
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.GroupMessage
import com.nocturne.snow.data.McpArgs
import com.nocturne.snow.data.McpRegistry
import com.nocturne.snow.data.McpResult
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Message
import com.nocturne.snow.data.MiniJson
import com.nocturne.snow.data.StickerDoc
import com.nocturne.snow.data.StickerMarkers
import com.nocturne.snow.data.StickerPart
import com.nocturne.snow.data.StickerSearch
import com.nocturne.snow.data.WorkspaceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class AiWorkspaceTest {

    /* ------------------------------------------------------------------ JSON */

    @Test
    fun `mini json parses and stringifies values`() {
        val parsed = MiniJson.parse("""{"a":1,"b":"你好\n\"x\"","c":[true,null,2.5],"d":{"e":"\u4e2d"}}""")
        val map = MiniJson.map(parsed)!!
        assertEquals(1L, map["a"])
        assertEquals("你好\n\"x\"", map["b"])
        assertEquals(listOf(true, null, 2.5), map["c"])
        assertEquals("中", MiniJson.map(map["d"])!!["e"])
        val round = MiniJson.parse(MiniJson.stringify(map))
        assertEquals(map, MiniJson.map(round))
        try {
            MiniJson.parse("{bad")
            fail("非法 JSON 应该抛异常")
        } catch (e: MiniJson.ParseException) {
            // expected
        }
    }

    @Test
    fun `model list json parsing dedupes trims sorts and rejects bad payloads`() {
        val text = """{"object":"list","data":[{"id":"deepseek-v4"},{"id":"alpha"},{"id":" deepseek-v4 "},{"id":""},{"name":"no-id"}]}"""
        assertEquals(listOf("alpha", "deepseek-v4"), AiClient.parseModelIds(text))
        assertTrue(AiClient.parseModelIds("""{"data":[]}""").isEmpty())

        assertThrowsIllegalArgument { AiClient.parseModelIds("not json") }
        assertThrowsIllegalArgument { AiClient.parseModelIds("""{"object":"list"}""") }
        assertThrowsIllegalArgument { AiClient.parseModelIds("""{"error":{"message":"bad key"}}""") }
    }

    @Test
    fun `completion parsing supports content arrays tool calls and errors`() {
        val plain = AiClient.parseCompletion("""{"choices":[{"message":{"role":"assistant","content":"在的"},"finish_reason":"stop"}]}""")
        assertEquals("在的", plain.content)
        assertTrue(plain.toolCalls.isEmpty())

        val arrayContent = AiClient.parseCompletion(
            """{"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":"你"},{"type":"text","text":"好"}]}}]}""",
        )
        assertEquals("你好", arrayContent.content)

        val toolCall = AiClient.parseCompletion(
            """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"mcp__mcp__search_stickers","arguments":"{\"query\":\"晚安\"}"}}]},"finish_reason":"tool_calls"}]}""",
        )
        assertEquals("", toolCall.content)
        assertEquals(1, toolCall.toolCalls.size)
        assertEquals("call_1", toolCall.toolCalls[0].id)
        assertEquals("mcp__mcp__search_stickers", toolCall.toolCalls[0].name)
        assertEquals("""{"query":"晚安"}""", toolCall.toolCalls[0].arguments)

        try {
            AiClient.parseCompletion("""{"error":{"message":"模型不存在"}}""")
            fail("error 响应应该抛异常")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.HTTP, e.kind)
            assertTrue(e.detail.contains("模型不存在"))
        }
    }

    @Test
    fun `multimodal and tool request body is built as openai compatible json`() {
        val endpoint = AiEndpoint("http://127.0.0.1:4127/v1", "secret", "deepseek-v4", AiDefaults.MODE_CHAT, false)
        val messages = listOf(
            ChatMessage("system", "你是麦麦"),
            ChatMessage("user", "看看这个", images = listOf("data:image/jpeg;base64,AAA", "data:image/png;base64,BBB")),
            ChatMessage(
                "assistant",
                "",
                toolCalls = listOf(AiToolCall("call_1", "mcp__files__list_files", "{}")),
            ),
            ChatMessage("tool", """{"ok":true,"files":[]}""", toolCallId = "call_1"),
        )
        val tools = McpRegistry.toolDefs(setOf(McpRegistry.SERVER_FILES))
        val body = MiniJson.map(MiniJson.parse(AiClient.buildRequestBody(endpoint, messages, tools, maxTokens = 300)))!!
        assertEquals("deepseek-v4", body["model"])
        assertEquals(300L, body["max_tokens"])
        assertEquals(false, body["stream"])
        assertNull(body["session_id"])
        val msgs = MiniJson.asList(body["messages"])!!
        val userMsg = MiniJson.map(msgs[1])!!
        val parts = MiniJson.asList(userMsg["content"])!!
        assertEquals(3, parts.size)
        assertEquals("text", MiniJson.map(parts[0])!!["type"])
        assertEquals("看看这个", MiniJson.map(parts[0])!!["text"])
        assertEquals("image_url", MiniJson.map(parts[1])!!["type"])
        assertEquals("data:image/jpeg;base64,AAA", MiniJson.map(MiniJson.map(parts[1])!!["image_url"])!!["url"])
        assertEquals("data:image/png;base64,BBB", MiniJson.map(MiniJson.map(parts[2])!!["image_url"])!!["url"])
        val assistant = MiniJson.map(msgs[2])!!
        val calls = MiniJson.asList(assistant["tool_calls"])!!
        assertEquals("call_1", MiniJson.map(calls[0])!!["id"])
        assertEquals("mcp__files__list_files", MiniJson.map(MiniJson.map(calls[0])!!["function"])!!["name"])
        val toolMsg = MiniJson.map(msgs[3])!!
        assertEquals("tool", toolMsg["role"])
        assertEquals("call_1", toolMsg["tool_call_id"])
        val toolDefs = MiniJson.asList(body["tools"])!!
        assertTrue(toolDefs.isNotEmpty())
        assertEquals("function", MiniJson.map(toolDefs[0])!!["type"])

        val agent = endpoint.copy(mode = AiDefaults.MODE_AGENT)
        val agentBody = MiniJson.map(MiniJson.parse(AiClient.buildRequestBody(agent, messages.take(2), emptyList(), maxTokens = 100)))!!
        assertEquals("nocturne-snow", agentBody["session_id"])
        assertNull(agentBody["max_tokens"])
        assertNull(agentBody["tools"])
    }

    /* ------------------------------------------------------------------ 工具映射 / 参数 */

    @Test
    fun `tool function names map safely and round trip`() {
        assertEquals("mcp__mcp__describe_image", McpRegistry.functionName("mcp", "describe_image"))
        assertEquals("mcp__files__write_file", McpRegistry.functionName("files", "write_file"))
        assertEquals("mcp" to "describe_image", McpRegistry.parseFunctionName("mcp__mcp__describe_image"))
        assertEquals("files" to "write_file", McpRegistry.parseFunctionName("mcp__files__write_file"))
        assertNull(McpRegistry.parseFunctionName("describe_image"))
        assertNull(McpRegistry.parseFunctionName("mcp__only"))
        assertNull(McpRegistry.parseFunctionName("mcp__files__"))
        assertNull(McpRegistry.parseFunctionName("mcp____x"))
        assertNull(McpRegistry.parseFunctionName("mcp__files__a__b"))
        assertNull(McpRegistry.parseFunctionName("other__files__x"))

        val regex = Regex("^[a-zA-Z0-9_-]+$")
        val allDefs = McpRegistry.toolDefs(McpRegistry.servers.map { it.id }.toSet())
        assertTrue(allDefs.isNotEmpty())
        allDefs.forEach { def ->
            assertTrue("函数名不合法：${def.functionName}", regex.matches(def.functionName))
            val mapped = McpRegistry.parseFunctionName(def.functionName)
            assertEquals(def.serverId to def.toolName, mapped)
            assertNotNull(McpRegistry.findTool(def.serverId, def.toolName))
        }
        // 只包含已启用应用的工具
        val onlyStickers = McpRegistry.toolDefs(setOf(McpRegistry.SERVER_STICKERS))
        assertTrue(onlyStickers.all { it.serverId == McpRegistry.SERVER_STICKERS })
        assertTrue(onlyStickers.any { it.toolName == "search_stickers" })
        assertFalse(onlyStickers.any { it.toolName == "write_file" })
        assertTrue(McpRegistry.toolDefs(emptySet()).isEmpty())
    }

    @Test
    fun `tool arguments parse objects and reject malformed json`() {
        val args = McpArgs.parse("""{"query":"晚安","limit":5,"append":true,"name":"a.txt"}""")
        assertEquals("晚安", args["query"])
        assertEquals(5L, args["limit"])
        assertEquals(true, args["append"])
        assertEquals("a.txt", args["name"])
        assertTrue(McpArgs.parse("  ").isEmpty())
        assertTrue(McpArgs.parse("{}").isEmpty())
        assertThrowsIllegalArgument { McpArgs.parse("{oops") }
        assertThrowsIllegalArgument { McpArgs.parse("[1,2]") }
        assertThrowsIllegalArgument { McpArgs.parse("\"text\"") }

        val ok = MiniJson.map(MiniJson.parse(McpResult.ok("ref" to "custom:1", "n" to 2)))!!
        assertEquals(true, ok["ok"])
        assertEquals("custom:1", ok["ref"])
        val err = MiniJson.map(MiniJson.parse(McpResult.error("找不到引用")))!!
        assertEquals(false, err["ok"])
        assertEquals("找不到引用", err["error"])
    }

    /* ------------------------------------------------------------------ 表情标记 */

    @Test
    fun `sticker markers parse refs names positions and invalid refs`() {
        assertEquals(
            listOf(StickerPart.Text("晚安啦"), StickerPart.Sticker("builtin:night")),
            StickerMarkers.extract("晚安啦[表情:builtin:night]"),
        )
        assertEquals(
            listOf(StickerPart.Sticker("晚安"), StickerPart.Text(" 睡个好觉")),
            StickerMarkers.extract("[表情:晚安] 睡个好觉"),
        )
        assertEquals(
            listOf(
                StickerPart.Text("先"),
                StickerPart.Sticker("custom:12"),
                StickerPart.Text("再"),
                StickerPart.Sticker("builtin:moon"),
            ),
            StickerMarkers.extract("先[表情:custom:12]再[sticker:builtin:moon]"),
        )
        assertEquals(
            listOf(StickerPart.Sticker("雪")),
            StickerMarkers.extract("[表情：雪]"),
        )
        assertEquals(
            listOf(StickerPart.Text("[表情:]")),
            StickerMarkers.extract("[表情:]"),
        )

        assertEquals("night", StickerMarkers.resolveBuiltin("builtin:night")?.id)
        assertEquals("night", StickerMarkers.resolveBuiltin("晚安")?.id)
        assertEquals("moon", StickerMarkers.resolveBuiltin("月")?.id)
        assertNull(StickerMarkers.resolveBuiltin("不存在"))
        assertNull(StickerMarkers.resolveBuiltin("builtin:nope"))
        assertEquals(12L, StickerMarkers.customId("custom:12"))
        assertNull(StickerMarkers.customId("custom:abc"))
        assertNull(StickerMarkers.customId("custom:0"))
        assertNull(StickerMarkers.customId("builtin:night"))
    }

    /* ------------------------------------------------------------------ BM25 检索 */

    private val stickerDocs = listOf(
        StickerDoc("builtin:night", "晚安", "月牙和星星组成的夜空，适合说晚安、睡前道别、结束今天的聊天时用（关键词：晚安、月牙、星星、睡前）"),
        StickerDoc("builtin:sleepy", "困", "半闭着的眼睛和 Zzz，表示困了、想睡觉、打哈欠、没精神（关键词：困了、睡觉、打哈欠）"),
        StickerDoc("builtin:moon", "月", "夜空里的弯月和星星，安静、清冷，适合夜里想对方时用（关键词：月亮、弯月、夜空、星星）"),
        StickerDoc("builtin:miss", "念", "一颗红色的心，表达想念、喜欢、关心（关键词：想念、爱心、喜欢）"),
        StickerDoc("builtin:snow", "雪", "一片六角雪花，干净、轻盈，适合下雪天、冬天时用（关键词：雪花、下雪、冬天）"),
    )

    @Test
    fun `chinese bigram tokenizer splits cjk and lowercases english`() {
        assertEquals(listOf("晚安"), StickerSearch.tokenize("晚安"))
        assertEquals(listOf("月牙", "牙和", "和星", "星星"), StickerSearch.tokenize("月牙和星星"))
        assertEquals(listOf("月"), StickerSearch.tokenize("月"))
        assertEquals(listOf("hello", "晚安", "world"), StickerSearch.tokenize("Hello 晚安 world!"))
        assertTrue(StickerSearch.tokenize("   ").isEmpty())
    }

    @Test
    fun `bm25 ranks exact name and description matches first`() {
        assertEquals("builtin:night", StickerSearch.search(stickerDocs, "晚安", 5).first().ref)
        assertEquals("builtin:sleepy", StickerSearch.search(stickerDocs, "想睡觉", 5).first().ref)
        assertEquals("builtin:miss", StickerSearch.search(stickerDocs, "想念", 5).first().ref)
        assertEquals("builtin:snow", StickerSearch.search(stickerDocs, "下雪", 5).first().ref)
        assertEquals("builtin:moon", StickerSearch.search(stickerDocs, "月亮", 5).first().ref)
        // 名字权重大于描述
        val docs = listOf(
            StickerDoc("custom:1", "别的", "晚安 晚安 晚安"),
            StickerDoc("builtin:night", "晚安", "别的描述"),
        )
        assertEquals("builtin:night", StickerSearch.search(docs, "晚安", 5).first().ref)
        // 重复词不会崩，仍然命中
        assertEquals("builtin:night", StickerSearch.search(stickerDocs, "晚安 晚安", 5).first().ref)
        // limit 生效、分数倒序
        val limited = StickerSearch.search(stickerDocs, "星星", 2)
        assertEquals(2, limited.size)
        assertTrue(limited[0].score >= limited[1].score)
    }

    @Test
    fun `bm25 returns empty for blank query or no match`() {
        assertTrue(StickerSearch.search(stickerDocs, "", 5).isEmpty())
        assertTrue(StickerSearch.search(stickerDocs, "   ", 5).isEmpty())
        assertTrue(StickerSearch.search(emptyList(), "晚安", 5).isEmpty())
        assertTrue(StickerSearch.search(stickerDocs, "完全不存在的词xyz", 5).isEmpty())
    }

    /* ------------------------------------------------------------------ 文件工作区 */

    private fun withTempDir(block: (File) -> Unit) {
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "nocturne_ws_test_${System.nanoTime()}")
        dir.mkdirs()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `file workspace rejects unsafe names and keeps paths inside root`() {
        val bad = listOf("", " ", "a/b", "a\\b", "..", ".", "../evil", "a..b", "a\u0001b", " leading", "trailing ", "x".repeat(81))
        bad.forEach { name ->
            assertNotNull("应该拒绝：$name", AiFileWorkspace.validateName(name))
        }
        assertNull(AiFileWorkspace.validateName("note.txt"))
        assertNull(AiFileWorkspace.validateName("聊天记录 2026.md"))

        withTempDir { temp ->
            val root = AiFileWorkspace.root(temp, 7L)
            assertTrue(root.path.replace('\\', '/').endsWith("ai_workspace/7"))
            root.mkdirs()
            listOf("../evil.txt", "sub/file.txt", "a\\b.txt", "..", "").forEach { name ->
                try {
                    AiFileWorkspace.resolve(root, name)
                    fail("应该拒绝路径：$name")
                } catch (e: WorkspaceException) {
                    // expected
                }
            }
            val inside = AiFileWorkspace.resolve(root, "ok.txt")
            assertEquals(root.canonicalPath, inside.parentFile?.canonicalPath)
        }
    }

    @Test
    fun `file workspace crud and copy in behave as documented`() {
        withTempDir { temp ->
            val root = AiFileWorkspace.root(temp, 42L)
            assertTrue(AiFileWorkspace.list(root).isEmpty())

            val created = AiFileWorkspace.create(root, "notes.txt")
            assertEquals("notes.txt", created.name)
            assertEquals(0L, created.size)
            assertThrowsWorkspace { AiFileWorkspace.create(root, "notes.txt") }

            AiFileWorkspace.write(root, "notes.txt", "你好", append = false)
            AiFileWorkspace.write(root, "notes.txt", "，世界", append = true)
            val read = AiFileWorkspace.read(root, "notes.txt")
            assertEquals("你好，世界", read.content)
            assertFalse(read.truncated)

            // 覆盖写
            AiFileWorkspace.write(root, "notes.txt", "新的内容", append = false)
            assertEquals("新的内容", AiFileWorkspace.read(root, "notes.txt").content)

            // 新建 + 改名
            AiFileWorkspace.create(root, "b.txt")
            AiFileWorkspace.write(root, "b.txt", "B", append = false)
            AiFileWorkspace.rename(root, "b.txt", "c.txt")
            assertThrowsWorkspace { AiFileWorkspace.read(root, "b.txt") }
            assertEquals("B", AiFileWorkspace.read(root, "c.txt").content)
            assertThrowsWorkspace { AiFileWorkspace.rename(root, "c.txt", "notes.txt") }

            // 列表按名字排序并带大小
            val listed = AiFileWorkspace.list(root)
            assertEquals(listOf("c.txt", "notes.txt"), listed.map { it.name })
            assertEquals("B".toByteArray().size.toLong(), listed.first().size)

            // 删除
            AiFileWorkspace.delete(root, "c.txt")
            assertThrowsWorkspace { AiFileWorkspace.delete(root, "c.txt") }

            // 大小上限
            val huge = "a".repeat(AiFileWorkspace.MAX_WRITE_BYTES + 1)
            assertThrowsWorkspace { AiFileWorkspace.write(root, "big.txt", huge, append = false) }
            assertFalse(File(root, "big.txt").exists())

            // 读取截断
            AiFileWorkspace.write(root, "long.txt", "字".repeat(AiFileWorkspace.READ_LIMIT + 50), append = false)
            val longRead = AiFileWorkspace.read(root, "long.txt")
            assertTrue(longRead.truncated)
            assertEquals(AiFileWorkspace.READ_LIMIT, longRead.content.length)

            // 二进制文件拒绝按文本读
            File(root, "pic.jpg").writeBytes(byteArrayOf(0, 1, 2, 3))
            assertThrowsWorkspace { AiFileWorkspace.read(root, "pic.jpg") }

            // 复制聊天文件：重名加 -1，非法名字会被清洗
            val source = File(temp, "聊天图片.jpg")
            source.writeBytes(byteArrayOf(9, 8, 7))
            val first = AiFileWorkspace.copyIn(root, source, "聊天图片.jpg")
            assertEquals("聊天图片.jpg", first.name)
            val second = AiFileWorkspace.copyIn(root, source, "聊天图片.jpg")
            assertEquals("聊天图片-1.jpg", second.name)
            val sanitized = AiFileWorkspace.copyIn(root, source, "../逃逸.jpg")
            assertFalse(sanitized.name.contains("/"))
            assertFalse(sanitized.name.contains(".."))
            assertEquals(root.canonicalPath, File(root, sanitized.name).canonicalFile.parentFile?.canonicalPath)
            assertThrowsWorkspace { AiFileWorkspace.copyIn(root, File(temp, "missing.bin"), "x.bin") }
        }
    }

    /* ------------------------------------------------------------------ 上下文与提示词 */

    @Test
    fun `private context assigns stable refs and multimodal placeholders`() {
        val history = listOf(
            Message(id = 1, conversationId = 1, senderContactId = null, kind = Message.KIND_TEXT, text = "在吗", createdAt = 1),
            Message(id = 2, conversationId = 1, senderContactId = null, kind = Message.KIND_IMAGE, media = "a.jpg", createdAt = 2),
            Message(id = 3, conversationId = 1, senderContactId = 5, kind = Message.KIND_TEXT, text = "在的", createdAt = 3),
            Message(id = 4, conversationId = 1, senderContactId = null, kind = Message.KIND_STICKER, text = "builtin:night", createdAt = 4),
            Message(id = 5, conversationId = 1, senderContactId = null, kind = Message.KIND_FILE, text = "报告.pdf", media = "b.pdf", createdAt = 5),
            Message(id = 6, conversationId = 1, senderContactId = null, kind = Message.KIND_VOICE, media = "v.m4a", durationMs = 2000, createdAt = 6),
            Message(id = 7, conversationId = 1, senderContactId = 5, kind = Message.KIND_STICKER, media = "stickers/x.jpg", createdAt = 7),
            Message(id = 8, conversationId = 1, senderContactId = null, kind = Message.KIND_TEXT, text = "没发出去", status = Message.STATUS_FAILED, createdAt = 8),
        )
        val ctx = AiPrompt.buildPrivateContext(history, aiContactId = 5)
        assertEquals(
            listOf(
                "user" to "在吗",
                "user" to "[对方发来一张图片#img1]",
                "assistant" to "在的",
                "user" to "[对方发来一个表情：晚安#img2]",
                "user" to "[对方发来一个文件#file1：报告.pdf]",
                "user" to "[对方发来一条语音]",
                "assistant" to "[你发了一个表情#img3]",
            ),
            ctx.messages.map { it.role to it.text },
        )
        assertEquals(Message.KIND_IMAGE, ctx.refs["img1"]?.kind)
        assertEquals("a.jpg", ctx.refs["img1"]?.media)
        assertEquals("night", ctx.refs["img2"]?.builtinId)
        assertEquals("晚安", ctx.refs["img2"]?.name)
        assertEquals(Message.KIND_FILE, ctx.refs["file1"]?.kind)
        assertEquals("报告.pdf", ctx.refs["file1"]?.name)
        assertEquals("stickers/x.jpg", ctx.refs["img3"]?.media)
        assertEquals(4, ctx.messages[1].attachments.size + ctx.messages[3].attachments.size + ctx.messages[4].attachments.size + ctx.messages[6].attachments.size)
    }

    @Test
    fun `group context carries speaker names and refs`() {
        val messages = listOf(
            GroupMessage(id = 1, groupId = 1, senderContactId = null, kind = Message.KIND_IMAGE, media = "g.jpg", createdAt = 1),
            GroupMessage(id = 2, groupId = 1, senderContactId = 9, kind = Message.KIND_TEXT, text = "好看", createdAt = 2),
            GroupMessage(id = 3, groupId = 1, senderContactId = 5, kind = Message.KIND_TEXT, text = "确实", createdAt = 3),
        )
        val ctx = AiPrompt.buildGroupContext(messages, aiContactId = 5, ownerName = "天喵", contactNames = mapOf(9L to "Nova"))
        assertEquals(
            listOf(
                "user" to "天喵：[对方发来一张图片#img1]",
                "user" to "Nova：好看",
                "assistant" to "确实",
            ),
            ctx.messages.map { it.role to it.text },
        )
        assertEquals("g.jpg", ctx.refs["img1"]?.media)
    }

    @Test
    fun `workspace note and vision prompt only mention enabled capabilities`() {
        assertTrue(AiPrompt.buildWorkspaceNote(emptySet()).isEmpty())
        val stickersOnly = AiPrompt.buildWorkspaceNote(setOf(McpRegistry.SERVER_STICKERS))
        assertTrue(stickersOnly.contains("search_stickers"))
        assertTrue(stickersOnly.contains("[表情:"))
        assertFalse(stickersOnly.contains("copy_chat_file"))
        val all = AiPrompt.buildWorkspaceNote(McpRegistry.servers.map { it.id }.toSet())
        assertTrue(all.contains("describe_image"))
        assertTrue(all.contains("view_chat_image"))
        assertTrue(all.contains("copy_chat_file"))

        val ai = Member(id = 2, name = "麦麦", isAi = true)
        val human = Member(id = 1, name = "天喵")
        val profile = AiProfile(memberId = 2, persona = "你是麦麦。")
        val now = ZonedDateTime.of(2026, 12, 28, 21, 30, 0, 0, ZoneId.of("Asia/Shanghai"))
        val vision = AiPrompt.buildSystemPrompt(profile, ai, human, now, false, visionEnabled = true, mcpNote = all)
        assertTrue(vision.contains("你能看到对方发来的图片"))
        assertTrue(vision.contains("视频首帧"))
        assertTrue(vision.contains("search_stickers"))
        assertFalse(vision.contains("不要假装看到了具体内容"))
        val blind = AiPrompt.buildSystemPrompt(profile, ai, human, now, false, visionEnabled = false)
        assertTrue(blind.contains("不要假装看到了具体内容"))
        assertFalse(blind.contains("search_stickers"))
    }

    @Test
    fun `video messages get vid refs and placeholders`() {
        val history = listOf(
            Message(id = 1, conversationId = 1, senderContactId = null, kind = Message.KIND_VIDEO, media = "v.mp4", durationMs = 3000, createdAt = 1),
            Message(id = 2, conversationId = 1, senderContactId = 5, kind = Message.KIND_TEXT, text = "好看", createdAt = 2),
        )
        val ctx = AiPrompt.buildPrivateContext(history, aiContactId = 5)
        assertEquals(
            listOf("user" to "[对方发来一段视频#vid1]", "assistant" to "好看"),
            ctx.messages.map { it.role to it.text },
        )
        assertEquals(Message.KIND_VIDEO, ctx.refs["vid1"]?.kind)
        assertEquals("v.mp4", ctx.refs["vid1"]?.media)

        assertEquals("[对方发来一段视频]", AiRules.incomingPlaceholder(Message.KIND_VIDEO))
        assertEquals("[你发了一段视频]", AiRules.outgoingPlaceholder(Message.KIND_VIDEO))
        assertEquals("[视频] 3″", Content.Video(File("v.mp4"), 3000).preview())
    }

    @Test
    fun `mcp exposes chat image viewer and file reader image support`() {
        val viewTool = McpRegistry.findTool(McpRegistry.SERVER_STICKERS, "view_chat_image")
        assertNotNull(viewTool)
        assertTrue(viewTool!!.description.contains("img1"))
        assertNotNull(McpRegistry.findTool(McpRegistry.SERVER_STICKERS, "search_stickers"))
        val readTool = McpRegistry.findTool(McpRegistry.SERVER_FILES, "read_file")
        assertNotNull(readTool)
        assertTrue(readTool!!.description.contains("图片"))
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("应该抛 IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    private fun assertThrowsWorkspace(block: () -> Unit) {
        try {
            block()
            fail("应该抛 WorkspaceException")
        } catch (e: WorkspaceException) {
            // expected
        }
    }
}
