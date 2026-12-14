<template>
  <main class="firefly-page">
    <header class="firefly-header">
      <div class="title-line">
        <span class="firefly-title-icon"><FireflyMenuIcon :size="24" fallback-on-none /></span>
        <h1>萤火计划</h1>
      </div>
      <div class="header-actions">
        <BatchSegmentedActions :actions="headerActions" always-show-label aria-label="萤火计划操作" @action="handleHeaderAction" />
      </div>
    </header>

    <n-alert v-if="globalError" type="error" :bordered="false" closable @close="globalError = ''">
      {{ globalError }}
    </n-alert>

    <!-- 三栏导航（当 enabled === false 或旧 Server 不可用时隐藏贡献榜并平滑切至「我的投稿」） -->
    <n-tabs v-model:value="activeTab" type="segment" animated class="firefly-tabs">
      <n-tab v-for="tab in visibleTabs" :key="tab.key" :name="tab.key">
        <span class="firefly-tab-label"><n-icon :component="tab.icon" :size="16" />{{ tab.label }}</span>
      </n-tab>
    </n-tabs>

    <section class="firefly-body">
      <FireflyLeaderboardTab
        v-if="activeTab === 'leaderboard' && tabVisibility.showLeaderboard"
        :logged-in="user.isLogin"
        :growth="effectiveGrowth"
        :is-contributor-active="isContributorActive"
        :summary="mineSummary"
        :leaderboard="leaderboard"
        :loading="leaderboardLoading"
        :unavailable="leaderboardUnavailable"
        :error="leaderboardError"
        @login="login.openAccountLogin()"
        @participate="openParticipate()"
        @go-mine="activeTab = 'mine'"
        @retry="loadLeaderboard"
      />

      <FireflyMyContributionsTab
        v-else-if="activeTab === 'mine'"
        :logged-in="user.isLogin"
        :summary="mineSummary"
        :accounts="accounts"
        :submissions="submissions"
        :loading="mineLoading"
        :error="mineError"
        :has-more="mineHasMore"
        @login="login.openAccountLogin()"
        @retry="loadMine(0, true)"
        @load-more="loadMine(mineOffset, false)"
        @withdraw="confirmWithdraw"
        @update="handleUpdateAccount"
      />

      <FireflyRewardsTab
        v-else
        :logged-in="user.isLogin"
        :items="rewards"
        :source-filter="rewardSourceFilter"
        :loading="rewardsLoading"
        :error="rewardsError"
        :has-more="rewardsHasMore"
        @login="login.openAccountLogin()"
        @select-source="handleSelectRewardSource"
        @load-more="loadRewards(rewardOffset, false)"
        @retry="loadRewards(0, true)"
      />
    </section>

    <FireflyAuthModal
      v-model:show="showAuthModal"
      :capabilities="capabilities"
      :initial-source="authInitialSource"
      :update-credential-id="authUpdateCredentialId"
      @update:capabilities="capabilities = $event"
      @completed="handleAuthCompleted"
    />

    <FireflyRulesModal
      v-model:show="showRulesModal"
      :rules-text="capabilities?.rulesText"
    />
  </main>
</template>

<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, ref, watch, type Component } from "vue";
import { useRoute } from "vue-router";
import { NAlert, NIcon, NTab, NTabs } from "naive-ui";
import { Award, BookOpen, Gift, ListChecks, LogIn, RefreshCw, Sparkles } from "lucide-vue-next";
import { useUserStore } from "@/store/user";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { appDialog } from "@/utils/appDialog";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import type {
  ContributionAccountItem,
  ContributionCapabilities,
  ContributionLeaderboard,
  ContributionMineSummary,
  ContributionReward,
  ContributionSource,
  ContributionSubmissionItem,
} from "@/types/credentialContribution";
import BatchSegmentedActions, { type SegmentedActionItem } from "@/components/batch/BatchSegmentedActions.vue";
import FireflyMenuIcon from "@/components/sidebar/FireflyMenuIcon.vue";
import FireflyLeaderboardTab from "./FireflyLeaderboardTab.vue";
import FireflyMyContributionsTab from "./FireflyMyContributionsTab.vue";
import FireflyRewardsTab from "./FireflyRewardsTab.vue";
import FireflyAuthModal from "./FireflyAuthModal.vue";
import FireflyRulesModal from "./FireflyRulesModal.vue";
import {
  resolveVisibleFireflyTabs,
  type FireflyTabKey,
  type RewardSourceFilter,
} from "./fireflyRules";

