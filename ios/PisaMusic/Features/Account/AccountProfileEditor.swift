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
}

struct AccountProfileEditor: View {
    let field: AccountProfileEditField
    let details: AccountProfileDetails
    let onApply: (AccountProfileDetails) -> Void
    let onPasswordChanged: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var text: String
    @State private var birthday: Date
    @State private var oldPassword = ""
    @State private var newPassword = ""
    @State private var confirmPassword = ""
    @State private var error: String?

    init(field: AccountProfileEditField, details: AccountProfileDetails,
         onApply: @escaping (AccountProfileDetails) -> Void, onPasswordChanged: @escaping () -> Void) {
        self.field = field
        self.details = details
        self.onApply = onApply
        self.onPasswordChanged = onPasswordChanged
        let initialText = switch field {
        case .nickname: details.nickname
        case .loginName: details.loginName
        case .email: details.email
        case .phone: details.phone
        default: ""
        }
        _text = State(initialValue: initialText)
        _birthday = State(initialValue: details.birthday ?? .now)
    }

    var body: some View {
        VStack(spacing: 16) {
            HStack {
                Button("取消") { dismiss() }
                    .foregroundStyle(PisaTheme.secondary)
                Spacer()
                Text(field.title).font(.headline)
                Spacer()
                Button("确定", action: apply)
                    .fontWeight(.semibold)
                    .accessibilityIdentifier("profile.editor.confirm")
            }
            .padding(.top, 18)

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if field == .birthday {
                        DatePicker("生日", selection: $birthday, in: ...Date.now, displayedComponents: .date)
                            .datePickerStyle(.wheel)
                            .labelsHidden()
                            .frame(maxWidth: .infinity)
                        Button("清除生日") {
                            var updated = details
                            updated.birthday = nil
                            onApply(updated)
                            dismiss()
                        }
                    } else if field == .password {
                        SecureField("旧密码", text: $oldPassword).profileEditorInput()
                        SecureField("新密码", text: $newPassword).profileEditorInput()
                        SecureField("确认新密码", text: $confirmPassword).profileEditorInput()
                        Text("模拟验证，密码不会被保存。")
                            .font(.footnote)
                            .foregroundStyle(PisaTheme.secondary)
                    } else {
                        TextField(field.title, text: $text)
                            .keyboardType(field == .email ? .emailAddress : field == .phone ? .phonePad : .default)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .profileEditorInput()
                            .accessibilityIdentifier("profile.editor.input")
                        if field == .loginName {
                            Text("2–32 位中文、字母、数字、下划线或短横线")
                                .font(.footnote)
                                .foregroundStyle(PisaTheme.secondary)
                        } else if field == .email || field == .phone {
                            Text("仅修改模拟资料，留空可解除绑定。")
                                .font(.footnote)
                                .foregroundStyle(PisaTheme.secondary)
                        }
                    }
                    if let error {
                        PisaMessageText(message: .init(error, tone: .error))
                    }
                }
                .padding(.vertical, 8)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .padding(.horizontal, 24)
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
    }

    private func apply() {
        var updated = details
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)

        switch field {
        case .nickname:
            guard (1...32).contains(value.count) else { error = "昵称须为 1–32 字。"; return }
            updated.nickname = value
        case .loginName:
            guard value.range(of: "^[\\p{L}\\p{N}_-]{2,32}$", options: .regularExpression) != nil,
                  value.range(of: "^[0-9]{11}$", options: .regularExpression) == nil else {
                error = "请输入有效的登录名。"
                return
            }
            updated.loginName = value
        case .email:
            let parts = value.split(separator: "@", omittingEmptySubsequences: false)
            guard value.isEmpty || (parts.count == 2 && !parts[0].isEmpty && parts[1].contains(".") && !value.contains(where: { $0.isWhitespace })) else {
                error = "请输入有效邮箱。"
                return
            }
            updated.email = value
        case .phone:
            guard value.isEmpty || value.range(of: "^1[0-9]{10}$", options: .regularExpression) != nil else {
                error = "请输入有效手机号。"
                return
            }
            updated.phone = value
        case .birthday:
            updated.birthday = birthday
        case .password:
            guard !oldPassword.isEmpty else { error = "请输入旧密码。"; return }
            guard (6...128).contains(newPassword.count), newPassword != oldPassword else {
                error = "新密码须为 6–128 位，且与旧密码不同。"
                return
            }
            guard newPassword == confirmPassword else { error = "两次输入的新密码不一致。"; return }
            onPasswordChanged()
            dismiss()
            return
        }

        onApply(updated)
        dismiss()
    }
}

private extension View {
    func profileEditorInput() -> some View {
        padding(14)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
    }
}
