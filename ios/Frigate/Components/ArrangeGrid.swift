import SwiftUI

/// Live's arrange mode for the cameras of one server: drag a tile to move it, drag its corner to
/// change its size, as in the edit mode of Frigate's dashboard. The tiles keep to the grid and
/// close up (no free places), so an arrangement holds with any number of columns. Kept per camera
/// group on this device; Frigate's own order stays as it is.
struct ArrangeGrid: View {
    @Environment(AppModel.self) private var model
    let conn: ServerConnection
    let cams: [CameraConfig]
    let group: String?
    let columns: Int
    let spacing: CGFloat

    private static let rowSpacing: CGFloat = 12
    /// The line with the camera's name under the picture.
    private static let caption: CGFloat = 23

    @State private var width: CGFloat = 0
    /// The order while a tile is being dragged; saved when it is let go. Without it the saved order
    /// is read from the model here, not taken from `cams`, which arrives an update later.
    @State private var draft: [String]?
    @State private var moving: Moving?
    @State private var sizing: Sizing?

    private struct Moving {
        let camera: String
        /// From the finger to the middle of the tile.
        let grip: CGSize
        var center: CGPoint
    }

    private struct Sizing {
        let camera: String
        /// The tile's top left and the finger's distance to its bottom right, when it was taken.
        let origin: CGPoint
        let grip: CGSize
    }

    private var list: [CameraConfig] {
        guard let draft else { return model.arranged(cams, server: conn.server.id, group: group) }
        return TileGridPlacement.arranged(cams, by: draft, name: \.name)
    }

    /// Sizes need more than one column.
    private var canSize: Bool { columns > 1 }

    private func span(_ cam: CameraConfig) -> TileSpan {
        guard canSize else { return TileSpan() }
        return model.tileSpan(cam, server: conn.server.id, group: group)
    }

    private var cell: CGFloat { max(0, (width - spacing * CGFloat(columns - 1)) / CGFloat(columns)) }
    private var row: CGFloat { cell * 9 / 16 + Self.caption }

    private func frame(_ c: TileCell) -> CGRect {
        CGRect(x: CGFloat(c.column) * (cell + spacing), y: CGFloat(c.row) * (row + Self.rowSpacing),
               width: CGFloat(c.span.columns) * cell + CGFloat(c.span.columns - 1) * spacing,
               height: CGFloat(c.span.rows) * row + CGFloat(c.span.rows - 1) * Self.rowSpacing)
    }

    var body: some View {
        grid
            .sensoryFeedback(.impact(weight: .medium), trigger: moving?.camera) { (_: String?, new: String?) in new != nil }
            .sensoryFeedback(.selection, trigger: draft) { (old: [String]?, new: [String]?) in old != nil && new != nil }
            .sensoryFeedback(.selection, trigger: sizingSpan) { (old: TileSpan?, new: TileSpan?) in old != nil && new != nil }
    }

    private var grid: some View {
        let list: [CameraConfig] = self.list
        let cells: [TileCell] = TileGridPlacement.place(list.map { span($0) }, columns: columns)
        let frames: [CGRect] = cells.map { frame($0) }
        let height: CGFloat = frames.map(\.maxY).max() ?? 0
        return ZStack(alignment: .topLeading) {
            Color.clear.frame(maxWidth: .infinity).frame(height: height)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            if width > 0 {
                if let i = list.firstIndex(where: { $0.name == moving?.camera }) { landing(frames[i]) }
                ForEach(list, id: \.name) { cam in
                    tile(cam, frames[list.firstIndex { $0.name == cam.name } ?? 0], in: list)
                }
                touches(frames, list).frame(width: width, height: height).zIndex(2)
            }
        }
    }

    private func touches(_ frames: [CGRect], _ list: [CameraConfig]) -> ArrangeTouches {
        ArrangeTouches(frames: frames, corner: canSize ? 44 : 0, pictureInset: Self.caption,
                       onMove: { drag($0, frames: frames, list: list) },
                       onSize: { resize($0, frames: frames, list: list) })
    }

    /// The span of the tile whose corner is held.
    private var sizingSpan: TileSpan? {
        guard let sizing, let cam = cams.first(where: { $0.name == sizing.camera }) else { return nil }
        return span(cam)
    }

