import SwiftUI

// Frigate's Motion Search (0.18 and later), reached as in its web UI from a camera in Review's
// Motion tab and from playback's menu: draw a region on the camera's picture, pick a time range
// and settings, and Frigate looks for changes inside the region in the recordings. The results
// come in while it searches; each opens playback a few seconds before the change.

struct MotionSearchRoute: Hashable {
    let serverID: UUID
    let camera: String
    /// The search range to start with: Review's period, or the day being played.
    let start: Double
    let end: Double
}

/// A search Frigate is running. Leaving the screen cancels it, as the web UI does.
final class MotionSearchJob: @unchecked Sendable {
    let id: String
    let camera: String
    let client: FrigateClient
    /// Done, failed or cancelled: nothing left to cancel.
    var finished = false

    init(id: String, camera: String, client: FrigateClient) {
        self.id = id
        self.camera = camera
        self.client = client
    }

    deinit {
        guard !finished else { return }
        let client = client, camera = camera, id = id
        Task { try? await client.cancelMotionSearch(camera: camera, jobID: id) }
    }
}

struct MotionSearchView: View {
    let route: MotionSearchRoute

    @Environment(AppModel.self) private var model
    @Environment(\.horizontalSizeClass) private var sizeClass

    // Region of interest, corners 0…1 across the picture.
    @State private var points: [CGPoint] = []
    @State private var drawing = true
    @State private var dragging: Int?

    // Settings, with the web UI's defaults.
    @State private var threshold: Double = 30
    @State private var minArea: Double = 20
    @State private var maxResults: Double = 25
    @State private var parallel = false
    @State private var start: Date
    @State private var end: Date

    // The search.
    @State private var showingResults = false
    @State private var job: MotionSearchJob?
    @State private var status: MotionSearchStatus?
    @State private var results: [MotionSearchResult] = []
    @State private var starting = false
    @State private var cancelling = false
    @State private var cancelled = false
    @State private var startError: String?
    @State private var searchError: String?
    @State private var showMetrics = false

    /// Frigate's colour for the region.
    private let roiColor = Color(red: 66 / 255, green: 135 / 255, blue: 245 / 255)

    init(route: MotionSearchRoute) {
        self.route = route
        _start = State(initialValue: Date(timeIntervalSince1970: route.start))
        _end = State(initialValue: Date(timeIntervalSince1970: min(route.end, Date().timeIntervalSince1970)))
    }

