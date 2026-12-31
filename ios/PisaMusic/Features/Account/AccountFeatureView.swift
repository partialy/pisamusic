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
        PisaModal(size: feature == .redemption ? .compact : .form,
                  phoneDetents: feature == .redemption ? [.height(340), .large] : [.medium, .large]) {
            AccountFeatureView(feature: feature, library: library, isCard: true)
        }
    }
}
