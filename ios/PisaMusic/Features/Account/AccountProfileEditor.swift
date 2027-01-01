import SwiftUI

enum AccountProfileEditField: String, Identifiable {
    case nickname, loginName, email, phone, birthday, password
    var id: Self { self }
    var title: String {
        switch self {
        case .nickname: "修改昵称"
        case .loginName: "修改登录名"
        case .email: "绑定邮箱"
        case .phone: "绑定手机号"
        case .birthday: "设置生日"
        case .password: "修改密码"
        }
    }
    var isContact: Bool { self == .email || self == .phone }
}

struct AccountProfileEditor: View {
    let field: AccountProfileEditField
    let details: AccountProfileDetails
    let onApply: (AccountProfileDetails) -> Void
    let onContactChanged: () -> Void
    let onPasswordChanged: () -> Void

    @Environment(AccountSessionStore.self) private var account
    @Environment(PisaCardNotificationCenter.self) private var notifications
    @Environment(\.dismiss) private var dismiss
    @State private var text: String
    @State private var birthday: Date
    @State private var oldPassword = ""
    @State private var newPassword = ""
    @State private var confirmPassword = ""
    @State private var code = ""
    @State private var codeTarget: String?
    @State private var expiresAt: Date?
    @State private var nextSendAt = Date.distantPast
    @State private var message: PisaMessage?
    @State private var operation: Task<Void, Never>?

    init(field: AccountProfileEditField, details: AccountProfileDetails,
         onApply: @escaping (AccountProfileDetails) -> Void,
         onContactChanged: @escaping () -> Void, onPasswordChanged: @escaping () -> Void) {
        self.field = field; self.details = details; self.onApply = onApply
        self.onContactChanged = onContactChanged; self.onPasswordChanged = onPasswordChanged
        _text = State(initialValue: field == .nickname ? details.nickname : field == .loginName ? details.loginName : "")
        _birthday = State(initialValue: details.birthday ?? Calendar(identifier: .gregorian).date(from: DateComponents(year: 2000, month: 1, day: 1)) ?? .now)
    }

