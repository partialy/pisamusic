import SwiftUI

/// 联系作者独立占满窗口，宽窗口在同一展示层切换会话，紧凑窗口逐页显示。
struct ContactAuthorView: View {
    let onClose: () -> Void

    @Environment(ContactAuthorStore.self) private var store
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var selectedID: String?
    @State private var showsArchived = false
    @State private var showsSearch = false
    @State private var query = ""
    @FocusState private var searchFocused: Bool

    private var activeConversation: ContactConversation? { store.conversation(selectedID) }
    private var conversations: [ContactConversation] { store.visibleConversations(archived: showsArchived, query: query) }
    private var archiveCount: Int { store.visibleConversations(archived: true, query: "").count }
    private var animation: Animation? { reduceMotion ? nil : .easeInOut(duration: 0.24) }

    var body: some View {
        GeometryReader { viewport in
            let isWide = viewport.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
            if isWide {
                HStack(spacing: 0) {
                    conversationList
                        .frame(width: min(440, max(264, viewport.size.width * 0.36)))
                    Rectangle()
                        .fill(PisaTheme.secondary.opacity(0.13))
                        .frame(width: 1)
                        .accessibilityHidden(true)
                    if let conversation = activeConversation {
                        chat(conversation, isWide: true)
                    } else {
                        emptyChat
                    }
                }
            } else {
                ZStack {
                    if let conversation = activeConversation {
                        chat(conversation, isWide: false)
                            .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                    } else {
                        conversationList
                            .transition(.opacity)
                    }
                }
                .animation(animation, value: selectedID)
            }
        }
        .background(PisaTheme.canvas.ignoresSafeArea())
        .foregroundStyle(PisaTheme.text)
        .accessibilityAction(.escape) {
            if selectedID != nil { selectedID = nil }
            else { goBack() }
        }
    }

    private var conversationList: some View {
        VStack(spacing: 0) {
            VStack(spacing: 5) {
                PisaModalHeader(title: showsArchived ? "历史归档会话" : "联系作者", showsClose: false,
                                titleIdentifier: "contact.title", backIdentifier: "contact.exit", onBack: goBack) {
                    Button(action: toggleSearch) {
                        PisaIcon(showsSearch ? "xmark.circle.fill" : "magnifyingglass", size: 23)
                            .foregroundStyle(PisaTheme.text)
                            .frame(width: 40, height: 40)
                            .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(showsSearch ? "关闭搜索" : "搜索会话")
                }
                if showsSearch {
                    searchField
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .pisaAmbientDetailHeader(chrome: .scrolling(offset: 0))

            ScrollView {
                LazyVStack(spacing: 0) {
                    if conversations.isEmpty {
                        ContentUnavailableView(query.isEmpty ? "暂无消息会话" : "没有匹配的会话",
                                               systemImage: query.isEmpty ? "bubble.left" : "magnifyingglass")
                            .padding(.vertical, 36)
                    } else {
                        ForEach(conversations) { conversation in
                            Button { select(conversation) } label: {
                                ContactConversationRow(conversation: conversation, isSelected: selectedID == conversation.id)
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("contact.conversation.\(conversation.id)")
                            .accessibilityAddTraits(selectedID == conversation.id ? .isSelected : [])
                            .contextMenu {
                                if !conversation.isArchived {
                                    Button { store.togglePin(conversation.id) } label: {
                                        Label(conversation.isPinned ? "取消置顶" : "置顶会话", systemImage: "pin")
                                    }
                                    Button { store.markRead(conversation.id) } label: {
                                        Label("标为已读", systemImage: "checkmark.circle")
                                    }
                                }
                            }
                        }
                    }

                    if !showsArchived && query.isEmpty && archiveCount > 0 {
                        archiveEntry
                    }
                }
                .padding(.vertical, 5)
            }
            .scrollDismissesKeyboard(.interactively)
            .scrollBounceBehavior(.basedOnSize)

            if !showsArchived {
                Text("模拟会话")
                    .font(.caption)
                    .foregroundStyle(PisaTheme.tertiary)
                    .padding(.vertical, 10)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(PisaTheme.canvas)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            PisaIcon("magnifyingglass", size: 18)
                .foregroundStyle(PisaTheme.secondary)
            TextField("搜索会话", text: $query)
                .font(.subheadline)
                .focused($searchFocused)
                .submitLabel(.search)
                .onSubmit { searchFocused = false }
                .accessibilityIdentifier("contact.search")
            if !query.isEmpty {
                Button { query = "" } label: {
                    PisaIcon("xmark.circle.fill", size: 20)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("清除搜索")
            }
        }
        .padding(.horizontal, 12)
        .frame(minHeight: 40)
        .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 11))
        .padding(.horizontal, 16)
        .padding(.bottom, 9)
    }

    private var archiveEntry: some View {
        Button {
            searchFocused = false
            withAnimation(animation) {
                showsArchived = true
                selectedID = nil
                query = ""
            }
        } label: {
            HStack(spacing: 12) {
                PisaIcon("archivebox", size: 24)
                    .foregroundStyle(PisaTheme.brand)
                    .frame(width: 48, height: 48)
                    .background(PisaTheme.brand.opacity(0.10), in: RoundedRectangle(cornerRadius: 15))
                VStack(alignment: .leading, spacing: 5) {
                    Text("历史归档会话")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PisaTheme.text)
                    Text("查看往期只读记录")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer(minLength: 4)
                Text("\(archiveCount)")
                    .font(.caption)
                    .foregroundStyle(PisaTheme.tertiary)
                PisaIcon("chevron.right", size: 16)
                    .foregroundStyle(PisaTheme.tertiary)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("contact.archives")
    }

    private var emptyChat: some View {
        VStack(spacing: 14) {
            PisaIcon("bubble.left", size: 34)
                .foregroundStyle(PisaTheme.brand)
                .frame(width: 68, height: 68)
                .background(FeatureTone.sky.surface, in: RoundedRectangle(cornerRadius: 22))
            Text("选择一个会话开始聊天")
                .font(.headline)
            Text("在左侧列表点击会话，即可在此查看消息并回复")
                .font(.subheadline)
                .foregroundStyle(PisaTheme.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background { AmbientBackdrop() }
        .accessibilityIdentifier("contact.chat.empty")
    }

    private func chat(_ conversation: ContactConversation, isWide: Bool) -> some View {
        ContactChatView(conversation: conversation, onBack: isWide ? nil : { selectedID = nil })
            .id(conversation.id)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func select(_ conversation: ContactConversation) {
        searchFocused = false
        store.markRead(conversation.id)
        withAnimation(animation) { selectedID = conversation.id }
    }

    private func toggleSearch() {
        withAnimation(animation) {
            showsSearch.toggle()
            searchFocused = showsSearch
            if !showsSearch { query = "" }
        }
    }

    private func goBack() {
        searchFocused = false
        if showsArchived {
            withAnimation(animation) {
                showsArchived = false
                selectedID = nil
                showsSearch = false
                query = ""
            }
        } else {
            onClose()
        }
    }
}
