import SwiftUI

struct CameraRoute: Hashable {
    let serverID: UUID
    let camera: String
    /// Opens with the video filling the window (iPad, Mac): the next camera picked with the
    /// arrow keys while the previous one filled it.
    var fill = false
    /// Opens in full screen on a phone turned sideways by the full-screen button: the next camera
    /// swiped to (or picked with the arrow keys) while the previous one was in full screen.
    var turned = false
}

struct EventRoute: Hashable {
    let serverID: UUID
    let review: ReviewItem
    /// The tracked object it was opened on from Explore: shown first, and the video is that
    /// object's own span, as Frigate's tracking details play it.
    var focusEvent: FrigateEvent? = nil
}

/// A tracked object from Explore.
struct ObjectRoute: Hashable {
    let serverID: UUID
    let event: FrigateEvent
}

/// A tracked object known only by its id, such as one Chat found: opens the object screen.
struct ObjectIDRoute: Hashable {
    let serverID: UUID
    let eventID: String
}

struct PlaybackRoute: Hashable {
    let serverID: UUID
    let camera: String
    let day: Date
    /// Review item to start with, if any.
    var reviewID: String? = nil
    /// Open on the timeline instead of the event list.
    var showTimeline = false
    /// Wall-clock moment to start at, e.g. a tracked object without a review item.
    var startTime: Double? = nil
}

/// Registers all detail destinations on a navigation stack.
struct AppDestinations: ViewModifier {
    func body(content: Content) -> some View {
        content
            .navigationDestination(for: CameraRoute.self) { CameraView(route: $0).id($0) }
            .navigationDestination(for: EventRoute.self) { EventDetailView(route: $0).id($0) }
            .navigationDestination(for: PlaybackRoute.self) { PlaybackView(route: $0).id($0) }
            // A tracked object opens the event it belongs to; the object screen only when it has none.
            .navigationDestination(for: ObjectRoute.self) { ObjectOrEventView(route: $0).id($0) }
            .navigationDestination(for: ObjectIDRoute.self) { ObjectByIDView(route: $0).id($0) }
            .navigationDestination(for: MotionSearchRoute.self) { MotionSearchView(route: $0).id($0) }
            .navigationDestination(for: ExportsRoute.self) { _ in ExportsView() }
            .navigationDestination(for: ExportCaseRoute.self) { ExportsView(caseRoute: $0).id($0) }
            .navigationDestination(for: ExportRoute.self) { ExportPlayerView(route: $0).id($0) }
    }
}

extension View {
    func appDestinations() -> some View { modifier(AppDestinations()) }

    /// Keeps a page of settings at a readable width on iPad and Mac, centred; a phone uses its full width.
    func readableWidth(_ maxWidth: CGFloat = 720) -> some View {
        frame(maxWidth: maxWidth).frame(maxWidth: .infinity)
    }

    /// On iPad and Mac a sheet is small by default; this one gets a page's size so a picture and its fields fit.
    @ViewBuilder
    func largeSheetOnWideScreens() -> some View {
        if #available(iOS 18.0, macCatalyst 18.0, *) {
            presentationSizing(.page)
        } else {
            self
        }
    }

    /// Standard screen background for the dark design.
    func screenBackground() -> some View {
        background(Theme.background.ignoresSafeArea())
    }
}

