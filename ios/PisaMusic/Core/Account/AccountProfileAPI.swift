import Foundation

/// PATCH 明确区分未修改字段与清空字段；生日本身使用公历日期字符串。
struct AccountProfilePatch: Encodable {
    var nickname: String?
    var username: String?
    var gender: String??
    var birthday: String??
    var bio: String??
    var email: String?
    var phone: String?
    var code: String?
    var avatarKey: String?
    var avatarSessionId: String?

    var isEmpty: Bool {
        nickname == nil && username == nil && gender == nil && birthday == nil && bio == nil && email == nil && phone == nil && avatarKey == nil
    }
}

struct ListeningSummary: Decodable, Equatable {
    struct Level: Decodable, Equatable { let level: Int }
    let totalMinutes: Int
    let level: Level
}

private struct ProfileContactRequest: Encodable { let email: String?; let phone: String? }
private struct ChangePasswordRequest: Encodable { let currentPassword: String; let newPassword: String }
private struct AvatarTicketRequest: Encodable {
    let fileName: String
    let fileSize: Int
    let mimeType: String
    let uploadProtocol = 2
}

struct ImageUploadTicket: Decodable {
    let method: String
    let provider: String
    let sessionId: String
    let key: String
    let uploadUrl: String
    let uploadToken: String?
    let expiresAt: Int64
    let headers: [String: String]?
}

/// 资料、验证码与头像上传复用系统鉴权。对象存储直传不携带用户 JWT。
final class AccountProfileAPI {
    private let system: SystemAPIClient
    private let device: DeviceIdentityService
    private let uploader: UserImageUploader

    init(system: SystemAPIClient, device: DeviceIdentityService) {
        self.system = system
        self.device = device
        uploader = UserImageUploader(environment: system.environment)
    }

    func update(_ patch: AccountProfilePatch, token: String) async throws -> ServerAccountSession {
        let session: ServerAccountSession = try await system.request(.patch, path: "/api/auth/profile", body: patch, credentials: .init(userToken: token))
        guard session.isValid else { throw APIError.invalidResponse }
        return session
    }

    func sendCode(to contact: AccountContact, token: String) async throws -> AccountCodeReceipt {
        let path = contact.email == nil ? "/api/auth/profile/phone-code" : "/api/auth/profile/email-code"
        let body = ProfileContactRequest(email: contact.email, phone: contact.phone)
        let credentials = try await device.credentials()
        func send(_ device: DeviceCredentials) async throws -> AccountCodeReceipt {
            try await system.request(.post, path: path, body: body, credentials: .init(userToken: token, deviceToken: device.token, deviceID: device.id))
        }
        do { return try await send(credentials) }
        catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            return try await send(device.credentials(replacing: credentials.token))
        }
    }

    func bind(_ contact: AccountContact, code: String, token: String) async throws -> ServerAccountSession {
        let patch = AccountProfilePatch(email: contact.email, phone: contact.phone, code: code)
        let device = try await device.credentials()
        let result: ServerAccountSession = try await system.request(.patch, path: "/api/auth/profile", body: patch,
            credentials: .init(userToken: token, deviceToken: device.token, deviceID: device.id))
        guard result.isValid else { throw APIError.invalidResponse }
        return result
    }

    func changePassword(current: String, new: String, token: String) async throws {
        let _: EmptyAPIResponse = try await system.request(.post, path: "/api/auth/password/change",
            body: ChangePasswordRequest(currentPassword: current, newPassword: new), credentials: .init(userToken: token))
    }

    func listening(token: String) async throws -> ListeningSummary {
        try await system.request(.get, path: "/api/listening/summary", credentials: .init(userToken: token))
    }

    func uploadAvatar(_ image: CompressedUserImage, token: String, validateSession: () throws -> Void) async throws -> ServerAccountSession {
        try validateSession()
        let ticket: ImageUploadTicket = try await system.request(.post, path: "/api/auth/avatar/upload-token",
            body: AvatarTicketRequest(fileName: image.fileName, fileSize: image.data.count, mimeType: image.mimeType), credentials: .init(userToken: token))
        do {
            try validateSession()
            try await uploader.upload(image, ticket: ticket)
            try validateSession()
            return try await update(.init(avatarKey: ticket.key, avatarSessionId: ticket.sessionId), token: token)
        } catch {
            // 取消或失败时由服务端会话控制回收尚未提交的文件；未确认的上传由服务端定时清理。
            let _: EmptyAPIResponse? = try? await system.request(.post, path: "/api/storage/uploads/\(ticket.sessionId)/abort", credentials: .init(userToken: token))
            throw error
        }
    }
}
