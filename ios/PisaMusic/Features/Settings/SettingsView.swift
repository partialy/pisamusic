import Foundation
import SwiftUI

struct SettingsView: View {
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        Form {
            Section("外观") {
                Picker("颜色模式", selection: $appearance) {
                    ForEach(AppAppearance.allCases) { item in
                        Text(item.title).tag(item)
                    }
                }
            }

            Section("关于") {
                LabeledContent("应用", value: "Pisa Music手机端")
                LabeledContent("版本", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0")
            }
        }
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
        .navigationTitle("设置")
        .navigationBarTitleDisplayMode(.inline)
    }
}
