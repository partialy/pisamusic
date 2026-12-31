import SwiftUI

/// 本地组件验收入口，所有示例仅修改当前演示状态。
struct DeveloperComponentsView: View {
    private enum ModalSample: String, Identifiable {
        case compact, form

        var id: Self { self }
        var title: String { self == .compact ? "紧凑弹窗" : "表单弹窗" }
    }

    @Environment(PisaCardNotificationCenter.self) private var notifications
    @FocusState private var inputFocused: Bool
    @State private var input = ""
    @State private var promptText = ""
    @State private var isPromptPresented = false
    @State private var isPopoverPresented = false
    @State private var modal: ModalSample?
    @State private var dialog: PisaDialog?
    @State private var toast: PisaMessage?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("通用组件")
                    .font(.title2.bold())
                Text("在当前设备上检查液态玻璃、原生弹层、完整点击区域和消息交互。")
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)

                section("弹层与对话框") {
                    sampleButton("紧凑弹窗") { modal = .compact }
                    sampleButton("表单弹窗") { modal = .form }
                    sampleButton("锚点浮动卡片") { isPopoverPresented = true }
                        .popover(isPresented: $isPopoverPresented) {
                            VStack(alignment: .leading, spacing: 14) {
                                Text("浮动卡片").font(.headline)
                                Text("点击卡片外部或下方按钮关闭。")
                                    .font(.subheadline)
                                    .foregroundStyle(PisaTheme.secondary)
                                PisaActionButton(title: "关闭", style: .secondary) {
                                    isPopoverPresented = false
                                }
                            }
                            .padding(20)
                            .frame(idealWidth: 280, maxWidth: 300)
                            .pisaPopoverSurface(keepsPopoverInCompact: true)
                        }
                    sampleButton("普通确认") {
                        dialog = PisaDialog(title: "确认操作", message: "这是一条普通确认对话框。") {
                            showToast("已确认", tone: .success)
                        }
                    }
                    sampleButton("危险操作确认", style: .destructive) {
                        dialog = PisaDialog(
                            title: "移除示例",
                            message: "确认移除此演示项目？",
                            confirmTitle: "移除",
                            destructive: true
                        ) { showToast("已完成模拟移除", tone: .success) }
                    }
                    sampleButton("单按钮提示") {
                        dialog = PisaDialog(title: "操作提示", message: "这是一条原生消息对话框。", cancelTitle: nil) {}
                    }
                    sampleButton("文本输入对话框") {
                        promptText = ""
                        isPromptPresented = true
                    }
                    .pisaTextPrompt("输入文本", isPresented: $isPromptPresented, text: $promptText, placeholder: "示例文本") { value in
                        showToast(value.isEmpty ? "未输入内容" : "已输入：\(value)")
                    }
                }

                section("卡片通知") {
                    sampleButton("信息通知") { postCard("消息通知", message: "这是一条使用系统玻璃材质的卡片通知。", tone: .info) }
                    sampleButton("成功通知") { postCard("操作成功", message: "模拟任务已完成，卡片将在数秒后自动关闭。", tone: .success) }
                    sampleButton("警告通知") { postCard("需要关注", message: "模拟提醒，请检查当前设置。", tone: .warning) }
                    sampleButton("错误通知") { postCard("操作失败", message: "这是一条模拟错误通知。", tone: .error) }
                    sampleButton("常驻通知 · 带操作") {
                        notifications.post(PisaCardNotification(
                            title: "待处理消息",
                            message: "点击查看或右上角关闭，卡片会持续显示。",
                            duration: nil,
                            actionTitle: "查看",
                            onAction: { showToast("已执行通知操作", tone: .success) }
                        ))
                    }
                    sampleButton("连续通知") {
                        postCard("第一条通知", message: "关闭后将显示下一条通知。", tone: .info)
                        postCard("第二条通知", message: "通知按顺序展示。", tone: .success)
                    }
                    sampleButton("清空通知") { notifications.clear() }
                }

                section("短暂消息与表单反馈") {
                    sampleButton("普通提示") { showToast("普通提示") }
                    sampleButton("成功提示") { showToast("操作成功", tone: .success) }
                    sampleButton("警告提示") { showToast("请检查输入", tone: .warning) }
                    sampleButton("错误提示") { showToast("操作失败", tone: .error) }
                    PisaMessageText(message: PisaMessage("普通说明"))
                    PisaMessageText(message: PisaMessage("保存成功", tone: .success))
                    PisaMessageText(message: PisaMessage("请检查输入", tone: .warning))
                    PisaMessageText(message: PisaMessage("操作失败", tone: .error))
                }

                section("按钮与输入框") {
                    PisaInputRow(symbol: "person.crop.circle", focused: inputFocused) {
                        TextField("输入示例", text: $input)
                            .focused($inputFocused)
                    }
                    PisaActionButton(title: "主要操作") { showToast("已点击主要操作") }
                    PisaActionButton(title: "次要操作", style: .secondary) { showToast("已点击次要操作") }
                    PisaActionButton(title: "危险操作", style: .destructive) { showToast("已点击危险操作", tone: .warning) }
                    PisaActionButton(title: "禁用状态") {}
                        .disabled(true)
                }
            }
            .frame(maxWidth: 640)
            .padding(20)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .pisaDialog($dialog)
        .pisaToast($toast, identifier: "developer.toast", topInset: 12)
        .sheet(item: $modal) { sample in
            PisaModal(size: sample == .compact ? .compact : .form) {
                DeveloperModalSample(title: sample.title)
            }
        }
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.headline)
                .padding(.bottom, 4)
            content()
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PisaTheme.canvas.opacity(0.88), in: RoundedRectangle(cornerRadius: 22))
    }

    private func sampleButton(_ title: String, style: PisaActionButton.Style = .secondary, action: @escaping () -> Void) -> some View {
        PisaActionButton(title: title, style: style, height: 44, action: action)
    }

    private func postCard(_ title: String, message: String, tone: PisaMessage.Tone) {
        notifications.post(PisaCardNotification(title: title, message: message, tone: tone))
    }

    private func showToast(_ text: String, tone: PisaMessage.Tone = .info) {
        toast = PisaMessage(text, tone: tone)
    }
}

private struct DeveloperModalSample: View {
    let title: String
    @Environment(\.dismiss) private var dismiss
    @State private var enabled = true

    var body: some View {
        VStack(spacing: 16) {
            PisaModalHeader(title: title, onBack: { dismiss() }) { EmptyView() }
            VStack(alignment: .leading, spacing: 16) {
                Text("系统自适应弹层")
                    .font(.headline)
                Toggle("示例开关", isOn: $enabled)
                PisaActionButton(title: "完成") { dismiss() }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 20)
        }
        .tint(PisaTheme.brand)
    }
}
