import type { DbClient } from "../db/core/types";
import { getAppDb } from "../db/appDb";
import {
  CONFIG_DEFINITIONS,
  isAdminExposedDefinition,
  validateConfigBatch,
} from "./configDefinitions";
import {
  CONFIG_SECRET_MASK_SENTINEL,
  type ConfigChange,
  type ConfigChangeListener,
  type ConfigDefinition,
  type ConfigItemDTO,
  type ConfigJsonValue,
} from "./configTypes";
import { ACCESS_POLICY_DEFAULTS_KEY, parseStoredAccessPolicyDefaults, usesLegacyAccessPolicyDefaults, type AccessPolicyDefaults } from "./accessPolicySchema";
import { readLegacyAccessModuleDefaults } from "../db/legacyAccessPolicyStore";

function hasSecretValue(val: ConfigJsonValue | undefined): boolean {
  if (typeof val === "string") return val.trim().length > 0;
  return val !== null && val !== undefined;
}

export class RuntimeConfigManager {
  private readonly dbProvider: () => DbClient;
  private readonly definitions: readonly ConfigDefinition[];
  private readonly definitionMap: Map<string, ConfigDefinition>;
  private readonly memoryMap = new Map<string, ConfigJsonValue>();
  private readonly updatedAtMap = new Map<string, number>();
  private readonly listeners = new Set<ConfigChangeListener>();
  private initialized = false;

  constructor(
    dbProvider: () => DbClient = getAppDb,
    definitions: readonly ConfigDefinition[] = CONFIG_DEFINITIONS,
  ) {
    this.dbProvider = dbProvider;
    this.definitions = definitions;
    this.definitionMap = new Map(definitions.map((def) => [def.key, def]));
  }

  public isInitialized(): boolean {
    return this.initialized;
  }

  public async initialize(readOnly = false): Promise<void> {
    const db = this.dbProvider();
    const now = Date.now();

    // 1. 读取数据库现有配置
    const rows = await db.query("SELECT `key`, name, value_json, updated_at FROM runtime_configs") as {
      key: string;
      name?: string;
      value_json: string;
      updated_at: number;
    }[];

    const dbMap = new Map<string, { name: string; value: ConfigJsonValue; updatedAt: number }>();
    for (const r of rows) {
      try {
        const parsed = JSON.parse(r.value_json) as ConfigJsonValue;
        dbMap.set(r.key, { name: String(r.name ?? ""), value: parsed, updatedAt: Number(r.updated_at) || now });
      } catch {
        // eslint-disable-next-line no-console
        console.warn(`[configManager] 坏 JSON 配置 key=${r.key}，将在初始化时用默认值修复`);
      }
    }

    // 2. 比对 definition，缺少的在单一事务中持久化默认值
    const accessPolicyDefinition = this.definitionMap.get(ACCESS_POLICY_DEFAULTS_KEY);
    const storedAccessPolicy = dbMap.get(ACCESS_POLICY_DEFAULTS_KEY)?.value;
    const accessPolicy = accessPolicyDefinition
      ? parseStoredAccessPolicyDefaults(storedAccessPolicy ?? accessPolicyDefinition.defaultValue)
      : null;
    const inheritedAccessPolicy = accessPolicy && usesLegacyAccessPolicyDefaults(accessPolicy)
      ? { ...accessPolicy, modules: { ...accessPolicy.modules, ...await readLegacyAccessModuleDefaults(db) } }
      : null;
    this.memoryMap.clear();
    this.updatedAtMap.clear();
    const toInsert: { key: string; name: string; valueJson: string; updatedAt: number }[] = [];
    const toUpdateName: { key: string; name: string }[] = [];

    for (const def of this.definitions) {
      const existing = dbMap.get(def.key);
      const policyWithLegacyDefaults = def.key === ACCESS_POLICY_DEFAULTS_KEY && inheritedAccessPolicy
        ? inheritedAccessPolicy as unknown as ConfigJsonValue
        : undefined;
      if (existing !== undefined) {
        const normalized = policyWithLegacyDefaults ?? (def.parse ? def.parse(existing.value) : existing.value);
        this.memoryMap.set(def.key, normalized);
        this.updatedAtMap.set(def.key, existing.updatedAt);
        if (!existing.name || existing.name !== def.label) {
          toUpdateName.push({ key: def.key, name: def.label });
        }
      } else {
        const normalized = policyWithLegacyDefaults ?? (def.parse ? def.parse(def.defaultValue) : def.defaultValue);
        toInsert.push({
          key: def.key,
          name: def.label,
          valueJson: JSON.stringify(normalized),
          updatedAt: now,
        });
        this.memoryMap.set(def.key, normalized);
        this.updatedAtMap.set(def.key, now);
      }
    }

    if (!readOnly && (toInsert.length > 0 || toUpdateName.length > 0)) {
      await db.transaction(async (tx) => {
        for (const item of toInsert) {
          await tx.execute("INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)", [item.key, item.name, item.valueJson, item.updatedAt]);
        }
        for (const item of toUpdateName) {
          await tx.execute("UPDATE runtime_configs SET name = ? WHERE `key` = ?", [item.name, item.key]);
        }
      });
    }

    this.initialized = true;
  }

