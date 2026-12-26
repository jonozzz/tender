import SwiftUI
import WebKit

/// The login page of the proxy in front of Frigate, as in a browser (`ProxyLogin`). Once the page
/// is back at the server's address and Frigate answers through the proxy, the proxy's cookies go
/// to the app and the sheet closes by itself.
struct ProxyLoginView: View {
    /// The server's ID, for the login page's own store.
    let serverID: UUID
    /// The address behind the proxy, whose login page opens.
    let address: URL
    /// The connect screen's certificate, trusted certificates and headers while it tests.
    var choice: ClientCertificate.Choice? = nil
    /// True once signed in; false when cancelled.
    let done: (Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var page = PageState()

    var body: some View {
        NavigationStack {
            LoginWebView(serverID: serverID, address: address, choice: choice, page: page) {
                done(true)
                closePresented(dismiss)
            }
            .ignoresSafeArea(edges: .bottom)
            .overlay {
                if page.loading || page.checking {
                    ProgressView().controlSize(.large)
                        .padding(18)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
                }
            }
            .navigationTitle(L("Sign in"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { done(false); closePresented(dismiss) }.plainBarButton()
                }
                ToolbarItem(placement: .principal) {
                    VStack(spacing: 1) {
                        Text("Sign in").font(.system(size: 16, weight: .semibold))
                        if let host = page.host {
                            Label(host, systemImage: page.secure ? "lock.fill" : "lock.open")
                                .labelStyle(.titleAndIcon)
                                .font(.system(size: 11)).foregroundStyle(Theme.textSecondary)
                                .lineLimit(1)
                        }
                    }
                }
            }
        }
        .interactiveDismissDisabled(page.checking)
    }

    @Observable @MainActor
    final class PageState {
        var host: String?
        var secure = true
        var loading = true
        /// Asking Frigate whether the sign-in got through.
        var checking = false
    }
}

private struct LoginWebView: UIViewRepresentable {
    let serverID: UUID
    let address: URL
    let choice: ClientCertificate.Choice?
    let page: ProxyLoginView.PageState
    let signedIn: () -> Void

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = ProxyLogin.dataStore(for: serverID)
        let web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = context.coordinator
        web.isOpaque = false
        web.backgroundColor = UIColor(Theme.background)
        web.allowsBackForwardNavigationGestures = true
        var request = URLRequest(url: address)
        // Extra headers (a tunnel's token) go with the page itself; the page's own requests can't carry them.
        for (name, value) in choice?.headers ?? ProxyHeaders.forURL(address) { request.setValue(value, forHTTPHeaderField: name) }
        web.load(request)
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        private let parent: LoginWebView
        private var finished = false

        init(_ parent: LoginWebView) { self.parent = parent }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            parent.page.loading = true
            show(webView.url)
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            parent.page.loading = false
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            parent.page.loading = false
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            parent.page.loading = false
            show(webView.url)
            // Back at the server's address after the login: see whether Frigate answers now.
            guard let host = parent.address.host?.lowercased(), webView.url?.host?.lowercased() == host else { return }
            Task { await check(webView, host: host) }
        }

        func webView(_ webView: WKWebView, respondTo challenge: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
            ClientCertificate.answer(challenge, choice: parent.choice)
        }

        private func show(_ url: URL?) {
            guard let url else { return }
            parent.page.host = url.host
            parent.page.secure = url.scheme == "https"
        }

        private func check(_ webView: WKWebView, host: String) async {
            guard !finished, !parent.page.checking else { return }
            parent.page.checking = true
            defer { parent.page.checking = false }
            let cookies = await webView.configuration.websiteDataStore.httpCookieStore.allCookies()
            ProxyLogin.adopt(cookies, hosts: [host])
            if await Self.frigateAnswers(parent.address, choice: parent.choice), !finished {
                finished = true
                parent.signedIn()
            }
        }

        /// Frigate answers through the proxy, with the cookies just taken over: its version, or its
        /// own sign-in refused (Frigate's login, after the proxy's, follows when testing).
        private static func frigateAnswers(_ base: URL, choice: ClientCertificate.Choice?) async -> Bool {
            let config = URLSessionConfiguration.ephemeral
            config.timeoutIntervalForRequest = 10
            config.httpCookieStorage = .shared
            config.httpShouldSetCookies = true
            let headers = choice?.headers ?? ProxyHeaders.forURL(base)
            if !headers.isEmpty { config.httpAdditionalHeaders = headers }
            let delegate = choice.map { ClientCertificateDelegate(choice: $0) } ?? .shared
            let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
            defer { session.finishTasksAndInvalidate() }
            let url = base.appendingPathComponent("api/version")
            guard let (data, response) = try? await session.data(from: url),
                  let http = response as? HTTPURLResponse,
                  !FrigateClient.isLoginPage(http, requested: url) else { return false }
            if http.statusCode == 401 { return true }
            guard http.statusCode == 200, let text = String(data: data, encoding: .utf8) else { return false }
            return text.trimmingCharacters(in: .whitespacesAndNewlines).first?.isNumber == true
        }
    }
}
