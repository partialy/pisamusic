import SwiftUI
import UIKit

struct AccountProfileView: View {
    let library: LibraryCatalog
    let isCard: Bool

    @Environment(AccountSessionStore.self) private var account

    var body: some View {
        if let details = account.details {
            AccountProfileContent(library: library, isCard: isCard, details: details)
        } else {
            AccountAuthView()
        }
    }
}

private struct AccountProfileContent: View {
    let library: LibraryCatalog
    let isCard: Bool

    @Environment(AccountSessionStore.self) private var account
    @Environment(CollectionFavoritesStore.self) private var favorites
    @Environment(LibraryPlaylistStore.self) private var playlists
    @Environment(\.dismiss) private var dismiss
    @FocusState private var signatureFocused: Bool
    @State private var draft: AccountProfileDetails
    @State private var editor: AccountProfileEditField?
    @State private var notice: PisaMessage?
    @State private var dialog: PisaDialog?
    @State private var passwordChanged = false
    @State private var redemptionPresented = false

    init(library: LibraryCatalog, isCard: Bool, details: AccountProfileDetails) {
        self.library = library
        self.isCard = isCard
        _draft = State(initialValue: details)
    }

    private var hasChanges: Bool { account.details != draft }

    var body: some View {
        VStack(spacing: 0) {
            header
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    hero
                    statistics
                    detailsSection
                    securitySection
                    informationSection
                    actions
                    Text(account.hasRealSession ? "账号资料已同步，编辑功能待接入" : "当前为本地模拟资料")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.tertiary)
                        .frame(maxWidth: .infinity)
                }
                .frame(maxWidth: 500)
                .padding(.horizontal, 22)
                .padding(.top, 12)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .scrollBounceBehavior(.basedOnSize)
        }
        .foregroundStyle(PisaTheme.text)
        .background {
            VStack(spacing: 0) {
                LinearGradient(colors: [PisaTheme.ambientTop, PisaTheme.canvas], startPoint: .top, endPoint: .bottom)
                    .frame(height: 250)
                PisaTheme.canvas
            }
            .ignoresSafeArea()
        }
        .interactiveDismissDisabled(hasChanges)
        .sheet(item: $editor, onDismiss: {
            if passwordChanged {
                passwordChanged = false
                dialog = PisaDialog(
                    title: "模拟密码已修改",
                    message: "请重新登录模拟账号。密码没有保存。",
                    confirmTitle: "重新登录",
                    cancelTitle: nil,
                    onConfirm: signOut
                )
            }
        }) { field in
            PisaModal {
                AccountProfileEditor(field: field, details: draft) { updated in
                    draft = updated
                    notice = nil
                } onPasswordChanged: {
                    passwordChanged = true
                }
            }
        }
        .pisaDialog($dialog)
        .pisaToast($notice, identifier: "profile.notice")
        .sheet(isPresented: $redemptionPresented) {
            AccountFeatureSheet(feature: .redemption, library: library)
        }
    }

    private var header: some View {
        HStack(spacing: 12) {
            Button(action: requestClose) {
                Group {
                    if isCard {
                        Image(systemName: "xmark").font(.system(size: 18, weight: .semibold))
                    } else {
                        PisaIcon("chevron.left", size: 22)
                    }
                }
                .frame(width: 44, height: 44)
                .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isCard ? "关闭个人资料" : "返回")
            .accessibilityIdentifier("profile.close")

            Text("我的资料")
                .font(.headline)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("profile.title")

            Button(action: save) {
                Text("保存")
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 15)
                    .frame(minHeight: 44)
                    .foregroundStyle(hasChanges ? PisaTheme.brand : PisaTheme.tertiary)
                    .nativeGlassSurface(in: Capsule(), interactive: hasChanges, fallbackFill: PisaTheme.canvas)
            }
            .buttonStyle(.plain)
            .disabled(!hasChanges || account.hasRealSession)
            .accessibilityIdentifier("profile.save")
        }
        .padding(.horizontal, 18)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }

    private var hero: some View {
        VStack(spacing: 10) {
            Menu {
                Picker("头像样式", selection: $draft.avatarAsset) {
                    Text("默认头像").tag("AccountAppIcon")
                    Text("唱片头像").tag("DefaultTrackCover")
                    Text("音乐封面").tag("DefaultPlaylistCover")
                }
            } label: {
                ZStack(alignment: .bottom) {
                    MusicArtworkView(asset: draft.avatarAsset, cornerRadius: 48, remoteURL: draft.avatarURL)
                        .frame(width: 88, height: 88)
                        .overlay { Circle().strokeBorder(.white.opacity(0.75), lineWidth: 2) }
                        .padding(.bottom, 10)
                    HStack(spacing: 4) {
                        PisaIcon("camera", size: 15)
                        Text("更换").font(.caption.weight(.semibold))
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .foregroundStyle(PisaTheme.text)
                    .nativeGlassSurface(in: Capsule(), interactive: true, fallbackFill: PisaTheme.canvas)
                }
            }
            .disabled(account.hasRealSession)
            .accessibilityLabel("更换头像")
            .accessibilityIdentifier("profile.avatar")

            Button {
                openEditor(.nickname)
            } label: {
                HStack(spacing: 8) {
                    Text(draft.nickname)
                        .font(.title2.bold())
                        .lineLimit(1)
                    PisaIcon("square.and.pencil", size: 19)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .frame(minHeight: 36)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("profile.heroName")
        }
        .frame(maxWidth: .infinity)
    }

    private var statistics: some View {
        HStack(spacing: 9) {
            ProfileStatistic(title: "收藏歌曲", value: library.favorites.tracks.count, symbol: "heart.fill", tone: .rose)
            ProfileStatistic(title: "收藏歌单", value: favorites.favorites.count, symbol: "music.note.list.star", tone: .amber)
            ProfileStatistic(title: "自建歌单", value: playlists.collections(in: library.playlists).count, symbol: "music.note", tone: .sky)
        }
    }

    private var detailsSection: some View {
        ProfileSection(title: "个人资料", tone: .sky) {
            ProfileRow(title: "昵称", value: draft.nickname, action: { openEditor(.nickname) })
                .accessibilityIdentifier("profile.nickname")
            Menu {
                Picker("性别", selection: $draft.gender) {
                    ForEach(AccountGender.allCases) { gender in
                        Text(gender.rawValue).tag(gender)
                    }
                }
            } label: {
                ProfileRowLabel(title: "性别", value: draft.gender.rawValue, symbol: "chevron.right")
            }
            .disabled(account.hasRealSession)
            .accessibilityIdentifier("profile.gender")
            ProfileRow(
                title: "生日",
                value: draft.birthday?.formatted(.dateTime.year().month().day().locale(Locale(identifier: "zh_CN"))) ?? "未设置",
                action: { openEditor(.birthday) }
            )
            .accessibilityIdentifier("profile.birthday")
            VStack(alignment: .leading, spacing: 9) {
                Text("个性签名").font(.subheadline.weight(.medium))
                TextField("输入签名，留空可清除", text: $draft.signature, axis: .vertical)
                    .font(.subheadline)
                    .lineLimit(2...4)
                    .focused($signatureFocused)
                    .disabled(account.hasRealSession)
                    .accessibilityIdentifier("profile.signature")
                    .padding(12)
                    .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
            }
            .padding(.vertical, 12)
        }
    }

    private var securitySection: some View {
        ProfileSection(title: "账号安全", tone: .rose) {
            ProfileRow(title: "用户 ID", value: draft.id, symbol: "doc.on.doc") {
                UIPasteboard.general.string = draft.id
                notice = .init("用户 ID 已复制", tone: .success)
            }
            .accessibilityIdentifier("profile.copyID")
            ProfileRow(title: "登录名", value: draft.loginName, action: { openEditor(.loginName) })
                .accessibilityIdentifier("profile.loginName")
            ProfileRow(title: "绑定邮箱", value: draft.maskedEmail, action: { openEditor(.email) })
                .accessibilityIdentifier("profile.email")
            ProfileRow(title: "绑定手机号", value: draft.maskedPhone, action: { openEditor(.phone) })
                .accessibilityIdentifier("profile.phone")
            ProfileRow(title: "修改密码", value: "修改后需重新登录", action: { openEditor(.password) })
                .accessibilityIdentifier("profile.password")
        }
    }

    private var informationSection: some View {
        ProfileSection(title: "账号信息", tone: .violet) {
            ProfileRowLabel(title: "注册时间", value: draft.createdAt.formatted(.dateTime.year().month().day().locale(Locale(identifier: "zh_CN"))))
            ProfileRowLabel(title: "上次登录时间", value: draft.lastLoginAt?.formatted(.dateTime.year().month().day().hour().minute().locale(Locale(identifier: "zh_CN"))) ?? "未知")
        }
    }

    private var actions: some View {
        VStack(spacing: 12) {
            if hasChanges {
                HStack {
                    Text("有未保存的修改")
                        .font(.footnote)
                        .foregroundStyle(PisaTheme.secondary)
                    Spacer()
                    Button("放弃修改") {
                        if let details = account.details { draft = details }
                        signatureFocused = false
                        notice = nil
                    }
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(PisaTheme.brand)
                }
                .padding(.horizontal, 4)
            }
            PisaActionButton(title: "兑换码中心", style: .secondary) {
                signatureFocused = false
                redemptionPresented = true
            }
            .accessibilityIdentifier("profile.redemption")

            PisaActionButton(title: "退出登录", style: .destructive) {
                signatureFocused = false
                dialog = PisaDialog(
                    title: "退出登录",
                    message: "退出当前账号，未保存的修改将丢失。",
                    confirmTitle: "退出登录",
                    destructive: true,
                    onConfirm: signOut
                )
            }
            .accessibilityIdentifier("profile.logout")
        }
    }

    private func save() {
        guard !account.hasRealSession else { return }
        signatureFocused = false
        guard draft.signature.count <= 200 else {
            notice = .init("个性签名最多 200 字。", tone: .error)
            return
        }
        account.saveProfile(draft)
        notice = .init("资料已保存", tone: .success)
    }

    private func requestClose() {
        signatureFocused = false
        if hasChanges {
            dialog = PisaDialog(
                title: "放弃未保存的修改？",
                confirmTitle: "放弃修改",
                cancelTitle: "继续编辑",
                destructive: true,
                onConfirm: { dismiss() }
            )
        } else {
            dismiss()
        }
    }

    private func openEditor(_ field: AccountProfileEditField) {
        guard !account.hasRealSession else {
            notice = .init("资料编辑功能暂未接入", tone: .info)
            return
        }
        signatureFocused = false
        editor = field
    }

    private func signOut() {
        dismiss()
        account.signOut()
    }
}