defineOptions({ name: "CredentialContributionView" });

const route = useRoute();
const user = useUserStore();
const login = useAccountLoginDialog();
const api = window.electronAPI;

const activeTab = ref<FireflyTabKey>("leaderboard");
function syncFireflyTabFromRoute() {
  const tab = route.query.tab;
  if (tab === "leaderboard") {
    activeTab.value = tabVisibility.value.showLeaderboard ? "leaderboard" : "mine";
  } else if (tab === "mine" || tab === "rewards") {
    activeTab.value = tab;
  }
}
watch(() => route.query.tab, syncFireflyTabFromRoute, { immediate: true });
onActivated(syncFireflyTabFromRoute);
const refreshing = ref(false);
const globalError = ref("");
const headerActions = computed<SegmentedActionItem[]>(() => user.isLogin ? [
  { key: "rules", label: "活动规则", icon: BookOpen },
  { key: "refresh", label: "刷新", icon: RefreshCw, loading: refreshing.value, spinIcon: true },
  { key: "participate", label: "参与萤火贡献", icon: Sparkles, primary: true },
] : [{ key: "login", label: "登录后参与", icon: LogIn, primary: true }]);
function handleHeaderAction(key: string) {
  switch (key) {
    case "rules": showRulesModal.value = true; break;
    case "refresh": void refreshAll(); break;
    case "participate": openParticipate(); break;
    case "login": login.openAccountLogin(); break;
  }
}


const capabilities = ref<ContributionCapabilities>();

const leaderboard = ref<ContributionLeaderboard | null>(null);
const leaderboardLoading = ref(false);
const leaderboardUnavailable = ref(false);
const leaderboardError = ref("");

const mineSummary = ref<ContributionMineSummary | null>(null);
const mineOwnerId = ref("");
const accounts = ref<ContributionAccountItem[]>([]);
const submissions = ref<ContributionSubmissionItem[]>([]);
const mineOffset = ref(0);
const mineHasMore = ref(false);
const mineLoading = ref(false);
const mineError = ref("");

const rewards = ref<ContributionReward[]>([]);
const rewardSourceFilter = ref<RewardSourceFilter>("");
const rewardOffset = ref(0);
const rewardsHasMore = ref(false);
const rewardsLoading = ref(false);
const rewardsError = ref("");

const showAuthModal = ref(false);
const authInitialSource = ref<ContributionSource | undefined>(undefined);
const authUpdateCredentialId = ref<string | undefined>(undefined);
const showRulesModal = ref(false);

let accountEpoch = 0;
let leaderboardReqGen = 0;
let mineReqGen = 0;
let rewardReqGen = 0;

const tabVisibility = computed(() =>
  resolveVisibleFireflyTabs(leaderboard.value, leaderboardUnavailable.value),
);

const visibleTabs = computed<{ key: FireflyTabKey; label: string; icon: Component }[]>(() => {
  const tabs: { key: FireflyTabKey; label: string; icon: Component }[] = [];
  if (tabVisibility.value.showLeaderboard) {
    tabs.push({ key: "leaderboard", label: "贡献榜", icon: Award });
  }
  tabs.push(
    { key: "mine", label: "我的投稿", icon: ListChecks },
    { key: "rewards", label: "奖励明细", icon: Gift },
  );
  return tabs;
});

watch(
  () => tabVisibility.value.showLeaderboard,
  (showLeaderboard) => {
    if (!showLeaderboard && activeTab.value === "leaderboard") {
      activeTab.value = "mine";
    }
  },
);

const effectiveGrowth = computed(
  () => mineSummary.value?.contributorGrowth ?? user.userInfo.contributorGrowth ?? null,
);

const isContributorActive = computed(
  () => mineSummary.value?.isContributor ?? user.userInfo.isContributor === true,
);

function isCurrentEpoch(epoch: number, ownerId: string): boolean {
  return epoch === accountEpoch && user.isLogin && user.userInfo.id === ownerId;
}

