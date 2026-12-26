import SwiftUI

@main
struct FrigateApp: App {
    @State private var model = AppModel()
    /// Tab and Shift-Tab between text fields on the Mac.
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    private let network = NetworkStatus.shared

    init() {
        TextViewSafety.install()
        AppAudio.start()
        _ = AppLock.shared  // locks before the first window shows, when it is on
        // "Open camera" from Shortcuts, Siri, the Action button or the Control Center control.
        CameraOpener.open = { PushManager.shared.pendingURL = $0 }
        let tab = UITabBarAppearance()
        tab.configureWithOpaqueBackground()
        tab.backgroundColor = UIColor {
            $0.userInterfaceStyle == .light ? UIColor(hex: 0xF8F9FA, alpha: 0.96) : UIColor(hex: 0x101215, alpha: 0.96)
        }
        tab.shadowColor = UIColor(Theme.cardBorder)
        UITabBar.appearance().standardAppearance = tab
        UITabBar.appearance().scrollEdgeAppearance = tab

        let nav = UINavigationBarAppearance()
        nav.configureWithTransparentBackground()
        nav.backgroundColor = UIColor(Theme.background)
        nav.titleTextAttributes = [.foregroundColor: UIColor(Theme.text)]
        nav.largeTitleTextAttributes = [.foregroundColor: UIColor(Theme.text)]
        UINavigationBar.appearance().standardAppearance = nav
        UINavigationBar.appearance().scrollEdgeAppearance = nav
        UINavigationBar.appearance().compactAppearance = nav
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                // The biggest iPhones report a regular width in landscape; the iPad and Mac
                // layouts are not meant for that little height.
                .modifier(CompactWhenShort())
                // On the Mac a toggle is a checkbox by default and hugs its label; this keeps every
                // settings row the same as on the iPhone: label on the left, switch on the right.
                .toggleStyle(RowSwitchStyle())
                .environment(model)
                // Every new window (a second one on the iPad or Mac) gets the chosen look.
                .onAppear { model.appearance.apply() }
                .tint(Theme.accent)
                // Menus draw their own chips and buttons; on the Mac they would otherwise get a
                // bezel and extra arrows around them.
                .menuIndicator(.hidden)
                .menuStyle(PlainMenuStyle())
                .modifier(BorderlessButtonsOnMac())
        }
        .commands {
            // On the Mac, settings live in the app menu (⌘,) instead of the sidebar.
            CommandGroup(replacing: .appSettings) {
                Button("Settings…") { model.tab = .settings }
                    .keyboardShortcut(",", modifiers: .command)
            }
        }
    }
}

