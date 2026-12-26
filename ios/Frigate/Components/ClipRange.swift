import SwiftUI

/// A span picked on a timeline to save, as Frigate's "Select from timeline": a start and an end
/// moved with handles instead of a fixed 30 seconds or minutes around the playhead.
struct ClipRange: Equatable {
    var start: Double
    var end: Double
    var duration: Double { end - start }

    /// Shortest span the handles allow.
    static let minimum: Double = 1

    /// Moves one edge to `t`, kept inside `bounds` and at least `minimum` from the other edge.
    mutating func move(_ edge: Edge, to t: Double, within bounds: ClosedRange<Double>) {
        switch edge {
        case .start: start = min(max(t, bounds.lowerBound), end - Self.minimum)
        case .end: end = max(min(t, bounds.upperBound), start + Self.minimum)
        }
    }

    enum Edge { case start, end }
}

/// The bar that takes the place of the playback buttons while a span is picked: Cancel, the
/// span with its length, and Save with where to (`items`, the Save menu's buttons).
struct ClipRangeBar<Items: View>: View {
    let range: ClipRange
    var busy = false
    /// On the video (full screen): no card of its own.
    var onVideo = false
    let onCancel: () -> Void
    @ViewBuilder let items: () -> Items

    var body: some View {
        HStack(spacing: 8) {
            Button(action: onCancel) {
                Text("Cancel")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Theme.text)
                    .padding(.horizontal, 14).frame(height: 36)
                    .background(Theme.control, in: Capsule())
                    .overlay(Capsule().stroke(Theme.controlBorder, lineWidth: 1))
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer(minLength: 0)
            VStack(spacing: 1) {
                Text("\(FrigateFormat.time(Date(timeIntervalSince1970: range.start), seconds: true)) – \(FrigateFormat.time(Date(timeIntervalSince1970: range.end), seconds: true))")
                    .font(.system(size: 14, weight: .semibold).monospacedDigit())
                    .foregroundStyle(Theme.text)
                Text(FrigateFormat.duration(range.duration))
                    .font(.system(size: 13, weight: .semibold).monospacedDigit())
                    .foregroundStyle(Theme.accent)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .accessibilityElement(children: .combine)
            Spacer(minLength: 0)
            // Kept apart from the player's clock: a menu rebuilt while open shakes. The span is in
            // the key, so its actions save what the handles show.
            Stable(key: [busy ? 1 : 0, range.start, range.end]) {
                Menu {
                    items()
                } label: {
                    Group {
                        if busy { ProgressView().tint(Theme.onColor) } else { Text("Save") }
                    }
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Theme.onColor)
                    .padding(.horizontal, 16).frame(height: 36)
                    .background(Theme.accent, in: Capsule())
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .menuStyle(.button)
                .buttonStyle(.plain)
                .disabled(busy)
            }
            .stable()
        }
        .padding(.horizontal, onVideo ? 12 : 10)
        .padding(.vertical, onVideo ? 0 : 4)
        .modifier(BarCard(on: !onVideo))
    }

    private struct BarCard: ViewModifier {
        let on: Bool
        func body(content: Content) -> some View {
            if on { content.card(radius: 16) } else { content }
        }
    }
}

/// The picked span drawn over a timeline: a tinted band with a handle at each edge. `position`
/// turns a time into a point along the timeline's axis; `seconds` turns points of drag into
/// seconds, signed so that a drag towards later times is positive.
extension ClipRangeBar where Items == ClipSaveItems {
    /// One camera's span: to Photos (or a file), to Frigate, or shared.
    init(range: ClipRange, busy: Bool = false, onVideo: Bool = false, onCancel: @escaping () -> Void,
         onSaveLocal: @escaping () -> Void, onSaveToFrigate: @escaping () -> Void, onShare: @escaping () -> Void) {
        self.init(range: range, busy: busy, onVideo: onVideo, onCancel: onCancel) {
            ClipSaveItems(onSaveLocal: onSaveLocal, onSaveToFrigate: onSaveToFrigate, onShare: onShare)
        }
    }
}

/// The Save menu for one camera's span.
struct ClipSaveItems: View {
    let onSaveLocal: () -> Void
    let onSaveToFrigate: () -> Void
    let onShare: () -> Void

