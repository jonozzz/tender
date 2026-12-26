import SwiftUI
import UIKit

/// Small in-memory cache for thumbnails.
final class ImageCache: @unchecked Sendable {
    static let shared = ImageCache()
    private let cache = NSCache<NSURL, UIImage>()
    init() { cache.countLimit = 400 }
    func image(for url: URL) -> UIImage? { cache.object(forKey: url as NSURL) }
    func set(_ image: UIImage, for url: URL) { cache.setObject(image, forKey: url as NSURL) }
}

/// Loads an image from a Frigate server. With `refresh` set it reloads periodically
/// while visible and keeps showing the previous frame until the next one arrives.
struct RemoteImage: View {
    let url: URL?
    var session: URLSession = .shared
    var refresh: TimeInterval? = nil
    var contentMode: ContentMode = .fill
    /// Shown from the cache until `url` has loaded, e.g. a smaller image of the same scene.
    var placeholder: URL? = nil
    /// Stops refreshing while hidden behind live video, keeping the last frame underneath.
    var paused = false

    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        Group {
            if contentMode == .fill {
                // In an overlay: the view keeps the size it is given. A tall picture that fills a square
                // used to make it taller, and its cut-off part took the taps of what lies above and
                // below (clipping hides a view, but does not stop its taps).
                Theme.placeholder.overlay { picture.allowsHitTesting(false) }
            } else {
                ZStack {
                    Theme.placeholder
                    picture
                }
            }
        }
        .clipped()
        // Also when the interval changes: a tile loaded while its camera was offline (no refresh)
        // otherwise never started refreshing once the camera came online, and stayed blank.
        .task(id: LoadKey(url: url, refresh: refresh, paused: paused)) { await load() }
    }

    @ViewBuilder
    private var picture: some View {
        if let image = image ?? placeholder.flatMap(ImageCache.shared.image(for:)) {
            Image(uiImage: image)
                .resizable()
                .aspectRatio(contentMode: contentMode)
                .transition(.opacity)
        }
        if image == nil && failed {
            Image(systemName: "photo").foregroundStyle(Theme.textSecondary.opacity(0.5))
        }
    }

    private struct LoadKey: Hashable {
        let url: URL?
        let refresh: TimeInterval?
        let paused: Bool
    }

    private func load() async {
        guard let url else { return }
        if paused {
            if image == nil, let cached = ImageCache.shared.image(for: url) { image = cached }
            return
        }
        if refresh == nil, let cached = ImageCache.shared.image(for: url) {
            image = cached
            return
        }
        // A picture that loads once gets two more tries when Frigate did not answer (a timeout,
        // a 5xx while it is busy): one slow moment left object cards empty for good.
        var retries = 0
        repeat {
            var req = URLRequest(url: url)
            req.cachePolicy = .reloadIgnoringLocalCacheData
            ProxyHeaders.apply(to: &req)
            let result = try? await session.data(for: req)
            let status = (result?.1 as? HTTPURLResponse)?.statusCode ?? 200
            if let (data, _) = result, status < 300, let img = await decode(data) {
                image = img
                failed = false
                ImageCache.shared.set(img, for: url)
            } else if refresh == nil, retries < 2, status >= 500 || result == nil, !Task.isCancelled {
                retries += 1
                try? await Task.sleep(for: .seconds(2 * Double(retries)))
                continue
            } else if image == nil {
                failed = true
            }
            guard let refresh else { return }
            try? await Task.sleep(for: .seconds(refresh))
            // Not while nobody can see it (on the Mac also a covered or minimised window).
            while !AppVisibility.shared.isVisible && !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
            }
        } while !Task.isCancelled
    }

    private func decode(_ data: Data) async -> UIImage? {
        await Task.detached(priority: .userInitiated) {
            UIImage(data: data)?.preparingForDisplay()
        }.value
    }
}
