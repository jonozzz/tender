import SwiftUI

/// Markdown from Frigate's chat model, as blocks: what Frigate's web chat draws with
/// react-markdown (GitHub flavour) — headings, lists, numbered lists, code blocks, tables,
/// quotes and rules. Text inside a block keeps inline Markdown (bold, italics, code, links).
enum ChatMarkdown {
    enum Block: Equatable {
        case heading(level: Int, text: String)
        case paragraph(String)
        /// One list item; `marker` is "•" or "3.", `depth` its nesting.
        case listItem(depth: Int, marker: String, text: String)
        case code(String)
        case table(header: [String], rows: [[String]], alignments: [Alignment])
        case quote(String)
        case rule
    }

    enum Alignment: Equatable { case leading, center, trailing }

    static func blocks(_ text: String) -> [Block] {
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n")
        var out: [Block] = []
        var paragraph: [String] = []
        func flush() {
            let joined = paragraph.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !joined.isEmpty { out.append(.paragraph(joined)) }
            paragraph = []
        }
        var i = 0
        while i < lines.count {
            let line = lines[i]
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            // A fenced code block runs to its closing fence, or to the end while it streams.
            if trimmed.hasPrefix("```") || trimmed.hasPrefix("~~~") {
                flush()
                let fence = String(trimmed.prefix(3))
                var code: [String] = []
                i += 1
                while i < lines.count, !lines[i].trimmingCharacters(in: .whitespaces).hasPrefix(fence) {
                    code.append(lines[i]); i += 1
                }
                out.append(.code(code.joined(separator: "\n")))
                i += 1
                continue
            }
            if trimmed.isEmpty { flush(); i += 1; continue }
            if let heading = heading(trimmed) { flush(); out.append(heading); i += 1; continue }
            if isRule(trimmed) { flush(); out.append(.rule); i += 1; continue }
            // A table: a row of cells, then a row of dashes.
            if trimmed.contains("|"), i + 1 < lines.count, let alignments = separator(lines[i + 1]) {
                flush()
                let header = cells(trimmed)
                var rows: [[String]] = []
                i += 2
                while i < lines.count {
                    let row = lines[i].trimmingCharacters(in: .whitespaces)
                    guard row.contains("|") else { break }
                    rows.append(cells(row)); i += 1
                }
                let count = max(header.count, alignments.count)
                func pad(_ r: [String]) -> [String] { Array((r + Array(repeating: "", count: count)).prefix(count)) }
                out.append(.table(header: pad(header), rows: rows.map(pad),
                                  alignments: Array((alignments + Array(repeating: .leading, count: count)).prefix(count))))
                continue
            }
            if trimmed.hasPrefix(">") {
                flush()
                var quote: [String] = []
                while i < lines.count, lines[i].trimmingCharacters(in: .whitespaces).hasPrefix(">") {
                    quote.append(String(lines[i].trimmingCharacters(in: .whitespaces).dropFirst()).trimmingCharacters(in: .whitespaces))
                    i += 1
                }
                out.append(.quote(quote.joined(separator: "\n")))
                continue
            }
            if let item = listItem(line) { flush(); out.append(item); i += 1; continue }
            paragraph.append(line)
            i += 1
        }
        flush()
        return out
    }

    private static func heading(_ line: String) -> Block? {
        let hashes = line.prefix(while: { $0 == "#" }).count
        guard (1...6).contains(hashes), line.dropFirst(hashes).first == " " else { return nil }
        let text = line.dropFirst(hashes).trimmingCharacters(in: .whitespaces)
        return .heading(level: hashes, text: text.trimmingCharacters(in: CharacterSet(charactersIn: "# ")))
    }

    private static func isRule(_ line: String) -> Bool {
        let chars = line.filter { $0 != " " }
        guard chars.count >= 3, let first = chars.first, "-*_".contains(first) else { return false }
        return chars.allSatisfy { $0 == first }
    }

    private static func listItem(_ line: String) -> Block? {
        let indent = line.prefix(while: { $0 == " " || $0 == "\t" }).reduce(0) { $0 + ($1 == "\t" ? 4 : 1) }
        let rest = line.drop(while: { $0 == " " || $0 == "\t" })
        let depth = min(indent / 2, 4)
        if let first = rest.first, "-*+".contains(first), rest.dropFirst().first == " " {
            return .listItem(depth: depth, marker: "•", text: rest.dropFirst(2).trimmingCharacters(in: .whitespaces))
        }
        let digits = rest.prefix(while: \.isNumber)
        if !digits.isEmpty, digits.count <= 9 {
            let after = rest.dropFirst(digits.count)
            if let dot = after.first, dot == "." || dot == ")", after.dropFirst().first == " " {
                return .listItem(depth: depth, marker: "\(digits).", text: after.dropFirst(2).trimmingCharacters(in: .whitespaces))
            }
        }
        return nil
    }

    /// The row of dashes under a table's header, with each column's alignment.
    private static func separator(_ line: String) -> [Alignment]? {
        let parts = cells(line.trimmingCharacters(in: .whitespaces))
        guard line.contains("-"), !parts.isEmpty else { return nil }
        var out: [Alignment] = []
        for p in parts {
            let t = p.replacingOccurrences(of: " ", with: "")
            let core = t.trimmingCharacters(in: CharacterSet(charactersIn: ":"))
            guard !core.isEmpty, core.allSatisfy({ $0 == "-" }) else { return nil }
            out.append(t.hasPrefix(":") && t.hasSuffix(":") ? .center : t.hasSuffix(":") ? .trailing : .leading)
        }
        return out
    }

