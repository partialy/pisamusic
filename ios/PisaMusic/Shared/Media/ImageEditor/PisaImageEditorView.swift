import SwiftUI
import UIKit
import CoreGraphics

/// 通用全屏图片编辑器（对齐 Android `PmImageEditorActivity` 并支持固定裁剪比例锁定）：
/// - 涂鸦（7 色调色盘 + 逐步撤销）、马赛克打码（小/中/大 3 档 + 逐步撤销）；
/// - 自由或固定比例裁剪（九宫格辅助线 + 四角/四边/平移）+ 顺时针 90° 旋转；
/// - 多图缩略图切换（独立编辑态、已编辑蓝点标识）+ 可选「原图」开关。
struct PisaImageEditorView: View {
    let request: PisaImageEditorRequest
    let onComplete: (PisaImageEditorResult) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var canvas = PisaImageEditorCanvasController()
    @State private var snapshots: [Int: PisaImageEditSnapshot] = [:]
    @State private var thumbnails: [Int: UIImage] = [:]
    @State private var currentIndex: Int
    @State private var boundIndex: Int?
    @State private var selectedColorIndex = PisaImageEditorPalette.defaultDoodleColorIndex
    @State private var selectedMosaicLevel = PisaImageEditorPalette.defaultMosaicLevel
    @State private var sendOriginal: Bool
    @State private var isLoading = false
    @State private var isExporting = false
    @State private var notice: PisaMessage?

    init(request: PisaImageEditorRequest, onComplete: @escaping (PisaImageEditorResult) -> Void) {
        self.request = request
        self.onComplete = onComplete
        let clamped = request.sources.isEmpty ? 0 : min(request.initialIndex, request.sources.count - 1)
        _currentIndex = State(initialValue: clamped)
        _sendOriginal = State(initialValue: request.initialSendOriginal)
    }

    private var confirmTitle: String {
        request.sources.count > 1 ? "\(request.confirmButtonText) (\(request.sources.count))" : request.confirmButtonText
    }

