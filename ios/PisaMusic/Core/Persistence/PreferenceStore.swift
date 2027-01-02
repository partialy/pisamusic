import Foundation
import SwiftUI
import Observation

/// 保留现有键及编码格式，所有设置通过类型化定义访问。
struct PreferenceKey<Value: Equatable> {
    let name: String
    let fallback: Value
    let read: (UserDefaults) -> Value?
    let write: (UserDefaults, Value) -> Void

    init(_ name: String, _ fallback: Value) {
        self.name = name
        self.fallback = fallback
        read = { defaults in
            guard let stored = defaults.object(forKey: name) else { return nil }
            // 兼容系统启动参数中用字符串传入的标量设置。
            switch fallback {
            case is Bool: return defaults.bool(forKey: name) as? Value
            case is Int: return defaults.integer(forKey: name) as? Value
            case is Double: return defaults.double(forKey: name) as? Value
            case is String: return defaults.string(forKey: name) as? Value
            default: return stored as? Value
            }
        }
        write = { $0.set($1, forKey: name) }
    }

    static func raw(_ name: String, _ fallback: Value) -> Self where Value: RawRepresentable, Value.RawValue == String {
        .init(name: name, fallback: fallback, read: { $0.string(forKey: name).flatMap(Value.init(rawValue:)) },
              write: { $0.set($1.rawValue, forKey: name) })
    }

    static func json(_ name: String, _ fallback: Value) -> Self where Value: Codable {
        .init(name: name, fallback: fallback, read: { defaults in
            defaults.data(forKey: name).flatMap { try? JSONDecoder().decode(Value.self, from: $0) }
        }, write: { defaults, value in
            if let data = try? JSONEncoder().encode(value) { defaults.set(data, forKey: name) }
        })
    }

    private init(name: String, fallback: Value, read: @escaping (UserDefaults) -> Value?, write: @escaping (UserDefaults, Value) -> Void) {
        self.name = name
        self.fallback = fallback
        self.read = read
        self.write = write
    }
}

@Observable
final class PreferenceSlot<Value: Equatable> {
    private(set) var value: Value
    private let key: PreferenceKey<Value>
    private let defaults: UserDefaults

    init(key: PreferenceKey<Value>, defaults: UserDefaults) {
        self.key = key
        self.defaults = defaults
        value = key.read(defaults) ?? key.fallback
    }

    func set(_ value: Value) {
        guard self.value != value else { return }
        self.value = value
        key.write(defaults, value)
    }
}

final class PreferenceStore {
    static let shared = PreferenceStore()
    private let defaults: UserDefaults
    private var slots: [String: Any] = [:]

    init(defaults: UserDefaults = .standard) { self.defaults = defaults }

    func slot<Value>(_ key: PreferenceKey<Value>) -> PreferenceSlot<Value> {
        if let slot = slots[key.name] as? PreferenceSlot<Value> { return slot }
        let slot = PreferenceSlot(key: key, defaults: defaults)
        slots[key.name] = slot
        return slot
    }

    func value<Value>(_ key: PreferenceKey<Value>) -> Value { slot(key).value }
    func set<Value>(_ value: Value, for key: PreferenceKey<Value>) { slot(key).set(value) }

    // 匿名音源安装标识的旧存储键，供后台网络客户端初始化使用。
    nonisolated static func nativeMusicDeviceID(defaults: UserDefaults, generate: () -> String) -> String {
        let key = "pisa.native_music.device_id.v1"
        if let saved = defaults.string(forKey: key), NativeMusicCrypto.isHex32(saved, lowercaseOnly: true) { return saved }
        let id = generate()
        defaults.set(id, forKey: key)
        return id
    }
}

/// 单键观察，歌词参数拖动不会使无关设置页面刷新。
@propertyWrapper
struct StoredPreference<Value: Equatable>: DynamicProperty {
    @State private var slot: PreferenceSlot<Value>

    init(_ key: PreferenceKey<Value>) { _slot = State(initialValue: PreferenceStore.shared.slot(key)) }
    var wrappedValue: Value {
        get { slot.value }
        nonmutating set { slot.set(newValue) }
    }
    var projectedValue: Binding<Value> { Binding(get: { wrappedValue }, set: { wrappedValue = $0 }) }
}
