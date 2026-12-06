import { reactive, ref } from "vue";
import { appDialog as dialog } from "@/utils/appDialog";
import { useUserStore } from "@/store";
import type { CookieSource } from "@/utils/api/cookieMusicAPI";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export function useCookieContribution() {
  const userStore = useUserStore();
  const contributionLoading = reactive<Record<CookieSource, boolean>>({ kg: false, wy: false });
  const contributionsVisible = ref(false);
  const contributionsBusy = ref(false);
  const contributionOffset = ref(0);
  const contributionPage = ref<Awaited<ReturnType<typeof window.electronAPI.listMyCookieContributions>>>();

  async function openContributions(offset = 0) {
    if (!userStore.isLogin) {
      window.$message.warning("请先登录 Pisa Music");
      return;
    }
    if (contributionsBusy.value) return;
    contributionsVisible.value = true;
    contributionsBusy.value = true;
    contributionPage.value = undefined;
    contributionOffset.value = offset;
    try {
      contributionPage.value = await window.electronAPI.listMyCookieContributions(offset);
    } catch (e) {
      window.$message.error(getUserErrorMessage(e));
    } finally {
      contributionsBusy.value = false;
    }
  }

  function confirmWithdraw(id: string) {
    const userId = contributionPage.value?.userId;
    if (!userId) return;
    dialog.warning({
      title: "撤回投稿",
      content: "撤回后账号立即停止参与号池，历史已获得的奖励不追回。",
      positiveText: "撤回",
      negativeText: "取消",
      onPositiveClick: async () => {
        try {
          await window.electronAPI.withdrawCookieContribution(id, userId);
          window.$message.success("投稿已撤回");
          userStore.applySession(await window.electronAPI.getAccountSession());
          await openContributions(contributionOffset.value);
        } catch (e) {
          window.$message.error(getUserErrorMessage(e));
        }
      },
    });
  }

  function confirmContribution(source: CookieSource) {
    if (!userStore.isLogin) {
      window.$message.warning("请先登录 Pisa Music");
      return;
    }
    dialog.warning({
      title: "参与计划",
      content: "参与萤火计划，每日得额外下载次数，凭据加密存储，联系作者或失效自动退出",
      positiveText: "确认参与",
      negativeText: "取消",
      onPositiveClick: async () => {
        if (contributionLoading[source]) return;
        contributionLoading[source] = true;
        try {
          const result = await window.electronAPI.contributeCookieAccount(source);
          window.$message.success(result.message);
          userStore.applySession(await window.electronAPI.getAccountSession());
        } catch (e) {
          window.$message.error(getUserErrorMessage(e));
        } finally {
          contributionLoading[source] = false;
        }
      },
    });
  }

  return {
    contributionLoading,
    contributionsVisible,
    contributionsBusy,
    contributionOffset,
    contributionPage,
    openContributions,
    confirmWithdraw,
    confirmContribution,
  };
}
