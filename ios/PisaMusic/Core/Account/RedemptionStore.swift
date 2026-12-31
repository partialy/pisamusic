import Foundation
import Observation

enum RedemptionReward: Equatable {
    case vip(days: Int)
    case downloads(count: Int)

    var title: String {
        switch self {
        case .vip: "VIP 时长"
        case .downloads: "额外下载次数"
        }
    }

    var amount: String {
        switch self {
        case .vip(let days): "+\(days) 天"
        case .downloads(let count): "+\(count) 次"
        }
    }

    var successMessage: String {
        switch self {
        case .vip(let days): "模拟兑换成功，已获得 \(days) 天 VIP"
        case .downloads(let count): "模拟兑换成功，已获得 \(count) 次额外下载次数"
        }
    }
}

struct RedemptionRecord: Identifiable {
    let code: String
    let reward: RedemptionReward
    let createdAt: Date

    var id: String { code }
}

/// 窗口内模拟兑换记录，不发起真实权益请求。
@Observable
final class RedemptionStore {
    enum Result {
        case success(RedemptionReward)
        case failure(String)
    }

    private let samples: [String: RedemptionReward] = [
        "PISA-VIP7": .vip(days: 7),
        "PISA-QUOTA10": .downloads(count: 10)
    ]

    private(set) var records: [RedemptionRecord] = [
        .init(code: "DEMO-QUOTA5", reward: .downloads(count: 5), createdAt: .now.addingTimeInterval(-86_400))
    ]

    func redeem(_ input: String) -> Result {
        let code = input.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        guard code.range(of: "^[A-Z0-9_-]{4,32}$", options: .regularExpression) != nil else {
            return .failure("兑换码须为 4–32 位字母、数字、下划线或短横线。")
        }
        guard !records.contains(where: { $0.code == code }) else {
            return .failure("该兑换码已经使用。")
        }
        guard let reward = samples[code] else { return .failure("兑换码无效，请使用说明中的模拟兑换码。") }
        records.insert(.init(code: code, reward: reward, createdAt: .now), at: 0)
        return .success(reward)
    }
}
