import Foundation
import SQLite3

nonisolated enum SQLiteValue: Sendable {
    case null, integer(Int64), real(Double), text(String), blob(Data)

    var integer: Int64? { if case .integer(let value) = self { return value }; return nil }
    var real: Double? {
        switch self {
        case .real(let value): value
        case .integer(let value): Double(value)
        default: nil
        }
    }
    var text: String? { if case .text(let value) = self { return value }; return nil }
    var blob: Data? { if case .blob(let value) = self { return value }; return nil }
}

nonisolated struct SQLiteFailure: Error {
    let code: Int32
}

/// 连接只能由所属串行队列或 actor 使用。所有业务参数通过 prepared statement 绑定。
nonisolated final class SQLiteConnection {
    private var handle: OpaquePointer?
    private static let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

    init(url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let status = sqlite3_open_v2(url.path, &handle, SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX, nil)
        guard status == SQLITE_OK else {
            if let handle { sqlite3_close(handle) }
            handle = nil
            throw SQLiteFailure(code: status)
        }
        sqlite3_busy_timeout(handle, 3000)
        do {
            try execute("PRAGMA foreign_keys=ON")
            _ = try query("PRAGMA journal_mode=WAL")
        } catch {
            sqlite3_close(handle)
            handle = nil
            throw error
        }
    }

    deinit { if let handle { sqlite3_close(handle) } }

    func execute(_ sql: String, _ values: [SQLiteValue] = []) throws {
        try withStatement(sql) { statement in
            try bind(values, to: statement)
            try check(sqlite3_step(statement), expected: SQLITE_DONE)
        }
    }

    func executeMany(_ sql: String, _ rows: [[SQLiteValue]]) throws {
        guard !rows.isEmpty else { return }
        try withStatement(sql) { statement in
            for row in rows {
                try bind(row, to: statement)
                try check(sqlite3_step(statement), expected: SQLITE_DONE)
                try check(sqlite3_reset(statement))
                try check(sqlite3_clear_bindings(statement))
            }
        }
    }

    func query(_ sql: String, _ values: [SQLiteValue] = []) throws -> [[SQLiteValue]] {
        try withStatement(sql) { statement in
            try bind(values, to: statement)
            var rows: [[SQLiteValue]] = []
            while true {
                let status = sqlite3_step(statement)
                if status == SQLITE_DONE { return rows }
                try check(status, expected: SQLITE_ROW)
                rows.append((0..<sqlite3_column_count(statement)).map { columnValue(statement, $0) })
            }
        }
    }

    func transaction<Value>(_ operation: () throws -> Value) throws -> Value {
        try execute("BEGIN IMMEDIATE")
        do {
            let value = try operation()
            try execute("COMMIT")
            return value
        } catch {
            try? execute("ROLLBACK")
            throw error
        }
    }

    private func withStatement<Value>(_ sql: String, _ operation: (OpaquePointer) throws -> Value) throws -> Value {
        var statement: OpaquePointer?
        let status = sqlite3_prepare_v2(handle, sql, -1, &statement, nil)
        try check(status)
        guard let statement else { throw SQLiteFailure(code: SQLITE_MISUSE) }
        defer { sqlite3_finalize(statement) }
        return try operation(statement)
    }

    private func bind(_ values: [SQLiteValue], to statement: OpaquePointer) throws {
        guard values.count == sqlite3_bind_parameter_count(statement) else { throw SQLiteFailure(code: SQLITE_RANGE) }
        for (index, value) in values.enumerated() {
            let position = Int32(index + 1)
            let status: Int32
            switch value {
            case .null: status = sqlite3_bind_null(statement, position)
            case .integer(let number): status = sqlite3_bind_int64(statement, position, number)
            case .real(let number): status = sqlite3_bind_double(statement, position, number)
            case .text(let text):
                guard let length = Int32(exactly: text.utf8.count) else { throw SQLiteFailure(code: SQLITE_TOOBIG) }
                status = sqlite3_bind_text(statement, position, text, length, Self.transient)
            case .blob(let data):
                if data.isEmpty { status = sqlite3_bind_zeroblob(statement, position, 0) }
                else {
                    guard let count = Int32(exactly: data.count) else { throw SQLiteFailure(code: SQLITE_TOOBIG) }
                    status = data.withUnsafeBytes { sqlite3_bind_blob(statement, position, $0.baseAddress, count, Self.transient) }
                }
            }
            try check(status)
        }
    }

    private func columnValue(_ statement: OpaquePointer, _ column: Int32) -> SQLiteValue {
        switch sqlite3_column_type(statement, column) {
        case SQLITE_INTEGER: .integer(sqlite3_column_int64(statement, column))
        case SQLITE_FLOAT: .real(sqlite3_column_double(statement, column))
        case SQLITE_TEXT:
            sqlite3_column_text(statement, column).map { .text(String(decoding: UnsafeBufferPointer(start: $0, count: Int(sqlite3_column_bytes(statement, column))), as: UTF8.self)) } ?? .null
        case SQLITE_BLOB:
            sqlite3_column_blob(statement, column).map { .blob(Data(bytes: $0, count: Int(sqlite3_column_bytes(statement, column)))) } ?? .blob(Data())
        default: .null
        }
    }

    private func check(_ status: Int32, expected: Int32 = SQLITE_OK) throws {
        guard status == expected else { throw SQLiteFailure(code: status) }
    }
}
