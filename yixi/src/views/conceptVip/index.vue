<template>
  <section class="concept-vip-page">
    <header class="page-heading">
      <div>
        <h1>KLAUTO</h1>
      </div>
      <n-space>
        <n-button
          :type="runState.running ? 'warning' : 'primary'"
          :disabled="busy || (!runState.running && !accounts.length)"
          @click="runState.running ? cancelCheckin() : startCheckin(accounts.map((a) => a.userid))"
        >
          {{ runState.running ? "取消当前领取" : "一键领取全部" }}
        </n-button>
        <n-button secondary :disabled="busy" @click="openAutoSettings">自动设置</n-button>
        <n-button secondary :disabled="busy || runState.running" @click="importShow=true">从三方账号导入</n-button>
        <n-button secondary :disabled="busy" @click="openLogin()">添加账号</n-button>
      </n-space>
    </header>

    <div class="summary-strip" @click="openAutoSettings">
      <span>{{ autoSummaryText }}</span>
      <span class="summary-chevron">›</span>
    </div>

    <n-alert v-if="error" type="error" :bordered="false">{{ error }}</n-alert>
    <n-empty v-if="!accounts.length && !busy && !error" description="暂无账号，点击「添加账号」登录" />

    <article v-for="account in accounts" :key="account.userid" class="account-card">
      <div class="account-heading">
        <div class="account-title-row">
          <strong>{{ account.nickname || "KLAUTO 账号" }}</strong>
          <span class="account-uid">UID {{ account.userid }}</span>
        </div>
        <n-space :size="6">
          <n-tag v-if="isAutoAccount(account.userid)" size="small" :bordered="false" type="info">
            自动
          </n-tag>
          <n-tag v-if="!account.hasDeviceBinding" size="small" :bordered="false" type="warning">
            待绑设备
          </n-tag>
          <n-tag v-if="refreshStates[account.userid]?.needsRelogin" size="small" :bordered="false" type="error">
            已失效
          </n-tag>
        </n-space>
      </div>

      <p v-if="refreshStates[account.userid]?.needsRelogin" class="health-line is-error">
        凭据已失效，请重新登录
      </p>

      <p class="today-line" :class="todayClass(account.userid)">
        {{ todayLine(account.userid) }}
      </p>

      <div v-if="vip[account.userid]?.state === 'known'" class="vip-box">
        <p v-for="entry in knownEntries(account.userid)" :key="entry.productType">
          {{ entry.productType }} · {{ entry.active ? "有效" : "未生效" }} ·
          {{ entry.endAt ? formatTime(entry.endAt) : "暂无到期时间" }}
        </p>
        <p v-if="!knownEntries(account.userid).length">未查询到会员权益</p>
      </div>
      <p v-else-if="vip[account.userid]?.state === 'unknown'" class="vip-unknown">会员状态暂无法确认</p>

      <n-space>
        <n-button
          type="primary"
          :disabled="busy || runState.running"
          @click="startCheckin([account.userid])"
        >
          立即领取
        </n-button>
        <n-button secondary :disabled="busy" @click="calendarAccount = account">日历</n-button>
        <n-button secondary :disabled="busy" @click="query(account.userid)">查会员</n-button>
        <n-dropdown
          trigger="click"
          :options="moreOptions(account)"
          @select="(key) => handleMoreAction(String(key), account)"
        >
          <n-button secondary :disabled="busy">更多</n-button>
        </n-dropdown>
        <n-button secondary type="error" :disabled="busy || runState.running" @click="pendingRemoveUid=account.userid; removeConfirmVisible=true">删除</n-button>
      </n-space>
    </article>

    <section class="log-card">
      <div class="log-header">
        <strong>执行日志{{ logs.length ? `（${logs.length}）` : "" }}</strong>
        <n-space :size="8">
          <n-button text size="small" @click="clearLogs">清空</n-button>
          <n-button text size="small" @click="logExpanded = !logExpanded">
            {{ logExpanded ? "收起" : "展开" }}
          </n-button>
        </n-space>
      </div>
      <div v-show="logExpanded" ref="logContainerRef" class="log-console">
        <p v-if="!logs.length" class="log-empty">暂无今日日志</p>
        <div
          v-for="(ev, idx) in logs"
          :key="idx"
          class="log-line"
          :class="'lvl-' + ev.level.toLowerCase()"
        >
          [{{ ev.timeText }}] {{ ev.message }}
        </div>
      </div>
    </section>

    <ConceptVipAutoModal
      :show="autoModalShow"
      :accounts="accounts"
      :initial="autoSettings"
      @close="autoModalShow = false"
      @saved="onAutoSaved"
    />

    <ConceptVipCalendarModal
      :account="calendarAccount"
      @close="calendarAccount = undefined"
      @synced="refreshTodayRecords"
    />

    <KlImportModal :show="importShow" scope="auto" @close="importShow=false" @imported="refresh" />
    <ConceptVipLoginModal
      :show="showLoginModal"
      :target="target"
      @close="closeLogin"
      @completed="onLoginCompleted"
    />
  </section>
  <AppConfirmDialog
    v-model:show="removeConfirmVisible"
    title="删除账号"
    content="仅删除本地账号及本机领取记录。"
    confirm-text="确认"
    confirm-type="error"
    @confirm="confirmRemove"
  />
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import KlImportModal from "./KlImportModal.vue";
const importShow=ref(false);
import { NAlert, NButton, NDropdown, NEmpty, NSpace, NTag } from "naive-ui";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useRuntimeConfigStore, useUserStore } from "@/store";
import { PERMISSION_DENIED_MESSAGE } from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
import type {
  ConceptVipAccountView,
  ConceptVipAutoSettings,
  ConceptVipDailyRecord,
  ConceptVipLogEvent,
  ConceptVipRefreshState,
  ConceptVipRunState,
  ConceptVipVipView,
} from "@/types/conceptVip";
import ConceptVipAutoModal from "./ConceptVipAutoModal.vue";
import ConceptVipCalendarModal from "./ConceptVipCalendarModal.vue";
import ConceptVipLoginModal from "./ConceptVipLoginModal.vue";

