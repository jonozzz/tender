import SwiftUI
import UIKit

/// Swipe sideways on a camera's live picture to go to the previous or next camera, like paging:
/// the picture follows the finger and the next camera's latest frame slides in beside it.
/// Swiping left brings in the next camera, swiping right the previous one; the order wraps around.
///
/// Only a picture that is not zoomed in: zoomed (or a filled panorama) a drag pans it instead.
/// Drags that start at the left edge are left to the swipe back.
struct CameraSwipe: ViewModifier {
    let client: FrigateClient
    /// The cameras on either side; nil when there is nothing to swipe to.
    let previous: String?
    let next: String?
    /// Off while the picture is zoomed in, PTZ is being steered, or something covers the screen.
    let enabled: Bool
    let onSwitch: (Int) -> Void

    /// iOS 17: the finger's horizontal travel while a sideways drag is on (SwiftUI's drag).
    @GestureState(resetTransaction: Transaction(animation: Self.springBack))
    private var drag = Drag()
    /// iOS 18 and later: the same, from a UIKit pan that can leave the left edge to the swipe back.
    @State private var live: CGFloat = 0
    /// Where the picture goes once the finger has lifted on a swipe to another camera.
    @State private var settle: CGFloat = 0
    @State private var switching = false
    @State private var width: CGFloat = 0

    struct Drag: Equatable {
        /// nil until the drag has a direction: sideways (true) or not (false).
        var sideways: Bool?
        var dx: CGFloat = 0
    }

    private var shift: CGFloat { drag.dx != 0 ? drag.dx : live != 0 ? live : settle }
    private var active: Bool { enabled && !switching && (previous != nil || next != nil) }

    func body(content: Content) -> some View {
        let shift = self.shift
        ZStack {
            content.offset(x: shift)
            if shift != 0, width > 0, let neighbour = shift < 0 ? next : previous {
                LivePoster(client: client, camera: neighbour)
                    .offset(x: shift < 0 ? shift + width : shift - width)
                    .allowsHitTesting(false)
            }
        }
        .clipped()
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .modifier(Attach(active: active, legacy: legacyGesture, moved: { live = resisted($0) },
                         ended: { dx, velocity in finish(dx, predicted: dx + velocity * 0.25) },
                         cancelled: { withAnimation(Self.springBack) { live = 0 } }))
        .onChange(of: active) { _, on in if !on && live != 0 { withAnimation(Self.springBack) { live = 0 } } }
    }

    /// Resists a little past a camera that is not there.
    private func resisted(_ dx: CGFloat) -> CGFloat { (dx < 0 ? next : previous) == nil ? dx / 4 : dx }

    /// Past a third of the picture, or flung that way: on to that camera; otherwise back.
    private func finish(_ dx: CGFloat, predicted: CGFloat) {
        let step = dx < 0 ? 1 : -1
        guard width > 0, (step == 1 ? next : previous) != nil,
              abs(dx) > width / 3 || (abs(predicted) > width / 2 && (predicted < 0) == (dx < 0)) else {
            withAnimation(Self.springBack) { live = 0 }
            return
        }
        settle = dx
        live = 0
        switching = true
        withAnimation(.easeOut(duration: 0.18)) { settle = step == 1 ? -width : width } completion: {
            onSwitch(step)
        }
    }

    private var legacyGesture: some Gesture {
        // Global: the picture moves under the finger, and local positions would move with it.
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .updating($drag) { v, d, _ in
                if d.sideways == nil {
                    d.sideways = v.startLocation.x > Self.edge && abs(v.translation.width) > abs(v.translation.height) * 1.2
                }
                if d.sideways == true { d.dx = resisted(v.translation.width) }
            }
            .onEnded { v in
                guard v.startLocation.x > Self.edge, abs(v.translation.width) > abs(v.translation.height) else { return }
                finish(v.translation.width, predicted: v.predictedEndTranslation.width)
            }
    }

    private static let springBack = Animation.spring(response: 0.3, dampingFraction: 0.85)
    /// The left edge belongs to the system's swipe back.
    static let edge: CGFloat = 28

    /// The UIKit pan on iOS 18 and later; SwiftUI's drag before, which also takes drags from the
    /// left edge.
    private struct Attach<G: Gesture>: ViewModifier {
        let active: Bool
        let legacy: G
        let moved: (CGFloat) -> Void
        let ended: (CGFloat, CGFloat) -> Void
        let cancelled: () -> Void

        func body(content: Content) -> some View {
            if #available(iOS 18.0, *) {
                content.gesture(SwipeRecognizer(enabled: active, moved: moved, ended: ended, cancelled: cancelled))
            } else {
                content.simultaneousGesture(active ? legacy : nil)
            }
        }
    }
}

/// A one-finger pan that only begins sideways and away from the left edge, so the navigation
/// stack's swipe back and vertical drags stay as they were.
@available(iOS 18.0, *)
private struct SwipeRecognizer: UIGestureRecognizerRepresentable {
    var enabled: Bool
    let moved: (CGFloat) -> Void
    let ended: (CGFloat, CGFloat) -> Void
    let cancelled: () -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let g = UIPanGestureRecognizer()
        g.maximumNumberOfTouches = 1
        g.delegate = context.coordinator
        return g
    }

    func updateUIGestureRecognizer(_ recognizer: UIPanGestureRecognizer, context: Context) {
        // Switching it off (a pinch started, PTZ opened) cancels a swipe under way.
        recognizer.isEnabled = enabled
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        let dx = recognizer.translation(in: nil).x
        switch recognizer.state {
        case .changed: moved(dx)
        case .ended: ended(dx, recognizer.velocity(in: nil).x)
        case .cancelled, .failed: cancelled()
        default: break
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard let pan = g as? UIPanGestureRecognizer else { return false }
            let start = pan.location(in: nil).x - pan.translation(in: nil).x
            let v = pan.velocity(in: nil)
            return start > CameraSwipe.edge && abs(v.x) > abs(v.y) * 1.2
        }

        func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            !(other is UIScreenEdgePanGestureRecognizer)
        }
    }
}
