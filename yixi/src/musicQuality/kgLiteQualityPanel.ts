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
 * - locked：保留可点尝试，不标角标；
 * - missing：直接过滤隐藏，不展示；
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

  const options: QualityAccessOption[] = [];
  for (const base of baseOptions) {
    const dto = byKey.get(base.key.trim().toLowerCase())
      ?? (base.quality ? byValue.get(base.quality.trim().toLowerCase()) : undefined);
    const state = dto ? normalizeState(dto.state) : "unknown";

    if (state === "missing") {
      continue;
    }

    if (!base.enabled) {
      options.push({
        ...base,
        enabled: false,
        kgLiteState: "locked",
      });
      continue;
    }

    switch (state) {
      case "available":
        options.push({
          ...base,
          enabled: true,
          badge: undefined,
          kgLiteState: "available",
        });
        break;
      case "locked":
        options.push({
          ...base,
          enabled: true,
          loginRequired: false,
          badge: undefined,
          kgLiteState: "locked",
        });
        break;
      case "unknown":
      default:
        options.push({
          ...base,
          enabled: true,
          badge: "状态未知",
          kgLiteState: "unknown",
        });
        break;
    }
  }

  return {
    options,
    fallbackUnknown: false,
  };
}
