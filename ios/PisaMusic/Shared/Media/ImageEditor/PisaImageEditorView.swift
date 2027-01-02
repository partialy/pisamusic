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
    @State private var histories: [Int: PisaImageEditHistory] = [:]
    @State private var loadRevision = UUID()
    @State private var isVisible = false
    @State private var didApplyInitialTool = false
    @State private var actionTask: Task<Void, Never>?
    @State private var exportTask: Task<Void, Never>?
    @State private var currentIndex: Int
    @State private var boundIndex: Int?
    @State private var selectedColorIndex = PisaImageEditorPalette.defaultDoodleColorIndex
    @State private var selectedMosaicLevel = PisaImageEditorPalette.defaultMosaicLevel
    @State private var sendOriginal: Bool
    @State private var isLoading = true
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

    private var isBusy: Bool { isLoading || isExporting || actionTask != nil }
    private var isReady: Bool { boundIndex == currentIndex && !isBusy }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                ZStack {
                    PisaImageEditorCanvasRepresentable(controller: canvas)
                        .opacity(boundIndex == currentIndex ? 1 : 0)
                        .allowsHitTesting(isReady)

                    if isBusy {
                        VStack(spacing: 10) {
                            ProgressView()
                                .tint(.white)
                                .scaleEffect(1.2)
                            Text(isExporting ? "正在导出…" : (isLoading ? "正在加载图片…" : "正在处理图片…"))
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.85))
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 16)
                        .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 14))
                    } else if boundIndex != currentIndex {
                        Button("图片加载失败，点击重试") { loadRevision = UUID() }
                            .foregroundStyle(.white)
                            .buttonStyle(.plain)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                if request.sources.count > 1 {
                    thumbnailStrip.disabled(isBusy)
                }

                subBar.disabled(!isReady)

                if canvas.toolMode != .crop {
                    mainToolbar
                }
            }
        }
        .statusBarHidden(true)
        .pisaToast($notice, identifier: "imageEditor.toast", topInset: 64)
        .onAppear { isVisible = true }
        .onChange(of: canvas.historyRevision) { _, _ in saveCurrentHistory() }
        .task {
            _ = try? await ImageProcessingTask.run { PisaImageEditorRenderer.cleanupTemporaryExports() }
        }
        .task(id: "\(currentIndex)|\(loadRevision)") {
            canvas.cropAspectRatio = request.cropAspectRatio
            canvas.doodleColorHex = PisaImageEditorPalette.doodleColors[selectedColorIndex]
            canvas.mosaicWidthFraction = PisaImageEditorPalette.mosaicWidthFractions[selectedMosaicLevel]
            guard !request.sources.isEmpty else { dismiss(); return }
            await loadImage(at: currentIndex)
        }
        .onDisappear {
            isVisible = false
            actionTask?.cancel()
            exportTask?.cancel()
            boundIndex = nil
            canvas.clear()
        }
    }

    // MARK: - 顶部栏

    private var topBar: some View {
        HStack(spacing: 12) {
            Button {
                if isExporting {
                    exportTask?.cancel()
                    dismiss()
                    return
                }
                actionTask?.cancel()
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
                    runEdit { try await canvas.resetToOriginal() }
                }
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.white.opacity(0.9))
                .padding(.horizontal, 12)
                .frame(height: 36)
                .background(.white.opacity(0.14), in: Capsule())
                .disabled(!isReady)
                .accessibilityIdentifier("imageEditor.reset")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    // MARK: - 多图缩略图切换条

    private var thumbnailStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 8) {
                ForEach(Array(request.sources.enumerated()), id: \.offset) { index, url in
                    let isSelected = index == currentIndex
                    let history = histories[index]
                    let isEdited = history?.isEdited == true
                    Button {
                        guard index != currentIndex, !isBusy else { return }
                        if canvas.toolMode == .crop { canvas.toolMode = .none }
                        saveCurrentHistory()
                        boundIndex = nil
                        canvas.clear()
                        isLoading = true
                        currentIndex = index
                    } label: {
                        ZStack(alignment: .topTrailing) {
                            PisaImageEditorThumbnail(url: url, history: history, validateUploadLimits: request.validateUploadLimits)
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
                    runEdit { try await canvas.rotateClockwise90() }
                }
                Spacer()
                cropBarButton(title: "重置", symbol: "arrow.counterclockwise") {
                    canvas.resetCropBox()
                }
                Spacer()
                cropBarButton(title: "应用", symbol: "checkmark", emphasized: true) {
                    runEdit(exitCrop: true) { try await canvas.applyCurrentCrop() }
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
            runEdit { try await canvas.undo() }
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
        let ready = isReady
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
                .disabled(!ready)
                .accessibilityIdentifier("imageEditor.originalToggle")
            }

            Button {
                guard ready else { return }
                startExport()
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

    private func saveCurrentHistory() {
        guard let index = boundIndex, let history = canvas.exportHistory() else { return }
        histories[index] = history
    }

    private func loadImage(at index: Int) async {
        guard request.sources.indices.contains(index) else { return }
        isLoading = true
        boundIndex = nil
        canvas.clear()
        let url = request.sources[index]
        let history = histories[index] ?? PisaImageEditHistory()
        let validate = request.validateUploadLimits
        defer {
            if !Task.isCancelled && currentIndex == index { isLoading = false }
        }
        do {
            let snapshot = try await ImageProcessingTask.run {
                try PisaImageEditorRenderer.restore(from: url, history: history, validateUploadLimits: validate)
            }
            try Task.checkCancellation()
            guard currentIndex == index, isVisible else { return }
            boundIndex = index
            canvas.bindSnapshot(snapshot)
            if !didApplyInitialTool {
                didApplyInitialTool = true
                applyInitialToolIfNeeded()
            }
        } catch is CancellationError {
            return
        } catch {
            guard currentIndex == index, isVisible, !Task.isCancelled else { return }
            notice = .init("图片加载失败，请重试", tone: .error)
        }
    }

    private func runEdit(exitCrop: Bool = false, _ edit: @escaping @MainActor () async throws -> Bool) {
        guard isReady else { return }
        actionTask = Task {
            defer { actionTask = nil }
            do {
                _ = try await edit()
                try Task.checkCancellation()
                guard isVisible else { return }
                saveCurrentHistory()
                if exitCrop { canvas.toolMode = .none }
            } catch is CancellationError {
                return
            } catch {
                if isVisible && !Task.isCancelled { notice = .init("图片处理失败，请重试", tone: .error) }
            }
        }
    }

    private func startExport() {
        guard isReady, exportTask == nil else { return }
        saveCurrentHistory()
        isExporting = true
        let sources = request.sources
        let histories = histories
        let originalFlag = sendOriginal
        let validate = request.validateUploadLimits

        exportTask = Task {
            defer { isExporting = false; exportTask = nil }
            do {
                let items = try await PisaImageEditorRenderer.exportBatch(sources: sources, histories: histories, validateUploadLimits: validate)
                guard !Task.isCancelled, isVisible else {
                    await PisaImageEditorRenderer.discardCancelledExports(items)
                    return
                }
                onComplete(PisaImageEditorResult(items: items, sendOriginal: originalFlag))
                dismiss()
            } catch is CancellationError {
                return
            } catch {
                if isVisible && !Task.isCancelled {
                    notice = .init("图片导出失败，请检查所选图片后重试", tone: .error)
                }
            }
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

/// 缩略图仅在可见单元格中按需生成，切换图片时不会保存完整工作图。
private struct PisaImageEditorThumbnail: View {
    let url: URL
    let history: PisaImageEditHistory?
    let validateUploadLimits: Bool
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Color.white.opacity(0.12)
            }
        }
        .task(id: history?.revision) {
            let sourceURL = url
            let history = history
            let validate = validateUploadLimits
            do {
                let thumbnail = try await PisaImageEditorThumbnailWorker.shared.thumbnail(url: sourceURL, history: history, validateUploadLimits: validate)
                try Task.checkCancellation()
                image = UIImage(cgImage: thumbnail)
            } catch {
                if !Task.isCancelled { image = nil }
            }
        }
        .onDisappear { image = nil }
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
