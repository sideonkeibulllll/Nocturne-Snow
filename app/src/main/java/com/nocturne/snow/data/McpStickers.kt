package com.nocturne.snow.data

import java.io.File
import kotlin.math.ln

/**
 * 内置 mcp 表情应用：
 *  - describe_image：把聊天里的图片/表情收进 AI 自己的表情库并写描述（按内容哈希去重）；
 *  - search_stickers：倒排索引 + Okapi BM25（中文 bigram + 英文小写词）检索内置表情与 AI 自定义表情。
 */

data class StickerDoc(
    val ref: String,
    val name: String,
    val description: String,
)

data class StickerHit(
    val ref: String,
    val name: String,
    val description: String,
    val score: Double,
)

object StickerSearch {
    private const val K1 = 1.5
    private const val B = 0.75
    private const val NAME_WEIGHT = 3.0
    private const val DESC_WEIGHT = 1.0

    fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

    /** 分词：英文/数字按连续串转小写；中文连续段切成 bigram（单字段保留单字）。 */
    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val lower = text.lowercase()
        val out = ArrayList<String>()
        var i = 0
        while (i < lower.length) {
            val c = lower[i]
            when {
                isCjk(c) -> {
                    val start = i
                    while (i < lower.length && isCjk(lower[i])) i++
                    val run = lower.substring(start, i)
                    if (run.length == 1) {
                        out += run
                    } else {
                        for (j in 0 until run.length - 1) out += run.substring(j, j + 2)
                    }
                }
                c.isLetterOrDigit() -> {
                    val start = i
                    while (i < lower.length && lower[i].isLetterOrDigit() && !isCjk(lower[i])) i++
                    out += lower.substring(start, i)
                }
                else -> i++
            }
        }
        return out
    }

    private class IndexedDoc(
        val doc: StickerDoc,
        val tf: Map<String, Double>,
        val length: Double,
    )

    /**
     * 检索表情：返回按相关度倒序的 Top K；空查询或没有命中返回空列表。
     * 字段加权：name 高于 description；精确名字/短语命中额外加分。
     */
    fun search(docs: List<StickerDoc>, query: String, limit: Int = 5): List<StickerHit> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() || docs.isEmpty()) return emptyList()
        val topK = limit.coerceIn(1, 20)
        val queryTokens = tokenize(cleanQuery)
        val indexed = docs.map { doc ->
            val nameTokens = tokenize(doc.name)
            val descTokens = tokenize(doc.description)
            val tf = HashMap<String, Double>()
            nameTokens.forEach { tf[it] = (tf[it] ?: 0.0) + NAME_WEIGHT }
            descTokens.forEach { tf[it] = (tf[it] ?: 0.0) + DESC_WEIGHT }
            val length = nameTokens.size * NAME_WEIGHT + descTokens.size * DESC_WEIGHT
            IndexedDoc(doc, tf, length)
        }
        val n = indexed.size
        val avgLen = indexed.sumOf { it.length } / n
        if (avgLen <= 0.0) return emptyList()
        // 倒排索引：词项 → 包含它的文档下标列表（df 即 posting 长度）
        val postings = HashMap<String, MutableList<Int>>()
        indexed.forEachIndexed { docIndex, doc ->
            for (term in doc.tf.keys) {
                postings.getOrPut(term) { ArrayList() }.add(docIndex)
            }
        }
        val scores = DoubleArray(n)
        for (term in queryTokens) {
            val posting = postings[term] ?: continue
            val docFreq = posting.size
            val idf = ln(1.0 + (n - docFreq + 0.5) / (docFreq + 0.5))
            for (docIndex in posting) {
                val doc = indexed[docIndex]
                val tf = doc.tf[term] ?: continue
                val denom = tf + K1 * (1.0 - B + B * doc.length / avgLen)
                scores[docIndex] += idf * (tf * (K1 + 1.0)) / denom
            }
        }
        val q = cleanQuery.lowercase()
        val hits = ArrayList<StickerHit>()
        for ((docIndex, doc) in indexed.withIndex()) {
            var score = scores[docIndex]
            val nameLower = doc.doc.name.lowercase()
            val descLower = doc.doc.description.lowercase()
            if (nameLower == q) {
                score += 10.0
            } else if (nameLower.contains(q)) {
                score += 4.0
            }
            if (descLower.contains(q)) score += 1.5
            if (score > 0.0) {
                hits += StickerHit(doc.doc.ref, doc.doc.name, doc.doc.description, score)
            }
        }
        return hits.sortedWith(
            compareByDescending<StickerHit> { it.score }
                .thenBy { it.name }
                .thenBy { it.ref },
        ).take(topK)
    }
}

