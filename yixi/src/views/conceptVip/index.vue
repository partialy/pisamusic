<template>
  <section class="concept-vip-page">
    <header class="page-heading">
      <div>
        <h1>概念会员</h1>
        <p>账号在当前设备加密独立保存，扫码登录、设备绑定与概念会员领取均直连官方接口。</p>
      </div>
      <n-space>
        <n-button
          :type="runState.running ? 'warning' : 'primary'"
          :disabled="busy || (!runState.running && !accounts.length)"
          @click="runState.running ? cancelCheckin() : startCheckin(accounts.map((a) => a.userid))"
        >
          {{ runState.running ? "取消当前领取" : "一键领取全部" }}
        </n-button>
        <n-button secondary :disabled="busy" @click="openAutoSettings">自动领取设置</n-button>
        <n-button secondary :disabled="busy" @click="openLogin()">添加账号</n-button>
      </n-space>
    </header>

    <div v-if="autoSummaryText" class="summary-strip">
      <span>{{ autoSummaryText }}</span>
    </div>

    <n-alert v-if="error" type="error" :bordered="false">{{ error }}</n-alert>
    <n-empty v-if="!accounts.length && !busy && !error" description="暂无概念版账号，请点击「添加账号」扫码登录" />

    <article v-for="account in accounts" :key="account.userid" class="account-card">
      <div class="account-heading">
        <div>
          <div class="account-title-row">
            <strong>{{ account.nickname || "概念版账号" }}</strong>
            <n-tag v-if="isAutoAccount(account.userid)" size="small" :bordered="false" type="info">
              自动领取
            </n-tag>
          </div>
          <p class="account-uid">UID：{{ account.userid }}</p>
        </div>
        <n-tag :bordered="false" :type="account.hasDeviceBinding ? 'success' : 'warning'">
          {{ account.hasDeviceBinding ? "设备已绑定" : "设备待绑定" }}
        </n-tag>
      </div>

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
        <n-button secondary :disabled="busy" @click="calendarAccount = account">领取日历</n-button>
        <n-button secondary :disabled="busy" @click="query(account.userid)">查询会员</n-button>
        <n-dropdown
          trigger="click"
          :options="moreOptions(account)"
          @select="(key) => handleMoreAction(String(key), account)"
        >
          <n-button secondary :disabled="busy">更多操作</n-button>
        </n-dropdown>
        <n-popconfirm @positive-click="remove(account.userid)">
          <template #trigger>
            <n-button secondary type="error" :disabled="busy || runState.running">删除账号</n-button>
          </template>
          仅删除本地账号及本机领取记录，不撤回已有萤火投稿。
        </n-popconfirm>
      </n-space>
    </article>

    <section class="log-card">
      <div class="log-header">
        <strong>今日执行日志</strong>
        <n-space :size="8">
          <n-button text size="small" @click="clearLogs">清空</n-button>
          <n-button text size="small" @click="logExpanded = !logExpanded">
            {{ logExpanded ? "收起" : "展开" }}
          </n-button>
        </n-space>
      </div>
      <div v-show="logExpanded" ref="logContainerRef" class="log-console">
        <p v-if="!logs.length" class="log-empty">
          暂无今日执行日志。点击「一键领取全部」或账号卡片「立即领取」即可实时查看执行过程。
        </p>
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

    <AppModal
      :show="!!consent"
      :title="consent?.updating ? '重新授权投稿' : '投稿萤火'"
      :width="460"
      @update:show="(v) => { if (!v) closeContribution(); }"
    >
      <div v-if="consent" class="contribution-panel">
        <p>账号 UID：{{ consent.userid }}</p>
        <p>确认后将向 Pisa Music Server 提交此账号的完整登录凭据及设备标识。请仅授权本人账号。</p>
        <p v-if="consent.updating">将更新原投稿，自动同步保持关闭；由服务端按审核结果处理。</p>
        <div class="consent-text">{{ consent.consentText }}</div>
        <n-checkbox v-model:checked="consentAccepted" :disabled="submitting">我已阅读并同意授权</n-checkbox>
        <n-alert v-if="contributionError" type="warning">{{ contributionError }}</n-alert>
      </div>
      <template #footer>
        <n-button secondary :disabled="submitting" @click="closeContribution">取消</n-button>
        <n-button type="primary" :loading="submitting" :disabled="!consentAccepted" @click="submitContribution">
          确认投稿
        </n-button>
      </template>
    </AppModal>

    <AppModal
      :show="!!syncState"
      title="凭据同步"
      :width="460"
      :close-disabled="revoking"
      :mask-closable="false"
      @update:show="(v) => { if (!v) closeSync(); }"
    >
      <div v-if="syncState" class="contribution-panel">
        <p>
          投稿登录方式：{{
            syncState.loginMode === "client_login"
              ? "客户端"
              : syncState.loginMode === "server_login"
                ? "Server"
                : "未知"
          }}
        </p>
        <p>刷新责任方：{{ syncState.refreshOwner === "client" ? "客户端" : "Server" }}</p>
        <p>自动同步：{{ syncState.autoSync ? "已启用" : "未启用" }}</p>
        <p>当前凭据版本：{{ syncState.revision }}</p>
        <n-alert v-if="syncState.refreshOwner === 'client'" type="warning">
          撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。
        </n-alert>
        <n-alert v-else type="info">当前由 Server 维护刷新任务。</n-alert>
        <n-alert v-if="syncState.pendingConflict" type="warning">
          上一笔同步已停止，请核对状态后重新授权投稿。
        </n-alert>
        <n-alert v-else-if="syncState.pendingSync" type="warning">
          上一笔同步结果未确认，只允许重试原请求。
        </n-alert>
        <n-button
          v-if="syncState.autoSync && syncState.revokeTicket && !syncState.pendingSync"
          secondary
          :disabled="revoking"
          @click="startRenewal"
        >
          扫码续登并同步
        </n-button>
        <n-button
          v-if="syncState.autoSync && syncState.revokeTicket && syncState.pendingSync && !syncState.pendingConflict"
          secondary
          :loading="revoking"
          @click="retryRenewal"
        >
          重试原同步请求
        </n-button>
        <n-checkbox v-if="syncState.revokeTicket" v-model:checked="revokeAccepted" :disabled="revoking">
          确认停止客户端同步授权
        </n-checkbox>
        <n-alert v-if="syncError" type="warning">{{ syncError }}</n-alert>
      </div>
      <template #footer>
        <n-button secondary :disabled="revoking" @click="closeSync">关闭</n-button>
        <n-button
          v-if="syncState?.revokeTicket"
          type="warning"
          :loading="revoking"
          :disabled="!revokeAccepted"
          @click="revokeSync"
        >
          撤销授权
        </n-button>
      </template>
    </AppModal>

    <AppModal
      :show="showQr"
      title="扫码登录"
      :width="400"
      @update:show="(v) => { if (!v) closeLogin(); }"
    >
      <div class="qr-panel">
        <n-spin v-if="!session && !loginError" />
        <div v-if="session?.qrUrl" class="qr-quiet">
          <QrcodeVue :value="session.qrUrl" :size="220" :margin="3" />
        </div>
        <p v-if="session">{{ statusText[session.state] }}</p>
        <n-alert v-if="loginError" type="warning" :bordered="false">{{ loginError }}</n-alert>
        <p v-if="renewalMode && (loginError || session?.state === 'expired')">
          请关闭后重新进入凭据同步，重新确认当前授权。
        </p>
        <n-button v-else-if="loginError || session?.state === 'expired'" secondary @click="openLogin(target)">
          重新获取二维码
        </n-button>
      </div>
      <template #footer>
        <n-button secondary @click="closeLogin">关闭</n-button>
      </template>
    </AppModal>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import { NAlert, NButton, NCheckbox, NDropdown, NEmpty, NPopconfirm, NSpace, NSpin, NTag } from "naive-ui";