    private var conn: ServerConnection? { model.connection(for: route.serverID) }
    private var client: FrigateClient? { conn?.client }
    private var cameraConfig: CameraConfig? { conn?.config?.cameras[route.camera] }
    private var isWide: Bool { sizeClass == .regular }
    private var closed: Bool { !drawing && points.count >= 3 }
    private var rangeValid: Bool { end > start }
    private var canStart: Bool { closed && rangeValid && client != nil && !starting }
    private var searching: Bool { job != nil && !(job?.finished ?? true) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                header.padding(.top, 8)
                if let startError {
                    errorLabel(startError)
                }
                if isWide {
                    HStack(alignment: .top, spacing: 20) {
                        VStack(alignment: .leading, spacing: 10) { regionSection }
                            .frame(maxWidth: .infinity)
                        VStack(alignment: .leading, spacing: 12) {
                            if showingResults { resultsSection } else { settingsSection }
                        }
                        .frame(width: 360)
                    }
                } else {
                    regionSection
                    if showingResults { resultsSection } else { settingsSection }
                }
            }
            .padding(.horizontal, 16)
            .readableWidth(isWide ? 1100 : 720)
            .padding(.bottom, 24)
        }
        // Dragging a corner must not scroll the page.
        .scrollDisabled(dragging != nil)
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .task(id: job?.id) { await poll() }
    }

    // MARK: Header

    private var header: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 2) {
                ScreenTitle(text: L("Motion Search"), showsBack: true)
                HStack(spacing: 6) {
                    if model.servers.count > 1, let server = conn?.server {
                        ServerBadge(initial: server.initial, tint: server.tint)
                    }
                    Text(cameraConfig?.displayName ?? FrigateFormat.prettyName(route.camera))
                        .font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.textSecondary)
                        .lineLimit(1)
                }
                .padding(.leading, 4)
            }
            Spacer()
            if showingResults {
                Button { newSearch() } label: { HeaderTextLabel(title: "New Search") }
                    .buttonStyle(.plain)
            }
        }
    }

    private func errorLabel(_ text: String) -> some View {
        Label(text, systemImage: "exclamationmark.triangle.fill")
            .font(.system(size: 14))
            .foregroundStyle(Theme.destructive)
            .padding(.horizontal, 4)
    }

    // MARK: Region

    @ViewBuilder
    private var regionSection: some View {
        if !showingResults {
            Text("Draw a polygon to define the region of interest, and specify a time range to search for motion changes within that region.")
                .font(.system(size: 13)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
        }
        canvas
        if !showingResults {
            HStack(spacing: 8) {
                Text(L("\(points.count) points"))
                    .font(.system(size: 14, weight: .medium)).monospacedDigit()
                if closed {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.online)
                }
                Spacer()
                polygonButton("arrow.uturn.backward", label: "Undo last point") { undo() }
                polygonButton("arrow.counterclockwise", label: "Reset polygon") { points = []; drawing = true }
            }
            .padding(.horizontal, 12).padding(.vertical, 6)
            .card(radius: 12)
            Text(drawing
                 ? L("Tap the picture to add points. Tap the first point to close the polygon.")
                 : L("Drag a point to move it; long-press a point to remove it."))
                .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
        }
    }

    private func polygonButton(_ systemImage: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Theme.text)
                .frame(width: 36, height: 32)
                .background(Theme.control, in: RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(Theme.controlBorder, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .disabled(points.isEmpty)
        .opacity(points.isEmpty ? 0.4 : 1)
        .accessibilityLabel(label)
    }

    private var canvas: some View {
        Color.black
            .aspectRatio(cameraConfig?.aspectRatio ?? 16 / 9, contentMode: .fit)
            .overlay {
                if let client {
                    RemoteImage(url: client.latestImageURL(camera: route.camera, height: 720), session: client.session)
                }
            }
            .overlay {
                GeometryReader { geo in roiLayer(size: geo.size) }
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .frame(maxHeight: showingResults && !isWide ? 240 : nil)
            .frame(maxWidth: .infinity)
    }

    private func roiLayer(size: CGSize) -> some View {
        let pts = points.map { CGPoint(x: $0.x * size.width, y: $0.y * size.height) }
        let editable = !showingResults
        return ZStack {
            // A tap on the picture adds a corner while drawing.
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture(coordinateSpace: .local) { location in
                    guard editable, drawing else { return }
                    points.append(CGPoint(x: min(max(location.x / size.width, 0), 1),
                                          y: min(max(location.y / size.height, 0), 1)))
                }
            if closed {
                Path { p in p.addLines(pts); p.closeSubpath() }.fill(roiColor.opacity(0.2))
            }
            Path { p in
                p.addLines(pts)
                if closed { p.closeSubpath() }
            }
            .stroke(roiColor.opacity(0.9), style: StrokeStyle(lineWidth: 2, lineJoin: .round, dash: closed ? [] : [5, 5]))
            .allowsHitTesting(false)
            if editable {
                ForEach(0..<pts.count, id: \.self) { i in handle(i, at: pts[i], size: size) }
                if let i = dragging, i < pts.count {
                    magnifier(at: pts[i], in: size)
                }
            }
        }
        .coordinateSpace(name: "roiCanvas")
    }

    /// A corner: drag to move it, long-press to remove it; while drawing, a tap on the first one
    /// closes the polygon (drawn larger then, as the web UI does on hover).
    private func handle(_ i: Int, at point: CGPoint, size: CGSize) -> some View {
        let closesHere = i == 0 && drawing && points.count >= 3
        let diameter: CGFloat = closesHere ? 24 : 14
        return Circle()
            .fill(dragging == i ? .white : roiColor)
            .frame(width: diameter, height: diameter)
            .overlay(Circle().stroke(.white, lineWidth: 2))
            .frame(width: 44, height: 44).contentShape(Circle())
            .position(point)
            .onTapGesture { if closesHere { drawing = false } }
            .gesture(DragGesture(minimumDistance: 1, coordinateSpace: .named("roiCanvas"))
                .onChanged { v in
                    dragging = i
                    points[i] = CGPoint(x: min(max(v.location.x / size.width, 0), 1),
                                        y: min(max(v.location.y / size.height, 0), 1))
                }
                .onEnded { _ in dragging = nil })
            .simultaneousGesture(LongPressGesture(minimumDuration: 0.6).onEnded { _ in remove(i) })
            .accessibilityLabel(closesHere ? Text("Close the polygon") : Text(L("Point \(i + 1)")))
    }

    private func magnifier(at point: CGPoint, in size: CGSize) -> some View {
        let zoom: CGFloat = 2.5, diameter: CGFloat = 96
        return ZStack {
            if let client {
                RemoteImage(url: client.latestImageURL(camera: route.camera, height: 720), session: client.session)
                    .frame(width: size.width * zoom, height: size.height * zoom)
                    .offset(x: size.width * zoom / 2 - point.x * zoom, y: size.height * zoom / 2 - point.y * zoom)
            }
            Image(systemName: "plus").font(.system(size: 16, weight: .light)).foregroundStyle(roiColor)
        }
        .frame(width: diameter, height: diameter)
        .clipShape(Circle())
        .overlay(Circle().stroke(.white, lineWidth: 2))
        .shadow(radius: 6)
        .position(x: min(max(point.x, diameter / 2), size.width - diameter / 2),
                  y: point.y > diameter + 20 ? point.y - diameter / 2 - 24 : point.y + diameter / 2 + 24)
        .allowsHitTesting(false)
    }

    private func undo() {
        guard !points.isEmpty else { return }
        points.removeLast()
        drawing = true
    }

    /// As the web UI's right-click: a closed polygon keeps at least three corners; with fewer
    /// than three left it is open again.
    private func remove(_ i: Int) {
        guard dragging == nil, i < points.count else { return }
        if !drawing && points.count <= 3 { return }
        points.remove(at: i)
        if points.count < 3 { drawing = true }
    }

    // MARK: Settings

    @ViewBuilder
    private var settingsSection: some View {
        SectionLabel(text: L("Search Range")).padding(.top, 4)
        VStack(spacing: 0) {
            DatePicker(selection: $start, in: ...Date(), displayedComponents: [.date, .hourAndMinute]) {
                Text("Start time").font(.system(size: 15, weight: .medium))
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
            Divider().overlay(Theme.cardBorder)
            DatePicker(selection: $end, in: ...Date(), displayedComponents: [.date, .hourAndMinute]) {
                Text("End time").font(.system(size: 15, weight: .medium))
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
        }
        .card(radius: 12)
        if !rangeValid {
            errorLabel(L("End time must be after start time"))
        }

        SectionLabel(text: L("Search Settings")).padding(.top, 4)
        VStack(spacing: 0) {
            sliderRow(title: "Sensitivity Threshold", value: $threshold, range: 1...255, unit: "",
                      detail: "Lower values detect smaller changes (1-255)")
            Divider().overlay(Theme.cardBorder)
            sliderRow(title: "Minimum Change Area", value: $minArea, range: 1...100, unit: "%",
                      detail: "Minimum size of a single moving region, as a percentage of the region of interest")
            Divider().overlay(Theme.cardBorder)
            ToggleRow(title: L("Parallel mode"),
                      subtitle: L("Scan multiple recording ranges at the same time (faster; uses more decoding resources)"),
                      isOn: parallel) { parallel = $0 }
                .padding(.horizontal, 14).padding(.vertical, 6)
            Divider().overlay(Theme.cardBorder)
            sliderRow(title: "Maximum Results", value: $maxResults, range: 1...200, unit: "",
                      detail: "Stop after this many matching timestamps")
        }
        .card(radius: 12)

        Button { Task { await startSearch() } } label: {
            HStack(spacing: 8) {
                if starting { ProgressView().tint(Theme.onColor) }
                Text("Start Search").lineLimit(1)
            }
            .font(.system(size: 17, weight: .semibold))
            .foregroundStyle(Theme.onColor)
            .frame(maxWidth: .infinity).frame(height: 52)
            .background(Theme.accent.opacity(canStart || starting ? 1 : 0.4), in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .disabled(!canStart)
        .padding(.top, 8)
        if !closed {
            Text(points.count < 3 ? L("Polygon must have at least 3 points") : L("Tap the first point to close the polygon."))
                .font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
                .frame(maxWidth: .infinity)
        }
    }

    private func sliderRow(title: LocalizedStringKey, value: Binding<Double>, range: ClosedRange<Double>, unit: String,
                           detail: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title).font(.system(size: 15, weight: .medium))
                Spacer()
                Text("\(Int(value.wrappedValue))\(unit)")
                    .font(.system(size: 15)).monospacedDigit().foregroundStyle(Theme.textSecondary)
            }
            Slider(value: value, in: range, step: 1).tint(Theme.accent)
            Text(detail).font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
    }

    // MARK: Results

    @ViewBuilder
    private var resultsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(rangeTitle).font(.system(size: 15, weight: .semibold))
            if searching {
                HStack(spacing: 10) {
                    ProgressView(value: min(max(status?.progress ?? 0, 0), 1)).tint(Theme.accent)
                    Button { Task { await cancelSearch() } } label: {
                        ZStack {
                            if cancelling { ProgressView().controlSize(.small) } else {
                                Image(systemName: "xmark").font(.system(size: 13, weight: .bold)).foregroundStyle(Theme.text)
                            }
                        }
                        .frame(width: 32, height: 32)
                        .background(Theme.control, in: Circle())
                        .overlay(Circle().stroke(Theme.controlBorder, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(cancelling)
                    .accessibilityLabel("Cancel")
                }
                Text(status?.scanningTimestamp.map { L("Scanning \(Self.moment($0))") } ?? L("Search in progress."))
                    .font(.system(size: 13)).monospacedDigit().foregroundStyle(Theme.textSecondary)
            } else if let searchError {
                errorLabel(searchError)
            } else if cancelled {
                Text("Search cancelled").font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
            } else {
                Text("Search complete").font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
            }
            if let metrics = status?.metrics {
                DisclosureGroup(isExpanded: $showMetrics) {
                    metricsRows(metrics).padding(.top, 6)
                } label: {
                    Text("Search Metrics").font(.system(size: 13, weight: .medium)).foregroundStyle(Theme.textSecondary)
                }
                .tint(Theme.textSecondary)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(radius: 12)

        if !results.isEmpty {
            SectionLabel(text: L("Found \(results.count) motion changes")).padding(.top, 4)
            VStack(spacing: 0) {
                ForEach(Array(results.enumerated()), id: \.offset) { i, result in
                    if i > 0 { Divider().overlay(Theme.cardBorder) }
                    resultRow(result)
                }
            }
            .card(radius: 12)
        } else if !searching && searchError == nil && !cancelled {
            EmptyStateView(systemImage: "waveform.path.ecg", title: L("No pixel changes detected in the selected region"))
        }
    }

    private func resultRow(_ result: MotionSearchResult) -> some View {
        Button {
            // As the web UI: start a few seconds before the change, so the motion is in view.
            let t = result.timestamp - 4
            model.push(PlaybackRoute(serverID: route.serverID, camera: route.camera,
                                     day: Calendar.current.startOfDay(for: Date(timeIntervalSince1970: t)), startTime: t))
        } label: {
            HStack(spacing: 10) {
                Text(Self.moment(result.timestamp)).font(.system(size: 15, weight: .medium)).monospacedDigit()
                Spacer()
                Text(String(format: "%.1f%%", result.changePercentage))
                    .font(.system(size: 13)).monospacedDigit().foregroundStyle(Theme.textSecondary)
                Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.textTertiary)
            }
            .foregroundStyle(Theme.text)
            .padding(.horizontal, 14).frame(minHeight: 46)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(Text("Jump to this time"))
    }

    @ViewBuilder
    private func metricsRows(_ m: MotionSearchMetrics) -> some View {
        VStack(spacing: 4) {
            metricRow(L("Segments scanned"), "\(m.segmentsScanned)")
            if m.segmentsProcessed > 0 { metricRow(L("Processed"), "\(m.segmentsProcessed)") }
            if m.metadataInactiveSegments > 0 { metricRow(L("Skipped (no activity)"), "\(m.metadataInactiveSegments)") }
            if m.heatmapRoiSkipSegments > 0 { metricRow(L("Skipped (no ROI overlap)"), "\(m.heatmapRoiSkipSegments)") }
            if m.fallbackFullRangeSegments > 0 { metricRow(L("Fallback full-range scan"), "\(m.fallbackFullRangeSegments)") }
            metricRow(L("Frames decoded"), "\(m.framesDecoded)")
            metricRow(L("Search time"), FrigateFormat.shortDuration(m.wallTimeSeconds))
            if m.segmentsWithErrors > 0 { metricRow(L("Segment errors"), "\(m.segmentsWithErrors)", warn: true) }
        }
    }

    private func metricRow(_ title: String, _ value: String, warn: Bool = false) -> some View {
        HStack {
            Text(title)
            Spacer()
            Text(value).monospacedDigit()
        }
        .font(.system(size: 12))
        .foregroundStyle(warn ? Theme.destructive : Theme.textSecondary)
    }

    private var rangeTitle: String {
        "\(Self.moment(start.timeIntervalSince1970, seconds: false)) – \(Self.moment(end.timeIntervalSince1970, seconds: false))"
    }

    /// "14 Dec 13:05:22": results can span days.
    private static func moment(_ t: Double, seconds: Bool = true) -> String {
        let d = Date(timeIntervalSince1970: t)
        return "\(FrigateFormat.shortDay(d)) \(FrigateFormat.time(d, seconds: seconds))"
    }

    // MARK: Searching

    private func startSearch() async {
        guard let client, canStart else { return }
        starting = true
        startError = nil
        defer { starting = false }
        do {
            let id = try await client.startMotionSearch(
                camera: route.camera, start: start.timeIntervalSince1970, end: end.timeIntervalSince1970,
                polygon: points, threshold: Int(threshold), minArea: minArea, parallel: parallel, maxResults: Int(maxResults))
            status = nil
            results = []
            searchError = nil
            cancelled = false
            showMetrics = false
            job = MotionSearchJob(id: id, camera: route.camera, client: client)
            withAnimation(.easeOut(duration: 0.2)) { showingResults = true }
        } catch {
            startError = error.localizedDescription
        }
    }

    /// Asks Frigate for the job's state every second until it is done; the results found so far
    /// come with each answer. A slow or failed answer is tried again.
    private func poll() async {
        guard let job, !job.finished else { return }
        var failures = 0
        while !Task.isCancelled && !job.finished {
            do {
                let s = try await job.client.motionSearchStatus(camera: job.camera, jobID: job.id)
                guard self.job === job, !job.finished else { return }
                failures = 0
                apply(s, for: job)
            } catch {
                guard !Task.isCancelled, self.job === job, !job.finished else { return }
                failures += 1
                // A job Frigate no longer knows (it restarted) will not come back.
                if case FrigateError.http(404, _) = error { failures = 10 }
                if failures >= 10 {
                    job.finished = true
                    searchError = MotionSearchError.failed(error.localizedDescription).localizedDescription
                    return
                }
            }
            try? await Task.sleep(for: .seconds(1))
        }
    }

    private func apply(_ s: MotionSearchStatus, for job: MotionSearchJob) {
        status = s
        if let list = s.results { results = list }
        switch s.status {
        case "success":
            job.finished = true
        case "failed":
            job.finished = true
            searchError = MotionSearchError.failed(s.errorMessage ?? s.message ?? L("Unknown error")).localizedDescription
        case "cancelled":
            job.finished = true
            cancelled = true
        default:
            break
        }
    }

    private func cancelSearch() async {
        guard let job, !job.finished else { return }
        cancelling = true
        defer { cancelling = false }
        try? await job.client.cancelMotionSearch(camera: job.camera, jobID: job.id)
        job.finished = true
        cancelled = true
    }

    /// Back to the settings, with the region and settings kept; a search still running stops.
    private func newSearch() {
        if let job, !job.finished {
            job.finished = true
            let client = job.client, camera = job.camera, id = job.id
            Task { try? await client.cancelMotionSearch(camera: camera, jobID: id) }
        }
        job = nil
        status = nil
        results = []
        searchError = nil
        cancelled = false
        startError = nil
        withAnimation(.easeOut(duration: 0.2)) { showingResults = false }
    }
}