async function loadCapabilities() {
  if (!user.isLogin) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  try {
    const caps = await api.contributionCapabilities();
    if (!isCurrentEpoch(epoch, ownerId)) return;
    capabilities.value = caps;
    if (caps.leaderboardEnabled === false && !leaderboard.value) {
      leaderboard.value = {
        list: [],
        limit: caps.leaderboardLimit ?? 10,
        updatedAt: Date.now(),
        enabled: false,
        revision: caps.revision ?? 0,
        rankGap: null,
      };
    }
  } catch (err) {
    if (isCurrentEpoch(epoch, ownerId)) {
      globalError.value = getUserErrorMessage(err);
    }
  }
}

async function loadLeaderboard() {
  if (!user.isLogin) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  const reqGen = ++leaderboardReqGen;
  leaderboardLoading.value = true;
  leaderboardError.value = "";
  try {
    const data = await api.contributionLeaderboard();
    if (!isCurrentEpoch(epoch, ownerId) || reqGen !== leaderboardReqGen) return;
    if (data === null) {
      leaderboard.value = null;
      leaderboardUnavailable.value = true;
    } else {
      leaderboard.value = data;
      leaderboardUnavailable.value = false;
    }
  } catch (err) {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === leaderboardReqGen) {
      leaderboardError.value = getUserErrorMessage(err);
    }
  } finally {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === leaderboardReqGen) {
      leaderboardLoading.value = false;
    }
  }
}

async function loadMine(offset: number, reset: boolean) {
  if (!user.isLogin) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  const reqGen = ++mineReqGen;
  mineLoading.value = true;
  mineError.value = "";
  try {
    const page = await api.listMyCookieContributions(offset);
    if (!isCurrentEpoch(epoch, ownerId) || reqGen !== mineReqGen) return;
    mineOwnerId.value = page.userId;
    mineSummary.value = page.summary ?? mineSummary.value;
    if (reset) {
      accounts.value = [...page.list];
      submissions.value = [...page.submissions];
    } else {
      const accountMap = new Map(accounts.value.map((a) => [a.id, a]));
      for (const item of page.list) accountMap.set(item.id, item);
      accounts.value = Array.from(accountMap.values());

      const subMap = new Map(submissions.value.map((s) => [s.submissionId, s]));
      for (const item of page.submissions) subMap.set(item.submissionId, item);
      submissions.value = Array.from(subMap.values());
    }
    mineOffset.value = offset + 100;
    mineHasMore.value = Boolean(
      page.hasMore || page.submissionsHasMore || page.submissions.length >= 100,
    );
  } catch (err) {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === mineReqGen) {
      mineError.value = getUserErrorMessage(err);
    }
  } finally {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === mineReqGen) {
      mineLoading.value = false;
    }
  }
}

async function loadRewards(offset: number, reset: boolean) {
  if (!user.isLogin) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  const reqGen = ++rewardReqGen;
  const filter = rewardSourceFilter.value;
  rewardsLoading.value = true;
  rewardsError.value = "";
  try {
    const page = await api.contributionRewards(offset, filter);
    if (!isCurrentEpoch(epoch, ownerId) || reqGen !== rewardReqGen) return;
    if (reset) {
      rewards.value = [...page.list];
    } else {
      const seen = new Set(rewards.value.map((r) => `${r.credential_id}:${r.day_key}`));
      const merged = [...rewards.value];
      for (const item of page.list) {
        const key = `${item.credential_id}:${item.day_key}`;
        if (!seen.has(key)) {
          seen.add(key);
          merged.push(item);
        }
      }
      rewards.value = merged;
    }
    rewardOffset.value = page.offset + Math.max(1, page.limit || 20);
    rewardsHasMore.value = Boolean(page.hasMore);
  } catch (err) {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === rewardReqGen) {
      rewardsError.value = getUserErrorMessage(err);
    }
  } finally {
    if (isCurrentEpoch(epoch, ownerId) && reqGen === rewardReqGen) {
      rewardsLoading.value = false;
    }
  }
}

async function refreshUserSnapshot(epoch: number, ownerId: string) {
  try {
    const session = await api.refreshAccountSession();
    if (isCurrentEpoch(epoch, ownerId)) {
      user.applySession(session);
    }
  } catch {
    // 保留当前本地账号快照，不阻断页面加载
  }
}

async function refreshAll() {
  if (!user.isLogin || refreshing.value) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  refreshing.value = true;
  globalError.value = "";
  try {
    await Promise.all([
      refreshUserSnapshot(epoch, ownerId),
      loadCapabilities(),
      loadLeaderboard(),
      loadMine(0, true),
      loadRewards(0, true),
    ]);
  } finally {
    if (isCurrentEpoch(epoch, ownerId)) {
      refreshing.value = false;
    }
  }
}

