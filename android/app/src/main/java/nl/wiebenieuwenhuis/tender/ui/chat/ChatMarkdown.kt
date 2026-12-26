package nl.wiebenieuwenhuis.tender.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Markdown from Frigate's chat model, as blocks: what Frigate's web chat draws with
 * react-markdown (GitHub flavour) — headings, lists, numbered lists, code blocks, tables,
 * quotes and rules. Text inside a block keeps inline Markdown (bold, italics, code, links).
 */
object ChatMarkdown {
    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        /** One list item; `marker` is "•" or "3.", `depth` its nesting. */
        data class ListItem(val depth: Int, val marker: String, val text: String) : Block
        data class Code(val text: String) : Block
        data class Table(val header: List<String>, val rows: List<List<String>>, val alignments: List<Align>) : Block
        data class Quote(val text: String) : Block
        data object Rule : Block
    }

    enum class Align { Start, Center, End }

    fun blocks(text: String): List<Block> {
        val lines = text.replace("\r\n", "\n").split("\n")
        val out = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        fun flush() {
            val joined = paragraph.joinToString("\n").trim()
            if (joined.isNotEmpty()) out.add(Block.Paragraph(joined))
            paragraph.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            // A fenced code block runs to its closing fence, or to the end while it streams.
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flush()
                val fence = trimmed.take(3)
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) { code.add(lines[i]); i++ }
                out.add(Block.Code(code.joinToString("\n")))
                i++
                continue
            }
            if (trimmed.isEmpty()) { flush(); i++; continue }
            heading(trimmed)?.let { flush(); out.add(it); i++; continue }
            if (isRule(trimmed)) { flush(); out.add(Block.Rule); i++; continue }
            // A table: a row of cells, then a row of dashes.
            val alignments = if ('|' in trimmed && i + 1 < lines.size) separator(lines[i + 1]) else null
            if (alignments != null) {
                flush()
                val header = cells(trimmed)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && '|' in lines[i]) { rows.add(cells(lines[i].trim())); i++ }
                val count = maxOf(header.size, alignments.size)
                fun <T> pad(r: List<T>, fill: T) = (r + List(count) { fill }).take(count)
                out.add(Block.Table(pad(header, ""), rows.map { pad(it, "") }, pad(alignments, Align.Start)))
                continue
            }
            if (trimmed.startsWith(">")) {
                flush()
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) { quote.add(lines[i].trim().drop(1).trim()); i++ }
                out.add(Block.Quote(quote.joinToString("\n")))
                continue
            }
            listItem(line)?.let { flush(); out.add(it); i++; continue }
            paragraph.add(line)
            i++
        }
        flush()
        return out
    }

    private fun heading(line: String): Block? {
        val hashes = line.takeWhile { it == '#' }.length
        if (hashes !in 1..6 || line.getOrNull(hashes) != ' ') return null
        return Block.Heading(hashes, line.drop(hashes).trim().trim('#', ' '))
    }

    private fun isRule(line: String): Boolean {
        val chars = line.filter { it != ' ' }
        return chars.length >= 3 && chars[0] in "-*_" && chars.all { it == chars[0] }
    }

    private fun listItem(line: String): Block? {
        val indent = line.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4 else 1 }
        val rest = line.trimStart(' ', '\t')
        val depth = minOf(indent / 2, 4)
        if (rest.length >= 2 && rest[0] in "-*+" && rest[1] == ' ') return Block.ListItem(depth, "•", rest.drop(2).trim())
        val digits = rest.takeWhile { it.isDigit() }
        if (digits.isNotEmpty() && digits.length <= 9) {
            val after = rest.drop(digits.length)
            if (after.length >= 2 && (after[0] == '.' || after[0] == ')') && after[1] == ' ') {
                return Block.ListItem(depth, "$digits.", after.drop(2).trim())
            }
        }
        return null
    }

    /** The row of dashes under a table's header, with each column's alignment. */
    private fun separator(line: String): List<Align>? {
        val parts = cells(line.trim())
        if ('-' !in line || parts.isEmpty()) return null
        return parts.map { p ->
            val t = p.replace(" ", "")
            val core = t.trim(':')
            if (core.isEmpty() || core.any { it != '-' }) return null
            when {
                t.startsWith(":") && t.endsWith(":") -> Align.Center
                t.endsWith(":") -> Align.End
                else -> Align.Start
            }
        }
    }

    private fun cells(row: String): List<String> {
        var s = row
        if (s.startsWith("|")) s = s.drop(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val out = mutableListOf<String>()
        val cell = StringBuilder()
        var escaped = false
        for (c in s) {
            when {
                escaped -> { cell.append(c); escaped = false }
                c == '\\' -> escaped = true
                c == '|' -> { out.add(cell.toString().trim()); cell.clear() }
                else -> cell.append(c)
            }
        }
        out.add(cell.toString().trim())
        return out
    }
}

