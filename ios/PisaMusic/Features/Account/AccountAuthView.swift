import SwiftUI

/// 平板原生居中卡片和手机独立导航页共用同一套登录表单。
struct AccountAuthView: View {
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var form = AccountAuthState()
    @State private var showsPassword = false
    @State private var operation: Task<Void, Never>?
    @State private var isSendingCode = false
    @FocusState private var focusedField: Field?

    private enum Field: Hashable { case identifier, username, password, code }

    var body: some View {
        VStack(spacing: 0) {
            header
            GeometryReader { proxy in
                ScrollView {
                    formContent
                        .frame(maxWidth: 440)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 16)
                        .frame(minHeight: proxy.size.height, alignment: .center)
                        .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollDismissesKeyboard(.interactively)
            }
            if focusedField == nil {
                methods
                    .padding(.horizontal, 24)
                    .padding(.top, 10)
                    .padding(.bottom, 18)
            }
        }
        .background { PisaTheme.canvas.ignoresSafeArea() }
        .foregroundStyle(PisaTheme.text)
        .onChange(of: form.identifier) { _, _ in form.contactChanged() }
        .onDisappear {
            operation?.cancel()
            form.clearSensitiveInput()
        }
    }

    private var header: some View {
        HStack(spacing: 11) {
            Image("AccountAppIcon")
                .resizable()
                .scaledToFit()
                .frame(width: 36, height: 36)
                .clipShape(RoundedRectangle(cornerRadius: 9))
                .accessibilityHidden(true)
            Text("Pisa Music")
                .font(.headline.weight(.semibold))
                .accessibilityIdentifier("auth.brand")
            Spacer()
            if focusedField != nil {
                Button("完成") { focusedField = nil }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(PisaTheme.brand)
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("auth.doneEditing")
            }
            if form.page != .login {
                Button { changePage(.login) } label: {
                    PisaIcon("chevron.left", size: 21)
                        .foregroundStyle(PisaTheme.text)
                        .frame(width: 44, height: 44)
                        .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.mutedSurface)
                }
                .buttonStyle(.plain)
                .disabled(operation != nil)
                .accessibilityLabel("返回登录")
                .accessibilityIdentifier("auth.returnLogin")
            }
            Button {
                operation?.cancel()
                focusedField = nil
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 19, weight: .semibold))
                    .foregroundStyle(PisaTheme.text)
                    .frame(width: 44, height: 44)
                    .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.mutedSurface)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("关闭账号页面")
            .accessibilityIdentifier("auth.close")
        }
        .padding(.horizontal, 18)
        .padding(.top, 16)
        .padding(.bottom, 10)
    }

    private var formContent: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 7) {
                Text(form.title)
                    .font(.largeTitle.bold())
                    .accessibilityIdentifier("auth.title")
                Text(form.subtitle)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .padding(.bottom, 5)

            VStack(spacing: 12) {
                identifierField
                if form.page == .register { usernameField }
                if form.needsPassword { passwordField }
                if form.needsCode { codeField }
            }
            .disabled(operation != nil)

            if let message = form.message {
                PisaMessageText(message: .init(message.text, tone: message.isError ? .error : .info))
                    .accessibilityIdentifier("auth.message")
            }

            PisaActionButton(title: operation != nil && !isSendingCode ? "处理中…" : form.page.submitTitle,
                             height: 50, action: submit)
                .disabled(operation != nil)
                .accessibilityIdentifier("auth.submit")

            if form.page == .login {
                HStack(spacing: 12) {
                    Button("注册账号") { changePage(.register) }
                        .accessibilityIdentifier("auth.register")
                    Spacer()
                    Button("找回密码") { changePage(.reset) }
                        .accessibilityIdentifier("auth.reset")
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(PisaTheme.brand)
                .buttonStyle(.plain)
                .disabled(operation != nil)
            }
        }
    }

    private var identifierField: some View {
        PisaInputRow(symbol: form.method == .password ? "person.crop.circle" : form.method.symbol, focused: focusedField == .identifier) {
            TextField(form.method.contactTitle, text: $form.identifier)
                .keyboardType(form.method == .phone ? .phonePad : form.method == .email ? .emailAddress : .default)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .focused($focusedField, equals: .identifier)
                .submitLabel(.next)
                .onSubmit {
                    focusedField = form.page == .register ? .username : form.needsPassword ? .password : .code
                }
                .accessibilityIdentifier("auth.identifier")
        }
    }

    private var usernameField: some View {
        PisaInputRow(symbol: "person.crop.circle", focused: focusedField == .username) {
            TextField("用户名", text: $form.username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .focused($focusedField, equals: .username)
                .submitLabel(.next)
                .onSubmit { focusedField = .password }
                .accessibilityIdentifier("auth.username")
        }
    }

    private var passwordField: some View {
        PisaInputRow(symbol: "lock", focused: focusedField == .password) {
            Group {
                if showsPassword {
                    TextField(form.page == .reset ? "新密码" : "密码", text: $form.password)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                } else {
                    SecureField(form.page == .reset ? "新密码" : "密码", text: $form.password)
                }
            }
            .focused($focusedField, equals: .password)
            .submitLabel(form.needsCode ? .next : .go)
            .onSubmit {
                if form.needsCode { focusedField = .code } else { submit() }
            }
            .accessibilityIdentifier("auth.password")

            Button { showsPassword.toggle() } label: {
                Image(systemName: showsPassword ? "eye.slash" : "eye")
                    .font(.system(size: 18))
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(minWidth: 36, minHeight: 44)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(showsPassword ? "隐藏密码" : "显示密码")
        }
    }

    private var codeField: some View {
        PisaInputRow(symbol: "checkmark.shield", focused: focusedField == .code) {
            TextField("验证码", text: $form.code)
                .keyboardType(.numberPad)
                .focused($focusedField, equals: .code)
                .accessibilityIdentifier("auth.code")
            TimelineView(.periodic(from: .now, by: 1)) { timeline in
                let remaining = form.remainingSeconds(at: timeline.date)
                Button {
                    sendCode()
                } label: {
                    Text(isSendingCode ? "发送中…" : remaining > 0 ? "\(remaining)s" : "获取验证码")
                        .font(.subheadline.weight(.semibold).monospacedDigit())
                        .foregroundStyle(remaining > 0 ? PisaTheme.tertiary : PisaTheme.brand)
                        .frame(minHeight: 44)
                }
                .disabled(remaining > 0 || operation != nil)
                .buttonStyle(.plain)
                .fixedSize(horizontal: true, vertical: false)
                .accessibilityIdentifier("auth.sendCode")
            }
        }
    }

    private var methods: some View {
        VStack(spacing: 12) {
            HStack(spacing: 10) {
                Rectangle()
                    .fill(PisaTheme.tertiary.opacity(0.25))
                    .frame(height: 1)
                Text(form.page == .login ? "登录方式" : "验证方式")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(PisaTheme.secondary)
                    .fixedSize()
                Rectangle()
                    .fill(PisaTheme.tertiary.opacity(0.25))
                    .frame(height: 1)
            }
            HStack(spacing: 12) {
                ForEach(form.availableMethods) { method in
                    methodButton(method)
                }
            }
            Text(account.services.environment.displayName)
                .font(.caption2)
                .foregroundStyle(PisaTheme.tertiary)
        }
        .frame(maxWidth: 440)
        .frame(maxWidth: .infinity)
    }

    private func methodButton(_ method: AccountAuthMethod) -> some View {
        let selected = form.method == method
        return Button {
            focusedField = nil
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.18)) {
                form.selectMethod(method)
                showsPassword = false
            }
        } label: {
            VStack(spacing: 5) {
                PisaIcon(method.symbol, size: 23)
                    .foregroundStyle(selected ? PisaTheme.brand : PisaTheme.secondary)
                    .frame(width: 46, height: 46)
                    .background(selected ? PisaTheme.brand.opacity(0.12) : PisaTheme.mutedSurface, in: Circle())
                    .overlay {
                        Circle().strokeBorder(selected ? PisaTheme.brand.opacity(0.5) : .clear, lineWidth: 1)
                            .allowsHitTesting(false)
                    }
                Text(form.page == .login ? method.title : method.contactTitle)
                    .font(.caption2.weight(selected ? .semibold : .regular))
                    .foregroundStyle(selected ? PisaTheme.brand : PisaTheme.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(operation != nil)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("auth.method.\(method.rawValue)")
    }

    private func changePage(_ page: AccountAuthPage) {
        focusedField = nil
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.18)) {
            form.showPage(page)
            showsPassword = false
        }
    }

    private func submit() {
        guard operation == nil, let result = form.submit() else { return }
        focusedField = nil
        showsPassword = false
        operation = Task {
            defer { operation = nil }
            do {
                switch result {
                case .authenticate(let request):
                    let session = try await account.services.account.authenticate(request)
                    try Task.checkCancellation()
                    try account.accept(session)
                    form.clearSensitiveInput()
                    dismiss()
                case .resetPassword(let contact, let code, let password):
                    try await account.services.account.resetPassword(contact: contact, code: code, password: password)
                    try Task.checkCancellation()
                    form.completedPasswordReset()
                }
            } catch is CancellationError {
                // 页面关闭时取消网络请求，晚到的认证结果不改变会话。
            } catch {
                if !Task.isCancelled { form.showError(error) }
            }
        }
    }

    private func sendCode() {
        guard operation == nil, let (contact, purpose) = form.codeRequest() else { return }
        isSendingCode = true
        operation = Task {
            defer {
                isSendingCode = false
                operation = nil
            }
            do {
                let receipt = try await account.services.account.requestCode(contact: contact, purpose: purpose)
                try Task.checkCancellation()
                form.codeSent(receipt)
                focusedField = .code
            } catch is CancellationError {
            } catch {
                if !Task.isCancelled { form.showError(error, rateLimit: true) }
            }
        }
    }
}