    /// Where the dragged tile lands.
    private func landing(_ frame: CGRect) -> some View {
        RoundedRectangle(cornerRadius: 12)
            .strokeBorder(Theme.accent, style: StrokeStyle(lineWidth: 2, dash: [6, 5]))
            .background(Theme.accent.opacity(0.13), in: RoundedRectangle(cornerRadius: 12))
            .frame(width: frame.width, height: frame.height - Self.caption)
            .offset(x: frame.minX, y: frame.minY)
    }

    private func tile(_ cam: CameraConfig, _ frame: CGRect, in list: [CameraConfig]) -> some View {
        let held = moving?.camera == cam.name
        var at = frame.origin
        if held, let center = moving?.center { at = CGPoint(x: center.x - frame.width / 2, y: center.y - frame.height / 2) }
        let size: TileSize? = canSize ? TileSize(span(cam)) : nil
        return ArrangeTile(conn: conn, camera: cam, size: size, held: held, sizing: sizing?.camera == cam.name, caption: Self.caption)
            .frame(width: frame.width, height: frame.height)
            .contentShape(.accessibility, Rectangle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(cam.displayName)
            .accessibilityValue(size?.title ?? "")
            .accessibilityActions { accessibilityActions(cam, in: list) }
            .scaleEffect(held ? 1.04 : 1)
            .offset(x: at.x, y: at.y)
            // Under the finger at once; only the other tiles slide.
            .transaction { if held { $0.animation = nil } }
            .zIndex(held ? 1 : 0)
    }

    private func drag(_ touch: ArrangeTouches.Touch, frames: [CGRect], list: [CameraConfig]) {
        switch touch {
        case .began(let i, let p):
            guard list.indices.contains(i) else { return }
            draft = list.map(\.name)
            moving = Moving(camera: list[i].name, grip: CGSize(width: frames[i].midX - p.x, height: frames[i].midY - p.y),
                            center: CGPoint(x: frames[i].midX, y: frames[i].midY))
        case .moved(let p):
            guard var m = moving, let from = list.firstIndex(where: { $0.name == m.camera }) else { return }
            m.center = CGPoint(x: p.x + m.grip.width, y: p.y + m.grip.height)
            moving = m
            let to = TileGridPlacement.index(for: from, near: m.center, spans: list.map(span), columns: columns) {
                let f = frame($0)
                return CGPoint(x: f.midX, y: f.midY)
            }
            if to != from {
                var names = list.map(\.name)
                names.insert(names.remove(at: from), at: to)
                withAnimation(.easeOut(duration: 0.2)) { draft = names }
            }
        case .ended:
            // In one go, so the tiles do not pass through their old places.
            withAnimation(.easeOut(duration: 0.2)) {
                if let draft, draft != cams.map(\.name) { model.setTileOrder(draft, server: conn.server.id, group: group) }
                moving = nil
                draft = nil
            }
        }
    }

    private func resize(_ touch: ArrangeTouches.Touch, frames: [CGRect], list: [CameraConfig]) {
        switch touch {
        case .began(let i, let p):
            guard list.indices.contains(i) else { return }
            let f = frames[i]
            sizing = Sizing(camera: list[i].name, origin: f.origin, grip: CGSize(width: f.maxX - p.x, height: f.maxY - p.y))
        case .moved(let p):
            guard let s = sizing, let cam = list.first(where: { $0.name == s.camera }) else { return }
            // The size whose corner is nearest to the finger.
            let wanted = TileSpan(columns: p.x + s.grip.width - s.origin.x > cell * 1.5 + spacing ? 2 : 1,
                                  rows: p.y + s.grip.height - s.origin.y > row * 1.5 + Self.rowSpacing ? 2 : 1)
            if wanted != span(cam) {
                withAnimation(.easeOut(duration: 0.2)) {
                    model.setTileSize(TileSize(wanted), server: conn.server.id, group: group, camera: cam.name)
                }
            }
        case .ended:
            withAnimation(.easeOut(duration: 0.2)) { sizing = nil }
        }
    }

    /// VoiceOver cannot drag: the same changes as actions on the tile.
    @ViewBuilder
    private func accessibilityActions(_ cam: CameraConfig, in list: [CameraConfig]) -> some View {
        let names = list.map(\.name)
        let i = names.firstIndex(of: cam.name) ?? 0
        if i > 0 { Button("Move earlier") { swap(names, i, i - 1) } }
        if i < names.count - 1 { Button("Move later") { swap(names, i, i + 1) } }
        if canSize {
            ForEach(TileSize.allCases, id: \.self) { size in
                Button(size.title) { model.setTileSize(size, server: conn.server.id, group: group, camera: cam.name) }
            }
        }
    }

    private func swap(_ names: [String], _ a: Int, _ b: Int) {
        var names = names
        names.swapAt(a, b)
        model.setTileOrder(names, server: conn.server.id, group: group)
    }
}

/// A camera in arrange mode: a still picture, so nothing plays while tiles move, with the corner
/// that changes its size.
private struct ArrangeTile: View {
    @Environment(AppModel.self) private var model
    let conn: ServerConnection
    let camera: CameraConfig
    /// Nil with one column, where tiles have no sizes.
    let size: TileSize?
    let held: Bool
    let sizing: Bool
    let caption: CGFloat

