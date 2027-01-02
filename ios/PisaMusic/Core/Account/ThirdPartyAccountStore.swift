import Foundation
import Observation

enum ThirdPartyProvider: String, CaseIterable, Identifiable {
    case kg = "KG"
    case wy = "WY"
    case kl = "KL"
    case qq = "QQ"
    case migu = "M"
    case fivesing = "5"
    case qianqian = "千"

    var id: Self { self }

    var title: String { musicSource.fullLabel }

    var musicSource: MusicSource {
        switch self {
        case .kg: .kg
        case .wy: .wy
        case .kl: .kgLite
        case .qq: .qq
        case .migu: .migu
        case .fivesing: .fivesing
        case .qianqian: .qianqian
        }
    }

    var supportsPlaylistImport: Bool { self == .kg || self == .wy || self == .qq }
}

enum ThirdPartyValidity: String {
    case valid = "有效"
    case expired = "过期"
    case unchecked = "未校验"
}

struct ThirdPartyAccount {
    let nickname: String
    var validity: ThirdPartyValidity
    let isVIP: Bool
}

/// 第三方账号模拟状态与主账号独立，模拟登录操作不接收或保存真实 Cookie。
@Observable
final class ThirdPartyAccountStore {
    var autoRefresh = true
    private(set) var lastRefresh: Date?
    private(set) var lastResult: String = "暂无"
    private(set) var accounts: [ThirdPartyProvider: ThirdPartyAccount] = [
        .kg: .init(nickname: "酷狗听友", validity: .valid, isVIP: true),
        .wy: .init(nickname: "云音乐听友", validity: .expired, isVIP: false),
        .kl: .init(nickname: "概念版听友", validity: .unchecked, isVIP: false)
    ]
    private(set) var importedPlaylistIDs: Set<String> = []

    var importProviders: [ThirdPartyProvider] {
        ThirdPartyProvider.allCases.filter { $0.supportsPlaylistImport && accounts[$0]?.validity == .valid }
    }

    func status(for provider: ThirdPartyProvider) -> String {
        switch accounts[provider]?.validity {
        case .valid: "已登录"
        case .expired: "已过期"
        case .unchecked: "未校验"
        case nil: "未登录"
        }
    }

    func signIn(_ provider: ThirdPartyProvider) {
        accounts[provider] = .init(nickname: "\(provider.title)听友", validity: .valid, isVIP: provider == .kg || provider == .wy)
    }

    @discardableResult
    func refresh(_ provider: ThirdPartyProvider? = nil) -> (success: Int, failure: Int) {
        let providers = provider.map { [$0] } ?? ThirdPartyProvider.allCases
        var success = 0
        var failure = 0
        for source in providers {
            guard var account = accounts[source] else { continue }
            if account.validity == .expired {
                failure += 1
            } else {
                account.validity = .valid
                accounts[source] = account
                success += 1
            }
        }
        if success + failure > 0 {
            lastRefresh = .now
            lastResult = failure == 0 ? "成功" : "\(success) 成功 / \(failure) 过期"
        }
        return (success, failure)
    }

    func clear(_ provider: ThirdPartyProvider? = nil) {
        if let provider { accounts.removeValue(forKey: provider) }
        else { accounts.removeAll() }
    }

    func markImported(_ id: String) {
        importedPlaylistIDs.insert(id)
    }
}