import QrcodeVue from "qrcode.vue";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import type {
  ConceptContributionConsent,
  ConceptVipAccountView,
  ConceptVipAutoSettings,
  ConceptVipDailyRecord,
  ConceptVipLogEvent,
  ConceptVipQrView,
  ConceptVipRunState,
  ConceptVipSyncState,
  ConceptVipVipView,
} from "@/types/conceptVip";
import ConceptVipAutoModal from "./ConceptVipAutoModal.vue";
import ConceptVipCalendarModal from "./ConceptVipCalendarModal.vue";

defineOptions({ name: "ConceptVipView" });

const accounts = ref<ConceptVipAccountView[]>([]);
const todayRecords = ref<Record<string, ConceptVipDailyRecord>>({});
const vip = ref<Record<string, ConceptVipVipView>>({});
const autoSettings = ref<ConceptVipAutoSettings>();
const autoModalShow = ref(false);
const calendarAccount = ref<ConceptVipAccountView>();

const runState = ref<ConceptVipRunState>({ running: false, source: "idle", startedAt: 0, lastDurationMs: 0 });
const logs = ref<ConceptVipLogEvent[]>([]);
const logExpanded = ref(true);
const logContainerRef = ref<HTMLElement | null>(null);

const busy = ref(false);
const error = ref("");
const showQr = ref(false);
const loginError = ref("");
const session = ref<ConceptVipQrView>();
const target = ref<string>();
const renewalMode = ref(false);

