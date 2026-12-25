<template>
  <section class="kl-panel" data-setting-id="kl-accounts">
    <div class="kl-head">
      <div class="kl-title-wrap">
        <span class="kl-mark">KL</span>
        <strong class="kl-title">多账号凭据</strong>
        <n-tag size="small" round :bordered="false">
          {{ accounts.length ? `已保存 ${accounts.length} 个` : "未登录" }}
        </n-tag>
      </div>
      <div class="kl-head-actions">
        <n-button secondary round size="small" @click="openLogin()">
          <template #icon>
            <n-icon :component="Plus" :size="14" />
          </template>
          添加账号
        </n-button>
        <n-button secondary round size="small" @click="importShow = true">
          <template #icon>
            <n-icon :component="Download" :size="14" />
          </template>
          从 KLAUTO 导入
        </n-button>
      </div>
    </div>

    <div v-if="accounts.length" class="kl-sub-grid">
      <div v-for="account in accounts" :key="account.userid" class="kl-item">
        <div class="kl-item-left">
          <div class="kl-mini-avatar">{{ avatarInitial(account.nickname) }}</div>
          <div class="kl-item-info">
            <div class="kl-item-name">
              <span class="kl-nickname" :title="account.nickname || 'KL 账号'">
                {{ account.nickname || "KL 账号" }}
              </span>
              <n-tag
                size="tiny"
                round
                :bordered="false"
                :type="account.expired ? 'warning' : 'success'"
              >
                {{ account.expired ? "已过期" : "有效" }}
              </n-tag>
              <n-tag
                v-if="!account.hasDeviceBinding"
                size="tiny"
                round
                :bordered="false"
                type="default"
              >
                待绑设备
              </n-tag>
            </div>
            <div class="kl-item-uid">UID {{ account.userid }}</div>
          </div>
        </div>
        <div class="kl-item-actions">
          <n-tooltip trigger="hover">
            <template #trigger>
              <n-button
                secondary
                circle
                size="small"
                aria-label="重新登录"
                @click="openLogin(account.userid)"
              >
                <template #icon>
                  <n-icon :component="RefreshCw" :size="14" />
                </template>
              </n-button>
            </template>
            <span>重新登录</span>
          </n-tooltip>
          <n-button
            secondary
            circle
            size="small"
            type="error"
            title="退出账号"
            aria-label="退出账号"
            @click="askRemove(account.userid)"
          >
            <template #icon>
              <n-icon :component="LogOut" :size="14" />
            </template>
          </n-button>
        </div>
      </div>
    </div>

    <div v-else class="kl-empty">
      <span>暂未保存 KL 个人账号，可用于 KL 评论与个人直连。</span>
    </div>

    <p v-if="error" class="kl-error" role="alert">{{ error }}</p>
  </section>
  <ConceptVipLoginModal
    :show="loginShow"
    :target="target"
    scope="personal"
    @close="loginShow = false"
    @completed="loginCompleted"
  />
  <KlImportModal
    :show="importShow"
    scope="personal"
    @close="importShow = false"
    @imported="refresh"
  />
  <AppConfirmDialog
    v-model:show="removeConfirmVisible"
    title="退出账号"
    content="仅删除三方账号副本，不影响 KLAUTO。"
    confirm-text="确认退出"
    cancel-text="取消"
    confirm-type="error"
    @confirm="handleConfirmRemove"
  />
</template>

<script setup lang="ts">
import { onActivated, onMounted, ref } from "vue";
import { NButton, NIcon, NTag, NTooltip } from "naive-ui";
import { Download, LogOut, Plus, RefreshCw } from "lucide-vue-next";
import electronAPI from "@/utils/electron";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import ConceptVipLoginModal from "@/views/conceptVip/ConceptVipLoginModal.vue";
import KlImportModal from "@/views/conceptVip/KlImportModal.vue";
import type { ConceptVipAccountView } from "@/types/conceptVip";

defineOptions({ name: "KlPersonalAccounts" });

const emit = defineEmits<{
  (event: "expired-change", count: number): void;
}>();

const accounts = ref<ConceptVipAccountView[]>([]);
const loginShow = ref(false);
const importShow = ref(false);
const target = ref<string>();
const error = ref("");
const removeConfirmVisible = ref(false);
const pendingRemoveUid = ref("");

function reportExpiredCount() {
  emit("expired-change", accounts.value.filter((a) => a.expired).length);
}

function avatarInitial(nickname?: string) {
  const trimmed = nickname?.trim();
  return trimmed ? trimmed.slice(0, 1) : "K";
}

async function refresh() {
  try {
    accounts.value = await electronAPI.conceptVipList("personal");
    error.value = "";
    reportExpiredCount();
  } catch {
    error.value = "无法读取 KL 账号";
  }
}

function openLogin(uid?: string) {
  target.value = uid;
  loginShow.value = true;
}

function loginCompleted() {
  loginShow.value = false;
  void refresh();
}

function askRemove(uid: string) {
  pendingRemoveUid.value = uid;
  removeConfirmVisible.value = true;
}

function handleConfirmRemove() {
  const uid = pendingRemoveUid.value;
  pendingRemoveUid.value = "";
  if (uid) void remove(uid);
}

async function remove(uid: string) {
  try {
    accounts.value = await electronAPI.conceptVipRemove(uid, "personal");
    error.value = "";
    reportExpiredCount();
  } catch {
    error.value = "退出失败";
  }
}

onMounted(refresh);
onActivated(refresh);
</script>

<style scoped lang="scss">
.kl-panel {
  grid-column: 1 / -1;
  min-width: 0;
  padding: 15px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.kl-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}

.kl-title-wrap {
  display: flex;
  align-items: center;
  gap: 9px;
}

.kl-mark {
  height: 24px;
  padding: 0 8px;
  border-radius: 7px;
  background: var(--color-source-kg-lite);
  color: #ffffff;
  font-size: 11.5px;
  font-weight: 800;
  display: inline-grid;
  place-items: center;
  line-height: 1;
}

.kl-title {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 700;
}

.kl-head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kl-sub-grid {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

@container (max-width: 580px) {
  .kl-sub-grid {
    grid-template-columns: 1fr;
  }
}

.kl-item {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}

.kl-item-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.kl-mini-avatar {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: color-mix(in srgb, var(--color-source-kg-lite) 16%, transparent);
  color: var(--color-source-kg-lite);
  font-size: 13px;
  font-weight: 700;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}

.kl-item-info {
  min-width: 0;
}

.kl-item-name {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.kl-nickname {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 140px;
}

.kl-item-uid {
  margin-top: 2px;
  color: var(--text-secondary);
  font-size: 11.5px;
}

.kl-item-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.kl-empty {
  margin-top: 12px;
  padding: 11px 13px;
  border-radius: 10px;
  border: 1px dashed var(--border-strong);
  font-size: 12px;
  color: var(--text-secondary);
}

.kl-error {
  margin: 10px 0 0;
  font-size: 12px;
  color: #e11d48;
}
</style>
