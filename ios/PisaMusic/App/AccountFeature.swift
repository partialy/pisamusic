enum AccountFeature: Hashable, Identifiable {
    case redemption, thirdPartyAccounts

    var id: Self { self }

    var title: String {
        switch self {
        case .redemption: "兑换码中心"
        case .thirdPartyAccounts: "三方账号管理"
        }
    }

    var symbol: String {
        switch self {
        case .redemption: "gift"
        case .thirdPartyAccounts: "person.2"
        }
    }
}
