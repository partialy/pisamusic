import Foundation

enum AccountGender: String, CaseIterable, Identifiable {
    case unspecified = "未设置"
    case male = "男"
    case female = "女"
    case nonBinary = "非二元"
    case other = "其他"
    case privateValue = "不愿透露"

    var id: Self { self }

    var serverValue: String? {
        switch self {
        case .unspecified: nil
        case .male: "male"
        case .female: "female"
        case .nonBinary: "non_binary"
        case .other: "other"
        case .privateValue: "prefer_not_to_say"
        }
    }

    init(serverValue: String?) {
        switch serverValue {
        case "male": self = .male
        case "female": self = .female
        case "non_binary": self = .nonBinary
        case "other": self = .other
        case "prefer_not_to_say": self = .privateValue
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
    var avatarKey = "default"
    var usernameChangesRemainingToday: Int?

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
        avatarKey = user.avatarKey ?? "default"
        usernameChangesRemainingToday = user.usernameChangesRemainingToday
        id = user.id
        createdAt = Date(timeIntervalSince1970: Double(user.createdAt ?? 0) / 1000)
        lastLoginAt = user.lastLoginAt.map { Date(timeIntervalSince1970: Double($0) / 1000) }
    }
}


extension AccountProfileDetails {
    func patch(from saved: AccountProfileDetails) -> AccountProfilePatch {
        let bio = signature.trimmingCharacters(in: .whitespacesAndNewlines)
        let name = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        let login = loginName.trimmingCharacters(in: .whitespacesAndNewlines)
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        let oldBirthday = saved.birthday.map(formatter.string(from:))
        let newBirthday = birthday.map(formatter.string(from:))
        return AccountProfilePatch(nickname: name == saved.nickname ? nil : name,
            username: login == saved.loginName ? nil : login,
            gender: gender == saved.gender ? nil : .some(gender.serverValue),
            birthday: oldBirthday == newBirthday ? nil : .some(newBirthday),
            bio: bio == saved.signature ? nil : .some(bio.isEmpty ? nil : bio))
    }
}
