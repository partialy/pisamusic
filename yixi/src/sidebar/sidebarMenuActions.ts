import type { Router } from "vue-router";
import type { PublicSidebarMenuItem } from "@/types/sidebarMenu";
import { useSidebarMenuStore } from "@/store/sidebarMenu";
import { useUserStore } from "@/store/user";
import { useAppShareDialog } from "@/composables/useAppShareDialog";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useFeedbackDialog } from "@/composables/useFeedbackDialog";

export function executeSidebarMenuItem(item: PublicSidebarMenuItem, router: Router) {
  const sidebarMenuStore = useSidebarMenuStore();
  sidebarMenuStore.markItemClicked(item);

  if (item.openType === "app_action") {
    dispatchSidebarAppAction(item.actionKey, router);
    return;
  }

  const targetUrl = item.url?.trim();
  if (!targetUrl) return;
  void router.push({
    path: "/web",
    query: {
      url: targetUrl,
      title: item.name || "PisaMusic",
      menuKey: `dynamic:${item.id}`,
    },
  });
}

function dispatchSidebarAppAction(actionKey: string, router: Router) {
  const userStore = useUserStore();
  const { openAppShare } = useAppShareDialog();
  const { openAccountLogin } = useAccountLoginDialog();
  const { openFeedbackDialog } = useFeedbackDialog();

  switch (actionKey) {
    case "discover":
      void router.push("/discover");
      break;
    case "announcements":
      void router.push({ path: "/setting", query: { tab: "announcements" } });
      break;
    case "check_update":
      void router.push({
        path: "/setting",
        query: { tab: "about", autoCheckUpdate: String(Date.now()) },
      });
      break;
    case "download_settings":
      void router.push({ path: "/setting", query: { tab: "local" } });
      break;
    case "settings":
      void router.push("/setting");
      break;
    case "about":
      void router.push({ path: "/setting", query: { tab: "about" } });
      break;
    case "share_app":
      openAppShare();
      break;
    case "feedback":
      openFeedbackDialog("bug");
      break;
    case "login":
    case "profile":
      if (userStore.isLogin) {
        void router.push("/user/profile");
      } else {
        openAccountLogin();
      }
      break;
  }
}
