import SwiftUI

/// 类 Apple Music 胶囊滑条（进度条与媒体音量条共用）：
/// - 禁用点击跳转：轻点仅平滑放大后回弹，不改变当前值；
/// - 按下缓慢增粗（6pt → 12.5pt），水平拖动超过阈值后按相对位移连续调节；
/// - 松手或取消平滑回弹至默认细胶囊形态。
struct AppleCapsuleSlider: View {
    let value: Double
    var isEnabled: Bool = true
    var onTouchActiveChanged: ((Bool) -> Void)? = nil
    var onScrubStart: ((Double) -> Void)? = nil
    var onScrubMove: ((Double) -> Void)? = nil
    var onScrubEnd: ((Double) -> Void)? = nil

    @State private var isPressed = false
    @State private var isDragging = false
    @State private var dragStartValue: Double = 0
    @State private var dragValue: Double = 0
    @GestureState private var isTouchInFlight = false

    private let collapsedHeight: CGFloat = 6
    private let expandedHeight: CGFloat = 12.5
    private let touchSlop: CGFloat = 6

    var body: some View {
        GeometryReader { proxy in
            let width = max(proxy.size.width, 1)
            let displayValue = min(1, max(0, isDragging ? dragValue : value))
            let trackHeight = isPressed || isDragging ? expandedHeight : collapsedHeight
            let radius = trackHeight * 0.5
            let disabledScale = isEnabled ? 1.0 : 0.45

            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color.white.opacity((isPressed || isDragging ? 0.34 : 0.24) * disabledScale))
                    .frame(height: trackHeight)

                Capsule()
                    .fill(Color.white.opacity((isPressed || isDragging ? 1.0 : 0.80) * disabledScale))
                    .frame(width: max(0, width * displayValue), height: trackHeight)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
            .clipShape(RoundedRectangle(cornerRadius: radius))
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0, coordinateSpace: .local)
                    .updating($isTouchInFlight) { _, active, _ in active = true }
                    .onChanged { gesture in
                        guard isEnabled else { return }
                        if !isPressed {
                            isPressed = true
                            dragStartValue = min(1, max(0, value))
                            dragValue = dragStartValue
                            onTouchActiveChanged?(true)
                        }
                        let dx = gesture.translation.width
                        let dy = gesture.translation.height
                        if !isDragging {
                            if abs(dx) >= touchSlop && abs(dx) >= abs(dy) * 0.7 {
                                isDragging = true
                                dragStartValue = min(1, max(0, value))
                                dragValue = dragStartValue
                                onScrubStart?(dragStartValue)
                            } else {
                                return
                            }
                        }
                        let next = min(1, max(0, dragStartValue + Double(dx / width)))
                        if abs(next - dragValue) >= 0.0005 {
                            dragValue = next
                            onScrubMove?(next)
                        }
                    }
                    .onEnded { _ in
                        guard isPressed || isDragging else { return }
                        let wasDragging = isDragging
                        let finalValue = dragValue
                        isPressed = false
                        isDragging = false
                        if wasDragging {
                            onScrubEnd?(finalValue)
                        }
                        onTouchActiveChanged?(false)
                    }
            )
            .animation(.easeOut(duration: isPressed || isDragging ? 0.26 : 0.22), value: isPressed || isDragging)
        }
        .frame(height: 28)
        .onChange(of: isTouchInFlight) { _, active in
            guard !active else { return }
            Task { @MainActor in
                await Task.yield()
                if !isTouchInFlight { cancelTouch() }
            }
        }
        .onDisappear { cancelTouch() }
        .accessibilityElement(children: .ignore)
        .accessibilityValue("\(Int(round(min(1, max(0, value)) * 100)))%")
    }

    private func cancelTouch() {
        guard isPressed else { return }
        isPressed = false
        isDragging = false
        onTouchActiveChanged?(false)
    }
}