  public get<T>(key: string, defaultValue: T): T {
    const val = this.memoryMap.get(key);
    if (val === undefined) {
      return defaultValue;
    }
    if (typeof defaultValue === "number") {
      const num = typeof val === "number" ? val : Number(val);
      return (Number.isFinite(num) ? num : defaultValue) as unknown as T;
    }
    if (typeof defaultValue === "boolean") {
      return Boolean(val) as unknown as T;
    }
    if (typeof defaultValue === "string") {
      return String(val) as unknown as T;
    }
    if (Array.isArray(defaultValue)) {
      return (Array.isArray(val) ? val : defaultValue) as unknown as T;
    }
    return (val as unknown as T) ?? defaultValue;
  }

  public updateLegacyAccessModules(modules: Partial<AccessPolicyDefaults["modules"]>): void {
    const policy = parseStoredAccessPolicyDefaults(this.memoryMap.get(ACCESS_POLICY_DEFAULTS_KEY));
    if (!usesLegacyAccessPolicyDefaults(policy)) return;
    this.memoryMap.set(ACCESS_POLICY_DEFAULTS_KEY, { ...policy, modules: { ...policy.modules, ...modules } });
  }

  public async set<T extends ConfigJsonValue>(key: string, value: T): Promise<void> {
    await this.setMany([{ key, value }]);
  }

  public async setMany(changes: readonly ConfigChange[]): Promise<Readonly<Record<string, ConfigJsonValue>>> {
    if (!changes || changes.length === 0) {
      return this.snapshot();
    }

    const { valid, error, normalized } = validateConfigBatch(changes, this.definitionMap);
    if (!valid || !normalized) {
      throw new Error(error || "配置校验失败");
    }

    const db = this.dbProvider();
    const now = Date.now();
    const upsertSql = db.dialect === "mysql"
      ? "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE name = VALUES(name), value_json = VALUES(value_json), updated_at = VALUES(updated_at)"
      : "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON CONFLICT(`key`) DO UPDATE SET name = excluded.name, value_json = excluded.value_json, updated_at = excluded.updated_at";
    await db.transaction(async (tx) => {
      for (const item of normalized) {
        const def = this.definitionMap.get(item.key);
        await tx.execute(upsertSql, [item.key, def?.label ?? item.key, JSON.stringify(item.value), now]);
      }
    });

    const changedKeys: string[] = [];
    for (const item of normalized) {
      this.memoryMap.set(item.key, item.value);
      this.updatedAtMap.set(item.key, now);
      changedKeys.push(item.key);
    }

    const snap = this.snapshot();
    for (const listener of this.listeners) {
      try {
        listener(changedKeys, snap);
      } catch (e) {
        // eslint-disable-next-line no-console
        console.error("[configManager] listener error:", e);
      }
    }

    return snap;
  }

  /**
   * 通用管理端 PATCH 入口：
   * - 拦截 adminVisible === false 或带专属 owner 的配置项（防止越权覆盖专属模块配置）
   * - 对 sensitive 项应用 write-only sentinel（提交掩码占位符时不写库）
   */
  public async setManyFromAdmin(
    changes: readonly ConfigChange[],
  ): Promise<{ items: ConfigItemDTO[]; snapshot: Readonly<Record<string, ConfigJsonValue>> }> {
    if (!changes || changes.length === 0) {
      throw new Error("changes 列表不能为空");
    }

    const seenKeys = new Set<string>();
    const effectiveChanges: ConfigChange[] = [];

    for (const item of changes) {
      const key = String(item.key ?? "").trim();
      if (!key) throw new Error("配置 key 不能为空");
      if (seenKeys.has(key)) throw new Error(`重复提交配置 key: ${key}`);
      seenKeys.add(key);

      const def = this.definitionMap.get(key);
      if (!def) {
        throw new Error(`未知或不允许修改的配置 key: ${key}`);
      }
      if (!isAdminExposedDefinition(def)) {
        throw new Error(`配置项 ${key} 由专属管理页面维护，不允许通过通用运行时配置接口修改`);
      }
      if (def.adminEditable === false) {
        throw new Error(`配置项 ${key} 为只读项，不允许通过后台修改`);
      }
      if (def.sensitive && item.value === CONFIG_SECRET_MASK_SENTINEL) {
        continue;
      }
      effectiveChanges.push({ key, value: item.value });
    }

    if (effectiveChanges.length > 0) {
      await this.setMany(effectiveChanges);
    }

    return {
      items: this.getAllDTOs(),
      snapshot: this.getAdminSnapshot(),
    };
  }