    var body: some View {
        VStack(spacing: 0) {
            picture
            HStack(alignment: .firstTextBaseline) {
                Text(camera.displayName).font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.text)
                Spacer(minLength: 4)
                if let size { Text(size.title).font(.system(size: 12)).foregroundStyle(Theme.textSecondary).layoutPriority(1) }
            }
            .lineLimit(1)
            .padding(.horizontal, 2)
            .frame(height: caption, alignment: .bottom)
            .opacity(held ? 0 : 1)
        }
    }

    private var picture: some View {
        let marked = held || sizing
        return still
            .overlay { if sizing { sizeName } }
            .overlay(alignment: .bottomTrailing) { if size != nil && !held { corner } }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12)
                .strokeBorder(marked ? Theme.accent : Theme.textSecondary.opacity(0.7), lineWidth: marked ? 2.5 : 1.5))
            .shadow(color: .black.opacity(held ? 0.5 : 0), radius: 14, y: 8)
    }

    private var still: some View {
        Color.clear.overlay {
            if conn.isCameraEnabled(camera) {
                RemoteImage(url: conn.client?.latestImageURL(camera: camera.name, height: 540),
                            session: conn.client?.session ?? .shared,
                            contentMode: model.tileWholePicture ? .fit : .fill)
            } else {
                Image(systemName: "video.slash").font(.system(size: 24)).foregroundStyle(Theme.textSecondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.placeholder)
            }
        }
    }

    private var sizeName: some View {
        Text(size?.title ?? "").font(.system(size: 15, weight: .semibold)).foregroundStyle(.white)
            .lineLimit(1).fixedSize()
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 10))
            .onPicture()
    }

    private var corner: some View {
        Image(systemName: "arrow.up.left.and.arrow.down.right")
            .font(.system(size: 13, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: 32, height: 32)
            .background(sizing ? Theme.accent : Color.black.opacity(0.65), in: UnevenRoundedRectangle(topLeadingRadius: 12))
            .onPicture()
    }
}

/// The touches of arrange mode, in one layer over the grid. A finger holds a tile for a moment to
/// pick it up, so a swipe still scrolls the page, and takes the corner at once; a mouse takes both
/// at once. Held near the top or bottom of the page, a tile scrolls it.
private struct ArrangeTouches: UIViewRepresentable {
    enum Touch {
        /// The tile (its index) and the finger, in the grid.
        case began(Int, CGPoint)
        case moved(CGPoint)
        case ended
    }

    let frames: [CGRect]
    /// The size of the corner that changes a tile's size; 0 for none.
    let corner: CGFloat
    /// Under the picture: the corner sits on the picture, not on the line under it.
    let pictureInset: CGFloat
    let onMove: (Touch) -> Void
    let onSize: (Touch) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isAccessibilityElement = false
        let c = context.coordinator
        c.size.minimumPressDuration = 0
        for g in [c.hold, c.size] {
            g.delegate = c
            view.addGestureRecognizer(g)
        }
        c.hold.addTarget(c, action: #selector(Coordinator.held(_:)))
        c.size.addTarget(c, action: #selector(Coordinator.sized(_:)))
        return view
    }

    func updateUIView(_ view: UIView, context: Context) { context.coordinator.parent = self }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) { coordinator.stopScrolling() }