    private var titleText: String {
        request.sources.count > 1 ? "\(currentIndex + 1) / \(request.sources.count)" : "编辑图片"
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                ZStack {
                    PisaImageEditorCanvasRepresentable(controller: canvas)
                        .opacity(boundIndex == currentIndex ? 1 : 0)

                    if isLoading || isExporting {
                        VStack(spacing: 10) {
                            ProgressView()
                                .tint(.white)
                                .scaleEffect(1.2)
                            Text(isExporting ? "正在导出…" : "正在加载图片…")
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.85))
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 16)
                        .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 14))
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                if request.sources.count > 1 {
                    thumbnailStrip
                }

                subBar

                if canvas.toolMode != .crop {
                    mainToolbar
                }
            }
        }
        .statusBarHidden(true)
        .pisaToast($notice, identifier: "imageEditor.toast", topInset: 64)
        .task {
            Task.detached(priority: .background) {
                PisaImageEditorRenderer.cleanupTemporaryExports()
            }
            canvas.cropAspectRatio = request.cropAspectRatio
            canvas.doodleColorHex = PisaImageEditorPalette.doodleColors[selectedColorIndex]
            canvas.mosaicWidthFraction = PisaImageEditorPalette.mosaicWidthFractions[selectedMosaicLevel]
            canvas.onStateChanged = {
                saveCurrentSnapshot()
            }
            if request.sources.isEmpty {
                dismiss()
                return
            }
            if request.sources.count > 1 {
                preloadThumbnails()
            }
            await loadImage(at: currentIndex)
            applyInitialToolIfNeeded()
        }
    }

    // MARK: - 顶部栏

    private var topBar: some View {
        HStack(spacing: 12) {
            Button {
                guard !isExporting else { return }
                if canvas.toolMode == .crop {
                    canvas.resetCropBox()
                    canvas.toolMode = .none
                } else {
                    dismiss()
                }
            } label: {
                Image(systemName: canvas.toolMode == .crop ? "chevron.left" : "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.14), in: Circle())
            }
            .accessibilityLabel("取消")
            .accessibilityIdentifier("imageEditor.close")

            Text(titleText)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(.white)

            Spacer(minLength: 8)

            if boundIndex == currentIndex && canvas.isEdited && canvas.toolMode != .crop {
                Button("还原") {
                    guard !isExporting else { return }
                    if canvas.resetToOriginal() {
                        saveCurrentSnapshot()
                    }
                }
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.white.opacity(0.9))
                .padding(.horizontal, 12)
                .frame(height: 36)
                .background(.white.opacity(0.14), in: Capsule())
                .accessibilityIdentifier("imageEditor.reset")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    // MARK: - 多图缩略图切换条

    private var thumbnailStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(Array(request.sources.enumerated()), id: \.offset) { index, _ in
                    let isSelected = index == currentIndex
                    let isEdited = snapshots[index]?.isEdited == true
                    Button {
                        guard index != currentIndex, !isLoading, !isExporting else { return }
                        if canvas.toolMode == .crop { canvas.toolMode = .none }
                        saveCurrentSnapshot()
                        currentIndex = index
                        Task { await loadImage(at: index) }
                    } label: {
                        ZStack(alignment: .topTrailing) {
                            Group {
                                if let thumb = thumbnails[index] {
                                    Image(uiImage: thumb)
                                        .resizable()
                                        .scaledToFill()
                                } else if let snap = snapshots[index] {
                                    Image(decorative: snap.workingImage, scale: 1)
                                        .resizable()
                                        .scaledToFill()
                                } else {
                                    Color.white.opacity(0.12)
                                }
                            }
                            .frame(width: 48, height: 48)
                            .clipShape(RoundedRectangle(cornerRadius: 8))

                            if isEdited {
                                Circle()
                                    .fill(Color(red: 0.22, green: 0.74, blue: 0.97))
                                    .frame(width: 8, height: 8)
                                    .padding(4)
                            }
                        }
                        .overlay(
                            RoundedRectangle(cornerRadius: 8)
                                .stroke(isSelected ? .white : .clear, lineWidth: 2)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }

    // MARK: - 工具子栏

    @ViewBuilder
    private var subBar: some View {
        switch canvas.toolMode {
        case .doodle:
            HStack(spacing: 12) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(Array(PisaImageEditorPalette.doodleColors.enumerated()), id: \.offset) { idx, hex in
                            let selected = idx == selectedColorIndex
                            Button {
                                selectedColorIndex = idx
                                canvas.doodleColorHex = hex
                            } label: {
                                Circle()
                                    .fill(colorFromHex(hex))
                                    .frame(width: selected ? 26 : 22, height: selected ? 26 : 22)
                                    .overlay(
                                        Circle()
                                            .stroke(selected ? Color.white : Color.white.opacity(0.65), lineWidth: selected ? 3 : 1.5)
                                    )
                                    .frame(width: 32, height: 32)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                undoButton
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

        case .mosaic:
            HStack(spacing: 12) {
                HStack(spacing: 8) {
                    ForEach(Array(["小", "中", "大"].enumerated()), id: \.offset) { level, title in
                        let active = level == selectedMosaicLevel
                        Button {
                            selectedMosaicLevel = level
                            canvas.mosaicWidthFraction = PisaImageEditorPalette.mosaicWidthFractions[level]
                        } label: {
                            Text(title)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(active ? .white : .white.opacity(0.72))
                                .padding(.horizontal, 16)
                                .frame(height: 34)
                                .background(active ? Color.white.opacity(0.22) : .clear, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                Spacer(minLength: 8)
                undoButton
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

        case .crop:
            HStack {
                cropBarButton(title: "取消", symbol: "xmark") {
                    canvas.resetCropBox()
                    canvas.toolMode = .none
                }
                Spacer()
                cropBarButton(title: "旋转90°", symbol: "rotate.right") {
                    if canvas.rotateClockwise90() {
                        saveCurrentSnapshot()
                    }
                }
                Spacer()
                cropBarButton(title: "重置", symbol: "arrow.counterclockwise") {
                    canvas.resetCropBox()
                }
                Spacer()
                cropBarButton(title: "应用", symbol: "checkmark", emphasized: true) {
                    if canvas.applyCurrentCrop() {
                        saveCurrentSnapshot()
                    }
                    canvas.toolMode = .none
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .background(.black.opacity(0.92))

        case .none:
            EmptyView()
        }
    }

    private var undoButton: some View {
        Button {
            if canvas.undo() {
                saveCurrentSnapshot()
            }
        } label: {
            Image(systemName: "arrow.uturn.backward")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 36, height: 36)
                .background(.white.opacity(0.14), in: Circle())
        }
        .disabled(!canvas.canUndo)
        .opacity(canvas.canUndo ? 1 : 0.35)
        .accessibilityLabel("撤销")
    }

    private func cropBarButton(title: String, symbol: String, emphasized: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: symbol)
                    .font(.system(size: 17, weight: .semibold))
                Text(title)
                    .font(.caption2.weight(.medium))
            }
            .foregroundStyle(emphasized ? PisaTheme.brand : .white)
            .frame(minWidth: 56, minHeight: 44)
        }
        .buttonStyle(.plain)
    }

    // MARK: - 底部主工具栏

    private var mainToolbar: some View {
        let ready = boundIndex == currentIndex && !isExporting
        return HStack(spacing: 12) {
            HStack(spacing: 6) {
                if request.enableDoodle {
                    toolButton(symbol: "pencil.tip", label: "涂鸦", active: canvas.toolMode == .doodle, enabled: ready) {
                        canvas.toolMode = canvas.toolMode == .doodle ? .none : .doodle
                    }
                }
                if request.enableMosaic {
                    toolButton(symbol: "squareshape.split.3x3", label: "马赛克", active: canvas.toolMode == .mosaic, enabled: ready) {
                        canvas.toolMode = canvas.toolMode == .mosaic ? .none : .mosaic
                    }
                }
                if request.enableCrop {
                    toolButton(symbol: "crop", label: "裁剪", active: canvas.toolMode == .crop, enabled: ready) {
                        canvas.toolMode = canvas.toolMode == .crop ? .none : .crop
                    }
                }
            }

            Spacer(minLength: 4)

            if request.allowOriginalToggle {
                Button {
                    sendOriginal.toggle()
                } label: {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(sendOriginal ? PisaTheme.brand : .clear)
                            .frame(width: 18, height: 18)
                            .overlay(
                                Circle()
                                    .stroke(sendOriginal ? PisaTheme.brand : .white.opacity(0.75), lineWidth: 1.5)
                            )
                        Text("原图")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(sendOriginal ? .white : .white.opacity(0.8))
                    }
                    .frame(minHeight: 40)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("imageEditor.originalToggle")
            }

            Button {
                guard ready else { return }
                if canvas.toolMode == .crop {
                    canvas.applyCurrentCrop()
                    canvas.toolMode = .none
                }
                saveCurrentSnapshot()
                Task { await exportAndFinish() }
            } label: {
                Text(confirmTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 18)
                    .frame(height: 38)
                    .background(PisaTheme.brand, in: Capsule())
            }
            .disabled(!ready)
            .opacity(ready ? 1 : 0.45)
            .accessibilityIdentifier("imageEditor.confirm")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(.black.opacity(0.92))
    }

    private func toolButton(symbol: String, label: String, active: Bool, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(.white)
                .frame(width: 42, height: 42)
                .background(active ? Color.white.opacity(0.24) : .clear, in: RoundedRectangle(cornerRadius: 12))
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.4)
        .accessibilityLabel(label)
    }

    // MARK: - 加载与导出

    private func applyInitialToolIfNeeded() {
        switch request.initialTool {
        case .crop where request.enableCrop:
            canvas.toolMode = .crop
        case .doodle where request.enableDoodle:
            canvas.toolMode = .doodle
        case .mosaic where request.enableMosaic:
            canvas.toolMode = .mosaic
        case .none:
            if request.cropAspectRatio.ratio != nil && request.enableCrop && !request.enableDoodle && !request.enableMosaic {
                canvas.toolMode = .crop
            }
        default:
            break
        }
    }

    private func saveCurrentSnapshot() {
        guard let index = boundIndex, let snap = canvas.exportSnapshot() else { return }
        let previous = snapshots[index]
        snapshots[index] = snap
        guard request.sources.count > 1 else { return }
        if previous == nil || previous?.workingImage !== snap.workingImage || previous?.strokes != snap.strokes {
            let base = snap.workingImage
            let strokes = snap.strokes
            Task.detached(priority: .utility) {
                guard let composite = PisaImageEditorRenderer.renderComposite(base: base, strokes: strokes) else { return }
                let maxSide = 256
                let w = composite.width
                let h = composite.height
                let thumbCG: CGImage
                if max(w, h) > maxSide,
                   let ctx = CGContext(
                    data: nil,
                    width: w >= h ? maxSide : max(1, Int(CGFloat(w) * CGFloat(maxSide) / CGFloat(h))),
                    height: h >= w ? maxSide : max(1, Int(CGFloat(h) * CGFloat(maxSide) / CGFloat(w))),
                    bitsPerComponent: 8,
                    bytesPerRow: 0,
                    space: CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB(),
                    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                   ) {
                    ctx.interpolationQuality = .medium
                    ctx.draw(composite, in: CGRect(x: 0, y: 0, width: ctx.width, height: ctx.height))
                    thumbCG = ctx.makeImage() ?? composite
                } else {
                    thumbCG = composite
                }
                await MainActor.run {
                    if snapshots[index]?.workingImage === base && snapshots[index]?.strokes == strokes {
                        thumbnails[index] = UIImage(cgImage: thumbCG)
                    }
                }
            }
        }
    }

    private func loadImage(at index: Int) async {
        boundIndex = nil
        if let cached = snapshots[index] {
            boundIndex = index
            canvas.bindSnapshot(cached)
            return
        }
        guard request.sources.indices.contains(index) else { return }
        let url = request.sources[index]
        let validate = request.validateUploadLimits
        isLoading = true
        do {
            let decoded = try await Task.detached(priority: .userInitiated) {
                try PisaImageEditorRenderer.decodeWorkingImage(from: url, validateUploadLimits: validate)
            }.value
            guard currentIndex == index else { return }
            isLoading = false
            let snap = PisaImageEditSnapshot(initialImage: decoded, workingImage: decoded, strokes: [], hasBaseChanges: false)
            snapshots[index] = snap
            boundIndex = index
            canvas.bindSnapshot(snap)
        } catch {
            guard currentIndex == index else { return }
            isLoading = false
            notice = .init("图片加载失败，请重试", tone: .error)
            if request.sources.count <= 1 {
                try? await Task.sleep(for: .milliseconds(900))
                dismiss()
            }
        }
    }

    private func preloadThumbnails() {
        for (idx, url) in request.sources.enumerated() {
            Task.detached(priority: .utility) {
                guard let cg = try? PisaImageEditorRenderer.decodeWorkingImage(from: url, maxLongEdge: 256) else { return }
                await MainActor.run {
                    thumbnails[idx] = UIImage(cgImage: cg)
                }
            }
        }
    }

    private func exportAndFinish() async {
        guard !isExporting else { return }
        isExporting = true
        let sources = request.sources
        let snapCopy = snapshots
        let originalFlag = sendOriginal

        do {
            let items = try await Task.detached(priority: .userInitiated) { () -> [PisaEditedImageItem] in
                var results: [PisaEditedImageItem] = []
                results.reserveCapacity(sources.count)
                for (idx, srcURL) in sources.enumerated() {
                    try Task.checkCancellation()
                    guard let snap = snapCopy[idx], snap.isEdited else {
                        results.append(
                            PisaEditedImageItem(
                                sourceURL: srcURL,
                                outputURL: srcURL,
                                edited: false,
                                width: snapCopy[idx]?.workingImage.width ?? 0,
                                height: snapCopy[idx]?.workingImage.height ?? 0
                            )
                        )
                        continue
                    }
                    guard let composite = PisaImageEditorRenderer.renderComposite(base: snap.workingImage, strokes: snap.strokes) else {
                        throw APIError.imageCompression
                    }
                    let outURL = try PisaImageEditorRenderer.exportImage(composite)
                    results.append(
                        PisaEditedImageItem(
                            sourceURL: srcURL,
                            outputURL: outURL,
                            edited: true,
                            width: composite.width,
                            height: composite.height
                        )
                    )
                }
                return results
            }.value

            isExporting = false
            onComplete(PisaImageEditorResult(items: items, sendOriginal: originalFlag))
            dismiss()
        } catch is CancellationError {
            isExporting = false
        } catch {
            isExporting = false
            notice = .init("图片导出失败，请重试", tone: .error)
        }
    }

    private func colorFromHex(_ hex: UInt32) -> Color {
        Color(
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0
        )
    }
}

extension View {
    /// 便捷挂载全屏图片编辑器。
    func pisaImageEditor(
        _ request: Binding<PisaImageEditorRequest?>,
        onComplete: @escaping (PisaImageEditorResult) -> Void
    ) -> some View {
        fullScreenCover(item: request) { payload in
            PisaImageEditorView(request: payload, onComplete: onComplete)
        }
    }
}

#Preview("图片编辑器") {
    PisaImageEditorView(
        request: .init(sources: [], cropAspectRatio: .square, allowOriginalToggle: true)
    ) { _ in }
}
