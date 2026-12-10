import type { RawEntity } from "../../types/rawRecord";

type EntityDefinition = {
  table: string;
  readable: Record<string, string>;
  protected?: Record<string, string>;
};

const sharedDevice = {
  id: "设备 ID", fingerprint: "设备指纹", device_name: "设备名称",
  os_version: "系统版本", app_version: "应用版本", locked: "封禁标记",
  lock_end_time: "封禁截止时间", first_seen_at: "首次上报时间", last_active_at: "最后活跃时间",
  first_seen_ip: "首次上报 IP", last_seen_ip: "最后上报 IP", extra_info: "扩展设备信息",
};

// readable 是显式授权投影，protected 仅登记元数据；不能仅因发现新列而自动开放字段值。
export const registry: Record<RawEntity, EntityDefinition> = {
  user: {
    table: "users",
    readable: {
      id: "用户 ID", email: "邮箱", phone: "手机号", username: "登录名",
      display_name: "昵称", avatar: "头像地址", avatar_key: "头像标识",
      gender: "性别", birthday: "生日", bio: "简介",
      vip_enabled: "VIP 开关", vip_expires_at: "VIP 到期时间", vip_level: "VIP 等级",
      sync_version: "同步版本", sync_log_floor: "同步日志下限",
      created_at: "创建时间", updated_at: "更新时间", last_login_at: "最后认证活动时间",
      account_status: "账号存储状态", ban_expires_at: "封禁截止时间",
      username_change_day: "登录名修改日期", username_change_count: "登录名修改次数",
      username_lower: "登录名小写辅助列", nonempty_phone: "非空手机号辅助列",
    },
    protected: { password_hash: "密码哈希" },
  },
  "android-device": {
    table: "device_info",
    readable: {
      ...sharedDevice, brand: "品牌", model: "型号", sdk_version: "SDK 版本",
      app_version_code: "应用版本号", last_country_code: "最后国家代码",
      last_timezone: "最后时区", last_locale: "最后语言区域",
    },
  },
  "desktop-device": {
    table: "desktop_device_info",
    readable: { ...sharedDevice, hostname: "主机名", os_name: "系统名称", platform: "平台", arch: "架构" },
  },
  "verification-code": {
    table: "verification_code_records",
    readable: {
      id: "记录 ID", channel: "发送通道", target: "目标联系人", purpose: "验证码用途",
      user_id: "关联用户 ID", device_id: "触发设备 ID", client_ip: "客户端 IP",
      user_agent: "客户端 UA", status: "数据库存储状态", error_message: "发送错误信息",
      created_at: "创建时间", expires_at: "失效时间", verified_at: "验证时间",
    },
    protected: { code: "验证码" },
  },
};

export const isRawEntity = (value: string): value is RawEntity => Object.hasOwn(registry, value);

export function labelFor(entity: RawEntity, name: string): string | undefined {
  const definition = registry[entity];
  if (definition.protected && Object.hasOwn(definition.protected, name)) return definition.protected[name];
  return Object.hasOwn(definition.readable, name) ? definition.readable[name] : undefined;
}

export function canRead(entity: RawEntity, name: string): boolean {
  const definition = registry[entity];
  if (definition.protected && Object.hasOwn(definition.protected, name)) return false;
  // 即使后续误登记到 readable，也禁止直接查询凭据类字段。
  return Object.hasOwn(definition.readable, name) &&
    !/^(?:code|password_hash)$|(?:token|cookie|secret|credential|api[_-]?key)/i.test(name);
}
