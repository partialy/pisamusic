import { ProtocolError } from "./protocol";
import type { NotificationActionState } from "../types/notification";
import { getUserErrorMessage } from "../utils/userErrorMessage";
import electronAPI from "@/utils/electron";

const inFlightCredentials = new Set<string>();

export type Appeal20028ExecutionOptions = {
  notificationId?: string;
  onActionStateChanged?: (state: NotificationActionState) => void;
};

export function terminalAppealStateForErrorCode(
  actionKey: string,
  errorCode?: string | null,
): NotificationActionState | null {
  if (errorCode === "ACTION_ALREADY_COMPLETED") {
    return {
      actionKey,
      status: "completed",
      label: "已启用",
      executable: false,
      completedAt: null,
    };
  }
  if (errorCode === "ACTION_EXPIRED") {
    return {
      actionKey,
      status: "expired",
      label: "已失效",
      executable: false,
      completedAt: null,
    };
  }
  return null;
}

/**
 * 萤火计划凭据 20028 申诉恢复独立业务动作处理器（桌面端）。
 * 通知抽屉与 PmDocViewer 不感知具体业务，仅通过通用 ActionDispatcher 与 onActionStateChanged 同步按钮态。
 */
export async function executeAppeal20028Action(
  params: { credentialId: string; notificationId?: string },
  options?: Appeal20028ExecutionOptions,
): Promise<void> {
  const credentialId = String(params.credentialId ?? "").trim();
  if (!credentialId) {
    throw new ProtocolError("INVALID_PARAMS", "凭据编号无效");
  }
  const notificationId =
    String(params.notificationId ?? "").trim() ||
    String(options?.notificationId ?? "").trim() ||
    undefined;

  if (inFlightCredentials.has(credentialId)) {
    throw new ProtocolError("BUSY", "正在校验，请稍候");
  }

  const actionKey = `appeal_20028:${credentialId}`;
  inFlightCredentials.add(credentialId);
  options?.onActionStateChanged?.({
    actionKey,
    status: "executing",
    label: "正在校验…",
    executable: false,
    completedAt: null,
  });

  try {
    const res = await electronAPI.appealNotification20028(credentialId, notificationId);
    if (res?.passed || res?.enabled) {
      window.$message?.success(res.message || "验证通过，凭据已恢复启用");
      const serverState = res.actionState;
      options?.onActionStateChanged?.({
        actionKey: serverState?.actionKey || actionKey,
        status: serverState?.status || "completed",
        label: serverState?.label?.trim() || "已启用",
        executable: serverState?.executable ?? false,
        completedAt: serverState?.completedAt ?? (res.checkedAt || null),
      });
      return;
    }

    const terminal = terminalAppealStateForErrorCode(actionKey, res?.errorCode);
    if (terminal) {
      options?.onActionStateChanged?.(terminal);
    } else {
      options?.onActionStateChanged?.({
        actionKey,
        status: "enabled",
        label: null,
        executable: true,
        completedAt: null,
      });
    }
    window.$message?.warning(res?.message || "验证失败，请稍等一两分钟再试，或者撤回后重新登录");
  } catch (err) {
    options?.onActionStateChanged?.({
      actionKey,
      status: "enabled",
      label: null,
      executable: true,
      completedAt: null,
    });
    window.$message?.warning(getUserErrorMessage(err));
  } finally {
    inFlightCredentials.delete(credentialId);
  }
}
