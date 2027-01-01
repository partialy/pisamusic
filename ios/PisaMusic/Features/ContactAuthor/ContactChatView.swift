import SwiftUI
import UIKit

struct ContactChatView: View {
    let conversation: ContactConversation
    let onBack: (() -> Void)?

    @Environment(ContactAuthorStore.self) private var store
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var notice: PisaMessage?
    @State private var dialog: PisaDialog?
    @State private var imagePreview: ContactImagePreview?

    private var draft: Binding<String> {
        Binding(get: { store.draft(for: conversation.id) }, set: { store.setDraft($0, for: conversation.id) })
    }

    var body: some View {
        VStack(spacing: 0) {
            header
                .pisaAmbientDetailHeader(chrome: .scrolling(offset: 0))
            messages
            if conversation.isArchived {
                Text("历史归档会话，仅支持查看记录")
                    .font(.footnote)
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(14)
                    .background(PisaTheme.mutedSurface)
            } else {
                ContactChatComposer(draft: draft, onSend: send, onAttachment: confirmAttachment)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(PisaTheme.canvas)
        .pisaToast($notice, identifier: "contact.notice", topInset: 64)
        .pisaDialog($dialog)
        .sheet(item: $imagePreview) { preview in
            PisaModal(size: .compact) {
                ContactImagePreviewContent(preview: preview)
            }
        }
    }

    private var header: some View {
        HStack(spacing: 10) {
            if let onBack {
                Button(action: onBack) {
                    PisaIcon("chevron.left", size: 22)
                        .frame(width: 44, height: 44)
                        .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("返回会话列表")
                .accessibilityIdentifier("contact.chat.back")
            }
            ContactAvatar(asset: conversation.avatarAsset, symbol: conversation.symbol, size: 38)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 5) {
                    Text(conversation.title)
                        .font(.headline)
                        .lineLimit(1)
                    if conversation.isOfficial { ContactOfficialBadge() }
                }
                HStack(spacing: 5) {
                    Circle()
                        .fill(conversation.isOnline ? Color.green : PisaTheme.tertiary)
                        .frame(width: 7, height: 7)
                    Text(conversation.isArchived ? "历史只读会话" : (conversation.isOnline ? "在线 · 模拟" : "离线 · 模拟"))
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
            Spacer(minLength: 0)
            if !conversation.isArchived {
                Menu {
                    Button { store.togglePin(conversation.id) } label: {
                        Label(conversation.isPinned ? "取消置顶" : "置顶会话", systemImage: "pin")
                    }
                    Button {
                        store.markRead(conversation.id)
                        notice = .init("已标记为已读", tone: .success)
                    } label: { Label("标为已读", systemImage: "checkmark.circle") }
                } label: {
                    PisaIcon("ellipsis", size: 24)
                        .frame(width: 40, height: 40)
                        .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
                }
                .accessibilityLabel("会话更多操作")
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var messages: some View {
        GeometryReader { viewport in
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(spacing: 10) {
                        if conversation.messages.isEmpty {
                            Text("发送一条消息开始对话")
                                .font(.subheadline)
                                .foregroundStyle(PisaTheme.tertiary)
                                .padding(.vertical, 40)
                        }
                        ForEach(Array(conversation.messages.enumerated()), id: \.element.id) { index, message in
                            if index == 0 || message.date.timeIntervalSince(conversation.messages[index - 1].date) >= 5 * 60 {
                                Text(ContactTime.chatLabel(message.date))
                                    .font(.caption)
                                    .foregroundStyle(PisaTheme.tertiary)
                                    .padding(.vertical, 8)
                                    .frame(maxWidth: .infinity)
                            }
                            ContactMessageBubble(message: message, conversation: conversation,
                                                 avatarAsset: account.avatarAsset,
                                                 maximumWidth: max(100, min(430, viewport.size.width * 0.70)),
                                                 onCopy: copy, onPreview: preview)
                                .id(message.id)
                        }
                        Color.clear.frame(height: 1).id("contact.chat.bottom")
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity)
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: conversation.lastMessage?.id, initial: true) { previous, current in
                    if previous == current {
                        reader.scrollTo("contact.chat.bottom", anchor: .bottom)
                    } else {
                        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.22)) {
                            reader.scrollTo("contact.chat.bottom", anchor: .bottom)
                        }
                    }
                }
                .onChange(of: viewport.size.height) { _, _ in
                    reader.scrollTo("contact.chat.bottom", anchor: .bottom)
                }
            }
        }
    }

    private func send() {
        if !store.sendText(to: conversation.id) {
            notice = .init("单条消息最多 \(ContactAuthorStore.maximumMessageLength) 字", tone: .warning)
        }
    }

    private func confirmAttachment(_ attachment: ContactAttachment) {
        dialog = PisaDialog(title: "发送模拟\(attachment.title)", message: "用于验收聊天附件样式", confirmTitle: "发送") {
            store.send(attachment.content, to: conversation.id)
        }
    }

    private func copy(_ text: String) {
        UIPasteboard.general.string = text
        notice = .init("已复制消息", tone: .success)
    }

    private func preview(_ content: ContactMessageContent) {
        switch content {
        case .image(let asset, let name):
            imagePreview = .init(asset: asset, name: name)
        case .file:
            notice = .init("模拟文件，暂未接入下载")
        case .text:
            break
        }
    }
}

private struct ContactMessageBubble: View {
    let message: ContactMessage
    let conversation: ContactConversation
    let avatarAsset: String
    let maximumWidth: CGFloat
    let onCopy: (String) -> Void
    let onPreview: (ContactMessageContent) -> Void

    private var bubble: AnyShapeStyle {
        if message.isOutgoing {
            AnyShapeStyle(LinearGradient(
                colors: [PisaTheme.adaptive(0xDCF2FF, 0x16406B), PisaTheme.adaptive(0xC8E9FF, 0x123458)],
                startPoint: .topLeading, endPoint: .bottomTrailing
            ))
        } else {
            AnyShapeStyle(PisaTheme.mutedSurface)
        }
    }

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            if message.isOutgoing {
                Spacer(minLength: 0)
            } else {
                ContactAvatar(asset: conversation.avatarAsset, symbol: conversation.symbol, size: 36)
            }

            VStack(alignment: message.isOutgoing ? .trailing : .leading, spacing: 4) {
                messageContent
                    .foregroundStyle(message.isOutgoing ? PisaTheme.adaptive(0x0F2942, 0xEDF6FF) : PisaTheme.text)
                    .padding(11)
                    .background(bubble, in: RoundedRectangle(cornerRadius: 15))
                    .frame(maxWidth: maximumWidth, alignment: message.isOutgoing ? .trailing : .leading)
                    .contextMenu {
                        if case .text(let text) = message.content {
                            Button { onCopy(text) } label: { Label("复制文字", systemImage: "doc.on.doc") }
                        }
                    }

                if message.isOutgoing {
                    HStack(spacing: 3) {
                        PisaIcon("checkmark", size: 13)
                        Text("已发送")
                    }
                    .font(.caption2)
                    .foregroundStyle(PisaTheme.secondary)
                }
            }
            if message.isOutgoing {
                ContactAvatar(asset: avatarAsset, symbol: "person", size: 36)
            } else {
                Spacer(minLength: 0)
            }
        }
        .accessibilityIdentifier("contact.message.\(message.id)")
    }

    @ViewBuilder
    private var messageContent: some View {
        switch message.content {
        case .text(let text):
            Text(text)
                .font(.body)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
        case .image(let asset, let name):
            Button { onPreview(message.content) } label: {
                Image(asset)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: 160, maxHeight: 160)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(name)
        case .file(let name, let size):
            Button { onPreview(message.content) } label: {
                HStack(spacing: 10) {
                    PisaIcon("doc", size: 30)
                        .foregroundStyle(PisaTheme.brand)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(name).font(.subheadline.weight(.medium))
                            .lineLimit(2)
                        Text(size).font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                }
            }
            .buttonStyle(.plain)
        }
    }
}

private struct ContactImagePreview: Identifiable {
    let asset: String
    let name: String
    var id: String { asset }
}

private struct ContactImagePreviewContent: View {
    let preview: ContactImagePreview
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 12) {
            PisaModalHeader(title: preview.name, onBack: { dismiss() }) { EmptyView() }
            Image(preview.asset)
                .resizable()
                .scaledToFit()
                .frame(maxWidth: 340, maxHeight: 340)
                .padding(20)
        }
        .background(PisaTheme.canvas)
    }
}
