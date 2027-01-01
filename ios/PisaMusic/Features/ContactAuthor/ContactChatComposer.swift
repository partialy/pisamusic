import SwiftUI

enum ContactAttachment: CaseIterable, Identifiable {
    case image, camera, file
    var id: Self { self }

    var title: String {
        switch self {
        case .image: "图片"
        case .camera: "拍摄"
        case .file: "文件"
        }
    }

    var icon: String {
        switch self {
        case .image: "photo"
        case .camera: "camera"
        case .file: "doc"
        }
    }

    var content: ContactMessageContent {
        switch self {
        case .image: .image(asset: "DefaultPlaylistCover", name: "模拟图片")
        case .camera: .image(asset: "AccountAppIcon", name: "模拟拍摄")
        case .file: .file(name: "问题反馈.txt", size: "2.4 KB")
        }
    }
}

struct ContactChatComposer: View {
    @Binding var draft: String
    let onSend: () -> Void
    let onAttachment: (ContactAttachment) -> Void

    private enum Panel { case emoji, attachments }
    @State private var panel: Panel?
    @FocusState private var focused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let emojis = ["😊", "👍", "❤️", "🎵", "😂", "🙌", "🤔", "😄", "🎧", "👏", "🙏", "✨"]

    private var canSend: Bool { !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var animation: Animation? { reduceMotion ? nil : .easeInOut(duration: 0.22) }

    var body: some View {
        VStack(spacing: 0) {
            Rectangle()
                .fill(PisaTheme.secondary.opacity(0.12))
                .frame(height: 0.5)
            HStack(alignment: .bottom, spacing: 7) {
                TextField("输入消息…", text: $draft, axis: .vertical)
                    .font(.subheadline)
                    .lineLimit(1...5)
                    .focused($focused)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .frame(minHeight: 42)
                    .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 13))
                    .accessibilityLabel("输入消息")
                    .accessibilityIdentifier("contact.message.input")

                Button {
                    toggle(.emoji)
                } label: {
                    PisaIcon("face.smiling", size: 27)
                        .foregroundStyle(panel == .emoji ? PisaTheme.brand : PisaTheme.secondary)
                        .frame(width: 38, height: 42)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("表情")

                if canSend {
                    Button {
                        onSend()
                    } label: {
                        Text("发送")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 13)
                            .frame(minHeight: 40)
                            .background(PisaTheme.brand, in: RoundedRectangle(cornerRadius: 11))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("contact.message.send")
                } else {
                    Button { toggle(.attachments) } label: {
                        PisaIcon("plus", size: 27)
                            .foregroundStyle(panel == .attachments ? PisaTheme.brand : PisaTheme.secondary)
                            .frame(width: 38, height: 42)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("更多功能")
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .animation(animation, value: canSend)

            if let panel {
                switch panel {
                case .emoji:
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 38), spacing: 8)], spacing: 8) {
                        ForEach(emojis, id: \.self) { emoji in
                            Button { draft.append(emoji) } label: {
                                Text(emoji)
                                    .font(.system(size: 27))
                                    .frame(maxWidth: .infinity, minHeight: 42)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(14)
                case .attachments:
                    HStack(spacing: 24) {
                        ForEach(ContactAttachment.allCases) { attachment in
                            Button {
                                withAnimation(animation) { self.panel = nil }
                                onAttachment(attachment)
                            } label: {
                                VStack(spacing: 7) {
                                    PisaIcon(attachment.icon, size: 28)
                                        .foregroundStyle(PisaTheme.text)
                                        .frame(width: 58, height: 58)
                                        .background(PisaTheme.canvas, in: RoundedRectangle(cornerRadius: 15))
                                    Text(attachment.title)
                                        .font(.caption)
                                        .foregroundStyle(PisaTheme.secondary)
                                }
                            }
                            .buttonStyle(.plain)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(16)
                }
            }
        }
        .background(PisaTheme.canvas)
        .onChange(of: focused) { _, isFocused in
            if isFocused { withAnimation(animation) { panel = nil } }
        }
    }

    private func toggle(_ next: Panel) {
        focused = false
        withAnimation(animation) { panel = panel == next ? nil : next }
    }
}