const consent = ref<ConceptContributionConsent>();
const consentAccepted = ref(false);
const submitting = ref(false);
const contributionError = ref("");

const syncState = ref<ConceptVipSyncState>();
const syncUid = ref<string>();
const revoking = ref(false);
const revokeAccepted = ref(false);
const syncError = ref("");

let generation = 0;
let timer: ReturnType<typeof setTimeout> | undefined;
let disposed = false;
const unsubscribers: (() => void)[] = [];

const statusText: Record<ConceptVipQrView["state"], string> = {
  waiting: "请使用酷狗扫码登录",
  confirming: "已扫码，请在手机上确认",
  expired: "二维码已过期",
  unknown: "登录状态暂无法确认",
  completed: "登录成功",
  cancelled: "已取消",
};

const autoSummaryText = computed(() => {
  const s = autoSettings.value;
  if (!s || (!s.autoEnabled && !s.openToCheckin)) return "";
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
  if (s.openToCheckin) parts.push("启动补领已开启");
  parts.push(`已选 ${s.accounts.length} 个账号`);
  return `自动领取 · ${parts.join(" · ")}`;
});

function isAutoAccount(uid: string): boolean {
  const s = autoSettings.value;
  return !!s && (s.autoEnabled || s.openToCheckin) && s.accounts.includes(uid);
}

function todayLine(uid: string): string {
  const rec = todayRecords.value[uid];
  if (!rec) return "今日领取：尚未执行";
  return rec.success ? `今日领取：已完成（${rec.summary}）` : `今日领取：未完全成功（${rec.summary}）`;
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
  if (!account.hasDeviceBinding) opts.push({ label: "补绑设备（V3）", key: "bind" });
  if (account.hasDeviceBinding) {
    opts.push({ label: "核验今日官方回执", key: "verify" });
    opts.push({ label: "投稿萤火计划", key: "contribute" });
    opts.push({ label: "重新授权投稿", key: "reauthorize" });
  }
  opts.push({ label: "查看投稿状态", key: "contributeStatus" });
  opts.push({ label: "凭据同步状态", key: "syncState" });
  opts.push({ label: "重新扫码登录", key: "relogin" });
  return opts;
}

function handleMoreAction(key: string, account: ConceptVipAccountView) {
  switch (key) {
    case "bind":
      void bindDevice(account.userid);
      break;
    case "verify":
      void verifyReceipt(account.userid);
      break;
    case "contribute":
      void prepareContribution(account.userid, false);
      break;
    case "reauthorize":
      void prepareContribution(account.userid, true);
      break;
    case "contributeStatus":
      void queryContribution(account.userid);
      break;
    case "syncState":
      void querySync(account.userid);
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
    const [list, settings, records, state] = await Promise.all([
      electronAPI.conceptVipList(),
      electronAPI.conceptVipAutoSettingsGet(),
      electronAPI.conceptVipTodayRecords(),
      electronAPI.conceptVipRunState(),
    ]);
    if (disposed) return;
    accounts.value = list;
    autoSettings.value = settings;
    todayRecords.value = records;
    runState.value = state;
  } catch {
    error.value = "无法读取本地概念会员账号";
  } finally {
    busy.value = false;
  }
}

