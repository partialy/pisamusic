import SwiftUI
import CoreImage
import CoreImage.CIFilterBuiltins
import UIKit

struct ThirdPartyLoginView: View {
    let request: ThirdPartyLoginRequest
    let onAuthorized: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(ThirdPartyAccountStore.self) private var store
    @FocusState private var focused: Field?
    @State private var form: ThirdPartyLoginState
    @State private var pollTask: Task<Void, Never>?
    @State private var webSheetPresented = false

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
                    Text(request.provider.loginNotice)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)

                    if !form.nativeMethods.isEmpty {
                        Picker("登录方式", selection: Binding(
                            get: { form.method },
                            set: { changeMethod($0) }
                        )) {
                            ForEach(form.nativeMethods) { method in
                                Text(method.rawValue).tag(method)
                            }
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("thirdParty.login.method")
                    }

                    if let feedback = form.feedback {
                        PisaMessageText(message: .init(feedback.text, tone: feedback.isError ? .error : .info))
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .accessibilityIdentifier("thirdParty.login.feedback")
                    }

                    switch form.method {
                    case .qr: qrContent
                    case .sms: smsContent
                    case .web: webContent
                    }
                }
                .padding(.horizontal, 24)
                .padding(.top, 8)
                .padding(.bottom, 12)
                .frame(maxWidth: 460)
                .frame(maxWidth: .infinity)
            }
            .frame(idealHeight: form.nativeMethods.isEmpty ? 220 : 360, maxHeight: 420)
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
        .onDisappear {
            cancelPolling()
            store.proxyClient?.resetSession()
        }
        .onChange(of: form.phone) { _, _ in
            form.smsCandidates = []
            form.selectedCandidateID = nil
            store.proxyClient?.resetSMSAttempts()
        }
        .sheet(isPresented: $webSheetPresented) {
            if let spec = WebMusicLoginSpec.spec(for: request.provider) {
                ThirdPartyWebLoginSheet(spec: spec) { cookies, storage in
                    try await store.importWebCookie(provider: request.provider, cookieMap: cookies, localStorage: storage)
                    onAuthorized()
                    dismiss()
                }
            }
        }
        .task {
            if form.method == .qr && !store.isMock {
                await startQR()
            }
        }
    }

    private var qrContent: some View {
        VStack(spacing: 12) {
            if form.qrStage == .loading {
                VStack(spacing: 12) {
                    ProgressView()
                    Text("正在获取二维码…")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 36)
                .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 18))
            } else if let qr = form.qrStart, form.qrStage != .idle {
                VStack(spacing: 10) {
                    TimelineView(.periodic(from: .now, by: 1)) { timeline in
                        let expired = form.qrStage == .expired || timeline.date >= qr.expiresAt
                        let timeLeft = form.remainingQRText(at: timeline.date)
                        Text(expired ? "二维码已过期" : qrHeaderText(timeLeft: timeLeft))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(expired ? FeatureTone.rose.accent : PisaTheme.text)
                    }
                    QRArtworkView(payloadURL: qr.qrPayloadURL, base64Image: qr.qrImageBase64)
                        .frame(width: 176, height: 176)
                        .padding(10)
                        .background(.white, in: RoundedRectangle(cornerRadius: 14))
                        .opacity(form.qrStage == .expired ? 0.35 : 1)
                    if request.provider == .qq {
                        Text("请使用手机 QQ 扫码确认")
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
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

    private func qrHeaderText(timeLeft: String) -> String {
        switch form.qrStage {
        case .waiting: "等待扫码 · \(timeLeft)"
        case .scanned: "已扫码，请在手机确认 · \(timeLeft)"
        case .expired: "二维码已过期"
        default: "扫码登录"
        }
    }

    private var smsContent: some View {
        VStack(spacing: 12) {
            PisaInputRow(symbol: "phone", focused: focused == .phone) {
                TextField("请输入手机号", text: $form.phone)
                    .keyboardType(.phonePad)
                    .focused($focused, equals: .phone)
                    .accessibilityIdentifier("thirdParty.login.phone")
            }
            PisaInputRow(symbol: "checkmark.shield", focused: focused == .code) {
                TextField("请输入验证码", text: $form.code)
                    .keyboardType(.numberPad)
                    .focused($focused, equals: .code)
                    .accessibilityIdentifier("thirdParty.login.code")
                TimelineView(.periodic(from: .now, by: 1)) { timeline in
                    let remaining = form.remainingSMSSeconds(at: timeline.date)
                    Button(remaining > 0 ? "\(remaining)s" : "获取验证码") {
                        Task { await sendSMS() }
                    }
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .frame(minHeight: 44)
                    .foregroundStyle(remaining > 0 || form.isBusy ? PisaTheme.tertiary : PisaTheme.brand)
                    .buttonStyle(.plain)
                    .disabled(remaining > 0 || form.isBusy)
                    .accessibilityIdentifier("thirdParty.login.sendCode")
                }
            }

            if !form.smsCandidates.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("该手机号绑定了多个账号，请选择一个登录：")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(PisaTheme.secondary)
                    ForEach(form.smsCandidates) { candidate in
                        let selected = form.selectedCandidateID == candidate.userid
                        Button {
                            form.selectedCandidateID = candidate.userid
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(candidate.nickname).font(.subheadline.weight(.medium))
                                    Text("ID: \(candidate.userid)").font(.caption2).foregroundStyle(PisaTheme.secondary)
                                }
                                Spacer()
                                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(selected ? PisaTheme.brand : PisaTheme.tertiary)
                            }
                            .padding(12)
                            .background(selected ? PisaTheme.brand.opacity(0.08) : PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private var webContent: some View {
        VStack(spacing: 10) {
            PisaIcon("safari", size: 48)
                .foregroundStyle(PisaTheme.brand)
            Text("\(request.provider.title)网页登录").font(.headline)
            Text("在网页内登录完成后，点击右上角「导入COOKIE」保存凭据。")
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
        .padding(.horizontal, 12)
        .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 18))
    }

    @ViewBuilder
    private var footer: some View {
        VStack(spacing: 10) {
            switch form.method {
            case .qr:
                PisaActionButton(title: form.qrStage == .idle ? "获取二维码" : "刷新二维码", style: form.qrStage == .idle ? .primary : .secondary) {
                    Task { await startQR() }
                }
                .disabled(form.isBusy)
                .accessibilityIdentifier("thirdParty.login.refreshQR")
            case .sms:
                PisaActionButton(title: form.isBusy ? "正在登录…" : (form.smsCandidates.isEmpty ? "确认登录" : "使用所选账号登录")) {
                    Task { await verifySMS() }
                }
                .disabled(form.isBusy || (!form.smsCandidates.isEmpty && form.selectedCandidateID == nil))
                .accessibilityIdentifier("thirdParty.login.confirmSMS")
            case .web:
                PisaActionButton(title: "打开网页登录") {
                    webSheetPresented = true
                }
                .accessibilityIdentifier("thirdParty.login.web")
            }

            if form.supportsWebFallback && form.method != .web {
                PisaActionButton(title: "网页登录兜底", style: .secondary) {
                    cancelPolling()
                    webSheetPresented = true
                }
                .accessibilityIdentifier("thirdParty.login.webFallback")
            }
        }
    }

    // MARK: - 动作

    private func changeMethod(_ method: ThirdPartyLoginMethod) {
        focused = nil
        cancelPolling()
        store.proxyClient?.resetSession()
        form.switchMethod(method)
        if method == .qr && !store.isMock {
            Task { await startQR() }
        }
    }

    private func cancelPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    private func startQR() async {
        cancelPolling()
        form.feedback = nil
        if store.isMock {
            form.qrStage = .waiting
            form.qrStart = .init(upstreamKey: UUID().uuidString, qrPayloadURL: "PISAMUSIC-MOCK-LOGIN:\(request.provider.rawValue)", qrImageBase64: nil, expiresAt: .now.addingTimeInterval(120))
            return
        }
        form.qrStage = .loading
        do {
            let qr: ThirdPartyQRStart
            if let profile = request.provider.kgProfile, let kgClient = store.kgClient {
                let device = form.kgDevice ?? KGNativeAuthClient.newDeviceContext()
                form.kgDevice = device
                qr = try await kgClient.startQR(profile: profile, device: device)
            } else if request.provider == .wy, let proxy = store.proxyClient {
                qr = try await proxy.startWYQR()
            } else if request.provider == .qq, let proxy = store.proxyClient {
                qr = try await proxy.startQQQR()
            } else {
                throw ThirdPartyAuthError.invalidInput("当前平台不支持扫码登录")
            }
            form.qrStart = qr
            form.qrStage = .waiting
            beginPolling(qr: qr)
        } catch is CancellationError {} catch {
            form.qrStage = .idle
            form.feedback = .init(text: error.localizedDescription, isError: true)
        }
    }

    private func beginPolling(qr: ThirdPartyQRStart) {
        cancelPolling()
        pollTask = Task {
            var transientFailures = 0
            while !Task.isCancelled {
                if Date() >= qr.expiresAt {
                    form.qrStage = .expired
                    store.proxyClient?.resetSession()
                    return
                }
                do { try await Task.sleep(for: .seconds(2)) } catch { return }
                guard !Task.isCancelled else { return }
                do {
                    let outcome: ThirdPartyQRPollOutcome
                    if let profile = request.provider.kgProfile,
                       let kgClient = store.kgClient,
                       let device = form.kgDevice,
                       let vault = store.vaultStore {
                        outcome = try await kgClient.pollQR(profile: profile, device: device, qrKey: qr.upstreamKey, vault: vault)
                    } else if request.provider == .wy, let proxy = store.proxyClient {
                        outcome = try await proxy.pollWYQR(key: qr.upstreamKey)
                    } else if request.provider == .qq, let proxy = store.proxyClient {
                        outcome = try await proxy.pollQQQR(identifier: qr.upstreamKey)
                    } else { return }

                    transientFailures = 0
                    switch outcome {
                    case .waitingScan:
                        form.qrStage = .waiting
                    case .waitingConfirm:
                        form.qrStage = .scanned
                    case .expired:
                        form.qrStage = .expired
                        store.proxyClient?.resetSession()
                        return
                    case .rejected(let reason):
                        form.qrStage = .expired
                        form.feedback = .init(text: reason, isError: true)
                        store.proxyClient?.resetSession()
                        return
                    case .authorized(let payload):
                        try await store.commitAuthorized(payload)
                        store.proxyClient?.resetSession()
                        onAuthorized()
                        dismiss()
                        return
                    }
                } catch is CancellationError {
                    return
                } catch let error as ThirdPartyAuthError {
                    switch error {
                    case .protocolError(let msg), .expired(let msg), .gatewayUnavailable(let msg):
                        form.qrStage = .expired
                        form.feedback = .init(text: msg, isError: true)
                        store.proxyClient?.resetSession()
                        return
                    case .network(let msg), .invalidInput(let msg):
                        transientFailures += 1
                        form.feedback = .init(text: msg, isError: true)
                        if transientFailures >= 3 {
                            form.qrStage = .expired
                            store.proxyClient?.resetSession()
                            return
                        }
                    }
                } catch {
                    transientFailures += 1
                    form.feedback = .init(text: error.localizedDescription, isError: true)
                    if transientFailures >= 3 {
                        form.qrStage = .expired
                        store.proxyClient?.resetSession()
                        return
                    }
                }
            }
        }
    }

    private func sendSMS() async {
        focused = nil
        form.feedback = nil
        if store.isMock {
            form.smsCooldownUntil = .now.addingTimeInterval(60)
            form.feedback = .init(text: "模拟验证码：123456（未发送短信）", isError: false)
            return
        }
        form.isBusy = true
        defer { form.isBusy = false }
        do {
            let outcome: ThirdPartySMSSendOutcome
            if let profile = request.provider.kgProfile, let kgClient = store.kgClient {
                let device = form.kgDevice ?? KGNativeAuthClient.newDeviceContext()
                form.kgDevice = device
                outcome = try await kgClient.sendSMS(profile: profile, device: device, rawMobile: form.phone)
            } else if request.provider == .wy, let proxy = store.proxyClient {
                outcome = try await proxy.sendWYSMS(phone: form.phone)
            } else if request.provider == .qq, let proxy = store.proxyClient {
                outcome = try await proxy.sendQQSMS(phone: form.phone)
            } else {
                throw ThirdPartyAuthError.invalidInput("当前平台不支持手机号登录")
            }
            switch outcome {
            case .sent(let masked, let cooldown):
                form.smsCooldownUntil = cooldown
                form.feedback = .init(text: "验证码已发送至 \(masked)", isError: false)
            case .riskControl(let msg):
                form.feedback = .init(text: msg, isError: true)
            }
        } catch is CancellationError {} catch {
            form.feedback = .init(text: error.localizedDescription, isError: true)
        }
    }

    private func verifySMS() async {
        focused = nil
        form.feedback = nil
        if store.isMock {
            store.signIn(request.provider)
            onAuthorized()
            dismiss()
            return
        }
        form.isBusy = true
        defer { form.isBusy = false }
        do {
            let outcome: ThirdPartySMSVerifyOutcome
            if let profile = request.provider.kgProfile,
               let kgClient = store.kgClient,
               let vault = store.vaultStore {
                let device = form.kgDevice ?? KGNativeAuthClient.newDeviceContext()
                form.kgDevice = device
                outcome = try await kgClient.verifySMS(
                    profile: profile,
                    device: device,
                    rawMobile: form.phone,
                    rawCode: form.code,
                    selectedUserID: form.selectedCandidateID,
                    vault: vault
                )
            } else if request.provider == .wy, let proxy = store.proxyClient {
                outcome = try await proxy.verifyWYSMS(phone: form.phone, code: form.code)
            } else if request.provider == .qq, let proxy = store.proxyClient {
                outcome = try await proxy.verifyQQSMS(phone: form.phone, code: form.code)
            } else {
                throw ThirdPartyAuthError.invalidInput("当前平台不支持手机号登录")
            }
            switch outcome {
            case .authorized(let payload):
                try await store.commitAuthorized(payload)
                store.proxyClient?.resetSession()
                onAuthorized()
                dismiss()
            case .selectAccount(let candidates):
                form.smsCandidates = candidates
                form.selectedCandidateID = candidates.first?.userid
                form.feedback = .init(text: "请选择要登录的账号", isError: false)
            case .riskControl(let msg):
                form.feedback = .init(text: msg, isError: true)
            }
        } catch is CancellationError {} catch {
            form.feedback = .init(text: error.localizedDescription, isError: true)
        }
    }
}

private struct QRArtworkView: View {
    private static let ciContext = CIContext()

    let payloadURL: String?
    let base64Image: String?
    @State private var renderedImage: UIImage?

    private var renderKey: String {
        "\(base64Image ?? "")|\(payloadURL ?? "")"
    }

    var body: some View {
        Group {
            if let renderedImage {
                Image(uiImage: renderedImage)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel("登录二维码")
            } else {
                PisaIcon("qrcode.viewfinder", size: 64)
                    .foregroundStyle(PisaTheme.secondary)
            }
        }
        .task(id: renderKey) {
            if let base64Image, let uiImage = decodeDataURI(base64Image) {
                renderedImage = uiImage
            } else if let payloadURL, let cgImage = generateQR(payloadURL) {
                renderedImage = UIImage(cgImage: cgImage)
            } else {
                renderedImage = nil
            }
        }
    }

    private func decodeDataURI(_ raw: String) -> UIImage? {
        let base64 = raw.split(separator: ",", maxSplits: 1).last.map(String.init) ?? raw
        guard let data = Data(base64Encoded: base64, options: .ignoreUnknownCharacters) else { return nil }
        return UIImage(data: data)
    }

    private func generateQR(_ payload: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(payload.utf8)
        guard let output = filter.outputImage else { return nil }
        return Self.ciContext.createCGImage(output, from: output.extent)
    }
}