defineOptions({ name: "ConceptVipView" });

const router = useRouter();
const userStore = useUserStore();
const runtimeConfig = useRuntimeConfigStore();
const { openAccountLogin } = useAccountLoginDialog();

const accounts = ref<ConceptVipAccountView[]>([]);
const todayRecords = ref<Record<string, ConceptVipDailyRecord>>({});
const refreshStates = ref<Record<string, ConceptVipRefreshState>>({});
const vip = ref<Record<string, ConceptVipVipView>>({});
const autoSettings = ref<ConceptVipAutoSettings>();
const autoModalShow = ref(false);
const calendarAccount = ref<ConceptVipAccountView>();

const runState = ref<ConceptVipRunState>({ running: false, source: "idle", startedAt: 0, lastDurationMs: 0 });
const logs = ref<ConceptVipLogEvent[]>([]);
const logExpanded = ref(false);
const logContainerRef = ref<HTMLElement | null>(null);

const busy = ref(false);
const error = ref("");
const showLoginModal = ref(false);
const target = ref<string>();
const removeConfirmVisible = ref(false);
const pendingRemoveUid = ref("");

function confirmRemove() {
  const uid = pendingRemoveUid.value;
  pendingRemoveUid.value = "";
  if (uid) void remove(uid);
}

let disposed = false;
const unsubscribers: (() => void)[] = [];

