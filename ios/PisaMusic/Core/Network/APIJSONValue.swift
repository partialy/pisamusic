import Foundation

/// 统一保存异构接口的 JSON 原值，业务映射可按需兼容数字与字符串。
nonisolated indirect enum APIJSONValue: Codable, Hashable, Sendable {
    case object([String: APIJSONValue])
    case array([APIJSONValue])
    case string(String)
    case int(Int64)
    case double(Double)
    case bool(Bool)
    case null

    private struct Key: CodingKey {
        let stringValue: String
        let intValue: Int? = nil
        init?(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { return nil }
    }

    init(from decoder: Decoder) throws {
        if let object = try? decoder.container(keyedBy: Key.self) {
            var values: [String: Self] = [:]
            values.reserveCapacity(object.allKeys.count)
            for key in object.allKeys { values[key.stringValue] = try object.decode(Self.self, forKey: key) }
            self = .object(values)
        } else if var array = try? decoder.unkeyedContainer() {
            var values: [Self] = []
            if let count = array.count { values.reserveCapacity(count) }
            while !array.isAtEnd { values.append(try array.decode(Self.self)) }
            self = .array(values)
        } else {
            let value = try decoder.singleValueContainer()
            if value.decodeNil() { self = .null }
            else if let text = try? value.decode(String.self) { self = .string(text) }
            else if let flag = try? value.decode(Bool.self) { self = .bool(flag) }
            else if let integer = try? value.decode(Int64.self) { self = .int(integer) }
            else if let double = try? value.decode(Double.self), double.isFinite { self = .double(double) }
            else { throw DecodingError.dataCorruptedError(in: value, debugDescription: "无效 JSON 值") }
        }
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case .object(let value): try container.encode(value)
        case .array(let value): try container.encode(value)
        case .string(let value): try container.encode(value)
        case .int(let value): try container.encode(value)
        case .double(let value): try container.encode(value)
        case .bool(let value): try container.encode(value)
        case .null: try container.encodeNil()
        }
    }

    var stringValue: String? { if case .string(let value) = self { return value }; return nil }
    var intValue: Int64? {
        switch self {
        case .int(let value): value
        case .double(let value): Int64(exactly: value.rounded(.towardZero))
        default: nil
        }
    }
    var doubleValue: Double? {
        switch self {
        case .double(let value): value
        case .int(let value): Double(value)
        default: nil
        }
    }
    var boolValue: Bool? { if case .bool(let value) = self { return value }; return nil }
    var objectValue: [String: Self]? { if case .object(let value) = self { return value }; return nil }
    var arrayValue: [Self]? { if case .array(let value) = self { return value }; return nil }
    subscript(key: String) -> Self { objectValue?[key] ?? .null }
    var exists: Bool { if case .null = self { return false }; return true }
    var items: [Self]? { arrayValue }
    var text: String? {
        switch self {
        case .string(let value):
            let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
            return text.isEmpty || text == "null" ? nil : text
        case .int(let value): return String(value)
        case .double(let value): return String(value)
        case .bool(let value): return String(value)
        default: return nil
        }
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
    var strings: [String: String] { objectValue?.compactMapValues(\.text) ?? [:] }
    func string(_ keys: String...) -> String? { keys.lazy.compactMap { self[$0].text }.first }
    func count(_ keys: String...) -> Int? { keys.lazy.compactMap { self[$0].integer }.first { $0 >= 0 } }
    func array(_ keys: String...) -> [Self]? { keys.lazy.compactMap { self[$0].items }.first }
}

/// 统一在后台解码响应，调用方取消时终止等待并作废解码结果。
nonisolated enum APIResponseDecoder {
    static func decode<Value: Decodable & Sendable>(_ type: Value.Type, from data: Data) async throws -> Value {
        let worker = Task.detached(priority: .utility) {
            try Task.checkCancellation()
            guard let result = try? JSONDecoder().decode(type, from: data) else { throw APIError.invalidResponse }
            try Task.checkCancellation()
            return result
        }
        let result = try await withTaskCancellationHandler {
            try await worker.value
        } onCancel: { worker.cancel() }
        try Task.checkCancellation()
        return result
    }

    static func object(from data: Data, maxBytes: Int) async throws -> [String: APIJSONValue] {
        guard data.count <= maxBytes else { throw APIError.invalidResponse }
        return try await decode([String: APIJSONValue].self, from: data)
    }
}
