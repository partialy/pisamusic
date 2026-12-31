import { configManager, type RuntimeConfigManager } from "../config/configManager";
import { REQUEST_CACHE_DEFINITIONS } from "../config/clientRequestCachePolicy";
import type { AppConfig } from "../db/system/systemConfigStore";

/**
 * 短 TTL 仅作为外部改库与多实例最终一致性的兜底（1–3s）。
 * 同实例内的一切配置写入均通过显式失效矩阵立即生效。
 */
export const DEFAULT_APP_CONFIG_CACHE_TTL_MS = 2000;

/**
 * `readAppConfigWithDb` 中会从 `configManager` 派生的运行配置键：
 * 经 `songDownloadStore.getBatchDownloadPolicyConfig()` 投影到 `bootstrap.batchDownload`。
 */
export const APP_CONFIG_DERIVED_RUNTIME_KEYS: ReadonlySet<string> = new Set([
  "songDownload.standardBatchLimit",
  "songDownload.vipBatchLimits",
  "songPlayback.lowestQualityRouteEnabled",
  "songPlayback.wyRealIp",
  "songPlayback.sourceFallbackPolicy",
  "userPermission.defaults",
  "userPermission.vip",
  "clientLogging.policy",
  ...REQUEST_CACHE_DEFINITIONS.map(def => def.key),
]);

function deepFreeze<T>(value: T): T {
  if (value === null || typeof value !== "object") return value;
  if (Object.isFrozen(value)) return value;
  Object.freeze(value);
  for (const prop of Object.values(value as Record<string, unknown>)) {
    deepFreeze(prop);
  }
  return value;
}

export interface AppConfigCacheOptions {
  ttlMs?: number;
  now?: () => number;
  freezeInNonProd?: boolean;
}

export class AppConfigCache {
  private readonly ttlMs: number;
  private readonly now: () => number;
  private readonly freezeInNonProd: boolean;
  private entry: { value: AppConfig; expiresAt: number } | null = null;
  private inFlight: Promise<AppConfig> | null = null;
  private generation = 0;

  constructor(options: AppConfigCacheOptions = {}) {
    this.ttlMs = options.ttlMs ?? DEFAULT_APP_CONFIG_CACHE_TTL_MS;
    this.now = options.now ?? (() => Date.now());
    this.freezeInNonProd = options.freezeInNonProd ?? (process.env.NODE_ENV !== "production");
  }

  public async get(loader: () => Promise<AppConfig>): Promise<AppConfig> {
    const currentNow = this.now();
    if (this.entry && currentNow < this.entry.expiresAt) {
      return structuredClone(this.entry.value);
    }

    if (this.inFlight) {
      const value = await this.inFlight;
      return structuredClone(value);
    }

    const startGeneration = this.generation;
    const loadPromise = loader()
      .then((loaded) => {
        const snapshot = this.freezeInNonProd ? deepFreeze(structuredClone(loaded)) : structuredClone(loaded);
        // 仅当加载期间未发生 invalidate() 时回填缓存，防止并发旧值覆盖新写入
        if (this.generation === startGeneration) {
          this.entry = {
            value: snapshot,
            expiresAt: this.now() + this.ttlMs,
          };
        }
        return snapshot;
      })
      .finally(() => {
        if (this.inFlight === loadPromise) {
          this.inFlight = null;
        }
      });

    this.inFlight = loadPromise;
    const result = await loadPromise;
    return structuredClone(result);
  }

  public invalidate(): void {
    this.generation += 1;
    this.entry = null;
    this.inFlight = null;
  }

  public getGeneration(): number {
    return this.generation;
  }
}

export const appConfigCache = new AppConfigCache();

let unsubscribeDerivedRuntime: (() => void) | null = null;

export function bindAppConfigCacheSubscription(
  manager: RuntimeConfigManager = configManager,
  cache: AppConfigCache = appConfigCache,
): () => void {
  if (manager === configManager && cache === appConfigCache && unsubscribeDerivedRuntime) {
    unsubscribeDerivedRuntime();
    unsubscribeDerivedRuntime = null;
  }

  const unsub = manager.subscribe((changedKeys) => {
    if (changedKeys.some((key) => APP_CONFIG_DERIVED_RUNTIME_KEYS.has(key))) {
      cache.invalidate();
    }
  });

  if (manager === configManager && cache === appConfigCache) {
    unsubscribeDerivedRuntime = unsub;
  }
  return unsub;
}

// 模块初始化时直接挂载派生配置订阅（P0-6）
bindAppConfigCacheSubscription();

export async function getCachedAppConfig(loader: () => Promise<AppConfig>): Promise<AppConfig> {
  return await appConfigCache.get(loader);
}

export function invalidateAppConfigCache(): void {
  appConfigCache.invalidate();
}