const autoSummaryText = computed(() => {
  const s = autoSettings.value;
  if (!s || (!s.autoEnabled && !s.openToCheckin)) return "自动领取未开启 · 点击设置";
  const parts: string[] = [];
  if (s.autoEnabled) {
    if (s.nextPickEpochMillis > Date.now()) {
      const t = new Intl.DateTimeFormat("zh-CN", { month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit" }).format(
        s.nextPickEpochMillis,
      );
      parts.push(`下次 ${t}`);
    } else {
      parts.push("每日定时已开启");
    }
  }
  if (s.openToCheckin) parts.push("启动补领");
  parts.push(`${s.accounts.length} 账号`);
  return `自动领取 · ${parts.join(" · ")}`;
});

function isAutoAccount(uid: string): boolean {
  const s = autoSettings.value;
  return !!s && (s.autoEnabled || s.openToCheckin) && s.accounts.includes(uid);
}

function todayLine(uid: string): string {
  const rec = todayRecords.value[uid];
  if (!rec) return "今日未领";
  return rec.success ? `今日已领（${rec.summary}）` : `今日未完全成功（${rec.summary}）`;
}

function todayClass(uid: string): string {
  const rec = todayRecords.value[uid];
  if (!rec) return "";
  return rec.success ? "is-ok" : "is-warn";
}

function knownEntries(uid: string) {
  const v = vip.value[uid];
  return v?.state === "known" ? v.entries : [];
}

function formatTime(at: number) {
  return (
    new Intl.DateTimeFormat("zh-CN", { timeZone: "Asia/Shanghai", dateStyle: "medium", timeStyle: "short" }).format(at) +
    "（北京时间）"
  );
}

function moreOptions(account: ConceptVipAccountView) {
  const opts: { label: string; key: string }[] = [];
  if (!account.hasDeviceBinding) opts.push({ label: "补绑设备", key: "bind" });
  opts.push({ label: "刷新 Token", key: "refreshToken" });
  if (account.hasDeviceBinding) {
    opts.push({ label: "核验今日回执", key: "verify" });
  }
  opts.push({ label: "重新登录", key: "relogin" });
  return opts;
}

function handleMoreAction(key: string, account: ConceptVipAccountView) {
  switch (key) {
    case "bind":
      void bindDevice(account.userid);
      break;
    case "refreshToken":
      void refreshTokenManual(account.userid);
      break;
    case "verify":
      void verifyReceipt(account.userid);
      break;
    case "relogin":
      void openLogin(account.userid);
      break;
  }
}

function scrollLogToBottom() {
  void nextTick(() => {
    const el = logContainerRef.value;
    if (el) el.scrollTop = el.scrollHeight;
  });
}

async function refreshTodayRecords() {
  try {
    todayRecords.value = await electronAPI.conceptVipTodayRecords();
  } catch {}
}

async function refresh() {
  busy.value = true;
  error.value = "";
  try {
    const [list, settings, records, state, rStates] = await Promise.all([
      electronAPI.conceptVipList(),
      electronAPI.conceptVipAutoSettingsGet(),
      electronAPI.conceptVipTodayRecords(),
      electronAPI.conceptVipRunState(),
      electronAPI.conceptVipRefreshStates(),
    ]);
    if (disposed) return;
    accounts.value = list;
    autoSettings.value = settings;
    todayRecords.value = records;
    runState.value = state;
    refreshStates.value = rStates;
  } catch {
    error.value = "无法读取本地账号";
  } finally {
    busy.value = false;
  }
}

async function startCheckin(uids: string[]) {
  if (!uids.length || runState.value.running) return;
  logExpanded.value = true;
  error.value = "";
  try {
    await electronAPI.conceptVipRunCheckin(uids);
    if (disposed) return;
    await refresh();
  } catch (e) {
    error.value = e instanceof Error ? e.message : "领取执行失败，请查看日志";
  }
}

async function cancelCheckin() {
  try {
    await electronAPI.conceptVipCancelCheckin();
    window.$notification?.info({ title: "KLAUTO", content: "已发送取消领取请求" });
  } catch {}
}

async function clearLogs() {
  try {
    await electronAPI.conceptVipLogsClear();
    logs.value = [];
  } catch {}
}

async function openAutoSettings() {
  try {
    autoSettings.value = await electronAPI.conceptVipAutoSettingsGet();
    autoModalShow.value = true;
  } catch {
    error.value = "无法读取自动领取设置";
  }
}

function onAutoSaved(saved: ConceptVipAutoSettings) {
  autoSettings.value = saved;
  void refresh();
}

async function query(uid: string) {
  busy.value = true;
  error.value = "";
  try {
    vip.value[uid] = await electronAPI.conceptVipQuery(uid);
  } catch {
    error.value = "会员状态查询失败，请重试";
  } finally {
    busy.value = false;
  }
}

async function remove(uid: string) {
  busy.value = true;
  try {
    accounts.value = await electronAPI.conceptVipRemove(uid);
    delete vip.value[uid];
    delete todayRecords.value[uid];
    autoSettings.value = await electronAPI.conceptVipAutoSettingsGet();
  } catch {
    error.value = "删除账号失败，请重试";
  } finally {
    busy.value = false;
  }
}

async function bindDevice(uid: string) {
  busy.value = true;
  error.value = "";
  try {
    const result = await electronAPI.conceptVipBindDevice(uid);
    if (result === "bound" || result === "already_bound") {
      await refresh();
      window.$notification?.success({ title: "KLAUTO", content: "设备绑定成功" });
    } else {
      error.value = result === "busy" ? "设备注册正在进行或处于冷却期，请稍后重试" : "设备注册未确认，请检查网络后重试";
    }
  } catch {
    error.value = "设备注册失败，请稍后重试";
  } finally {
    busy.value = false;
  }
}

async function verifyReceipt(uid: string) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const r = await electronAPI.conceptVipVerifyReceipt(uid);
    if (disposed) return;
    const message =
      r.state === "claimed"
        ? "上游记录显示今日已领取，已保存本地确认"
        : r.state === "unclaimed"
          ? "上游记录显示今日未领取"
          : r.state === "conflict"
            ? "本地记录与上游不一致，请稍后核对"
            : "今日领取状态尚未确认，请稍后核对";
    window.$notification?.info({ title: "领取回执核验", content: `${r.day} · ${message}` });
  } catch {
    error.value = "领取回执核验失败，请稍后重试";
  } finally {
    busy.value = false;
  }
}