function openParticipate(source?: ContributionSource, updateCredentialId?: string) {
  if (!user.isLogin) {
    login.openAccountLogin();
    return;
  }
  authInitialSource.value = source;
  authUpdateCredentialId.value = updateCredentialId;
  showAuthModal.value = true;
}

function handleUpdateAccount(source: ContributionSource, credentialId: string) {
  openParticipate(source, credentialId);
}

function handleSelectRewardSource(source: RewardSourceFilter) {
  if (rewardSourceFilter.value === source) return;
  rewardSourceFilter.value = source;
  rewards.value = [];
  rewardOffset.value = 0;
  rewardsHasMore.value = false;
  rewardsError.value = "";
  if (user.isLogin) {
    void loadRewards(0, true);
  }
}

function confirmWithdraw(id: string) {
  const ownerId = mineOwnerId.value || user.userInfo.id;
  const epoch = accountEpoch;
  if (!ownerId || !user.isLogin) return;
  appDialog.warning({
    title: "撤回投稿",
    content: "撤回后该账号将停止参与号池，已发放的下载次数奖励与历史成长值不会被追回。",
    positiveText: "确认撤回",
    negativeText: "取消",
    onPositiveClick: async () => {
      if (!isCurrentEpoch(epoch, ownerId)) return;
      try {
        await api.withdrawCookieContribution(id, ownerId);
        if (!isCurrentEpoch(epoch, ownerId)) return;
        const freshSession = await api.getAccountSession();
        if (isCurrentEpoch(epoch, ownerId)) {
          user.applySession(freshSession);
          await Promise.all([loadLeaderboard(), loadMine(0, true)]);
        }
      } catch (err) {
        if (isCurrentEpoch(epoch, ownerId)) {
          globalError.value = getUserErrorMessage(err);
        }
      }
    },
  });
}

function handleAuthCompleted() {
  if (!user.isLogin) return;
  const epoch = accountEpoch;
  const ownerId = user.userInfo.id;
  void Promise.all([
    refreshUserSnapshot(epoch, ownerId),
    loadLeaderboard(),
    loadMine(0, true),
    loadRewards(0, true),
  ]);
}

function resetStateForAccountChange() {
  ++accountEpoch;
  ++leaderboardReqGen;
  ++mineReqGen;
  ++rewardReqGen;
  refreshing.value = false;
  globalError.value = "";
  capabilities.value = undefined;
  leaderboard.value = null;
  leaderboardLoading.value = false;
  leaderboardUnavailable.value = false;
  leaderboardError.value = "";
  mineSummary.value = null;
  mineOwnerId.value = "";
  accounts.value = [];
  submissions.value = [];
  mineOffset.value = 0;
  mineHasMore.value = false;
  mineLoading.value = false;
  mineError.value = "";
  rewards.value = [];
  rewardSourceFilter.value = "";
  rewardOffset.value = 0;
  rewardsHasMore.value = false;
  rewardsLoading.value = false;
  rewardsError.value = "";
  showAuthModal.value = false;
  showRulesModal.value = false;
  activeTab.value = "leaderboard";
}

watch(
  [() => user.isLogin, () => user.userInfo.id] as const,
  (next, prev) => {
    if (prev && next[0] === prev[0] && next[1] === prev[1]) return;
    resetStateForAccountChange();
    if (user.isLogin) {
      void refreshAll();
    }
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  ++accountEpoch;
});
</script>

<style scoped lang="scss">
.firefly-page {
  box-sizing: border-box;
  width: min(980px, 100%);
  margin: 0 auto;
  padding: 24px 24px 36px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  color: var(--text-primary);
}

.firefly-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 14px;
}

.title-line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1 0 auto;
  h1 { margin: 0; font-size: 24px; font-weight: 700; color: var(--text-primary); }
}
.firefly-title-icon {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  color: var(--text-accent);
}
.header-actions { min-width: 0; max-width: 100%; overflow-x: auto; }
.firefly-tabs { width: fit-content; max-width: 100%; overflow-x: auto; }
.firefly-tab-label { display: inline-flex; align-items: center; gap: 6px; white-space: nowrap; }

.firefly-body {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
</style>
