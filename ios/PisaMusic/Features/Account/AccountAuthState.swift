import Foundation

enum AccountAuthMethod: String, CaseIterable, Identifiable {
    case phone, email, password

    var id: Self { self }

    var title: String {
        switch self {
        case .phone: "手机登录"
        case .email: "邮箱登录"
        case .password: "密码登录"
        }
    }

    var contactTitle: String {
        switch self {
        case .phone: "手机号"
        case .email: "邮箱"
        case .password: "用户名、手机号或邮箱"
        }
    }

    var symbol: String {
        switch self {
        case .phone: "phone"
        case .email: "envelope"
        case .password: "lock"
        }
    }
}

enum AccountAuthPage {
    case login, register, reset

    var submitTitle: String {
        switch self {
        case .login: "登录"
        case .register: "注册并登录"
        case .reset: "重置密码"
        }
    }
}

/// 登录表单仅管理输入和服务端验证码倒计时，真实认证由 AccountAPI 完成。
struct AccountAuthState {
    struct Message {
        let text: String
        let isError: Bool
    }

    enum Submission {
        case authenticate(AccountSignInRequest)
        case resetPassword(contact: AccountContact, code: String, password: String)
    }

    private struct Challenge {
        let method: AccountAuthMethod
        let contact: String
        let expiresAt: Date?
        let nextSendAt: Date
    }

    private(set) var page: AccountAuthPage = .login
    private(set) var method: AccountAuthMethod = .password
    var identifier = ""
    var password = ""
    var code = ""
    var username = ""
    private(set) var message: Message?
    private var challenge: Challenge?

    var title: String {
        switch page {
        case .login: method.title
        case .register: "注册账号"
        case .reset: "找回密码"
        }
    }

    var subtitle: String {
        switch page {
        case .login: "收藏、歌单与音乐偏好随账号同步"
        case .register: "创建你的 Pisa Music 账号"
        case .reset: "验证\(method.contactTitle)后设置新密码"
        }
    }

    var availableMethods: [AccountAuthMethod] {
        page == .login ? AccountAuthMethod.allCases : [.phone, .email]
    }

    var needsCode: Bool { page != .login || method != .password }
    var needsPassword: Bool { page != .login || method == .password }

    private var contact: String { identifier.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var contactTarget: AccountContact { method == .phone ? .phone(contact) : .email(contact) }
    private var purpose: AccountCodePurpose {
        switch page {
        case .login: .login
        case .register: .register
        case .reset: .resetPassword
        }
    }

    mutating func selectMethod(_ next: AccountAuthMethod) {
        guard availableMethods.contains(next), method != next else { return }
        method = next
        identifier = ""
        clearSecrets()
        message = nil
    }

    mutating func showPage(_ next: AccountAuthPage) {
        guard page != next else { return }
        page = next
        if page != .login && method == .password {
            method = .email
            identifier = ""
        }
        username = ""
        clearSecrets()
        message = nil
    }

    mutating func contactChanged() {
        if let challenge, challenge.contact != contact {
            self.challenge = nil
            code = ""
            message = nil
        }
    }

    func remainingSeconds(at date: Date) -> Int {
        guard let challenge, challenge.method == method, challenge.contact == contact else { return 0 }
        return max(0, Int(ceil(challenge.nextSendAt.timeIntervalSince(date))))
    }

    mutating func codeRequest() -> (AccountContact, AccountCodePurpose)? {
        guard remainingSeconds(at: .now) == 0, needsCode, validateContact() else { return nil }
        return (contactTarget, purpose)
    }

    mutating func codeSent(_ receipt: AccountCodeReceipt) {
        challenge = Challenge(
            method: method, contact: contact,
            expiresAt: receipt.expiresAt.map { Date(timeIntervalSince1970: Double($0) / 1000) },
            nextSendAt: Date(timeIntervalSince1970: Double(receipt.nextSendAt) / 1000)
        )
        code = ""
        message = Message(text: "验证码已发送，请注意查收。", isError: false)
    }

    mutating func showError(_ error: Error, rateLimit: Bool = false) {
        if rateLimit, let apiError = error as? APIError,
           let seconds = apiError.retryAfterSeconds, seconds > 0 {
            challenge = Challenge(method: method, contact: contact, expiresAt: challenge?.expiresAt,
                                  nextSendAt: Date().addingTimeInterval(Double(seconds)))
        }
        message = Message(text: (error as? APIError)?.localizedDescription ?? "操作失败，请重试。", isError: true)
    }

    mutating func submit(at date: Date = .now) -> Submission? {
        guard validateContact() else { return nil }

        if page == .register {
            let name = username.trimmingCharacters(in: .whitespacesAndNewlines)
            let validName = name.range(of: "^[\\p{L}\\p{N}_-]{2,32}$", options: .regularExpression) != nil
            guard validName, name.range(of: "^[0-9]{11}$", options: .regularExpression) == nil else {
                return fail("用户名需为 2–32 位中文、字母、数字、下划线或短横线。")
            }
        }

        if needsPassword {
            guard !password.isEmpty else { return fail("请输入密码。") }
            if page != .login && !(6...128).contains(password.count) {
                return fail("新密码须为 6–128 位。")
            }
        }

        if needsCode {
            guard !code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                return fail("请输入验证码。")
            }
            if let challenge, let expiresAt = challenge.expiresAt, date >= expiresAt {
                return fail("验证码已过期，请重新获取。")
            }
        }

        message = nil
        let verificationCode = code.trimmingCharacters(in: .whitespacesAndNewlines)
        switch page {
        case .register:
            return .authenticate(.register(contact: contactTarget, username: username.trimmingCharacters(in: .whitespacesAndNewlines),
                                           password: password, code: verificationCode))
        case .reset:
            return .resetPassword(contact: contactTarget, code: verificationCode, password: password)
        case .login where method == .password:
            return .authenticate(.password(identifier: contact, password: password))
        case .login:
            return .authenticate(.code(contact: contactTarget, code: verificationCode))
        }
    }

    mutating func completedPasswordReset() {
        let previousContact = contact
        clearSecrets()
        page = .login
        method = .password
        identifier = previousContact
        message = Message(text: "密码已重置，请使用新密码登录。", isError: false)
    }

    mutating func clearSensitiveInput() {
        clearSecrets()
    }

    private mutating func clearSecrets() {
        password = ""
        code = ""
        challenge = nil
    }

    private mutating func validateContact() -> Bool {
        switch method {
        case .password:
            if !contact.isEmpty { return true }
        case .phone:
            if contact.range(of: "^1[0-9]{10}$", options: .regularExpression) != nil { return true }
        case .email:
            let parts = contact.split(separator: "@", omittingEmptySubsequences: false)
            if parts.count == 2, !parts[0].isEmpty, parts[1].contains("."), !contact.contains(where: { $0.isWhitespace }) {
                return true
            }
        }
        message = Message(text: "请输入有效的\(method.contactTitle)。", isError: true)
        return false
    }

    private mutating func fail(_ text: String) -> Submission? {
        message = Message(text: text, isError: true)
        return nil
    }
}
