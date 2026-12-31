import SwiftUI
import UIKit

struct RedemptionCenterView: View {
    let isCard: Bool
    @Environment(RedemptionStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.isPhoneLayoutPreview) private var phonePreview
    @FocusState private var inputFocused: Bool
    @State private var code = ""
    @State private var feedback: String?
    @State private var succeeded = false
    @State private var page: Page = .entry

    private enum Page {
        case entry, rules, history

        var title: String {
            switch self {
            case .entry: "兑换码中心"
            case .rules: "兑换码使用说明"
            case .history: "兑换记录"
            }
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: page.title, showsClose: isCard && page == .entry, titleIdentifier: "accountFeature.title", backIdentifier: "accountFeature.back", onBack: back) {
                if inputFocused {
                    Button("完成") { inputFocused = false }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PisaTheme.brand)
                        .accessibilityIdentifier("redemption.done")
                }
            }
            Group {
                switch page {
                case .entry:
                    if UIDevice.current.userInterfaceIdiom == .phone || phonePreview {
                        ScrollView { entry }
                            .scrollDismissesKeyboard(.interactively)
                            .frame(idealHeight: 250, maxHeight: 320)
                    } else {
                        entry
                    }
                case .rules:
                    ScrollView { rules }
                        .frame(idealHeight: 250, maxHeight: isCard ? 310 : .infinity)
                case .history:
                    ScrollView { history }
                        .frame(idealHeight: 250, maxHeight: isCard ? 360 : .infinity)
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 22)

            if !isCard { Spacer(minLength: 0) }
        }
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .frame(maxWidth: .infinity, alignment: .top)
    }

    private var entry: some View {
        VStack(spacing: 14) {
            HStack(spacing: 4) {
                TextField("请输入兑换码", text: $code)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .focused($inputFocused)
                    .submitLabel(.done)
                    .onSubmit { inputFocused = false }
                    .onChange(of: code) { _, _ in feedback = nil }
                    .accessibilityIdentifier("redemption.code")
                    .padding(.leading, 14)
                if !code.isEmpty {
                    Button {
                        code = ""
                    } label: {
                        PisaIcon("xmark.circle.fill", size: 20)
                            .frame(width: 38, height: 48)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(PisaTheme.secondary)
                    .accessibilityLabel("清空兑换码")
                    .accessibilityIdentifier("redemption.clear")
                }
                Button(action: pasteCode) {
                    PisaIcon("clipboard", size: 22)
                        .frame(width: 42, height: 48)
                }
                .buttonStyle(.plain)
                .foregroundStyle(PisaTheme.secondary)
                .accessibilityLabel("粘贴兑换码")
                .accessibilityIdentifier("redemption.paste")
            }
            .frame(minHeight: 54)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 14))
            .overlay {
                RoundedRectangle(cornerRadius: 14)
                    .strokeBorder(inputFocused ? PisaTheme.brand : PisaTheme.tertiary.opacity(0.24), lineWidth: 1)
                    .allowsHitTesting(false)
            }

            if let feedback {
                PisaMessageText(message: .init(feedback, tone: succeeded ? .success : .error))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("redemption.feedback")
            }

            PisaActionButton(title: "兑换", height: 46, action: redeem)
            .accessibilityIdentifier("redemption.submit")

            HStack {
                Button { show(.rules) } label: { linkLabel("说明") }
                    .accessibilityIdentifier("redemption.rules")
                Button { show(.history) } label: { linkLabel("记录") }
                    .accessibilityIdentifier("redemption.history")
            }
            .buttonStyle(.plain)
            .foregroundStyle(PisaTheme.brand)

            Text("当前为模拟兑换，测试兑换码见说明")
                .font(.caption)
                .foregroundStyle(PisaTheme.tertiary)
        }
        .padding(.top, 8)
    }

    private func linkLabel(_ title: String) -> some View {
        HStack(spacing: 5) {
            Text(title).font(.subheadline.weight(.medium))
            PisaIcon("chevron.right", size: 14)
        }
        .frame(maxWidth: .infinity, minHeight: 40)
        .contentShape(Rectangle())
    }

    private var rules: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("兑换码须为 4–32 位字母、数字、下划线或短横线。每个兑换码只能使用一次。")
                .font(.subheadline)
            Text("模拟兑换码").font(.headline)
            sampleRow(code: "PISA-VIP7", reward: "7 天 VIP")
            sampleRow(code: "PISA-QUOTA10", reward: "10 次额外下载次数")
            Text("模拟权益只用于界面预览，无真实权益变更。")
                .font(.footnote)
                .foregroundStyle(PisaTheme.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 6)
    }

    private func sampleRow(code: String, reward: String) -> some View {
        Button {
            self.code = code
            show(.entry)
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 5) {
                    Text(code).font(.subheadline.monospaced().weight(.semibold))
                    Text(reward).font(.caption).foregroundStyle(PisaTheme.secondary)
                }
                Spacer()
                Text("使用").font(.subheadline.weight(.semibold)).foregroundStyle(PisaTheme.brand)
            }
            .padding(12)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("redemption.sample.\(code)")
    }

    private var history: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("共 \(store.records.count) 条")
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
            if store.records.isEmpty {
                ContentUnavailableView("暂无兑换记录", systemImage: "clock.arrow.circlepath")
            } else {
                ForEach(store.records) { record in
                    HStack(alignment: .top, spacing: 12) {
                        VStack(alignment: .leading, spacing: 5) {
                            Text(record.reward.title).font(.subheadline.weight(.semibold))
                            Text(record.code).font(.caption).foregroundStyle(PisaTheme.secondary)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: 5) {
                            Text(record.reward.amount).font(.subheadline.weight(.semibold))
                                .foregroundStyle(FeatureTone.emerald.accent)
                            Text(record.createdAt.formatted(.dateTime.month().day().hour().minute().locale(Locale(identifier: "zh_CN"))))
                                .font(.caption2)
                                .foregroundStyle(PisaTheme.secondary)
                        }
                    }
                    .padding(.vertical, 9)
                    .accessibilityElement(children: .combine)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 6)
    }

    private func back() {
        if page == .entry { dismiss() }
        else { show(.entry) }
    }

    private func show(_ next: Page) {
        inputFocused = false
        withAnimation(.easeInOut(duration: 0.18)) { page = next }
    }

    private func pasteCode() {
        guard let text = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else {
            succeeded = false
            feedback = "剪贴板没有可用文本"
            return
        }
        code = text
        feedback = nil
    }

    private func redeem() {
        inputFocused = false
        switch store.redeem(code) {
        case .success(let reward):
            succeeded = true
            feedback = reward.successMessage
        case .failure(let message):
            succeeded = false
            feedback = message
        }
    }
}
