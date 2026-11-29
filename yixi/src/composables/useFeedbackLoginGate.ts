import { useUserStore } from "@/store";
import { useAccountLoginDialog } from "./useAccountLoginDialog";

/**
 * 反馈相关入口统一登录 gate：未登录先弹登录，登录成功后继续原意图。
 * 提交、记录页、未读提示都要求登录。
 */
export function useFeedbackLoginGate() {
  const userStore = useUserStore();
  const { openAccountLogin } = useAccountLoginDialog();

  function requireLogin(action: () => void) {
    if (userStore.isLogin) {
      action();
      return;
    }
    openAccountLogin({
      onAfterLeave: () => {
        if (userStore.isLogin) action();
      },
    });
  }

  return { requireLogin };
}
