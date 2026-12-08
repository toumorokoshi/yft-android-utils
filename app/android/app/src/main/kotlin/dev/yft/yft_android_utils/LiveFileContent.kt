package dev.yft.yft_android_utils

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan

/** Display mode for the live file editor widget and quick-edit overlay. */
enum class LiveFileViewMode(val key: String) {
    PREVIEW("preview"),
    RAW("raw");

    fun toggled(): LiveFileViewMode = if (this == PREVIEW) RAW else PREVIEW

    companion object {
        fun fromKey(key: String?): LiveFileViewMode =
            if (key == RAW.key) RAW else PREVIEW
    }
}

/** Parsed markdown checklist line (`- [ ] task` or `* [x] task`). */
data class ChecklistLine(
    val prefix: String,
    val checked: Boolean,
    val body: String,
)

/** Pure markdown/checklist/line helpers for the live file widget. */
object LiveFileContent {
    const val DEFAULT_FONT_SIZE_SP = 11f
    const val MIN_FONT_SIZE_SP = 8f
    const val MAX_FONT_SIZE_SP = 22f
    const val MAX_WIDGET_LINES = 500

    private val CHECKLIST_REGEX = Regex("""^(\s*[-*]\s+)\[([ xX])\](?:\s(.*))?$""")
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")
    private val BULLET_REGEX = Regex("""^(\s*)[-*]\s+(.*)$""")
    private val LINK_REGEX = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val BOLD_REGEX = Regex("""\*\*(.+?)\*\*""")
    private val CODE_REGEX = Regex("""`([^`]+)`""")
    private val ITALIC_REGEX = Regex("""(?<!\*)\*([^*]+)\*(?!\*)""")

    fun clampFontSize(sizeSp: Float): Float =
        sizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    fun parseChecklistLine(line: String): ChecklistLine? {
        val match = CHECKLIST_REGEX.matchEntire(line) ?: return null
        val prefix = match.groupValues[1]
        val marker = match.groupValues[2]
        val body = match.groupValues[3]
        return ChecklistLine(
            prefix = prefix,
            checked = marker == "x" || marker == "X",
            body = body,
        )
    }

    /**
     * Toggles `- [ ]` <-> `- [x]` on [lineIndex] of [text], preserving line endings.
     * Returns [text] unchanged if [lineIndex] is out of bounds or not a checklist line.
     */
    fun toggleChecklistLine(text: String, lineIndex: Int): String {
        val lineEnding = if (text.contains("\r\n")) "\r\n" else "\n"
        val rawLines = text.split("\n").toMutableList()
        if (lineIndex < 0 || lineIndex >= rawLines.size) return text
        val hasCr = rawLines[lineIndex].endsWith("\r")
        val cleanLine = if (hasCr) rawLines[lineIndex].dropLast(1) else rawLines[lineIndex]
        val parsed = parseChecklistLine(cleanLine) ?: return text
        val nextMark = if (parsed.checked) " " else "x"
        val updated = "${parsed.prefix}[$nextMark]${if (parsed.body.isEmpty()) "" else " ${parsed.body}"}"
        rawLines[lineIndex] = if (hasCr) "$updated\r" else updated
        // Rejoin with \n since we preserved any \r on each line.
        return if (rawLines.size == 1 && !text.contains('\n')) {
            rawLines[0]
        } else {
            rawLines.joinToString("\n").let { joined ->
                if (lineEnding == "\r\n" && !joined.contains("\r\n") && text.isEmpty()) "" else joined
            }
        }
    }

