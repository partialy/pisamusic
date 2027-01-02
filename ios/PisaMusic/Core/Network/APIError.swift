import Foundation

nonisolated enum APIError: LocalizedError, Sendable {
    case invalidRequest
    case network
    case invalidResponse
    case encryption
    case signingConfiguration
    case storage
    case imageInvalid
    case imageCompression
    case imageUpload
    case server(status: Int, code: Int, key: String?, message: String, retryAfter: Int?)

    var errorKey: String? {
        if case .server(_, _, let key, _, _) = self { return key }
        return nil
    }

    var httpStatus: Int? {
        if case .server(let status, _, _, _, _) = self { return status }
        return nil
    }

    var blocksStartup: Bool {
        if case .server(_, let code, let key, _, _) = self { return code == -233 || key == "DEVICE_LOCKED" }
        return false
    }

    var retryAfterSeconds: Int? {
        if case .server(_, _, _, _, let retry) = self { return retry }
        return nil
    }

    var errorDescription: String? {
        switch self {
        case .invalidRequest: "请求参数无效"
        case .network: "无法连接服务，请检查网络后重试"
        case .invalidResponse: "服务返回的数据格式有误"
        case .signingConfiguration: "当前构建缺少签名配置，请联系开发者"
        case .encryption: "请求加密或响应验签失败"
        case .imageInvalid: "图片格式或尺寸不符合要求，请重新选择"
        case .imageCompression: "图片压缩失败，请重新选择"
        case .imageUpload: "头像上传失败，请重试"
        case .storage: "安全凭据存储不可用，请重新打开应用"
        case .server(let status, let code, let key, let message, _):
            switch key {
            case "GUEST_PLAYBACK_QUOTA_EXCEEDED": Self.localizedServerMessage(message) ?? "游客播放次数已用完，请登录后播放"
            case "GUEST_PLAYBACK_QUOTA_BUSY": "正在处理播放请求，请稍后重试"
            case "DEVICE_IDENTITY_INVALID": "设备身份已失效，请重试"
            case "DEVICE_LOCKED": "当前设备不可用"
            case "DEVICE_REGISTER_LIMIT_REACHED": "当前设备注册达到上限，请登录已有账号"
            case "VERIFICATION_RATE_LIMITED": "验证码发送过于频繁，请稍后重试"
            case "ACCOUNT_BANNED": Self.localizedServerMessage(message) ?? "当前账号已被限制"
            default:
                Self.localizedServerMessage(message) ?? {
                    if code == -233 { return "服务器正在维护，请稍后重试" }
                    if status == 401 { return "身份验证失败，请重新登录或检查输入" }
                    if status == 403 { return "当前账号或设备无权执行此操作" }
                    if status == 429 { return "操作过于频繁，请稍后重试" }
                    return "请求失败，请稍后重试（\(code)）"
                }()
            }
        }
    }

    private static func localizedServerMessage(_ value: String) -> String? {
        let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard text.count <= 200, text.range(of: "[\\p{Han}]", options: .regularExpression) != nil else { return nil }
        return text
    }
}
