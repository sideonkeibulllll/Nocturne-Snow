package com.nocturne.snow.data

/** AI 回复里解析出来的一段：普通文字或一个表情标记。 */
sealed class StickerPart {
    data class Text(val text: String) : StickerPart()
    data class Sticker(val ref: String) : StickerPart()
}

/**
 * 表情标记解析：`[表情:<ref>]`（也兼容 `[sticker:<ref>]` 与中文冒号）。
 * ref 支持 `builtin:<id>`、`custom:<id>` 与内置表情名字（如「晚安」）；无效 ref 交给调用方忽略。
 */
object StickerMarkers {
    private val MARKER = Regex("\\[(?:表情|sticker)\\s*[:：]\\s*([^\\]\\r\\n]+)]", RegexOption.IGNORE_CASE)

    /** 按出现顺序把原始文本拆成文字段与表情标记段；相邻文字段保留原文。 */
    fun extract(raw: String): List<StickerPart> {
        if (raw.isEmpty()) return emptyList()
        val parts = ArrayList<StickerPart>()
        var cursor = 0
        for (match in MARKER.findAll(raw)) {
            if (match.range.first > cursor) {
                parts += StickerPart.Text(raw.substring(cursor, match.range.first))
            }
            val ref = match.groupValues[1].trim()
            if (ref.isNotEmpty()) parts += StickerPart.Sticker(ref)
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) parts += StickerPart.Text(raw.substring(cursor))
        return parts
    }

    /** 把 ref 解析成内置表情：`builtin:<id>` 或内置名字（如「晚安」）。 */
    fun resolveBuiltin(ref: String): BuiltinSticker? {
        val clean = ref.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith(Content.STICKER_BUILTIN_PREFIX, ignoreCase = true)) {
            val id = clean.substring(Content.STICKER_BUILTIN_PREFIX.length).trim()
            return builtinSticker(id)
        }
        return builtinStickerByName(clean)
    }

    /** 把 ref 解析成自定义表情 id：`custom:<id>`；不是自定义表情返回 null。 */
    fun customId(ref: String): Long? {
        val clean = ref.trim()
        if (!clean.startsWith("custom:", ignoreCase = true)) return null
        val raw = clean.substring("custom:".length).trim()
        return raw.toLongOrNull()?.takeIf { it > 0L }
    }
}