    @MainActor final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: ArrangeTouches
        let hold = UILongPressGestureRecognizer()
        let size = UILongPressGestureRecognizer()
        private var link: CADisplayLink?
        private static let isMac = ProcessInfo.processInfo.isMacCatalystApp

        init(_ parent: ArrangeTouches) { self.parent = parent }

        private func tile(at p: CGPoint) -> Int? { parent.frames.firstIndex { $0.contains(p) } }

        /// The tile whose corner is at this point.
        private func cornerTile(at p: CGPoint) -> Int? {
            guard parent.corner > 0 else { return nil }
            return parent.frames.firstIndex { f in
                CGRect(x: f.maxX - parent.corner, y: f.maxY - parent.pictureInset - parent.corner,
                       width: parent.corner, height: parent.corner).insetBy(dx: -4, dy: -4).contains(p)
            }
        }

        func gestureRecognizer(_ g: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            let p = touch.location(in: g.view)
            // One tile at a time.
            let other: UIGestureRecognizer = g === hold ? size : hold
            if other.state == .began || other.state == .changed { return false }
            if g === size { return cornerTile(at: p) != nil }
            // A finger holds the tile a moment, so a swipe scrolls; a mouse picks it up at once.
            hold.minimumPressDuration = Self.isMac || touch.type == .indirectPointer ? 0 : 0.18
            return cornerTile(at: p) == nil && tile(at: p) != nil
        }

        @objc func held(_ g: UILongPressGestureRecognizer) {
            let p = g.location(in: g.view)
            switch g.state {
            case .began:
                guard let i = tile(at: p) else { return }
                parent.onMove(.began(i, p))
                startScrolling()
            case .changed: parent.onMove(.moved(p))
            case .ended, .cancelled, .failed: stopScrolling(); parent.onMove(.ended)
            default: break
            }
        }

        @objc func sized(_ g: UILongPressGestureRecognizer) {
            let p = g.location(in: g.view)
            switch g.state {
            case .began: if let i = cornerTile(at: p) { parent.onSize(.began(i, p)) }
            case .changed: parent.onSize(.moved(p))
            case .ended, .cancelled, .failed: parent.onSize(.ended)
            default: break
            }
        }

        // MARK: Scrolling at the edges

        private var scrollView: UIScrollView? {
            var view = hold.view?.superview
            while let v = view {
                if let scroll = v as? UIScrollView { return scroll }
                view = v.superview
            }
            return nil
        }

        private func startScrolling() {
            stopScrolling()
            let link = CADisplayLink(target: self, selector: #selector(tick(_:)))
            link.add(to: .main, forMode: .common)
            self.link = link
        }

        func stopScrolling() {
            link?.invalidate()
            link = nil
        }

        @objc private func tick(_ link: CADisplayLink) {
            guard let scroll = scrollView, let view = hold.view else { return }
            let visible = scroll.bounds.inset(by: scroll.adjustedContentInset)
            let y = hold.location(in: scroll).y
            let edge: CGFloat = 70
            // Faster the closer to the edge.
            var pull: CGFloat = 0
            if y < visible.minY + edge { pull = -min(1, (visible.minY + edge - y) / edge) }
            if y > visible.maxY - edge { pull = min(1, (y - visible.maxY + edge) / edge) }
            guard pull != 0 else { return }
            let top = -scroll.adjustedContentInset.top
            let bottom = max(top, scroll.contentSize.height + scroll.adjustedContentInset.bottom - scroll.bounds.height)
            let step = pull * 900 * CGFloat(link.targetTimestamp - link.timestamp)
            let to = min(max(scroll.contentOffset.y + step, top), bottom)
            guard to != scroll.contentOffset.y else { return }
            scroll.contentOffset.y = to
            parent.onMove(.moved(hold.location(in: view)))
        }
    }
}