  /**
   * 独立密钥写入入口（write-only）：仅接受 sensitive: true 的非掩码明文值。
   */
  public async setSecretsFromAdmin(
    changes: readonly ConfigChange[],
  ): Promise<{ items: ConfigItemDTO[]; snapshot: Readonly<Record<string, ConfigJsonValue>> }> {
    if (!changes || changes.length === 0) {
      throw new Error("changes 列表不能为空");
    }

    const seenKeys = new Set<string>();
    const normalizedInput: ConfigChange[] = [];

    for (const item of changes) {
      const key = String(item.key ?? "").trim();
      if (!key) throw new Error("配置 key 不能为空");
      if (seenKeys.has(key)) throw new Error(`重复提交配置 key: ${key}`);
      seenKeys.add(key);

      const def = this.definitionMap.get(key);
      if (!def || !def.sensitive) {
        throw new Error(`配置项 ${key} 不是敏感密钥项，不允许通过密钥接口修改`);
      }
      if (def.adminEditable === false) {
        throw new Error(`配置项 ${key} 为只读项，不允许通过后台修改`);
      }
      if (item.value === CONFIG_SECRET_MASK_SENTINEL) {
        throw new Error(`敏感配置 ${key} 不能提交脱敏掩码，请输入真实新值`);
      }
      normalizedInput.push({ key, value: item.value });
    }

    await this.setMany(normalizedInput);
    return {
      items: this.getAllDTOs(),
      snapshot: this.getAdminSnapshot(),
    };
  }

  public snapshot(): Readonly<Record<string, ConfigJsonValue>> {
    const result: Record<string, ConfigJsonValue> = {};
    for (const [k, v] of this.memoryMap.entries()) {
      result[k] = v;
    }
    return Object.freeze(result);
  }

  /**
   * 面向通用管理端的安全快照：
   * - 剔除 adminVisible: false 与带专属 owner 的配置项
   * - 对 sensitive: true 的配置项统一脱敏（绝不返回明文）
   */
  public getAdminSnapshot(): Readonly<Record<string, ConfigJsonValue>> {
    const result: Record<string, ConfigJsonValue> = {};
    for (const def of this.definitions) {
      if (!isAdminExposedDefinition(def)) continue;
      const val = this.memoryMap.get(def.key) ?? def.defaultValue;
      if (def.sensitive) {
        result[def.key] = hasSecretValue(val) ? CONFIG_SECRET_MASK_SENTINEL : "";
      } else {
        result[def.key] = val;
      }
    }
    return Object.freeze(result);
  }

  public getAllDTOs(): ConfigItemDTO[] {
    const dtos: ConfigItemDTO[] = [];
    for (const def of this.definitions) {
      if (!isAdminExposedDefinition(def)) continue;
      const rawVal = this.memoryMap.get(def.key) ?? def.defaultValue;
      const updatedAt = this.updatedAtMap.get(def.key) ?? 0;
      if (def.sensitive) {
        const hasValue = hasSecretValue(rawVal);
        dtos.push({
          key: def.key,
          value: hasValue ? CONFIG_SECRET_MASK_SENTINEL : "",
          defaultValue: "",
          group: def.group,
          groupLabel: def.groupLabel,
          label: def.label,
          description: def.description,
          type: def.type,
          unit: def.unit,
          min: def.min,
          max: def.max,
          options: def.options,
          adminEditable: def.adminEditable !== false,
          sensitive: true,
          hasValue,
          restartRequired: def.restartRequired,
          updatedAt,
        });
        continue;
      }

      dtos.push({
        key: def.key,
        value: rawVal,
        defaultValue: def.defaultValue,
        group: def.group,
        groupLabel: def.groupLabel,
        label: def.label,
        description: def.description,
        type: def.type,
        unit: def.unit,
        min: def.min,
        max: def.max,
        options: def.options,
        adminEditable: def.adminEditable !== false,
        restartRequired: def.restartRequired,
        updatedAt,
      });
    }
    return dtos;
  }

  public subscribe(listener: ConfigChangeListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  public clearForTest(): void {
    this.memoryMap.clear();
    this.updatedAtMap.clear();
    this.listeners.clear();
    this.initialized = false;
  }
}

export const configManager = new RuntimeConfigManager();

export function createConfigManager(
  db: DbClient,
  definitions: readonly ConfigDefinition[] = CONFIG_DEFINITIONS,
): RuntimeConfigManager {
  return new RuntimeConfigManager(() => db, definitions);
}
