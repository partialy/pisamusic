import Foundation

enum ThirdPartyLoginMethod: String, Identifiable {
    case qr = "扫码登录"
    case sms = "手机号登录"
    case web = "网页登录"

    var id: Self { self }
}

struct ThirdPartyLoginRequest: Identifiable {
    let provider: ThirdPartyProvider
    var method: ThirdPartyLoginMethod?

    var id: ThirdPartyProvider { provider }
}

/// 三方登录交互状态（真实流程 + 预览模拟兼容）。
struct ThirdPartyLoginState {
    enum QRStage: Equatable {
        case idle, loading, waiting, scanned, expired
    }

    let provider: ThirdPartyProvider
    private(set) var method: ThirdPartyLoginMethod
    var qrStage: QRStage = .idle
    var qrStart: ThirdPartyQRStart?
    var qrStatusText = ""
    var kgDevice: KGAccountDeviceBinding?

    var phone = ""
    var code = ""
    var smsCooldownUntil: Date?
    var smsCandidates: [ThirdPartySMSCandidate] = []
    var selectedCandidateID: String?
    var feedback: AccountAuthState.Message?
    var isBusy = false

    init(provider: ThirdPartyProvider, method: ThirdPartyLoginMethod? = nil) {
        self.provider = provider
        if provider.isWebOnlyPlatform {
            self.method = .web
        } else {
            self.method = method ?? .qr
        }
    }

    var nativeMethods: [ThirdPartyLoginMethod] {
        provider.isCorePlatform ? [.qr, .sms] : []
    }

    var supportsWebFallback: Bool {
        provider == .wy || provider == .qq
    }

    func remainingSMSSeconds(at date: Date) -> Int {
        guard let cooldown = smsCooldownUntil else { return 0 }
        return max(0, Int(ceil(cooldown.timeIntervalSince(date))))
    }

    func remainingQRText(at date: Date) -> String {
        guard let expires = qrStart?.expiresAt else { return "" }
        let remain = max(0, Int(expires.timeIntervalSince(date)))
        return String(format: "%02d:%02d", remain / 60, remain % 60)
    }

    mutating func switchMethod(_ next: ThirdPartyLoginMethod) {
        guard method != next else { return }
        method = next
        qrStage = .idle
        qrStart = nil
        qrStatusText = ""
        smsCandidates = []
        selectedCandidateID = nil
        feedback = nil
        isBusy = false
    }

    mutating func resetQR() {
        qrStage = .idle
        qrStart = nil
        qrStatusText = ""
    }
}