object StickerMcp {
    private fun prop(type: String, desc: String): Map<String, Any?> =
        mapOf("type" to type, "description" to desc)

    private fun schema(required: List<String>, vararg props: Pair<String, Map<String, Any?>>): Map<String, Any?> =
        mapOf(
            "type" to "object",
            "properties" to linkedMapOf<String, Any?>().apply { props.forEach { put(it.first, it.second) } },
            "required" to required,
        )

    /** 内置表情 + AI 自定义表情一起构成检索库。 */
    suspend fun docs(aiStore: MemberStore?): List<StickerDoc> {
        val out = ArrayList<StickerDoc>()
        BuiltinStickers.forEach { sticker ->
            val keywords = sticker.keywords.joinToString("、")
            val desc = if (keywords.isBlank()) sticker.description else "${sticker.description}（关键词：$keywords）"
            out += StickerDoc("builtin:${sticker.id}", sticker.name, desc)
        }
        val custom = runCatching { aiStore?.stickersAll() }.getOrNull().orEmpty()
        custom.forEach { sticker ->
            val name = sticker.name.ifBlank { "自定义表情" }
            val desc = sticker.description.ifBlank { "AI 自己收藏的自定义表情" }
            out += StickerDoc("custom:${sticker.id}", name, desc)
        }
        return out
    }

    /** 默认短名：取描述里第一段文字的前几个字，去掉标点。 */
    fun defaultName(description: String): String {
        val clean = description.replace(Regex("[\\s，。！？、,.!?:：;；~～\\-—\"'“”‘’（）()\\[\\]【】]+"), "").trim()
        if (clean.isEmpty()) return "表情"
        return clean.take(6)
    }

    private fun round4(value: Double): Double = Math.round(value * 10000.0) / 10000.0

    private val describeTool = McpToolSpec(
        serverId = McpRegistry.SERVER_STICKERS,
        name = "describe_image",
        displayName = "收藏图片/表情",
        description = "把聊天里发来的图片或表情（用上下文里的引用编号，如 img1）收进你自己的表情库，并写一段中文描述（画面内容、情绪、适合什么场景用）。" +
            "之后可以用 search_stickers 搜到它，并在回复里用 [表情:custom:<id>] 发出去。同一张图重复调用会更新描述；imageRef 必须是上下文里出现过的引用，description 不能为空。",
        paramsHint = "imageRef, description, name?",
        parameters = schema(
            listOf("imageRef", "description"),
            "imageRef" to prop("string", "聊天上下文里的图片/表情引用编号，例如 img1"),
            "description" to prop("string", "给这张表情写的中文描述（内容、情绪、适用场景）"),
            "name" to prop("string", "可选：短名字，省略时从描述里截取"),
        ),
        execute = { ctx, args -> describeImage(ctx, args) },
    )

    private val searchTool = McpToolSpec(
        serverId = McpRegistry.SERVER_STICKERS,
        name = "search_stickers",
        displayName = "搜索表情",
        description = "按关键词搜索内置表情和你自己收藏的表情（中文/英文都行，如「晚安」「困」「想念」「雪」），返回最相关的若干条及其 ref、名字和描述。" +
            "想在回复里发表情时先用它搜索，再按结果里的 ref 写 [表情:<ref>] 标记。空查询返回空结果。",
        paramsHint = "query, limit?",
        parameters = schema(
            listOf("query"),
            "query" to prop("string", "搜索关键词，例如：晚安、困、想念、雪"),
            "limit" to prop("integer", "最多返回几条，默认 5，范围 1～20"),
        ),
        execute = { ctx, args -> searchStickers(ctx, args) },
    )

    private val viewImageTool = McpToolSpec(
        serverId = McpRegistry.SERVER_STICKERS,
        name = "view_chat_image",
        displayName = "查看聊天图片",
        description = "把聊天上下文里的某张图片、表情或视频首帧（用上下文里的引用编号，如 img1、img3、vid1）调出来直接看画面。" +
            "当轮对方刚发来的图片会自动附给你；想回头看更早的图片、或者确认某张图的内容时用它。图片会直接附在接下来的消息里。",
        paramsHint = "imageRef",
        parameters = schema(
            listOf("imageRef"),
            "imageRef" to prop("string", "聊天上下文里的引用编号，例如 img1、img2、vid1"),
        ),
        execute = { ctx, args -> viewChatImage(ctx, args) },
    )

