package dev.yft.yft_android_utils

/** Row types rendered in the to-do list home screen widget. */
enum class TodoRowKind {
    TODO_ITEM,
    NOTES_DIVIDER,
    NOTE_LINE,
}

/** A single row in the to-do list widget, mapped back to its original [lineIndex] in the file. */
data class TodoDisplayRow(
    val kind: TodoRowKind,
    val rawLine: String,
    val checked: Boolean = false,
    val lineIndex: Int = -1,
)

/** Pure markdown parsing and note-appending helpers for the to-do list widget. */
object TodoListContent {
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")

    /**
     * Builds display rows for the to-do list widget from [text].
     *
     * Checklist lines (`- [ ]` / `- [x]`) appear first in file order; checked items are omitted
     * unless [showChecked] is true. Non-checklist lines after any leading document headings appear
     * underneath as general notes. Total rows are capped at [maxRows].
     */
    fun buildDisplayRows(
        text: String,
        showChecked: Boolean,
        maxRows: Int = LiveFileContent.MAX_WIDGET_LINES,
    ): List<TodoDisplayRow> {
        if (text.isEmpty() || maxRows <= 0) return emptyList()
        val lines = text.split("\n").map { it.removeSuffix("\r") }

        // Skip leading blank lines and leading ATX headings (e.g. `# Todos`), matching
        // `LiveFileContent.insertLine` which inserts new items right below them.
        var bodyStart = 0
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
                bodyStart = i
                continue
            }
            break
        }

        val todoRows = mutableListOf<TodoDisplayRow>()
        val noteRows = mutableListOf<TodoDisplayRow>()

        for (index in bodyStart until lines.size) {
            val line = lines[index]
            val checklist = LiveFileContent.parseChecklistLine(line)
            if (checklist != null) {
                if (!checklist.checked || showChecked) {
                    todoRows.add(
                        TodoDisplayRow(
                            kind = TodoRowKind.TODO_ITEM,
                            rawLine = line,
                            checked = checklist.checked,
                            lineIndex = index,
                        ),
                    )
                }
            } else if (line.isNotBlank()) {
                noteRows.add(
                    TodoDisplayRow(
                        kind = TodoRowKind.NOTE_LINE,
                        rawLine = line,
                        lineIndex = index,
                    ),
                )
            }
        }

        val result = ArrayList<TodoDisplayRow>(todoRows.size + noteRows.size + 1)
        result.addAll(todoRows)
        if (todoRows.isNotEmpty() && noteRows.isNotEmpty()) {
            result.add(TodoDisplayRow(kind = TodoRowKind.NOTES_DIVIDER, rawLine = ""))
        }
        result.addAll(noteRows)
        return if (result.size > maxRows) result.take(maxRows) else result
    }

    /**
     * Appends [note] (trimmed) to the end of [existingText] so general notes stay underneath
     * to-do list items. Adds a blank separator line if the preceding non-blank line is a
     * checklist item or heading. Preserves line endings and trailing newline style.
     */
    fun appendNote(existingText: String, note: String): String {
        val trimmed = note.trim()
        if (trimmed.isEmpty()) return existingText
        val lineEnding = if (existingText.contains("\r\n")) "\r\n" else "\n"
        val normalizedNote = trimmed.replace("\r\n", "\n").replace("\n", lineEnding)
        if (existingText.isEmpty()) return normalizedNote

        val hadTrailingNewline = existingText.endsWith("\n")
        val content =
            when {
                existingText.endsWith("\r\n") -> existingText.dropLast(2)
                existingText.endsWith("\n") -> existingText.dropLast(1)
                else -> existingText
            }
        val lines = content.split("\n").map { it.removeSuffix("\r") }.toMutableList()

        val lastNonBlank = lines.lastOrNull { it.isNotBlank() }
        val needsBlankSeparator =
            lastNonBlank != null &&
                lines.last().isNotBlank() &&
                (LiveFileContent.parseChecklistLine(lastNonBlank) != null ||
                    HEADING_REGEX.matches(lastNonBlank))

        if (needsBlankSeparator) {
            lines.add("")
        }
        lines.add(normalizedNote)

        val joined = lines.joinToString(lineEnding)
        return if (hadTrailingNewline) "$joined$lineEnding" else joined
    }
}
