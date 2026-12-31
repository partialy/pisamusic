import SwiftUI
import CoreImage
import CoreImage.CIFilterBuiltins

struct ThirdPartyLoginView: View {
    let request: ThirdPartyLoginRequest
    let onAuthorized: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(ThirdPartyAccountStore.self) private var store
    @FocusState private var focused: Field?
    @State private var form: ThirdPartyLoginState

    private enum Field: Hashable { case phone, code }

    init(request: ThirdPartyLoginRequest, onAuthorized: @escaping () -> Void) {
        self.request = request
        self.onAuthorized = onAuthorized
        _form = State(initialValue: ThirdPartyLoginState(provider: request.provider, method: request.method))
    }

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: "\(request.provider.title)登录", titleIdentifier: "thirdParty.login.title",
                            backIdentifier: "thirdParty.login.close", onBack: { dismiss() }) {
                if focused != nil {
                    Button("完成") { focused = nil }
                        .font(.subheadline.weight(.semibold))
                        .accessibilityIdentifier("thirdParty.login.doneEditing")
                } else {
                    ThirdPartySourceBadge(provider: request.provider)
                }
            }

            ScrollView {
                VStack(spacing: 16) {
                    Text("当前仅模拟登录交互，无需真实账号或凭据。")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    if !form.nativeMethods.isEmpty {
                        Picker("登录方式", selection: Binding(
                            get: { form.method },
                            set: { changeMethod($0) }
                        )) {
                            ForEach(form.nativeMethods) { method in
                                Text(method.rawValue).tag(method)
                            }
                            if let fallback = form.fallbackMethod {
                                Text(fallback.rawValue).tag(fallback)
                            }
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("thirdParty.login.method")
                    }

                    switch form.method {
                    case .qr: qrContent
                    case .sms: smsContent
                    case .web: webContent
                    case .klAuto: klAutoContent
                    }
                }
                .padding(.horizontal, 24)
                .padding(.top, 8)
                .padding(.bottom, 12)
                .frame(maxWidth: 460)
                .frame(maxWidth: .infinity)
            }
            .frame(idealHeight: form.nativeMethods.isEmpty ? 210 : 350, maxHeight: 400)
            .scrollBounceBehavior(.basedOnSize)
            .scrollDismissesKeyboard(.interactively)

            footer
                .frame(maxWidth: 460)
                .padding(.horizontal, 24)
                .padding(.top, 8)
                .padding(.bottom, 20)
        }
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .onChange(of: form.sms.identifier) { _, _ in form.sms.contactChanged() }
    }

    private var qrContent: some View {
        VStack(spacing: 12) {
            if let payload = form.qrPayload {
                VStack(spacing: 10) {
                    Text(form.qrStage == .scanned ? "已扫码，请确认登录" : "等待扫码")
                        .font(.headline)
                    MockLoginQRCode(payload: payload)
                        .frame(width: 152, height: 152)
                        .padding(10)
                        .background(.white, in: RoundedRectangle(cornerRadius: 14))
                    Text("模拟二维码，仅用于预览")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 18))
            } else {
                VStack(spacing: 10) {
                    PisaIcon("qrcode.viewfinder", size: 52)
                        .foregroundStyle(PisaTheme.brand)
                    Text("扫码登录").font(.headline)
                    Text("点击下方按钮获取登录二维码")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 18))
            }
        }
    }

    private var smsContent: some View {
        VStack(spacing: 12) {
            PisaInputRow(symbol: "phone", focused: focused == .phone) {
                TextField("请输入手机号", text: $form.sms.identifier)
                    .keyboardType(.phonePad)
                    .focused($focused, equals: .phone)
                    .accessibilityIdentifier("thirdParty.login.phone")
            }
            PisaInputRow(symbol: "checkmark.shield", focused: focused == .code) {
                TextField("请输入验证码", text: $form.sms.code)
                    .keyboardType(.numberPad)
                    .focused($focused, equals: .code)
                    .accessibilityIdentifier("thirdParty.login.code")
                TimelineView(.periodic(from: .now, by: 1)) { timeline in
                    let remaining = form.sms.remainingSeconds(at: timeline.date)
                    Button(remaining > 0 ? "\(remaining)s" : "获取验证码") {
                        form.sms.sendCode()
                        focused = nil
                    }
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .frame(minHeight: 44)
                    .foregroundStyle(remaining > 0 ? PisaTheme.tertiary : PisaTheme.brand)
                    .buttonStyle(.plain)
                    .disabled(remaining > 0)
                    .accessibilityIdentifier("thirdParty.login.sendCode")
                }
            }
            if let message = form.sms.message {
                PisaMessageText(message: .init(message.text, tone: message.isError ? .error : .info))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("thirdParty.login.feedback")
            }
        }
    }

    private var webContent: some View {
        VStack(spacing: 14) {
            VStack(spacing: 10) {
                PisaIcon("safari", size: 48)
                    .foregroundStyle(PisaTheme.brand)
                Text("\(request.provider.title)网页登录").font(.headline)
                Text("模拟完成网页登录后导入账号。")
                    .font(.caption)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 22)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 18))
        }
    }

    private var klAutoContent: some View {
        VStack(spacing: 14) {
            HStack(spacing: 12) {
                ThirdPartySourceBadge(provider: request.provider, large: true)
                VStack(alignment: .leading, spacing: 5) {
                    Text("概念版模拟账号").font(.headline)
                    Text("来自 KLAUTO 的预览资料")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer()
            }
            .padding(14)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 14))
        }
    }

    @ViewBuilder
    private var footer: some View {
        switch form.method {
        case .qr:
            if form.qrStage == .idle {
                PisaActionButton(title: "获取二维码") { form.generateQR() }
                    .accessibilityIdentifier("thirdParty.login.getQR")
            } else {
                HStack(spacing: 12) {
                    PisaActionButton(title: "刷新二维码", style: .secondary) { form.generateQR() }
                        .accessibilityIdentifier("thirdParty.login.refreshQR")
                    if form.qrStage == .scanned {
                        PisaActionButton(title: "确认登录", action: authorize)
                            .accessibilityIdentifier("thirdParty.login.confirm")
                    } else {
                        PisaActionButton(title: "模拟扫码") { form.simulateScan() }
                            .accessibilityIdentifier("thirdParty.login.scan")
                    }
                }
            }
        case .sms:
            PisaActionButton(title: "确认登录") {
                focused = nil
                if form.submitSMS() { authorize() }
            }
            .accessibilityIdentifier("thirdParty.login.confirmSMS")
        case .web:
            PisaActionButton(title: "模拟完成网页登录", action: authorize)
                .accessibilityIdentifier("thirdParty.login.web")
        case .klAuto:
            PisaActionButton(title: "导入模拟账号", action: authorize)
                .accessibilityIdentifier("thirdParty.login.klImport")
        }
    }

    private func changeMethod(_ method: ThirdPartyLoginMethod) {
        focused = nil
        form.switchMethod(method)
    }

    private func authorize() {
        focused = nil
        store.signIn(request.provider)
        onAuthorized()
        dismiss()
    }
}

/// 仅编码本地模拟文本，避免出现可以真实授权的二维码。
private struct MockLoginQRCode: View {
    let payload: String

    var body: some View {
        if let image = makeImage() {
            Image(decorative: image, scale: 1)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .accessibilityLabel("模拟登录二维码")
        } else {
            PisaIcon("qrcode.viewfinder", size: 64)
                .foregroundStyle(PisaTheme.secondary)
        }
    }

    private func makeImage() -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(payload.utf8)
        guard let output = filter.outputImage else { return nil }
        return CIContext().createCGImage(output, from: output.extent)
    }
}
