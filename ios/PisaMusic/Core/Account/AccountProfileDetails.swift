import Foundation

enum AccountGender: String, CaseIterable, Identifiable {
    case unspecified = "未设置"
    case male = "男"
    case female = "女"
    case privateValue = "不愿透露"

    var id: Self { self }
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

    let id = "100028"
    let createdAt = Date(timeIntervalSince1970: 1_794_902_400)
    let lastLoginAt = Date()

    var maskedEmail: String {
        guard let separator = email.firstIndex(of: "@"), !email.isEmpty else { return "未绑定" }
        return "\(email.prefix(1))***\(email[separator...])"
    }

    var maskedPhone: String {
        guard phone.count == 11 else { return "未绑定" }
        return "\(phone.prefix(3))****\(phone.suffix(4))"
    }
}
