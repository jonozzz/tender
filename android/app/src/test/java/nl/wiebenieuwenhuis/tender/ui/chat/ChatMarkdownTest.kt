package nl.wiebenieuwenhuis.tender.ui.chat

import nl.wiebenieuwenhuis.tender.ui.chat.ChatMarkdown.Align
import nl.wiebenieuwenhuis.tender.ui.chat.ChatMarkdown.Block
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMarkdownTest {
    @Test fun headingsParagraphsAndLists() {
        val blocks = ChatMarkdown.blocks(
            """
            ## 19 december
            I found **25** objects.
            Some more text.

            - first
              - nested
            1. one
            12) twelve
            """.trimIndent()
        )
        assertEquals(
            listOf(
                Block.Heading(2, "19 december"),
                Block.Paragraph("I found **25** objects.\nSome more text."),
                Block.ListItem(0, "•", "first"),
                Block.ListItem(1, "•", "nested"),
                Block.ListItem(0, "1.", "one"),
                Block.ListItem(0, "12.", "twelve"),
            ),
            blocks,
        )
    }

    @Test fun tableWithAlignment() {
        val blocks = ChatMarkdown.blocks(
            """
            | Time | Camera | Score |
            |:-----|:------:|------:|
            | 08:47 | Carport | 86% |
            | 08:46 | Carport \| Poort |
            After the table.
            """.trimIndent()
        )
        assertEquals(
            listOf(
                Block.Table(
                    listOf("Time", "Camera", "Score"),
                    listOf(listOf("08:47", "Carport", "86%"), listOf("08:46", "Carport | Poort", "")),
                    listOf(Align.Start, Align.Center, Align.End),
                ),
                Block.Paragraph("After the table."),
            ),
            blocks,
        )
    }

    @Test fun codeQuoteAndRule() {
        val blocks = ChatMarkdown.blocks("```yaml\nsemantic_search:\n  enabled: true\n```\n> quoted\n> more\n\n---\n```\nstill streaming")
        assertEquals(
            listOf(
                Block.Code("semantic_search:\n  enabled: true"),
                Block.Quote("quoted\nmore"),
                Block.Rule,
                Block.Code("still streaming"),
            ),
            blocks,
        )
    }

    @Test fun pipesWithoutSeparatorStayText() {
        assertEquals(listOf(Block.Paragraph("a | b\nc | d")), ChatMarkdown.blocks("a | b\nc | d"))
    }
}