    private var value: String { text.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var contact: AccountContact { field == .phone ? .phone(value) : .email(value.lowercased()) }
    private var isBusy: Bool { operation != nil }

    var body: some View {
        VStack(spacing: 16) {
            HStack {
                Button("取消") { dismiss() }.foregroundStyle(PisaTheme.secondary).disabled(isBusy)
                Spacer()
                Text(field.title).font(.headline)
                Spacer()
                if isBusy { ProgressView() }
                else { Button("确定", action: apply).fontWeight(.semibold).accessibilityIdentifier("profile.editor.confirm") }
            }
            .padding(.top, 18)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if field == .birthday {
                        DatePicker("生日", selection: $birthday, in: minimumBirthday...Date.now, displayedComponents: .date)
                            .datePickerStyle(.wheel).labelsHidden().frame(maxWidth: .infinity)
                            .environment(\.calendar, Calendar(identifier: .gregorian))
                        Button("清除生日") { var updated = details; updated.birthday = nil; onApply(updated); dismiss() }
                    } else if field == .password {
                        SecureField("旧密码", text: $oldPassword).textContentType(.password).profileEditorInput()
                        SecureField("新密码", text: $newPassword).textContentType(.newPassword).profileEditorInput()
                        SecureField("确认新密码", text: $confirmPassword).textContentType(.newPassword).profileEditorInput()
                        Text("修改成功后，请使用新密码重新登录。") .font(.footnote).foregroundStyle(PisaTheme.secondary)
                    } else {
                        TextField(field.isContact ? (field == .email ? "请输入新邮箱" : "请输入新手机号") : field.title, text: $text)
                            .keyboardType(field == .email ? .emailAddress : field == .phone ? .phonePad : .default)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().profileEditorInput()
                            .accessibilityIdentifier("profile.editor.input")
                        if field == .loginName {
                            Text("2–32 位中文、字母、数字、下划线或短横线。今日剩余 \(details.usernameChangesRemainingToday ?? 5) 次")
                                .font(.footnote).foregroundStyle(PisaTheme.secondary)
                        } else if field.isContact {
                            HStack {
                                TextField("验证码", text: $code).keyboardType(.numberPad).textContentType(.oneTimeCode)
                                TimelineView(.periodic(from: .now, by: 1)) { timeline in
                                    let remaining = max(0, Int(ceil(nextSendAt.timeIntervalSince(timeline.date))))
                                    Button(remaining > 0 ? "\(remaining)s" : "获取验证码", action: sendCode)
                                        .disabled(isBusy || remaining > 0).font(.subheadline.weight(.semibold))
                                }
                            }.profileEditorInput()
                            Text("验证码将发送至新联系方式。") .font(.footnote).foregroundStyle(PisaTheme.secondary)
                        }
                    }
                    if let message { PisaMessageText(message: message) }
                }
                .padding(.vertical, 8).disabled(isBusy)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .padding(.horizontal, 24).foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .interactiveDismissDisabled(isBusy)
        .onChange(of: value) { _, _ in code = ""; codeTarget = nil; expiresAt = nil; nextSendAt = .distantPast; message = nil }
        .onDisappear { operation?.cancel(); oldPassword = ""; newPassword = ""; confirmPassword = ""; code = "" }
    }

    private var minimumBirthday: Date { Calendar(identifier: .gregorian).date(from: DateComponents(year: 1900, month: 1, day: 1)) ?? .distantPast }
    private func fail(_ text: String) { message = .init(text, tone: .error) }

    private func validateContact() -> Bool {
        if field == .phone { return value.range(of: "^1[0-9]{10}$", options: .regularExpression) != nil && value != details.phone }
        let parts = value.split(separator: "@", omittingEmptySubsequences: false)
        return parts.count == 2 && !parts[0].isEmpty && parts[1].contains(".") && !value.contains(where: \.isWhitespace) && value.lowercased() != details.email.lowercased()
    }

    private func sendCode() {
        guard !isBusy, validateContact() else { fail("请输入有效且不同于当前绑定的联系方式。"); return }
        let target = contact
        run {
            let receipt = try await account.requestProfileCode(target)
            codeTarget = value
            code = ""
            expiresAt = receipt.expiresAt.map { Date(timeIntervalSince1970: Double($0) / 1000) }
            nextSendAt = Date(timeIntervalSince1970: Double(receipt.nextSendAt) / 1000)
            message = .init("验证码已发送", tone: .success)
        }
    }

    private func apply() {
        guard !isBusy else { return }
        var updated = details
        switch field {
        case .nickname:
            guard (1...32).contains(value.unicodeScalars.count), !value.contains(where: \.isNewline) else { fail("昵称须为 1–32 字且不能换行。"); return }
            updated.nickname = value
        case .loginName:
            guard value.range(of: "^[A-Za-z0-9_\\-\\u4e00-\\u9fa5]{2,32}$", options: .regularExpression) != nil,
                  value.range(of: "^[0-9]{11}$", options: .regularExpression) == nil else { fail("请输入有效的登录名。"); return }
            guard value == details.loginName || (details.usernameChangesRemainingToday ?? 5) > 0 else { fail("今日修改次数已用完。"); return }
            updated.loginName = value
        case .birthday: updated.birthday = birthday
        case .email, .phone:
            guard validateContact(), codeTarget == value, !code.isEmpty, expiresAt.map({ $0 > .now }) ?? true else { fail("请先获取并输入有效验证码。"); return }
            run {
                try await account.bindContact(contact, code: code)
                onContactChanged(); dismiss()
            }
            return
        case .password:
            guard !oldPassword.isEmpty, (6...128).contains(newPassword.utf16.count), newPassword != oldPassword else { fail("请输入旧密码和有效的新密码。"); return }
            guard newPassword == confirmPassword else { fail("两次输入的新密码不一致。"); return }
            run {
                try await account.changePassword(current: oldPassword, new: newPassword)
                notifications.post(.init(title: "密码已修改", message: "请使用新密码重新登录", tone: .success))
                onPasswordChanged(); dismiss()
            }
            return
        }
        onApply(updated); dismiss()
    }

    private func run(_ action: @escaping () async throws -> Void) {
        message = nil
        operation = Task {
            defer { operation = nil }
            do { try await action() }
            catch is CancellationError {}
            catch {
                if let apiError = error as? APIError, let retry = apiError.retryAfterSeconds, retry > 0 {
                    nextSendAt = Date().addingTimeInterval(Double(retry))
                }
                fail(error.localizedDescription)
            }
        }
    }
}

private extension View {
    func profileEditorInput() -> some View { padding(14).background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12)) }
}
