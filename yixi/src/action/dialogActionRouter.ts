import type { Router } from "vue-router";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useFeedbackDialog } from "@/composables/useFeedbackDialog";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { useQaStore } from "@/store/qa";
import { useUserStore } from "@/store/user";
import { useActionDialogs } from "./actionDialogs";
import { pushDesktopRoute } from "./pageActionRouter";
import { ProtocolError } from "./protocol";

function requireLoginThen(action: () => void) {
  const user = useUserStore();
  if (user.isLogin) {
    action();
    return;
  }
  useAccountLoginDialog().openAccountLogin({
    onAfterLeave: () => {
      if (user.isLogin) action();
    },
  });
}

export async function executeDialogAction(
  router: Router,
  params: { dialog: string },
): Promise<void> {
  const dialogs = useActionDialogs();
  const user = useUserStore();
  switch (params.dialog) {
    case "feedback":
      useFeedbackDialog().openFeedbackDialog("bug");
      return;
    case "sleep_timer":
    case "sleep_timer_settings":
      dialogs.openSleepTimer();
      return;
    case "link_import":
      dialogs.openLinkImport();
      return;
    case "theme":
      dialogs.openTheme();
      return;
    case "listen_together":
      dialogs.openListenTogether();
      return;
    case "redemption_history":
      useRedemptionDialog().openRedemptionHistory(user.isLogin);
      return;
    case "checkin_history":
      requireLoginThen(() => dialogs.openCheckinHistory());
      return;
    case "extra_quota_history":
      requireLoginThen(() => dialogs.openExtraQuotaHistory());
      return;
    case "my_questions":
      requireLoginThen(() => {
        void pushDesktopRoute(router, { path: "/discover", query: { tab: "faq" } }).then(() => {
          useQaStore().openMyQuestionsDrawer();
        });
      });
      return;
    case "ask_question":
      requireLoginThen(() => {
        void pushDesktopRoute(router, { path: "/discover", query: { tab: "faq" } }).then(() => {
          useQaStore().openAskDrawer();
        });
      });
      return;
    case "play_queue":
      dialogs.openPlayQueue();
      return;
    case "lyric_style":
      dialogs.openLyricSetting("style");
      return;
    case "dynamic_background_settings":
      dialogs.openLyricSetting("background");
      return;
    default:
      throw new ProtocolError("UNSUPPORTED_PLATFORM", "当前平台不支持该弹窗");
  }
}