/// iOS 26 and later: the tab bar shrinks to the open tab's icon while scrolling down, and comes
/// back at the top of the list or on a tap, so a list of cameras or events has more of the screen.
/// All of it is the system's own: bringing the bar back on any scroll up was tried and dropped, as
/// the system has no animation for it.
private struct MinimizingTabBar: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.tabBarMinimizeBehavior(.onScrollDown)
        } else {
            content
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    /// iPad and Mac have the rail on wide screens. A phone keeps its tab bar at every size: opening
    /// and closing an iPhone Duo must not swap the container, or every screen in it starts over
    /// (the video, the scroll position, an open sheet). The system moves the bar to the side there.
    private var usesRail: Bool {
        horizontalSizeClass == .regular && UIDevice.current.userInterfaceIdiom != .phone
    }

    var body: some View {
        @Bindable var model = model
        Group {
            if model.servers.isEmpty {
                NavigationStack { ConnectView(isOnboarding: true) }
            } else if usesRail {
                SidebarRoot()
            } else {
                TabView(selection: $model.tab) {
                    LiveView()
                        .tabItem { Label("Live", systemImage: "square.grid.2x2") }
                        .tag(AppModel.Tab.live)
                    ReviewView()
                        .tabItem { Label("Review", systemImage: "eye") }
                        .tag(AppModel.Tab.review)
                        .badge(model.unreviewedAlerts)
                    ExploreView()
                        .tabItem { Label("Explore", systemImage: "magnifyingglass") }
                        .tag(AppModel.Tab.explore)
                    // Exports, chat and settings: one tab, so the bar keeps four.
                    MoreView()
                        .tabItem { Label("More", systemImage: "ellipsis") }
                        .tag(AppModel.Tab.more)
                }
                .modifier(MinimizingTabBar())
                // Links and menus may ask for one of those directly: open it inside More.
                .onChange(of: model.tab, initial: true) { _, tab in
                    let route: MoreRoute? = switch tab {
                    case .exports: .exports
                    case .classification: .classification
                    case .faces: .faces
                    case .chat: .chat
                    case .settings: .settings
                    default: nil
                    }
                    guard let route else { return }
                    model.tab = .more
                    model.morePath = NavigationPath([route])
                }
            }
        }
        .background(Theme.background)
        .sheet(isPresented: $model.showAddServer) {
            NavigationStack { ConnectView() }.largeSheetOnWideScreens()
        }
        .task {
            await model.connectAll()
            // Screenshots: `-ScreenshotRoute camera/carport` opens a screen without a URL prompt.
            if let route = UserDefaults.standard.string(forKey: "ScreenshotRoute"), let url = URL(string: "frigate://" + route) {
                try? await Task.sleep(for: .seconds(1))
                await model.handle(url)
            }
        }
        .onOpenURL { url in
            // A widget's review item needs its server connected, as a notification's does.
            if url.host == "event" { PushManager.shared.pendingURL = url } else { Task { await model.handle(url) } }
        }
        // A tapped notification or widget: its review item, once a server is connected.
        // Cleared only afterwards: clearing it changes the task's id, which cancels the task and with
        // it the loading of the review item.
        .task(id: PushManager.shared.pendingURL) {
            guard let url = PushManager.shared.pendingURL else { return }
            // The notification's server (away from home its remote address can take a moment), else any.
            let name = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "server" }?.value
            @MainActor func ready() -> Bool {
                if let name, let conn = model.orderedConnections.first(where: {
                    $0.server.id.uuidString == name || $0.server.name.caseInsensitiveCompare(name) == .orderedSame
                }) {
                    return conn.client != nil
                }
                return model.orderedConnections.contains { $0.status == .online }
            }
            for _ in 0..<60 where !ready() {
                try? await Task.sleep(for: .milliseconds(250))
            }
            await model.handle(url)
            PushManager.shared.pendingURL = nil
        }
        .task(id: model.servers) {
            await PushManager.shared.sync(model)
            WidgetSync.update(model)
        }
        .onChange(of: NetworkStatus.shared.changes) { _, _ in model.networkChanged() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                HLSProxy.shared.wake()
                Task {
                    await model.refreshAll(reloadConfig: true)
                    await PushManager.shared.sync(model)
                    WidgetSync.update(model)
                }
            }
            // The activity feed reopens on the next refresh.
            if phase == .background {
                model.orderedConnections.forEach { $0.stopActivityFeed() }
                // A proxy may have renewed its sign-in cookies; keep the new ones past a restart.
                ProxyLogin.saveAll(model.servers)
                WidgetSync.update(model)
            }
        }
        // The Mac stays active behind other windows: the same once its window has been out of
        // sight for a minute, where each motion and object update would redraw Live for nobody.
        // A shorter absence (a switch to another Space and back) keeps the feed and its data.
        .onChange(of: AppVisibility.shared.hiddenLong) { _, hidden in
            if hidden {
                model.orderedConnections.forEach { $0.stopActivityFeed() }
            } else {
                Task { await model.refreshAll() }
            }
        }
    }
}

/// Menus show their label as drawn (chips, icons) without a button bezel around it, which
/// the Mac adds by default; only the menu's own buttons are plain, not the rest of the app.
private struct PlainMenuStyle: MenuStyle {
    func makeBody(configuration: Configuration) -> some View {
        Menu(configuration)
            .menuStyle(.button)
            .buttonStyle(.plain)
    }
}

/// The Mac draws a bezel around buttons by default; text buttons here are plain accent text.
private struct BorderlessButtonsOnMac: ViewModifier {
    func body(content: Content) -> some View {
        #if targetEnvironment(macCatalyst)
        content.buttonStyle(.borderless)
        #else
        content
        #endif
    }
}

/// Where the height is compact (a phone held sideways) the width counts as compact too. Regular in
/// both (iPad, Mac, an unfolded iPhone Duo) keeps the wide layouts. Always sets the value (no
/// branch), so folding does not rebuild the app's views.
/// A sheet does not inherit this: SwiftUI gives it the window's own size classes, so on a Pro Max
/// in landscape a sheet reads a regular width (checked in the simulator). No sheet's content looks
/// at the size class today; one that does should apply this modifier itself.
private struct CompactWhenShort: ViewModifier {
    @Environment(\.horizontalSizeClass) private var horizontal
    @Environment(\.verticalSizeClass) private var vertical

    func body(content: Content) -> some View {
        content.environment(\.horizontalSizeClass, vertical == .compact ? .compact : horizontal)
    }
}
