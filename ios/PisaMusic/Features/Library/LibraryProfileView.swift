import SwiftUI

struct LibraryProfileView: View {
    let profile: LibraryProfile

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        Form {
            Section("个人资料") {
                LabeledContent("昵称", value: profile.name)
                LabeledContent("签名", value: profile.signature)
                LabeledContent("等级", value: "Lv \(profile.level)")
            }
            Section("听歌统计") {
                LabeledContent("听歌时长", value: "\(profile.listeningMinutes) 分钟")
            }
        }
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
        .navigationTitle("我的资料")
        .navigationBarTitleDisplayMode(.inline)
    }
}