async function startCheckin(uids: string[]) {
  if (!uids.length || runState.value.running) return;
  logExpanded.value = true;
  error.value = "";
  try {
    const results = await electronAPI.conceptVipRunCheckin(uids);
    if (disposed) return;
    await refresh();
    const ok = results.filter((r) => r.success).length;
    if (results.length) {
      const msg =
        ok === results.length
          ? `领取完成：全部成功（${ok}/${results.length}）`
          : ok === 0
            ? `领取完成：全部失败（0/${results.length}），请查看日志`
            : `领取完成：成功 ${ok}/${results.length} 个账号`;
      if (ok === results.length) {
        window.$notification?.success({ title: "概念会员", content: msg });
      } else {
        window.$notification?.warning({ title: "概念会员", content: msg });
      }
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : "领取执行失败，请查看日志";
  }
}

async function cancelCheckin() {
  try {
    await electronAPI.conceptVipCancelCheckin();
    window.$notification?.info({ title: "概念会员", content: "已发送取消领取请求" });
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
      window.$notification?.success({ title: "概念会员", content: "设备绑定成功" });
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

async function queryContribution(uid: string) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const r = await electronAPI.conceptVipContributionStatus(uid);
    const content = !r
      ? "当前设备暂无关联投稿"
      : r.decision === "approved"
        ? r.enabled
          ? "投稿已通过"
          : "投稿已通过，当前未启用"
        : r.decision === "pending"
          ? "等待审核"
          : r.decision === "unknown"
            ? "投稿结果尚未确认"
            : r.decision === "expired"
              ? "凭据失效"
              : r.decision === "no_vip"
                ? "会员条件不满足"
                : "投稿未通过";
    window.$notification?.info({ title: "萤火计划", content });
  } catch (e) {
    error.value = e instanceof Error ? e.message : "投稿状态查询失败";
  } finally {
    busy.value = false;
  }
}

async function prepareContribution(uid: string, reauthorize = false) {
  if (busy.value || consent.value) return;
  busy.value = true;
  error.value = "";
  try {
    const next = await electronAPI.conceptVipContributionPrepare(uid, reauthorize);
    if (disposed) {
      await electronAPI.conceptVipContributionCancel(next.id);
      return;
    }
    consent.value = next;
    consentAccepted.value = false;
    contributionError.value = "";
  } catch (e) {
    error.value = e instanceof Error ? e.message : "暂时无法投稿";
  } finally {
    busy.value = false;
  }
}

async function closeContribution() {
  if (submitting.value) return;
  const old = consent.value;
  consent.value = undefined;
  consentAccepted.value = false;
  contributionError.value = "";
  if (old) {
    try {
      await electronAPI.conceptVipContributionCancel(old.id);
    } catch {}
  }
}

async function submitContribution() {
  const current = consent.value;
  if (!current || !consentAccepted.value || submitting.value) return;
  submitting.value = true;
  contributionError.value = "";
  try {
    const result = await electronAPI.conceptVipContributionSubmit(current.id, true);
    consent.value = undefined;
    consentAccepted.value = false;
    const text =
      result.decision === "approved"
        ? result.enabled
          ? "投稿已通过"
          : "投稿已通过，当前未启用"
        : result.decision === "pending"
          ? "投稿已提交，等待审核"
          : result.decision === "no_vip"
            ? "会员权益不满足投稿条件"
            : result.decision === "expired"
              ? "账号凭据已失效"
              : "投稿未通过";
    if (result.decision === "approved" || result.decision === "pending") {
      window.$notification?.success({ title: "萤火计划", content: text });
    } else {
      window.$notification?.warning({ title: "萤火计划", content: text });
    }
  } catch (e) {
    contributionError.value = e instanceof Error ? e.message : "投稿结果未确认，请勿重复创建申请";
  } finally {
    submitting.value = false;
  }
}

async function querySync(uid: string) {
  if (busy.value || syncState.value) return;
  busy.value = true;
  error.value = "";
  try {
    const state = await electronAPI.conceptVipSyncState(uid);
    if (disposed) {
      if (state?.revokeTicket) await electronAPI.conceptVipSyncCancel(state.revokeTicket);
      return;
    }
    if (!state) {
      window.$notification?.info({ title: "凭据同步", content: "当前设备暂无可关联的已审核投稿" });
      return;
    }
    syncUid.value = uid;
    syncState.value = state;
    revokeAccepted.value = false;
    syncError.value = "";
  } catch (e) {
    error.value = e instanceof Error ? e.message : "同步状态查询失败";
  } finally {
    busy.value = false;
  }
}

async function closeSync() {
  if (revoking.value) return;
  const ticket = syncState.value?.revokeTicket;
  syncState.value = undefined;
  syncUid.value = undefined;
  revokeAccepted.value = false;
  syncError.value = "";
  if (ticket) {
    try {
      await electronAPI.conceptVipSyncCancel(ticket);
    } catch {}
  }
}

async function startRenewal() {
  const uid = syncUid.value;
  const ticket = syncState.value?.revokeTicket;
  if (!uid || !ticket || !syncState.value?.autoSync || syncState.value.pendingSync || revoking.value) return;
  syncState.value = undefined;
  syncUid.value = undefined;
  await openLogin(uid, ticket);
}

async function retryRenewal() {
  const ticket = syncState.value?.revokeTicket;
  if (!ticket || revoking.value) return;
  revoking.value = true;
  syncError.value = "";
  try {
    const result = await electronAPI.conceptVipSyncRetry(ticket);
    notifyRenewal(result);
  } catch {
    syncError.value = "同步结果未确认，请重新查询状态";
  } finally {
    revoking.value = false;
    if (syncState.value) syncState.value = { ...syncState.value, revokeTicket: undefined };
  }
}

function notifyRenewal(result: string) {
  if (result === "synced") window.$notification?.success({ title: "凭据同步", content: "同步已确认" });
  else if (result === "unchanged") window.$notification?.info({ title: "凭据同步", content: "凭据未变更，无需同步" });
  else {
    window.$notification?.warning({
      title: "凭据同步",
      content: result === "conflict" ? "同步已停止，请核对授权或重新授权投稿" : "同步未确认，请查询凭据同步状态",
    });
  }
}

async function revokeSync() {
  const ticket = syncState.value?.revokeTicket;
  if (!ticket || !revokeAccepted.value || revoking.value) return;
  revoking.value = true;
  syncError.value = "";
  try {
    syncState.value = await electronAPI.conceptVipSyncRevoke(ticket, true);
    revokeAccepted.value = false;
    window.$notification?.success({ title: "凭据同步", content: "已撤销客户端同步授权" });
  } catch {
    syncError.value = "撤销未确认，请关闭后重新查询状态";
    revokeAccepted.value = false;
    await electronAPI.conceptVipSyncCancel(ticket).catch(() => {});
    if (syncState.value) syncState.value = { ...syncState.value, revokeTicket: undefined };
  } finally {
    revoking.value = false;
  }
}

function stopTimer() {
  if (timer !== undefined) clearTimeout(timer);
  timer = undefined;
}

async function closeLogin() {
  generation++;
  stopTimer();
  showQr.value = false;
  session.value = undefined;
  loginError.value = "";
  try {
    await electronAPI.conceptVipCancelQr();
  } catch {}
}

async function openLogin(uid?: string, ticket?: string) {
  await closeLogin();
  if (disposed) {
    if (ticket) await electronAPI.conceptVipSyncCancel(ticket).catch(() => {});
    return;
  }
  const attempt = ++generation;
  target.value = uid;
  renewalMode.value = !!ticket;
  showQr.value = true;
  try {
    const value = await electronAPI.conceptVipStartQr(uid, ticket);
    if (attempt !== generation) {
      await electronAPI.conceptVipCancelQr(value.id);
      return;
    }
    session.value = value;
    arm(attempt);
  } catch {
    if (ticket) await electronAPI.conceptVipSyncCancel(ticket).catch(() => {});
    if (attempt === generation) loginError.value = "获取二维码或校验同步授权失败，请重试";
  }
}

function arm(attempt: number) {
  stopTimer();
  if (!session.value || !showQr.value || attempt !== generation || session.value.state === "expired") return;
  timer = setTimeout(() => void poll(attempt), Math.max(500, session.value.nextPollAt - Date.now()));
}

async function poll(attempt: number) {
  const id = session.value?.id;
  if (!id || attempt !== generation) return;
  try {
    const value = await electronAPI.conceptVipPollQr(id);
    if (attempt !== generation) return;
    session.value = value;
    if (value.state === "completed") {
      await closeLogin();
      window.$notification?.success({
        title: "概念会员",
        content: value.hasDeviceBinding ? "账号登录成功" : "账号登录成功，设备尚未绑定",
      });
      if (value.syncResult) notifyRenewal(value.syncResult);
      await refresh();
      return;
    }
    if (value.state !== "expired") arm(attempt);
  } catch {
    if (attempt === generation) {
      stopTimer();
      loginError.value = "扫码状态查询失败，请重新获取二维码";
    }
  }
}

onMounted(async () => {
  await refresh();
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
      if (!state.running) void refreshTodayRecords();
    }),
  );
});

onBeforeUnmount(() => {
  disposed = true;
  for (const off of unsubscribers) off();
  void closeLogin();
  void closeContribution();
  void closeSync();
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
.qr-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  align-items: center;
  padding: 8px;
}
.qr-quiet {
  background: #fff;
  border-radius: 8px;
  padding: 12px;
  line-height: 0;
}
.contribution-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.consent-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 260px;
  overflow: auto;
  color: var(--text-secondary);
}
</style>