    var body: some View {
        Button(action: onSaveLocal) { Label(LocalSave.title, systemImage: LocalSave.icon) }
        Button(action: onSaveToFrigate) { Label("Save to Frigate", systemImage: "externaldrive") }
        Button(action: onShare) { Label("Share", systemImage: "square.and.arrow.up") }
    }
}

struct ClipRangeOverlay: View {
    @Binding var range: ClipRange?
    let bounds: ClosedRange<Double>
    let vertical: Bool
    let position: (Double) -> CGFloat
    let seconds: (CGFloat) -> Double
    /// The edge being dragged is at this time: show its frame.
    var onMove: (Double) -> Void = { _ in }
    var onEnd: () -> Void = {}
    /// Where the band starts across the timeline (the vertical one keeps its time labels clear).
    var crossInset: CGFloat = 0

    @State private var dragBase: Double?

    var body: some View {
        GeometryReader { geo in
            if let r = range {
                let a = position(r.start), b = position(r.end)
                let lo = min(a, b), hi = max(a, b)
                let cross = (vertical ? geo.size.width : geo.size.height) - crossInset
                ZStack(alignment: .topLeading) {
                    band(length: hi - lo, cross: cross)
                        .offset(vertical ? CGSize(width: crossInset, height: lo) : CGSize(width: lo, height: crossInset))
                        .allowsHitTesting(false)
                    handle(.start, at: a, cross: cross)
                    handle(.end, at: b, cross: cross)
                }
                .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
            }
        }
    }

    private func band(length: CGFloat, cross: CGFloat) -> some View {
        Rectangle()
            .fill(Theme.accent.opacity(0.18))
            .overlay {
                // A line along each edge, where the handles sit.
                if vertical {
                    VStack { Theme.accent.frame(height: 2); Spacer(minLength: 0); Theme.accent.frame(height: 2) }
                } else {
                    HStack { Theme.accent.frame(width: 2); Spacer(minLength: 0); Theme.accent.frame(width: 2) }
                }
            }
            .frame(width: vertical ? cross : max(length, 0), height: vertical ? max(length, 0) : cross)
    }

    private func handle(_ edge: ClipRange.Edge, at p: CGFloat, cross: CGFloat) -> some View {
        let grip = Capsule()
            .fill(Theme.accent)
            .frame(width: vertical ? 44 : 14, height: vertical ? 14 : 34)
            .overlay {
                Image(systemName: "line.3.horizontal")
                    .rotationEffect(vertical ? .zero : .degrees(90))
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(Theme.onColor)
            }
        // A finger-sized area around the grip; the rest of the timeline still scrolls. The drag is
        // measured globally: the handle itself moves with the finger, so measured from the handle
        // the finger hardly moved and the handle lagged behind.
        let hit: CGFloat = 44
        return grip
            .frame(width: vertical ? 88 : hit, height: vertical ? hit : max(cross / 2, hit))
            .contentShape(Rectangle())
            .highPriorityGesture(DragGesture(minimumDistance: 0, coordinateSpace: .global)
                .onChanged { v in
                    guard var r = range else { return }
                    let base = dragBase ?? (edge == .start ? r.start : r.end)
                    if dragBase == nil { dragBase = base }
                    let d = vertical ? v.translation.height : v.translation.width
                    r.move(edge, to: base + seconds(d), within: bounds)
                    range = r
                    onMove(edge == .start ? r.start : r.end)
                }
                .onEnded { _ in
                    dragBase = nil
                    onEnd()
                })
            // The two grips side by side, not in line: on a short span they would cover each other.
            // Further apart on a narrow timeline (motion review), where they would still overlap.
            .position(vertical ? CGPoint(x: crossInset + cross * (edge == .start ? (cross < 140 ? 0.8 : 0.7) : (cross < 140 ? 0.2 : 0.3)), y: p)
                               : CGPoint(x: p, y: crossInset + cross * (edge == .start ? 0.72 : 0.28)))
            .accessibilityElement()
            .accessibilityLabel(edge == .start ? Text("Start time") : Text("End time"))
            .accessibilityValue(Text(FrigateFormat.time(Date(timeIntervalSince1970: edge == .start ? range?.start ?? 0 : range?.end ?? 0), seconds: true)))
            .accessibilityAdjustableAction { dir in
                guard var r = range else { return }
                let step = dir == .increment ? 10.0 : -10.0
                r.move(edge, to: (edge == .start ? r.start : r.end) + step, within: bounds)
                range = r
            }
    }
}
