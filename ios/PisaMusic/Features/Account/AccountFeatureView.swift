import SwiftUI

/// 账号子功能在原生卡片与手机导航页之间共用展示和业务状态。
struct AccountFeatureView: View {
    let feature: AccountFeature
    let library: LibraryCatalog
    let isCard: Bool

    var body: some View {
        switch feature {
        case .redemption: RedemptionCenterView(isCard: isCard)
        case .thirdPartyAccounts: ThirdPartyAccountsView(library: library, isCard: isCard)
        }
    }
}

struct AccountFeatureSheet: View {
    let feature: AccountFeature
    let library: LibraryCatalog

    var body: some View {
        Group {
            if feature == .redemption {
                AccountFeatureView(feature: feature, library: library, isCard: true)
                    .frame(idealWidth: 480, maxWidth: 500)
                    .presentationSizing(.fitted)
            } else {
                AccountFeatureView(feature: feature, library: library, isCard: true)
                    .presentationSizing(.form)
            }
        }
        .presentationCornerRadius(30)
        .presentationDragIndicator(.hidden)
    }
}

struct AccountFeatureHeader<Trailing: View>: View {
    let title: String
    let isCard: Bool
    var returnsToParent = false
    let onBack: () -> Void
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        HStack(spacing: 12) {
            Button(action: onBack) {
                Group {
                    if isCard && !returnsToParent {
                        Image(systemName: "xmark").font(.system(size: 18, weight: .semibold))
                    } else {
                        PisaIcon("chevron.left", size: 22)
                    }
                }
                .foregroundStyle(PisaTheme.text)
                .frame(width: 44, height: 44)
                .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isCard && !returnsToParent ? "关闭" : "返回")
            .accessibilityIdentifier("accountFeature.back")

            Text(title)
                .font(.headline)
                .foregroundStyle(PisaTheme.text)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("accountFeature.title")
            trailing()
        }
        .padding(.horizontal, 18)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }
}
