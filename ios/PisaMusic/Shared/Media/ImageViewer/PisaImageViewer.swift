import SwiftUI
import UIKit
import Photos
import ImageIO

/// 通用全屏可缩放多图查看器：
/// - 支持双指缩放、双击放大/还原、多图横滑切换、单击关闭及下拉关闭；
/// - 可通过 `options.allowsSaveToPhotos` / `options.allowsShare` 按需开启保存相册与系统分享。
struct PisaImageViewer: View {
    let items: [PisaImageViewerItem]
    let options: PisaImageViewerOptions

    @Environment(\.dismiss) private var dismiss
    @State private var currentIndex: Int
    @State private var zoomResetToken = 0
    @State private var pullOffset: CGFloat = 0
    @State private var loadedImages: [String: LoadedImage] = [:]
    @State private var failedIDs: Set<String> = []
    @State private var retryTokens: [String: Int] = [:]
    @State private var notice: PisaMessage?
    @State private var isSaving = false
    @State private var sharePayload: SharePayload?

    private struct LoadedImage {
        let image: UIImage
        let rawData: Data?
    }

    private struct SharePayload: Identifiable {
        let id = UUID()
        let items: [Any]
    }

    init(items: [PisaImageViewerItem], options: PisaImageViewerOptions = .init()) {
        self.items = items
        self.options = options
        let clamped = items.isEmpty ? 0 : min(max(0, options.initialIndex), items.count - 1)
        _currentIndex = State(initialValue: clamped)
    }

    private var pullProgress: CGFloat {
        min(1, max(0, pullOffset / 280))
    }

    private var currentItem: PisaImageViewerItem? {
        guard items.indices.contains(currentIndex) else { return nil }
        return items[currentIndex]
    }

    var body: some View {
        ZStack {
            Color.black
                .opacity(1 - Double(pullProgress) * 0.65)
                .ignoresSafeArea()

            if items.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "photo")
                        .font(.system(size: 40))
                        .foregroundStyle(.white.opacity(0.6))
                    Text("暂无可查看的图片")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.8))
                }
            } else {
                TabView(selection: $currentIndex) {
                    ForEach(Array(items.enumerated()), id: \.element.id) { index, item in
                        pageContent(for: item)
                            .tag(index)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .offset(y: pullOffset)
                .scaleEffect(1 - pullProgress * 0.14)
                .ignoresSafeArea()
            }

            VStack(spacing: 0) {
                topBar
                Spacer()
                if let caption = currentItem?.caption?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !caption.isEmpty {
                    Text(caption)
                        .font(.footnote)
                        .foregroundStyle(.white.opacity(0.92))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 10)
                        .background(.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 12))
                        .padding(.horizontal, 24)
                        .padding(.bottom, 24)
                        .opacity(1 - Double(pullProgress))
                }
            }
        }
        .statusBarHidden(true)
        .pisaToast($notice, identifier: "imageViewer.toast", topInset: 68)
        .sheet(item: $sharePayload) { payload in
            ActivityShareSheet(items: payload.items)
        }
        .onChange(of: currentIndex) { _, _ in
            zoomResetToken += 1
        }
    }

    private var topBar: some View {
        HStack(spacing: 12) {
            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.16), in: Circle())
            }
            .accessibilityLabel("关闭")
            .accessibilityIdentifier("imageViewer.close")

            VStack(alignment: .leading, spacing: 1) {
                Text(options.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                if items.count > 1 {
                    Text("\(currentIndex + 1) / \(items.count)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.75))
                }
            }

            Spacer(minLength: 8)

            if options.allowsShare {
                Button {
                    presentShare()
                } label: {
                    Image(systemName: "square.and.arrow.up")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(.white.opacity(0.16), in: Circle())
                }
                .disabled(currentLoaded == nil)
                .opacity(currentLoaded == nil ? 0.45 : 1)
                .accessibilityLabel("分享图片")
                .accessibilityIdentifier("imageViewer.share")
            }

            if options.allowsSaveToPhotos {
                Button {
                    Task { await saveCurrentToPhotos() }
                } label: {
                    Group {
                        if isSaving {
                            ProgressView().tint(.white)
                        } else {
                            Image(systemName: "arrow.down.to.line")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.16), in: Circle())
                }
                .disabled(currentLoaded == nil || isSaving)
                .opacity(currentLoaded == nil ? 0.45 : 1)
                .accessibilityLabel("保存到相册")
                .accessibilityIdentifier("imageViewer.save")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(
            LinearGradient(
                colors: [.black.opacity(0.55), .clear],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .top)
        )
        .opacity(1 - Double(pullProgress) * 1.4)
    }

    private var currentLoaded: LoadedImage? {
        guard let item = currentItem else { return nil }
        return loadedImages[item.id]
    }

    @ViewBuilder
    private func pageContent(for item: PisaImageViewerItem) -> some View {
        let retry = retryTokens[item.id] ?? 0
        ZStack {
            if let loaded = loadedImages[item.id] {
                PisaZoomableImageView(
                    image: loaded.image,
                    resetToken: zoomResetToken,
                    allowsPullDown: options.dismissOnPullDown,
                    onSingleTap: options.dismissOnSingleTap ? { dismiss() } : nil,
                    onPullChanged: { offset in
                        pullOffset = offset
                    },
                    onPullEnded: { offset, velocity in
                        if offset > 110 || velocity > 600 {
                            dismiss()
                        } else {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                                pullOffset = 0
                            }
                        }
                    }
                )
                .ignoresSafeArea()
            } else if failedIDs.contains(item.id) {
                VStack(spacing: 12) {
                    Image(systemName: "photo.badge.exclamationmark")
                        .font(.system(size: 36))
                        .foregroundStyle(.white.opacity(0.7))
                    Text("图片加载失败")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.85))
                    Button("重试") {
                        failedIDs.remove(item.id)
                        retryTokens[item.id] = retry + 1
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
                    .background(.white.opacity(0.2), in: Capsule())
                }
            } else {
                ProgressView()
                    .tint(.white)
                    .scaleEffect(1.15)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .onTapGesture {
            if options.dismissOnSingleTap, loadedImages[item.id] == nil {
                dismiss()
            }
        }
        .task(id: "\(item.id)|\(retry)") {
            guard loadedImages[item.id] == nil else { return }
            failedIDs.remove(item.id)
            if let loaded = await PisaViewerImageLoader.load(item.source, maxPixels: options.maxDisplayPixels) {
                guard !Task.isCancelled else { return }
                loadedImages[item.id] = LoadedImage(image: loaded.image, rawData: loaded.rawData)
            } else if !Task.isCancelled {
                failedIDs.insert(item.id)
            }
        }
    }

    private func presentShare() {
        guard let loaded = currentLoaded else { return }
        sharePayload = SharePayload(items: [loaded.image])
    }

    private func saveCurrentToPhotos() async {
        guard !isSaving, let loaded = currentLoaded else { return }
        isSaving = true
        defer { isSaving = false }

        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            notice = .init("请先在系统设置中允许访问相册以保存图片", tone: .warning)
            return
        }

        let imageData = loaded.rawData ?? loaded.image.jpegData(compressionQuality: 0.92)
        guard let data = imageData else {
            notice = .init("图片保存失败，请重试", tone: .error)
            return
        }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                let request = PHAssetCreationRequest.forAsset()
                request.addResource(with: .photo, data: data, options: nil)
            }
            notice = .init("已保存到相册", tone: .success)
        } catch {
            notice = .init("保存到相册失败，请重试", tone: .error)
        }
    }
}

