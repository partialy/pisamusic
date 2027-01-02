import Foundation

typealias SearchPayload = APIJSONValue

/// 搜索网关特有响应信封校验，共用网络层 JSON 原值。
extension APIJSONValue {
    func checkedData(code: Int = 0, requireSuccess: Bool = false, emptyListAllowed: Bool = false) throws -> Self {
        guard self["code"].integer == code, !requireSuccess || self["success"].flag == true else { throw APIError.invalidResponse }
        if emptyListAllowed, case .object(let fields) = self, case .null? = fields["data"] { return .array([]) }
        guard self["data"].exists else { throw APIError.invalidResponse }
        return self["data"]
    }

    func kgData() throws -> Self {
        // 历史代理有 code 外层，原生格式则返回 status/error_code。
        let codes = [self["code"], self["error_code"], self["errcode"]].filter(\.exists)
        guard self["status"].integer == 1 || !self["status"].exists,
              !codes.isEmpty, codes.allSatisfy({ $0.integer == 0 }), self["data"].exists else {
            throw APIError.invalidResponse
        }
        return self["data"]
    }

    func wyResult() throws -> Self {
        guard self["code"].integer == 200, self["result"].exists else { throw APIError.invalidResponse }
        return self["result"]
    }
}