    suspend fun viewChatImage(ctx: McpContext, args: Map<String, Any?>): String {
        val ref = args.str("imageRef")?.trim().orEmpty()
        if (ref.isEmpty()) return McpResult.error("缺少 imageRef")
        val refFile = ctx.refs[ref] ?: return McpResult.error(
            "找不到聊天里的图片引用：$ref" + availableImageRefs(ctx),
        )
        if (!refFile.file.isFile) return McpResult.error("引用「$ref」对应的图片文件已经不存在")
        val isVideo = refFile.kind == Message.KIND_VIDEO
        val data = if (isVideo) AiVision.firstFrame(refFile.file) else AiVision.encodeFile(refFile.file)
        if (data == null) return McpResult.error("引用「$ref」的图片没能加载出来")
        ctx.images += data
        return McpResult.ok(
            "ref" to ref,
            "name" to refFile.name,
            "kind" to if (isVideo) "video_first_frame" else "image",
            "attached" to true,
            "note" to "图片已经附在接下来的消息里，直接看即可",
        )
    }

    private fun availableImageRefs(ctx: McpContext): String {
        val refs = ctx.refs.values
            .filter { it.kind == Message.KIND_IMAGE || it.kind == Message.KIND_STICKER || it.kind == Message.KIND_VIDEO }
            .map { it.ref }
        return if (refs.isEmpty()) "；当前上下文里没有可查看的图片" else "；可用引用：${refs.joinToString("、")}"
    }

    suspend fun describeImage(ctx: McpContext, args: Map<String, Any?>): String {
        val ref = args.str("imageRef")?.trim().orEmpty()
        val description = args.str("description")?.trim().orEmpty()
        val nameArg = args.str("name")?.trim().orEmpty()
        if (ref.isEmpty()) return McpResult.error("缺少 imageRef")
        val refFile = ctx.refs[ref] ?: return McpResult.error("找不到聊天里的图片引用：$ref")
        if (description.isEmpty()) return McpResult.error("description 不能为空")
        val source = refFile.file
        if (!source.isFile) return McpResult.error("引用「$ref」对应的图片文件已经不存在")
        return try {
            val hash = McpHash.sha256(source)
            val existing = ctx.aiStore.stickerBySourceHash(hash)
            if (existing != null) {
                val nextName = nameArg.ifEmpty { existing.name.ifBlank { defaultName(description) } }
                val updated = ctx.aiStore.updateStickerMeta(existing.id, nextName, description.take(300))
                    ?: return McpResult.error("更新表情失败")
                McpResult.ok(
                    "ref" to "custom:${updated.id}",
                    "name" to updated.name,
                    "description" to updated.description,
                    "deduped" to true,
                )
            } else {
                val name = nameArg.ifEmpty { defaultName(description) }
                val saved = ctx.aiStore.addStickerCopy(
                    source = source,
                    name = name,
                    description = description.take(300),
                    sourceHash = hash,
                ) ?: return McpResult.error("保存表情失败")
                McpResult.ok(
                    "ref" to "custom:${saved.id}",
                    "name" to saved.name,
                    "description" to saved.description,
                )
            }
        } catch (e: Exception) {
            McpResult.error("收藏表情失败：${e.message ?: "未知错误"}")
        }
    }

    suspend fun searchStickers(ctx: McpContext, args: Map<String, Any?>): String {
        val query = args.str("query")?.trim().orEmpty()
        val limit = (args.long("limit") ?: 5L).toInt().coerceIn(1, 20)
        return try {
            val allDocs = docs(ctx.aiStore)
            val hits = StickerSearch.search(allDocs, query, limit)
            McpResult.ok(
                "results" to hits.map {
                    linkedMapOf(
                        "ref" to it.ref,
                        "name" to it.name,
                        "description" to it.description,
                        "score" to round4(it.score),
                    )
                },
            )
        } catch (e: Exception) {
            McpResult.error("搜索表情失败：${e.message ?: "未知错误"}")
        }
    }

    val server: McpServer = McpServer(
        id = McpRegistry.SERVER_STICKERS,
        name = "表情工作区",
        description = "让 AI 看懂并收藏聊天里的图片/表情，按引用翻看任意历史聊天图片或视频首帧，用 BM25 检索内置表情与自己的自定义表情，再在回复里发表情。",
        tools = listOf(describeTool, searchTool, viewImageTool),
    )
}