    private static func cells(_ row: String) -> [String] {
        var s = Substring(row)
        if s.hasPrefix("|") { s = s.dropFirst() }
        if s.hasSuffix("|") && !s.hasSuffix("\\|") { s = s.dropLast() }
        var out: [String] = []
        var cell = ""
        var escaped = false
        for c in s {
            if escaped { cell.append(c); escaped = false; continue }
            if c == "\\" { escaped = true; continue }
            if c == "|" { out.append(cell.trimmingCharacters(in: .whitespaces)); cell = ""; continue }
            cell.append(c)
        }
        out.append(cell.trimmingCharacters(in: .whitespaces))
        return out
    }

    /// Bold, italics, code and links within a block.
    static func inline(_ text: String) -> AttributedString {
        (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)))
            ?? AttributedString(text)
    }
}

/// An answer from the chat model, drawn block by block.
struct ChatMarkdownView: View {
    let text: String
    var color: Color = Theme.text

    var body: some View {
        let blocks = ChatMarkdown.blocks(text)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { i, block in
                view(block).padding(.top, gap(i, in: blocks))
            }
        }
        .textSelection(.enabled)
    }

    /// Items of one list sit closer together than other blocks.
    private func gap(_ i: Int, in blocks: [ChatMarkdown.Block]) -> CGFloat {
        guard i > 0 else { return 0 }
        if case .listItem = blocks[i], case .listItem = blocks[i - 1] { return 3 }
        return 8
    }

    @ViewBuilder
    private func view(_ block: ChatMarkdown.Block) -> some View {
        switch block {
        case .heading(let level, let text):
            Text(ChatMarkdown.inline(text))
                .font(.system(size: level == 1 ? 18 : level == 2 ? 16.5 : 15, weight: .bold))
                .foregroundStyle(color)
                .padding(.top, 2)
        case .paragraph(let text):
            Text(ChatMarkdown.inline(text)).font(.system(size: 15)).foregroundStyle(color)
        case .listItem(let depth, let marker, let text):
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(marker).font(.system(size: 15).monospacedDigit()).foregroundStyle(color)
                    .frame(minWidth: 12, alignment: .trailing)
                Text(ChatMarkdown.inline(text)).font(.system(size: 15)).foregroundStyle(color)
            }
            .padding(.leading, CGFloat(depth) * 16)
        case .code(let code):
            ScrollView(.horizontal, showsIndicators: false) {
                Text(code).font(.system(size: 13, design: .monospaced)).foregroundStyle(color)
                    .padding(10)
            }
            .background(Theme.background, in: RoundedRectangle(cornerRadius: 8))
        case .table(let header, let rows, let alignments):
            ScrollView(.horizontal, showsIndicators: false) {
                ChatTableLayout(columns: header.count) {
                    ForEach(Array(header.enumerated()), id: \.offset) { c, cell in
                        tableCell(cell, alignment: alignments[c], bold: true)
                    }
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                        ForEach(Array(row.enumerated()), id: \.offset) { c, cell in
                            tableCell(cell, alignment: alignments[c], bold: false)
                        }
                    }
                }
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(Theme.cardBorder, lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }
        case .quote(let text):
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 1.5).fill(Theme.textSecondary.opacity(0.5)).frame(width: 3)
                Text(ChatMarkdown.inline(text)).font(.system(size: 15)).foregroundStyle(Theme.textSecondary)
            }
            .fixedSize(horizontal: false, vertical: true)
        case .rule:
            Rectangle().fill(Theme.cardBorder).frame(height: 1).padding(.vertical, 4)
        }
    }

    private func tableCell(_ text: String, alignment: ChatMarkdown.Alignment, bold: Bool) -> some View {
        let frameAlignment = SwiftUI.Alignment(horizontal: alignment == .center ? .center : alignment == .trailing ? .trailing : .leading,
                                               vertical: .top)
        return Text(ChatMarkdown.inline(text))
            .font(.system(size: 14, weight: bold ? .semibold : .regular))
            .foregroundStyle(color)
            .multilineTextAlignment(alignment == .center ? .center : alignment == .trailing ? .trailing : .leading)
            .padding(.horizontal, 10).padding(.vertical, 7)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: frameAlignment)
            .background(bold ? Theme.background.opacity(0.6) : .clear)
            .overlay(alignment: .bottom) { Rectangle().fill(Theme.cardBorder).frame(height: 0.5) }
    }
}

/// Cells in rows and columns: each column as wide as its widest cell, up to a limit after
/// which the text wraps; each row as tall as its tallest cell.
struct ChatTableLayout: Layout {
    let columns: Int
    var maxColumnWidth: CGFloat = 240

    private func measure(_ subviews: Subviews) -> (widths: [CGFloat], heights: [CGFloat]) {
        guard columns > 0 else { return ([], []) }
        var widths = Array(repeating: CGFloat(0), count: columns)
        for (i, v) in subviews.enumerated() {
            let ideal = v.sizeThatFits(.unspecified).width
            widths[i % columns] = max(widths[i % columns], min(ideal, maxColumnWidth))
        }
        let rows = (subviews.count + columns - 1) / columns
        var heights = Array(repeating: CGFloat(0), count: rows)
        for (i, v) in subviews.enumerated() {
            let h = v.sizeThatFits(ProposedViewSize(width: widths[i % columns], height: nil)).height
            heights[i / columns] = max(heights[i / columns], h)
        }
        return (widths, heights)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let m = measure(subviews)
        return CGSize(width: m.widths.reduce(0, +), height: m.heights.reduce(0, +))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let m = measure(subviews)
        var y = bounds.minY
        for r in m.heights.indices {
            var x = bounds.minX
            for c in 0..<columns {
                let i = r * columns + c
                guard i < subviews.count else { break }
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(width: m.widths[c], height: m.heights[r]))
                x += m.widths[c]
            }
            y += m.heights[r]
        }
    }
}
