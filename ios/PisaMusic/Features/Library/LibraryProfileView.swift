import SwiftUI

struct LibraryProfileView: View {
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        Form {
            Section("个人资料") {
                LabeledContent("昵称", value: account.profile.name)
                LabeledContent("签名", value: account.profile.signature)
                LabeledContent("等级", value: "Lv \(account.profile.level)")
            }
            Section("听歌统计") {
                LabeledContent("听歌时长", value: "\(account.profile.listeningMinutes) 分钟")
            }
            if account.isSignedIn {
                Section {
                    Button("退出登录", role: .destructive) {
                        account.signOut()
                        dismiss()
                    }
                }
            }
        }
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
        .navigationTitle("我的资料")
        .navigationBarTitleDisplayMode(.inline)
    }
}