/** An answer from the chat model, drawn block by block. */
@Composable
fun ChatMarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { ChatMarkdown.blocks(text) }
    val s = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyLarge
    Column(modifier) {
        blocks.forEachIndexed { i, block ->
            // Items of one list sit closer together than other blocks.
            val gap = when {
                i == 0 -> 0.dp
                block is ChatMarkdown.Block.ListItem && blocks[i - 1] is ChatMarkdown.Block.ListItem -> 3.dp
                else -> 8.dp
            }
            if (gap > 0.dp) Spacer(Modifier.height(gap))
            when (block) {
                is ChatMarkdown.Block.Heading -> Text(
                    chatMarkdown(block.text, s.primary), fontWeight = FontWeight.Bold,
                    style = when (block.level) { 1 -> MaterialTheme.typography.titleLarge; 2 -> MaterialTheme.typography.titleMedium; else -> body },
                    modifier = Modifier.padding(top = 2.dp),
                )
                is ChatMarkdown.Block.Paragraph -> Text(chatMarkdown(block.text, s.primary), style = body)
                is ChatMarkdown.Block.ListItem -> Row(Modifier.padding(start = (block.depth * 16).dp)) {
                    Text(block.marker, style = body, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 14.dp))
                    Text(chatMarkdown(block.text, s.primary), style = body, modifier = Modifier.padding(start = 6.dp))
                }
                is ChatMarkdown.Block.Code -> Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(s.surface).horizontalScroll(rememberScrollState()),
                ) {
                    Text(block.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, softWrap = false, modifier = Modifier.padding(10.dp))
                }
                is ChatMarkdown.Block.Table -> ChatTable(block)
                is ChatMarkdown.Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(s.onSurfaceVariant.copy(alpha = 0.5f)))
                    Text(chatMarkdown(block.text, s.primary), style = body, color = s.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp))
                }
                ChatMarkdown.Block.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(s.outlineVariant))
            }
        }
    }
}

/**
 * Cells in rows and columns: each column as wide as its widest cell, up to a limit after which
 * the text wraps; each row as tall as its tallest cell. Wider than the bubble, it scrolls sideways.
 */
@Composable
private fun ChatTable(table: ChatMarkdown.Block.Table) {
    val s = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val columns = table.header.size
    val divider = s.outlineVariant
    val cells = table.header.map { it to true } + table.rows.flatten().map { it to false }
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Layout(
            content = {
                cells.forEachIndexed { i, (text, header) ->
                    val align = table.alignments[i % columns]
                    Box(
                        Modifier.background(if (header) s.surface.copy(alpha = 0.6f) else Color.Transparent)
                            .drawBehind { drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx() / 2) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(
                            chatMarkdown(text, s.primary), style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (header) FontWeight.SemiBold else null,
                            textAlign = when (align) { ChatMarkdown.Align.Center -> TextAlign.Center; ChatMarkdown.Align.End -> TextAlign.End; else -> TextAlign.Start },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            modifier = Modifier.clip(shape).border(1.dp, s.outlineVariant, shape),
        ) { measurables, _ ->
            val cap = 240.dp.roundToPx()
            val widths = IntArray(columns)
            measurables.forEachIndexed { i, m -> widths[i % columns] = maxOf(widths[i % columns], minOf(m.maxIntrinsicWidth(Constraints.Infinity), cap)) }
            val rowCount = (measurables.size + columns - 1) / columns
            val heights = IntArray(rowCount)
            measurables.forEachIndexed { i, m -> heights[i / columns] = maxOf(heights[i / columns], m.minIntrinsicHeight(widths[i % columns])) }
            val placeables = measurables.mapIndexed { i, m -> m.measure(Constraints.fixed(widths[i % columns], heights[i / columns])) }
            layout(widths.sum(), heights.sum()) {
                var y = 0
                for (r in 0 until rowCount) {
                    var x = 0
                    for (c in 0 until columns) {
                        placeables.getOrNull(r * columns + c)?.place(x, y)
                        x += widths[c]
                    }
                    y += heights[r]
                }
            }
        }
    }
}
