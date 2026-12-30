import { safeStorage } from "electron";
import type { BootstrapConfig, GatewaySignConfig } from "./types";

export type CachedBootstrapConfig = BootstrapConfig & { gatewaySignEncrypted?: string };

function hasProtectedStorage(): boolean {
  return safeStorage.isEncryptionAvailable() &&
    (process.platform !== "linux" || safeStorage.getSelectedStorageBackend() !== "basic_text");
}

export function protectBootstrapForCache(bootstrap: BootstrapConfig): CachedBootstrapConfig {
  const { gatewaySign, ...config } = bootstrap;
  const secret = typeof gatewaySign?.secret === "string" ? gatewaySign.secret : "";
  const asValue = typeof gatewaySign?.as === "string" ? gatewaySign.as : "";
  if (!secret.trim() && !asValue.trim()) return config;
  try {
    if (hasProtectedStorage()) {
      const encrypted = safeStorage.encryptString(JSON.stringify({ secret, as: asValue }));
      return { ...config, gatewaySignEncrypted: encrypted.toString("base64") };
    }
  } catch {
    // 无法使用系统保护时，签名配置仅留在本次运行的内存中。
  }
  return config;
}

export function restoreBootstrapFromCache(cache: CachedBootstrapConfig): BootstrapConfig {
  const { gatewaySign, gatewaySignEncrypted, ...config } = cache;
  if (!gatewaySignEncrypted) return gatewaySign ? { ...config, gatewaySign } : config;
  try {
    if (hasProtectedStorage()) {
      const raw = safeStorage.decryptString(Buffer.from(gatewaySignEncrypted, "base64"));
      const restored = JSON.parse(raw) as Partial<GatewaySignConfig> | null;
      if (typeof restored?.secret === "string" && typeof restored.as === "string") {
        return { ...config, gatewaySign: { secret: restored.secret, as: restored.as } };
      }
    }
  } catch {
    // 缓存无法解密时，由后续 Bootstrap 请求恢复最新签名配置。
  }
  return config;
}
