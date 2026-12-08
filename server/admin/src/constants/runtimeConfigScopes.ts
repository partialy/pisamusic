import type { RuntimeConfigGroup, RuntimeConfigItem } from "../types/runtimeConfig";
import { isStorageSetting } from "./storageSettings";
import { isPlaybackDownloadSetting } from "./playbackDownloadSettings";

export const RUNTIME_CONFIG_SCOPES = {
  authConfig: {
    title: "认证配置",
    description: "管理验证码、账号认证、会话与设备注册限制。",
    groups: ["verification", "auth"],
  },
  websiteRateLimit: {
    title: "官网限流",
    description: "管理下载限流、网页音乐限流与爬虫拦截。",
    groups: ["download_rate_limit", "web_music_rate_limit", "bot_blocking"],
  },
  systemRequestCache: {
    title: "\u8bf7\u6c42\u7f13\u5b58", description: "PM / Yixi \u516c\u5171\u8d44\u6e90\u7f13\u5b58\u7b56\u7565", groups: ["client_request_cache"],
  },
  systemSync: {
    title: "数据同步",
    description: "管理账号数据同步、冲突保护及同步日志保留策略。",
    groups: ["sync"],
  },
} as const satisfies Record<string, { title: string; description: string; groups: readonly RuntimeConfigGroup[] }>;

export type RuntimeConfigScope = keyof typeof RUNTIME_CONFIG_SCOPES;

export function isRuntimeConfigScopeItem(scope: RuntimeConfigScope, item: Pick<RuntimeConfigItem, "key" | "group">) {
  const groups: readonly RuntimeConfigGroup[] = RUNTIME_CONFIG_SCOPES[scope].groups;
  return groups.includes(item.group) && !isStorageSetting(item.key) && !isPlaybackDownloadSetting(item.key);
}
