import Foundation

enum ThirdPartyLoginMethod: String, Identifiable {
    case qr = "扫码登录"
    case sms = "手机号登录"
    case web = "网页登录"
    case klAuto = "KLAUTO"

    var id: Self { self }
}

struct ThirdPartyLoginRequest: Identifiable {
    let provider: ThirdPartyProvider
    var method: ThirdPartyLoginMethod?

    var id: ThirdPartyProvider { provider }
}

/// 三方登录模拟会话，扫码/验证码只在表单内存中存在。
struct ThirdPartyLoginState {
    enum QRStage {
        case idle, waiting, scanned
    }

    let provider: ThirdPartyProvider
    private(set) var method: ThirdPartyLoginMethod
    private(set) var qrStage: QRStage = .idle
    private(set) var qrToken: UUID?
    var sms = AccountAuthState()

    init(provider: ThirdPartyProvider, method: ThirdPartyLoginMethod? = nil) {
        self.provider = provider
        let supportsQR = provider == .kg || provider == .wy || provider == .kl || provider == .qq
        self.method = method ?? (supportsQR ? .qr : .web)
        sms.selectMethod(.phone)
    }

    var nativeMethods: [ThirdPartyLoginMethod] {
        switch provider {
        case .kg, .wy, .kl, .qq: [.qr, .sms]
        default: []
        }
    }

    var fallbackMethod: ThirdPartyLoginMethod? {
        switch provider {
        case .wy, .qq: .web
        case .kl: .klAuto
        default: nil
        }
    }

    var qrPayload: String? {
        qrToken.map { "PISAMUSIC-MOCK-LOGIN:\(provider.rawValue):\($0.uuidString)" }
    }

    mutating func switchMethod(_ next: ThirdPartyLoginMethod) {
        guard method != next else { return }
        method = next
        qrStage = .idle
        qrToken = nil
        sms = AccountAuthState()
        sms.selectMethod(.phone)
    }

    mutating func generateQR() {
        guard method == .qr else { return }
        qrStage = .waiting
        qrToken = UUID()
    }

    mutating func simulateScan() {
        guard method == .qr, qrStage == .waiting else { return }
        qrStage = .scanned
    }

    mutating func submitSMS() -> Bool {
        guard method == .sms, case .signIn? = sms.submit() else { return false }
        return true
    }
}
