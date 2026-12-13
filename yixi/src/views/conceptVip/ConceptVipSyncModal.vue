<template>
  <AppModal
    :show="!!syncState"
    title="凭据同步"
    :width="460"
    :close-disabled="busy"
    :mask-closable="false"
    @update:show="(v) => { if (!v) close(); }"
  >
    <div v-if="syncState" class="sync-panel">
      <p>
        投稿登录方式：{{
          syncState.loginMode === "client_login"
            ? "客户端"
            : syncState.loginMode === "server_login"
              ? "Server"
              : "未知"
        }}
      </p>
      <p>刷新责任方：{{ syncState.refreshOwner === "client" ? "客户端（本机）" : "Server" }}</p>
      <p>自动同步：{{ syncState.autoSync ? "已启用" : "未启用" }}</p>
      <p>当前凭据版本：{{ syncState.revision }}</p>

      <n-alert v-if="syncState.refreshOwner === 'client'" type="warning" :bordered="false">
        撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。
      </n-alert>
      <n-alert v-else type="info" :bordered="false">
        {{
          syncState.enableTicket
            ? "当前由 Server 维护刷新任务。开启本机接管后将暂停 Server 刷新任务，由本机续票后自动同步。"
            : "当前由 Server 维护刷新任务。"
        }}
      </n-alert>

      <n-alert v-if="syncState.pendingConflict" type="warning" :bordered="false">
        上一笔同步已停止，请核对状态后重新授权投稿。
      </n-alert>
      <n-alert v-else-if="syncState.pendingSync" type="warning" :bordered="false">
        上一笔同步结果未确认，只允许重试原请求。
      </n-alert>

      <!-- 开启本机自动同步（接管刷新） -->
      <template v-if="syncState.enableTicket && !enableConsent">
        <n-button type="primary" secondary :loading="busy" @click="prepareEnable">
          开启本机自动同步（接管刷新）
        </n-button>
      </template>

      <div v-if="enableConsent" class="enable-consent-box">
        <p class="consent-tip">开启后将暂停 Server 刷新任务，由本机续票后自动同步至 Pisa Music Server。</p>
        <div class="consent-text">{{ enableConsent.consentText }}</div>
        <n-checkbox v-model:checked="enableAccepted" :disabled="busy">
          我已阅读并同意开启本机自动同步
        </n-checkbox>
      </div>

      <!-- 客户端接管下的续登 / 重试 / 撤销 -->
      <n-button
        v-if="syncState.autoSync && syncState.revokeTicket && !syncState.pendingSync"
        secondary
        :disabled="busy"
        @click="startRenewal"
      >
        续登并同步
      </n-button>
      <n-button
        v-if="syncState.autoSync && syncState.revokeTicket && syncState.pendingSync && !syncState.pendingConflict"
        secondary
        :loading="busy"
        @click="retryRenewal"
      >
        重试原同步请求
      </n-button>

      <n-checkbox v-if="syncState.revokeTicket" v-model:checked="revokeAccepted" :disabled="busy">
        确认停止客户端同步授权
      </n-checkbox>

      <n-alert v-if="errText" type="warning" :bordered="false">{{ errText }}</n-alert>
    </div>

    <template #footer>
      <n-button secondary :disabled="busy" @click="close">关闭</n-button>
      <n-button
        v-if="enableConsent"
        type="primary"
        :loading="busy"
        :disabled="!enableAccepted"
        @click="confirmEnable"
      >
        确认开启
      </n-button>
      <n-button
        v-if="syncState?.revokeTicket"
        type="warning"
        :loading="busy"
        :disabled="!revokeAccepted"
        @click="revokeSync"
      >
        撤销授权
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { NAlert, NButton, NCheckbox } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import type {
  ConceptContributionConsent,
  ConceptVipRenewalResult,
  ConceptVipSyncState,
} from "@/types/conceptVip";

const props = defineProps<{
  uid?: string;
  initial?: ConceptVipSyncState;
}>();

