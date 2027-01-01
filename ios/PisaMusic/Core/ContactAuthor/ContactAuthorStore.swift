import Foundation
import Observation

enum ContactMessageContent: Hashable {
    case text(String)
    case image(asset: String, name: String)
    case file(name: String, size: String)

    var summary: String {
        switch self {
        case .text(let text): text
        case .image: "[图片]"
        case .file(let name, _): "[文件] \(name)"
        }
    }
}

struct ContactMessage: Identifiable, Hashable {
    let id = UUID()
    let content: ContactMessageContent
    let isOutgoing: Bool
    let date: Date
}

struct ContactConversation: Identifiable {
    let id: String
    let title: String
    let avatarAsset: String?
    let symbol: String
    let isOfficial: Bool
    let isOnline: Bool
    let isArchived: Bool
    var isPinned: Bool
    var unreadCount: Int
    var messages: [ContactMessage]

    var lastMessage: ContactMessage? { messages.last }
    var preview: String { lastMessage?.content.summary ?? "发送一条消息开始对话" }
}

/// 窗口级模拟会话，草稿和已读状态在切换会话、尺寸及页面时保留。
@Observable
final class ContactAuthorStore {
    static let maximumMessageLength = 2000
    private(set) var conversations: [ContactConversation] = ContactAuthorStore.mockConversations()
    private var drafts: [String: String] = [:]

    func visibleConversations(archived: Bool, query: String) -> [ContactConversation] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return conversations.filter {
            $0.isArchived == archived &&
                (term.isEmpty || $0.title.localizedCaseInsensitiveContains(term) || $0.preview.localizedCaseInsensitiveContains(term))
        }.sorted { lhs, rhs in
            if lhs.isPinned != rhs.isPinned { return lhs.isPinned }
            return (lhs.lastMessage?.date ?? .distantPast) > (rhs.lastMessage?.date ?? .distantPast)
        }
    }

    func conversation(_ id: String?) -> ContactConversation? {
        conversations.first { $0.id == id }
    }

    func markRead(_ id: String) {
        guard let index = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[index].unreadCount = 0
    }

    func togglePin(_ id: String) {
        guard let index = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[index].isPinned.toggle()
    }

    func draft(for id: String) -> String { drafts[id, default: ""] }

    func setDraft(_ text: String, for id: String) {
        drafts[id] = text
    }

    @discardableResult
    func sendText(to id: String) -> Bool {
        let text = draft(for: id).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, text.count <= Self.maximumMessageLength else { return false }
        guard send(.text(text), to: id) else { return false }
        drafts[id] = ""
        return true
    }

    @discardableResult
    func send(_ content: ContactMessageContent, to id: String) -> Bool {
        guard let index = conversations.firstIndex(where: { $0.id == id }),
              !conversations[index].isArchived else { return false }
        conversations[index].messages.append(.init(content: content, isOutgoing: true, date: .now))
        return true
    }

    private static func mockConversations() -> [ContactConversation] {
        let now = Date.now
        func message(_ text: String, outgoing: Bool = false, minutesAgo: Double) -> ContactMessage {
            ContactMessage(content: .text(text), isOutgoing: outgoing, date: now.addingTimeInterval(-minutesAgo * 60))
        }

        return [
            ContactConversation(
                id: "author", title: "Pisa Music 作者", avatarAsset: "AccountAppIcon", symbol: "person",
                isOfficial: true, isOnline: true, isArchived: false, isPinned: true, unreadCount: 2,
                messages: [
                    message("你好，欢迎联系作者。使用过程中遇到的问题或建议，都可以在这里反馈。", minutesAgo: 65),
                    message("你好！平板上的本地音乐体验很不错，想问一下歌词样式在哪里调整？", outgoing: true, minutesAgo: 62),
                    message("可以进入设置 → 歌词与排版，里面有字号、颜色和动态效果的选项。", minutesAgo: 60),
                    message("收到，我去试一下，谢谢！", outgoing: true, minutesAgo: 27),
                    message("不客气，后续有问题随时留言。", minutesAgo: 25),
                    message("如果遇到显示问题，也可以附上截图，方便定位。", minutesAgo: 22)
                ]
            ),
            ContactConversation(
                id: "support", title: "技术支持", avatarAsset: nil, symbol: "wrench",
                isOfficial: true, isOnline: false, isArchived: false, isPinned: false, unreadCount: 1,
                messages: [
                    message("您好，请问曲库分类支持按文件夹查看吗？", outgoing: true, minutesAgo: 180),
                    message("本地音乐页面已经提供歌手、专辑和文件夹分类入口。", minutesAgo: 160)
                ]
            ),
            ContactConversation(
                id: "feedback", title: "体验反馈", avatarAsset: nil, symbol: "bubble.left",
                isOfficial: true, isOnline: false, isArchived: false, isPinned: false, unreadCount: 0,
                messages: [
                    message("建议平板适配双栏布局，查看详情更方便。", outgoing: true, minutesAgo: 1600),
                    message("感谢建议，已经记录下来。", minutesAgo: 1550)
                ]
            ),
            ContactConversation(
                id: "archived", title: "往期官方会话", avatarAsset: "AccountAppIcon", symbol: "person",
                isOfficial: true, isOnline: false, isArchived: true, isPinned: false, unreadCount: 0,
                messages: [
                    message("感谢您一直以来的支持。", minutesAgo: 12000),
                    message("期待新版本！", outgoing: true, minutesAgo: 11995),
                    message("本会话已归档，记录将保留供您查看。", minutesAgo: 11000)
                ]
            )
        ]
    }
}
