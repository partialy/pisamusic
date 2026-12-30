import SwiftUI

/// 宽窗口在现有导航栈内并排展示分类和内容，紧凑窗口沿用系统逐级返回。
struct SettingsView: View {
    let library: LibraryCatalog
    let initialCategory: SettingsCategory?

    @Environment(AppRouter.self) private var router
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var selection: SettingsCategory
    @State private var query = ""

    init(library: LibraryCatalog, initialCategory: SettingsCategory? = nil) {
        self.library = library
        self.initialCategory = initialCategory
        _selection = State(initialValue: initialCategory ?? .appearance)
    }

    var body: some View {
        GeometryReader { proxy in
            let isWide = proxy.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
            Group {
                if isWide {
                    HStack(spacing: 0) {
                        sidebar(isWide: true)
                            .frame(width: min(320, max(244, proxy.size.width * 0.32)))
                            .background(PisaTheme.mutedSurface.opacity(0.54))
                        Divider()
                        detail(showHeading: true)
                            .frame(maxWidth: .infinity)
                    }
                } else if initialCategory != nil {
                    detail(showHeading: false)
                } else {
                    sidebar(isWide: false)
                }
            }
            .navigationTitle(isWide || initialCategory == nil ? "设置" : selection.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
        }
        .background { AmbientBackdrop() }
        .foregroundStyle(PisaTheme.text)
    }

    private func sidebar(isWide: Bool) -> some View {
        SettingsSidebar(profile: library.profile, query: $query, selection: isWide ? selection : nil) { category in
            if isWide {
                selection = category
            } else {
                router.open(.settingsCategory(category))
            }
        }
    }

    private func detail(showHeading: Bool) -> some View {
        SettingsDetailView(category: selection, library: library, showHeading: showHeading)
            .id(selection)
    }
}