const emit = defineEmits<{
  close: [];
  startRenewal: [uid: string, ticket: string];
  notifyRenewal: [result: ConceptVipRenewalResult];
}>();

const syncState = ref<ConceptVipSyncState>();
const busy = ref(false);
const revokeAccepted = ref(false);
const enableConsent = ref<ConceptContributionConsent>();
const enableAccepted = ref(false);
const errText = ref("");

watch(
  () => props.initial,
  (val) => {
    syncState.value = val ? { ...val } : undefined;
    revokeAccepted.value = false;
    enableConsent.value = undefined;
    enableAccepted.value = false;
    errText.value = "";
  },
  { immediate: true },
);

async function close() {
  if (busy.value) return;
  const ticket = syncState.value?.revokeTicket ?? syncState.value?.enableTicket;
  syncState.value = undefined;
  enableConsent.value = undefined;
  if (ticket) {
    await electronAPI.conceptVipSyncCancel(ticket).catch(() => {});
  }
  emit("close");
}

async function prepareEnable() {
  const ticket = syncState.value?.enableTicket;
  if (!ticket || busy.value) return;
  busy.value = true;
  errText.value = "";
  try {
    enableConsent.value = await electronAPI.conceptVipSyncEnablePrepare(ticket);
    enableAccepted.value = false;
  } catch (e) {
    errText.value = e instanceof Error ? e.message : "无法获取授权说明";
  } finally {
    busy.value = false;
  }
}

async function confirmEnable() {
  const ticket = syncState.value?.enableTicket;
  if (!ticket || !enableAccepted.value || busy.value) return;
  busy.value = true;
  errText.value = "";
  try {
    syncState.value = await electronAPI.conceptVipSyncEnable(ticket, true);
    enableConsent.value = undefined;
    enableAccepted.value = false;
    window.$notification?.success({ title: "凭据同步", content: "已开启本机自动同步接管" });
    syncState.value = undefined;
    emit("close");
  } catch (e) {
    errText.value = e instanceof Error ? e.message : "开启失败，请重试";
  } finally {
    busy.value = false;
  }
}

function startRenewal() {
  const uid = props.uid;
  const ticket = syncState.value?.revokeTicket;
  if (!uid || !ticket || !syncState.value?.autoSync || syncState.value.pendingSync || busy.value) return;
  syncState.value = undefined;
  emit("startRenewal", uid, ticket);
}

async function retryRenewal() {
  const ticket = syncState.value?.revokeTicket;
  if (!ticket || busy.value) return;
  busy.value = true;
  errText.value = "";
  try {
    const result = await electronAPI.conceptVipSyncRetry(ticket);
    emit("notifyRenewal", result);
  } catch {
    errText.value = "同步结果未确认，请重新查询状态";
  } finally {
    busy.value = false;
    if (syncState.value) syncState.value = { ...syncState.value, revokeTicket: undefined };
  }
}

async function revokeSync() {
  const ticket = syncState.value?.revokeTicket;
  if (!ticket || !revokeAccepted.value || busy.value) return;
  busy.value = true;
  errText.value = "";
  try {
    syncState.value = await electronAPI.conceptVipSyncRevoke(ticket, true);
    revokeAccepted.value = false;
    window.$notification?.success({ title: "凭据同步", content: "已撤销客户端同步授权" });
  } catch {
    errText.value = "撤销未确认，请关闭后重新查询状态";
    revokeAccepted.value = false;
    await electronAPI.conceptVipSyncCancel(ticket).catch(() => {});
    if (syncState.value) syncState.value = { ...syncState.value, revokeTicket: undefined };
  } finally {
    busy.value = false;
  }
}
</script>

<style scoped>
.sync-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.sync-panel p {
  margin: 0;
  font-size: 13px;
  color: var(--text-primary);
}
.enable-consent-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--surface-panel);
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
  padding: 10px 12px;
}
.consent-tip {
  font-size: 12px;
  color: var(--text-secondary);
}
.consent-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  max-height: 180px;
  overflow: auto;
  font-size: 12px;
  color: var(--text-secondary);
}
</style>
