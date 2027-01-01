import Foundation

enum AccountGender: String, CaseIterable, Identifiable {
    case unspecified = "未设置"
    case male = "男"
    case female = "女"
    case privateValue = "不愿透露"

    var id: Self { self }

    init(serverValue: String?) {
        switch serverValue {
        case "male": self = .male
        case "female": self = .female
        case "private", "secret": self = .privateValue
        default: self = .unspecified
        }
    }
}

struct AccountProfileDetails: Equatable {
    var nickname: String
    var signature: String
    var loginName: String = "pisa_listener"
    var gender: AccountGender = .unspecified
    var birthday: Date?
    var email = ""
    var phone = ""
    var avatarAsset = "AccountAppIcon"
    var avatarURL: URL?

    var id = "100028"
    var createdAt = Date(timeIntervalSince1970: 1_794_902_400)
    var lastLoginAt: Date? = Date()

    var maskedEmail: String {
        guard let separator = email.firstIndex(of: "@"), !email.isEmpty else { return "未绑定" }
        return "\(email.prefix(1))***\(email[separator...])"
    }

    var maskedPhone: String {
        guard phone.count == 11 else { return "未绑定" }
        return "\(phone.prefix(3))******\(phone.suffix(2))"
    }
}

extension AccountProfileDetails {
    init(serverUser user: ServerAccountUser, environment: APIEnvironment) {
        nickname = user.displayName
        signature = user.bio ?? ""
        loginName = user.username
        gender = AccountGender(serverValue: user.gender)
        if let date = user.birthday {
            let formatter = DateFormatter()
            formatter.calendar = Calendar(identifier: .gregorian)
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd"
            birthday = formatter.date(from: date)
        }
        email = user.email ?? ""
        phone = user.phone ?? ""
        avatarURL = environment.avatarURL(user.avatarUrl)
        id = user.id
        createdAt = Date(timeIntervalSince1970: Double(user.createdAt ?? 0) / 1000)
        lastLoginAt = user.lastLoginAt.map { Date(timeIntervalSince1970: Double($0) / 1000) }
    }
}