/// 独立无 Cookie 的查看器图片加载器（公共封面复用 `ArtworkLoader`）。
private enum PisaViewerImageLoader {
    private static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        return URLSession(configuration: config)
    }()

    static func load(_ source: PisaImageSource, maxPixels: Int) async -> (image: UIImage, rawData: Data?)? {
        switch source {
        case .asset(let name):
            guard let img = UIImage(named: name) else { return nil }
            return (img, nil)

        case .data(let data):
            guard let img = await decodeDownsampled(data, maxPixels: maxPixels) else { return nil }
            return (img, data)

        case .file(let url):
            let loaded = await Task.detached(priority: .userInitiated) { () -> (CGImage, Data)? in
                guard let data = try? UserImageCompression.readBoundedData(from: url),
                      let cg = decodeCGImage(data, maxPixels: maxPixels) else { return nil }
                return (cg, data)
            }.value
            guard let (cg, data) = loaded else { return nil }
            return (UIImage(cgImage: cg), data)

        case .remote(let url, let publicArtwork):
            if publicArtwork, let cached = await ArtworkLoader.shared.image(candidates: [url], size: min(1536, maxPixels), publicArtwork: true) {
                return (cached, nil)
            }
            guard let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http" else {
                return nil
            }
            var request = URLRequest(url: url)
            request.setValue("image/avif,image/webp,image/*,*/*;q=0.8", forHTTPHeaderField: "Accept")
            if let referer = ArtworkReference.referer(for: url) {
                request.setValue(referer, forHTTPHeaderField: "Referer")
            }
            guard let (bytes, response) = try? await session.bytes(for: request),
                  let http = response as? HTTPURLResponse,
                  (200...299).contains(http.statusCode) else {
                return nil
            }
            if http.expectedContentLength > Int64(UserImageCompression.maxSourceBytes) {
                return nil
            }
            var data = Data()
            if http.expectedContentLength > 0 {
                data.reserveCapacity(min(Int(http.expectedContentLength), UserImageCompression.maxSourceBytes))
            }
            do {
                for try await byte in bytes {
                    try Task.checkCancellation()
                    if data.count >= UserImageCompression.maxSourceBytes {
                        return nil
                    }
                    data.append(byte)
                }
            } catch {
                return nil
            }
            guard !data.isEmpty,
                  let img = await decodeDownsampled(data, maxPixels: maxPixels) else {
                return nil
            }
            return (img, data)
        }
    }

    private static func decodeDownsampled(_ data: Data, maxPixels: Int) async -> UIImage? {
        guard let cg = await Task.detached(priority: .userInitiated, operation: {
            decodeCGImage(data, maxPixels: maxPixels)
        }).value else { return nil }
        return UIImage(cgImage: cg)
    }

    nonisolated private static func decodeCGImage(_ data: Data, maxPixels: Int) -> CGImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: max(256, maxPixels),
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            return nil
        }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        if let popover = controller.popoverPresentationController {
            popover.sourceView = controller.view
            popover.sourceRect = CGRect(x: controller.view.bounds.midX, y: controller.view.bounds.midY, width: 0, height: 0)
            popover.permittedArrowDirections = []
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

extension View {
    /// 便捷挂载全屏图片查看器。
    func pisaImageViewer(_ presentation: Binding<PisaImageViewerPresentation?>) -> some View {
        fullScreenCover(item: presentation) { payload in
            PisaImageViewer(items: payload.items, options: payload.options)
        }
    }
}

#Preview("图片查看器") {
    PisaImageViewer(
        items: [
            PisaImageViewerItem(source: .asset("AccountAppIcon"), caption: "示例封面预览 1"),
            PisaImageViewerItem(source: .asset("AccountAppIcon"), caption: "示例封面预览 2")
        ],
        options: .init(title: "查看图片", allowsSaveToPhotos: true, allowsShare: true)
    )
}
