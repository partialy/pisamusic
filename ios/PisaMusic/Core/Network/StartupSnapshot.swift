import Foundation

struct StartupAgreement: Decodable, Equatable {
    let version: Int
    let acceptedUpToDate: Bool
    let title: String
    let content: String
}

struct StartupAccount: Decodable {
    let status: String
    let session: ServerAccountSession?
}

/// 聚合配置中的私有字段仅保留在内存，不放入磁盘缓存。
struct StartupSnapshot: Decodable {
    let bootstrap: GatewayBootstrap
    let device: DeviceReportResponse
    let agreement: StartupAgreement
    let account: StartupAccount
    let announcements: [APIJSONValue]
    let unreadMessages: APIJSONValue?
    let unreadFeedbackReplies: APIJSONValue?
    let sidebarMenu: APIJSONValue?
    let im: APIJSONValue?
    let notifications: APIJSONValue?
}

extension StartupSnapshot {
    var presentation: StartupPresentationData {
        .init(announcements: announcements, unreadMessages: unreadMessages, unreadFeedbackReplies: unreadFeedbackReplies,
              sidebarMenu: sidebarMenu, im: im, notifications: notifications)
    }
}

/// 展示层只保留需要的摘要，不持有 JWT 或设备凭据。
struct StartupPresentationData: Equatable {
    let announcements: [APIJSONValue]
    let unreadMessages: APIJSONValue?
    let unreadFeedbackReplies: APIJSONValue?
    let sidebarMenu: APIJSONValue?
    let im: APIJSONValue?
    let notifications: APIJSONValue?
}

struct StartupSidebarBuiltin {
    let enabled: Bool
    let name: String?
}

struct StartupRequest: Encodable {
    var device: DeviceReportRequest
    let agreementVersion: Int
    let announcementVersion = 3
    let sidebarMenuSchemaVersion = 3
    let unreadMessageLimit = 20
    let unreadFeedbackReplyLimit = 20
}

/// 启动公告沿用 PM Doc 文本块，原始协议仍由 StartupSnapshot 保留。
nonisolated struct StartupAnnouncement: Identifiable, Sendable {
    let id: String
    let text: String
    let showEveryTime: Bool
    let confirmText: String

    init?(_ value: APIJSONValue) {
        guard let id = value["id"].stringValue, !id.isEmpty,
              let blocks = value["content"]["blocks"].arrayValue else { return nil }
        self.id = id
        showEveryTime = value["showEveryTime"].boolValue ?? false
        confirmText = value["confirmText"].stringValue.flatMap { $0.isEmpty ? nil : $0 } ?? "知道了"
        text = blocks.compactMap(Self.text).joined(separator: "\n\n")
        guard !text.isEmpty else { return nil }
    }

    private static func text(_ block: APIJSONValue) -> String? {
        switch block["type"].stringValue {
        case "heading", "callout": block["text"].stringValue
        case "paragraph": inline(block["inlines"])
        case "list": block["items"].arrayValue?.map { "• " + inline($0) }.joined(separator: "\n")
        case "kv_card": block["items"].arrayValue?.map { "\($0["label"].stringValue ?? "")  \($0["value"].stringValue ?? "")" }.joined(separator: "\n")
        case "image": block["alt"].stringValue
        default: nil
        }
    }

    private static func inline(_ value: APIJSONValue) -> String {
        value.arrayValue?.compactMap { $0["text"].stringValue }.joined() ?? ""
    }
}
