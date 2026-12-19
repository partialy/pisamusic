import { parseAction } from "./protocol";
import type { ActionUiStatus, NotificationActionState } from "../types/notification";

export type ActionUiState = {
  actionKey?: string;
  status: ActionUiStatus;
  label: string;
  executable: boolean;
  disabled: boolean;
  completedAt?: number | null;
};

const LEGACY_STATEFUL_OPERATIONS = new Set<string>(["appeal_20028"]);

export function normalizeActionUiState(
  state: NotificationActionState,
  fallbackLabel: string,
): ActionUiState {
  const isTerminal =
    state.status === "executing" || state.status === "completed" || state.status === "expired";
  const executable = state.executable ?? !isTerminal;
  const label = state.label?.trim() || fallbackLabel;
  return {
    actionKey: state.actionKey,
    status: state.status,
    label,
    executable,
    disabled: !executable || isTerminal,
    completedAt: state.completedAt ?? null,
  };
}

/**
 * 通用动作 UI 状态解析：
 * 优先按动作 URI 匹配服务端/本地动态状态；
 * 当旧版服务端未返回 actionStates 时，仅对登记的有状态动作兼容回退 legacy actionStatus。
 */
export function resolveActionUiState(
  uri: string | null | undefined,
  defaultLabel: string,
  actionStates?: Record<string, NotificationActionState> | null,
  legacyStatus?: "enabled" | "completed" | null,
  legacyLabel?: string | null,
): ActionUiState {
  if (uri) {
    const matched = actionStates?.[uri];
    if (matched) {
      return normalizeActionUiState(matched, defaultLabel);
    }
    const hasMap = Boolean(actionStates && Object.keys(actionStates).length > 0);
    if (!hasMap && legacyStatus === "completed") {
      try {
        const parsed = parseAction(uri);
        if (LEGACY_STATEFUL_OPERATIONS.has(parsed.operation)) {
          return {
            status: "completed",
            label: legacyLabel?.trim() || "已启用",
            executable: false,
            disabled: true,
            completedAt: null,
          };
        }
      } catch {
        // 忽略无效 URI
      }
    }
  }
  return {
    status: "enabled",
    label: defaultLabel,
    executable: true,
    disabled: false,
    completedAt: null,
  };
}
