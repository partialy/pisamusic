import Foundation

struct ServerAccountUser: Codable {
    let id: String
    let username: String
    let nickname: String?
    let email: String?
    let phone: String?
    let avatar: String?
    let avatarKey: String?
    let avatarUrl: String?
    let vip: Bool?
    let vipLevel: Int?
    let vipExpiresAt: Int64?
    let createdAt: Int64?
    let lastLoginAt: Int64?
    let gender: String?
    let birthday: String?
    let bio: String?
    let usernameChangesRemainingToday: Int?

    var displayName: String {
        let name = nickname?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? username : name
    }
}

struct ServerAccountSession: Codable {
    let token: String
    let expiresAt: Int64
    var user: ServerAccountUser

    var isValid: Bool {
        !token.isEmpty && !user.id.isEmpty && !user.username.isEmpty && expiresAt > Int64(Date().timeIntervalSince1970 * 1000)
    }
}

struct AccountCodeReceipt: Decodable {
    let expiresAt: Int64?
    let nextSendAt: Int64
}

enum AccountCodePurpose: String, Encodable {
    case login, register
    case resetPassword = "reset_password"
}

enum AccountContact: Equatable {
    case phone(String), email(String)

    var phone: String? {
        if case .phone(let value) = self { return value }
        return nil
    }

    var email: String? {
        if case .email(let value) = self { return value }
        return nil
    }
}

enum AccountSignInRequest {
    case password(identifier: String, password: String)
    case code(contact: AccountContact, code: String)
    case register(contact: AccountContact, username: String, password: String, code: String)
}

private struct AccountCodeRequest: Encodable {
    let email: String?
    let phone: String?
    let purpose: AccountCodePurpose
}

private struct PasswordLoginRequest: Encodable {
    let identifier: String
    let password: String
}

private struct CodeLoginRequest: Encodable {
    let email: String?
    let phone: String?
    let code: String
}

private struct RegisterAccountRequest: Encodable {
    let email: String?
    let phone: String?
    let username: String
    let password: String
    let code: String
}

private struct ResetAccountPasswordRequest: Encodable {
    let email: String?
    let phone: String?
    let code: String
    let newPassword: String
}

/// 登录、注册与密码重置复用设备鉴权，只有明确的设备凭证失效才允许重新签发后重试一次。
final class AccountAPI {
    private let system: SystemAPIClient
    private let device: DeviceIdentityService

    init(system: SystemAPIClient, device: DeviceIdentityService) {
        self.system = system
        self.device = device
    }

    func requestCode(contact: AccountContact, purpose: AccountCodePurpose) async throws -> AccountCodeReceipt {
        let path = contact.email == nil ? "/api/auth/phone-code" : "/api/auth/email-code"
        return try await deviceRequest(path: path, body: AccountCodeRequest(email: contact.email, phone: contact.phone, purpose: purpose))
    }

    func authenticate(_ request: AccountSignInRequest) async throws -> ServerAccountSession {
        let session: ServerAccountSession
        switch request {
        case .password(let identifier, let password):
            session = try await deviceRequest(path: "/api/auth/login/password", body: PasswordLoginRequest(identifier: identifier, password: password))
        case .code(let contact, let code):
            session = try await deviceRequest(path: "/api/auth/login/code", body: CodeLoginRequest(email: contact.email, phone: contact.phone, code: code))
        case .register(let contact, let username, let password, let code):
            session = try await deviceRequest(path: "/api/auth/register", body: RegisterAccountRequest(
                email: contact.email, phone: contact.phone, username: username, password: password, code: code
            ))
        }
        guard session.isValid else { throw APIError.invalidResponse }
        return session
    }

    func resetPassword(contact: AccountContact, code: String, password: String) async throws {
        let _: EmptyAPIResponse = try await deviceRequest(path: "/api/auth/password/reset", body: ResetAccountPasswordRequest(
            email: contact.email, phone: contact.phone, code: code, newPassword: password
        ))
    }

    func currentUser(token: String) async throws -> ServerAccountUser {
        try await system.request(.get, path: "/api/auth/me", credentials: .init(userToken: token))
    }

    func refresh(token: String) async throws -> ServerAccountSession {
        let session: ServerAccountSession = try await system.request(.post, path: "/api/auth/refresh", credentials: .init(userToken: token))
        guard session.isValid else { throw APIError.invalidResponse }
        return session
    }

    private func deviceRequest<Value: Decodable>(path: String, body: any Encodable) async throws -> Value {
        let credentials = try await device.credentials()
        try Task.checkCancellation()
        do {
            return try await system.request(.post, path: path, body: body, credentials: credentials.requestCredentials)
        } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            let refreshed = try await device.credentials(replacing: credentials.token)
            try Task.checkCancellation()
            return try await system.request(.post, path: path, body: body, credentials: refreshed.requestCredentials)
        }
    }
}
