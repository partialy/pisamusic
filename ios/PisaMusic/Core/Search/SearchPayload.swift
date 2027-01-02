import Foundation

/// 兼容各网关的数字/字符串 ID 和异构响应结构，映射层只提取业务字段。
indirect enum SearchPayload: Decodable {
    case object([String: SearchPayload])
    case array([SearchPayload])
    case scalar(String)
    case null

    init(from decoder: Decoder) throws {
        let value = try decoder.singleValueContainer()
        if value.decodeNil() { self = .null }
        else if let object = try? value.decode([String: SearchPayload].self) { self = .object(object) }
        else if let array = try? value.decode([SearchPayload].self) { self = .array(array) }
        else if let string = try? value.decode(String.self) { self = .scalar(string) }
        else if let integer = try? value.decode(Int64.self) { self = .scalar(String(integer)) }
        else if let number = try? value.decode(Double.self) { self = .scalar(String(number)) }
        else if let flag = try? value.decode(Bool.self) { self = .scalar(String(flag)) }
        else { throw APIError.invalidResponse }
    }

    subscript(key: String) -> Self {
        if case .object(let fields) = self { return fields[key] ?? .null }
        return .null
    }

    var exists: Bool { if case .null = self { return false }; return true }
    var items: [Self]? { if case .array(let values) = self { return values }; return nil }
    var text: String? {
        guard case .scalar(let value) = self else { return nil }
        let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty || text == "null" ? nil : text
    }
    var integer: Int? { text.flatMap(Int.init) }
    var number: Double? { text.flatMap(Double.init) }
    var flag: Bool? {
        switch text?.lowercased() {
        case "true", "1": true
        case "false", "0": false
        default: nil
        }
    }
    var strings: [String: String] {
        if case .object(let values) = self { return values.compactMapValues(\.text) }
        return [:]
    }

    func string(_ keys: String...) -> String? { keys.lazy.compactMap { self[$0].text }.first }
    func count(_ keys: String...) -> Int? { keys.lazy.compactMap { self[$0].integer }.first { $0 >= 0 } }
    func array(_ keys: String...) -> [Self]? { keys.lazy.compactMap { self[$0].items }.first }

    func checkedData(code: Int = 0, requireSuccess: Bool = false, emptyListAllowed: Bool = false) throws -> Self {
        guard self["code"].integer == code, !requireSuccess || self["success"].flag == true else { throw APIError.invalidResponse }
        if emptyListAllowed, case .object(let fields) = self, case .null? = fields["data"] { return .array([]) }
        guard self["data"].exists else { throw APIError.invalidResponse }
        return self["data"]
    }

    func kgData() throws -> Self {
        // 历史代理有 code 外层，原生格式则返回 status/error_code。
        if self["code"].integer == 0, self["data"].exists { return self["data"] }
        guard self["status"].integer == 1 || !self["status"].exists,
              (self["error_code"].integer ?? self["errcode"].integer) == 0, self["data"].exists else {
            throw APIError.invalidResponse
        }
        return self["data"]
    }

    func wyResult() throws -> Self {
        guard self["code"].integer == 200, self["result"].exists else { throw APIError.invalidResponse }
        return self["result"]
    }
}
