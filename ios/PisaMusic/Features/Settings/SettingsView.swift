import Foundation
import SwiftUI
import UIKit

struct SettingsView: View {
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    @AppStorage(PhoneLayoutPreview.storageKey) private var phonePreviewEnabled = false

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

            if UIDevice.current.userInterfaceIdiom == .pad {
                Section {
                    Toggle("iPhone 布局预览", isOn: $phonePreviewEnabled)
                } header: {
                    Text("布局预览")
                } footer: {
                    Text("在 390 × 844 pt 的视口中体验 iPhone 紧凑布局。")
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
