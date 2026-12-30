import SwiftUI

/// 设置作为单一主栈页面，内部分类与多级详情由独立路由管理。
struct SettingsView: View {
    let library: LibraryCatalog

    @Environment(\.dismiss) private var dismiss
    @Environment(\.usesSearchTab) private var usesSearchTab
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var navigation = SettingsNavigationState()
    @State private var query = ""

    var body: some View {
        GeometryReader { proxy in
            let isWide = proxy.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
            if isWide {
                HStack(alignment: .top, spacing: 12) {
                    sidebar(isWide: true)
                        .frame(width: min(320, max(244, proxy.size.width * 0.27)))
                        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                        .background {
                            RoundedRectangle(cornerRadius: 26, style: .continuous)
                                .fill(PisaTheme.canvas.opacity(0.88))
                                .overlay {
                                    RoundedRectangle(cornerRadius: 26, style: .continuous)
                                        .strokeBorder(PisaTheme.tertiary.opacity(0.14), lineWidth: 1)
                                }
                                .shadow(color: .black.opacity(0.055), radius: 12, y: 4)
                        }

                    detail(isWide: true)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
            } else if navigation.showsCompactDetail {
                detail(isWide: false)
            } else {
                sidebar(isWide: false)
            }
        }
        .background { AmbientBackdrop() }
        .foregroundStyle(PisaTheme.text)
        .toolbarVisibility(.hidden, for: .navigationBar)
        .toolbarVisibility(usesSearchTab ? .hidden : .automatic, for: .tabBar)
        .environment(\.openSettingsDetail, openDetail)
    }

    private func sidebar(isWide: Bool) -> some View {
        SettingsSidebar(
            profile: library.profile,
            query: $query,
            selection: isWide ? navigation.category : nil,
            onSelect: { category in
                withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.18)) {
                    navigation.select(category)
                }
            },
            onExit: { dismiss() }
        )
    }

    private func detail(isWide: Bool) -> some View {
        let backAction: (() -> Void)?
        if navigation.hasDetailHistory || !isWide {
            backAction = { goBack() }
        } else {
            backAction = nil
        }
        return VStack(spacing: 0) {
            SettingsPaneHeader(
                title: navigation.title,
                onBack: backAction
            )
            ZStack {
                SettingsDetailView(
                    category: navigation.category,
                    subpage: navigation.currentPage,
                    library: library
                )
                .id(DetailIdentity(category: navigation.category, subpage: navigation.currentPage))
                .transition(.opacity)
            }
            .clipped()
        }
    }

    private func openDetail(_ page: SettingsSubpage) {
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.20)) {
            navigation.push(page)
        }
    }

    private func goBack() {
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.20)) {
            navigation.goBack()
        }
    }

    private struct DetailIdentity: Hashable {
        let category: SettingsCategory
        let subpage: SettingsSubpage?
    }
}