async function refreshTokenManual(uid: string) {
  if (runState.value.running || busy.value) return;
  logExpanded.value = true;
  error.value = "";
  try {
    const res = await electronAPI.conceptVipRefreshToken(uid);
    if (disposed) return;
    await refresh();
    if (res.status === "refreshed") {
      window.$notification?.success({ title: "KLAUTO", content: "Token 续票成功" });
    } else if (res.status === "unchanged") {
      window.$notification?.info({ title: "KLAUTO", content: "Token 仍有效（无需更新）" });
    } else {
      window.$notification?.warning({ title: "KLAUTO", content: res.reason });
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : "Token 续票失败";
  }
}

async function closeLogin() {
  showLoginModal.value = false;
  target.value = undefined;
}

async function openLogin(uid?: string) {
  await closeLogin();
  if (disposed) return;
  target.value = uid;
  showLoginModal.value = true;
}

async function onLoginCompleted(payload: { hasDeviceBinding: boolean }) {
  showLoginModal.value = false;
  target.value = undefined;
  window.$notification?.success({
    title: "KLAUTO",
    content: payload.hasDeviceBinding ? "账号登录成功" : "账号登录成功，设备尚未绑定",
  });
  await refresh();
}

onMounted(async () => {
  if (!userStore.isLogin) {
    window.$message?.warning?.("请先登录后使用");
    openAccountLogin();
    void router.replace("/");
    return;
  }
  const latestBootstrap = await electronAPI.refreshUserPermissions?.().catch(() => null);
  if (latestBootstrap) {
    runtimeConfig.applyBootstrap(latestBootstrap);
  }
  if (!runtimeConfig.hasModule("kl_auto")) {
    window.$message?.warning?.(PERMISSION_DENIED_MESSAGE);
    void router.replace("/");
    return;
  }
  await refresh();
  if (runState.value.running) {
    logExpanded.value = true;
  }
  try {
    logs.value = await electronAPI.conceptVipLogsToday();
    scrollLogToBottom();
  } catch {}
  unsubscribers.push(
    electronAPI.onConceptVipLogEvent((event) => {
      logs.value.push(event);
      if (logs.value.length > 400) logs.value.splice(0, logs.value.length - 400);
      scrollLogToBottom();
    }),
    electronAPI.onConceptVipLogsCleared(() => {
      logs.value = [];
    }),
    electronAPI.onConceptVipRunState((state) => {
      runState.value = state;
      if (state.running) {
        logExpanded.value = true;
      } else {
        void refreshTodayRecords();
      }
    }),
  );
});

onBeforeUnmount(() => {
  disposed = true;
  for (const off of unsubscribers) off();
  void closeLogin();
});
</script>

<style scoped>
.concept-vip-page {
  padding: 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  max-width: 960px;
  margin: 0 auto;
  color: var(--text-primary);
}
.page-heading,
.account-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.page-heading h1 {
  font-size: 23px;
  margin: 0 0 6px;
}
.page-heading p,
.account-uid,
.vip-box p,
.vip-unknown {
  margin: 4px 0;
  color: var(--text-secondary);
  font-size: 13px;
}
.summary-strip {
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
  padding: 10px 16px;
  font-size: 13px;
  color: var(--text-secondary);
  display: flex;
  justify-content: space-between;
  align-items: center;
  cursor: pointer;
}
.summary-chevron {
  font-size: 16px;
  line-height: 1;
}
.account-card,
.log-card {
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  border-radius: 20px;
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.account-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.health-line {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.health-line.is-error {
  color: #ef4444;
}
.today-line {
  margin: 0;
  font-size: 13px;
  color: var(--text-secondary);
}
.today-line.is-ok {
  color: #10b981;
}
.today-line.is-warn {
  color: #d97706;
}
.log-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.log-console {
  background: var(--surface-panel);
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
  padding: 12px;
  max-height: 260px;
  overflow: auto;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.6;
}
.log-empty {
  margin: 0;
  color: var(--text-secondary);
}
.log-line {
  white-space: pre-wrap;
  word-break: break-word;
}
.lvl-info { color: var(--text-secondary); }
.lvl-account { color: #8b5cf6; font-weight: 600; }
.lvl-step { color: var(--text-primary); }
.lvl-success { color: #10b981; }
.lvl-datetime { color: var(--text-accent); }
.lvl-warn { color: #d97706; }
.lvl-error { color: #ef4444; }
</style>
