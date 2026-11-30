package colmi.recorder

/**
 * The repository's LICENSE and THIRD_PARTY_NOTICES.md (copied into res/raw) as text for a phone screen: the
 * hard-wrapped lines joined into paragraphs, list items kept on their own lines, table rows read as items. Pure.
 * Ported from Triple Recorder (same author).
 */
object Notices {
    private val LIST_ITEM = Regex("^\\s*([a-z]\\.|\\d+\\.|[-*•])\\s+.*")
    private val TABLE_RULE = Regex(":?-{2,}:?")

    private fun inline(s: String) = s.replace("**", "").replace("`", "")

    /** Plain text: paragraphs joined, list items on their own lines (indented), blank lines kept between blocks. */
    fun unwrap(text: String): String {
        val out = ArrayList<String>()
        for (block in text.replace("\r\n", "\n").split(Regex("\n\\s*\n"))) {
            val lines = ArrayList<String>()
            for (raw in block.split('\n')) {
                if (raw.isBlank()) continue
                val t = raw.trim()
                val indentedItem = raw.startsWith(" ") && LIST_ITEM.matches(raw)
                if (lines.isEmpty() || indentedItem) lines.add(if (indentedItem) "  $t" else t)
                else lines[lines.size - 1] = lines.last() + " " + t
            }
            if (lines.isNotEmpty()) out.add(lines.joinToString("\n"))
        }
        return out.joinToString("\n\n")
    }

    /** A Markdown notices file as plain text: headings as lines, each table row as "• first cell" with the other cells under it. */
    fun plain(md: String): String {
        val text = md.replace("\r\n", "\n")
        val out = StringBuilder()
        var header: List<String>? = null
        val para = StringBuilder()
        fun flush() { if (para.isNotEmpty()) { out.append(para).append("\n\n"); para.setLength(0) } }
        for (raw in text.split('\n')) {
            val t = raw.trim()
            when {
                t.startsWith("|") -> {
                    flush()
                    val cells = t.trim('|').split('|').map { inline(it.trim()) }
                    if (cells.all { TABLE_RULE.matches(it) }) continue
                    val h = header
                    if (h == null) { header = cells; continue }
                    out.append("• ").append(cells.getOrElse(0) { "" }).append('\n')
                    for (i in 1 until cells.size) out.append("   ").append(h.getOrElse(i) { "" }).append(": ").append(cells[i]).append('\n')
                    out.append('\n')
                }
                t.isEmpty() -> { header = null; flush() }
                t.startsWith("#") -> { header = null; flush(); out.append(inline(t.trimStart('#').trim())).append("\n\n") }
                else -> { header = null; if (para.isNotEmpty()) para.append(' '); para.append(inline(t)) }
            }
        }
        flush()
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
