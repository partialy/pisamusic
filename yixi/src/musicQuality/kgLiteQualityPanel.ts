import type { QualityAccessOption } from "./musicQualityPolicy";
import type { KgLiteQualityItemDto, KgLiteQualityState, KgLiteSongQualitiesDto } from "../types/kgLite";

export type KgLiteQualityPanelResult = {
  options: QualityAccessOption[];
  fallbackUnknown: boolean;
};

function normalizeState(raw: unknown): KgLiteQualityState {
  if (typeof raw !== "string") return "unknown";
  switch (raw.trim().toLowerCase()) {
    case "available":
      return "available";
    case "locked":
      return "locked";
    case "missing":
      return "missing";
    default:
      return "unknown";
  }
}

/**
 * 将按需查询返回的酷狗概念版四态 DTO 映射到音质面板选项：
 * - available：可选播放；
 * - locked：禁用并标“需授权”；
 * - missing：禁用并标“无此音质”；
 * - unknown：保留可点尝试（由服务端取链裁决）并标“状态未知”；
 * 查询失败或空列表时回落静态目录并统一标为 unknown。
 */
export function applyKgLiteQualityStates(
  baseOptions: QualityAccessOption[],
  payload: KgLiteSongQualitiesDto | null | undefined,
  queryFailed: boolean,
): KgLiteQualityPanelResult {
  if (queryFailed || !payload || !Array.isArray(payload.qualities) || payload.qualities.length === 0) {
    return {
      fallbackUnknown: true,
      options: baseOptions.map((option) => ({
        ...option,
        badge: option.enabled ? "状态未知" : option.badge,
        kgLiteState: "unknown",
      })),
    };
  }

  const byKey = new Map<string, KgLiteQualityItemDto>();
  const byValue = new Map<string, KgLiteQualityItemDto>();
  for (const item of payload.qualities) {
    const key = item.key?.trim().toLowerCase();
    const value = item.value?.trim().toLowerCase();
    if (key) byKey.set(key, item);
    if (value) byValue.set(value, item);
  }

  const options = baseOptions.map((base): QualityAccessOption => {
    const dto = byKey.get(base.key.trim().toLowerCase())
      ?? (base.quality ? byValue.get(base.quality.trim().toLowerCase()) : undefined);
    const state = dto ? normalizeState(dto.state) : "unknown";

    if (!base.enabled) {
      if (state === "missing") {
        return {
          ...base,
          enabled: false,
          loginRequired: false,
          unlockRequired: false,
          badge: "无此音质",
          kgLiteState: "missing",
        };
      }
      return {
        ...base,
        enabled: false,
        kgLiteState: "locked",
      };
    }

    switch (state) {
      case "available":
        return {
          ...base,
          enabled: true,
          badge: undefined,
          kgLiteState: "available",
        };
      case "locked":
        return {
          ...base,
          enabled: false,
          loginRequired: false,
          unlockRequired: false,
          badge: "需授权",
          kgLiteState: "locked",
        };
      case "missing":
        return {
          ...base,
          enabled: false,
          loginRequired: false,
          unlockRequired: false,
          badge: "无此音质",
          kgLiteState: "missing",
        };
      case "unknown":
      default:
        return {
          ...base,
          enabled: true,
          badge: "状态未知",
          kgLiteState: "unknown",
        };
    }
  });

  return {
    options,
    fallbackUnknown: false,
  };
}