    /**
     * Inserts [newItem] (trimmed) at the top of [existingText], below any leading headers (and
     * blank lines immediately following them), prefixed with `- [ ] ` when [asChecklist] is true.
     * Preserves trailing newlines and line ending style (`\r\n` vs `\n`), and returns
     * [existingText] unchanged if [newItem] is blank.
     */
    fun insertLine(existingText: String, newItem: String, asChecklist: Boolean): String {
        val trimmed = newItem.trim()
        if (trimmed.isEmpty()) return existingText
        val line = if (asChecklist) "- [ ] $trimmed" else trimmed
        if (existingText.isEmpty()) return line

        val lineEnding = if (existingText.contains("\r\n")) "\r\n" else "\n"
        val hadTrailingNewline = existingText.endsWith("\n")
        val content =
            when {
                existingText.endsWith("\r\n") -> existingText.dropLast(2)
                existingText.endsWith("\n") -> existingText.dropLast(1)
                else -> existingText
            }
        val lines = content.split("\n").map { it.removeSuffix("\r") }.toMutableList()

        // Skip leading blank lines and ATX headings (plus blank lines immediately after each
        // heading), but if there are no leading headings at all, insert at index 0.
        var insertIndex = 0
        var i = 0
        while (i < lines.size) {
            val current = lines[i]
            if (current.isBlank()) {
                i++
                continue
            }
            if (HEADING_REGEX.matches(current)) {
                i++
                while (i < lines.size && lines[i].isBlank()) {
                    i++
                }
                insertIndex = i
                continue
            }
            break
        }

        lines.add(insertIndex, line)
        val joined = lines.joinToString(lineEnding)
        return if (hadTrailingNewline) "$joined$lineEnding" else joined
    }

    /** Splits [text] into display lines, capped at [maxLines]. */
    fun splitLines(text: String, maxLines: Int = MAX_WIDGET_LINES): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split("\n").map { it.removeSuffix("\r") }
        return if (lines.size > maxLines) lines.take(maxLines) else lines
    }

    /** Formats a single markdown line for `PREVIEW` mode. */
    fun formatPreviewLine(line: String): CharSequence {
        val checklist = parseChecklistLine(line)
        if (checklist != null) {
            val formatted = formatInline(checklist.body)
            if (checklist.checked && formatted.isNotEmpty()) {
                formatted.setSpan(
                    StrikethroughSpan(),
                    0,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            return formatted
        }

        val heading = HEADING_REGEX.matchEntire(line)
        if (heading != null) {
            val level = heading.groupValues[1].length
            val formatted = formatInline(heading.groupValues[2])
            val scale =
                when (level) {
                    1 -> 1.25f
                    2 -> 1.15f
                    3 -> 1.08f
                    else -> 1.02f
                }
            formatted.setSpan(
                StyleSpan(Typeface.BOLD),
                0,
                formatted.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            formatted.setSpan(
                RelativeSizeSpan(scale),
                0,
                formatted.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            return formatted
        }

        val bullet = BULLET_REGEX.matchEntire(line)
        if (bullet != null) {
            val indent = bullet.groupValues[1]
            val formatted = formatInline(bullet.groupValues[2])
            formatted.insert(0, "$indent• ")
            return formatted
        }

        return formatInline(line)
    }

    /** Formats inline markdown (`**bold**`, `*italic*`, `` `code` ``, `[label](url)`). */
    fun formatInline(text: String): SpannableStringBuilder {
        val builder = SpannableStringBuilder(text)
        applyPattern(builder, LINK_REGEX, group = 1) { start, end ->
            builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        applyPattern(builder, BOLD_REGEX, group = 1) { start, end ->
            builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        applyPattern(builder, CODE_REGEX, group = 1) { start, end ->
            builder.setSpan(
                TypefaceSpan("monospace"),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        applyPattern(builder, ITALIC_REGEX, group = 1) { start, end ->
            builder.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }

    private fun applyPattern(
        builder: SpannableStringBuilder,
        regex: Regex,
        group: Int,
        style: (start: Int, end: Int) -> Unit,
    ) {
        while (true) {
            val match = regex.find(builder) ?: break
            val inner = match.groups[group]?.value ?: break
            val start = match.range.first
            val end = match.range.last + 1
            builder.replace(start, end, inner)
            style(start, start + inner.length)
        }
    }
}
