<template>
  <AppModal
    :show="show"
    title="自动领取设置"
    :width="520"
    :close-disabled="saving"
    @update:show="onShowChange"
  >
    <div v-if="draft" class="auto-panel">
      <n-alert type="info" :bordered="false">
        在主进程直连官方接口自动执行每日概念会员领取（听歌、广告、一天 VIP 与升级）。默认关闭，完全退出应用后不执行，休眠唤醒后自动检查补领。
      </n-alert>

      <div class="switch-row">
        <div>
          <strong>每日定时自动领取</strong>
          <p>按时间窗口内每日随机抽取的时刻自动执行，每日仅领取一次</p>
        </div>
        <n-switch v-model:value="draft.autoEnabled" :disabled="saving" />
      </div>

      <div class="mode-row">
        <n-radio-group v-model:value="draft.mode" :disabled="!draft.autoEnabled || saving">
          <n-radio-button value="window">时间窗口随机</n-radio-button>
          <n-radio-button value="fixed">固定时刻</n-radio-button>
        </n-radio-group>
      </div>

      <div class="time-row">
        <label class="time-field">
          <span>{{ draft.mode === "window" ? "开始时间" : "执行时刻" }}</span>
          <input
            v-model="startTime"
            class="time-input"
            type="time"
            :disabled="!draft.autoEnabled || saving"
          />
        </label>
        <label v-if="draft.mode === 'window'" class="time-field">
          <span>结束时间</span>
          <input
            v-model="endTime"
            class="time-input"
            type="time"
            :disabled="!draft.autoEnabled || saving"
          />
        </label>
      </div>

      <p class="next-pick-hint">{{ nextPickText }}</p>

      <div class="switch-row">
        <div>
          <strong>启动应用时自动补领</strong>
          <p>启动应用后若检测到勾选账号今日尚未成功领取，自动补领（离线补偿 1 小时）</p>
        </div>
        <n-switch v-model:value="draft.openToCheckin" :disabled="saving" />
      </div>

      <div class="switch-row">
        <div>
          <strong>领取完成发送系统通知</strong>
          <p>展示成功/失败汇总与定时跳过提醒，不含账号凭据</p>
        </div>
        <n-switch v-model:value="draft.notify" :disabled="saving" />
      </div>

      <div class="switch-row">
        <div>
          <strong>每周日自动刷新 Token（保活防掉登）</strong>
          <p>北京时间每周日自动续票（超 6 天未刷自动补偿）；已投稿且由 Server 维护的账号自动避让</p>
        </div>
        <n-switch v-model:value="draft.autoRefreshWeekly" :disabled="saving" />
      </div>

      <div class="accounts-block">
        <strong>参与自动领取的账号（最多 20 个）</strong>
        <n-empty v-if="!accounts.length" description="暂无本地账号，请先扫码添加" />
        <div v-else class="account-checks">
          <n-checkbox
            v-for="acc in accounts"
            :key="acc.userid"
            :checked="draft.accounts.includes(acc.userid)"
            :disabled="saving"
            @update:checked="(v) => toggleAccount(acc.userid, v)"
          >
            {{ acc.nickname || "概念版账号" }}（UID {{ acc.userid }}）
          </n-checkbox>
        </div>
      </div>

      <n-alert v-if="errText" type="warning" :bordered="false">{{ errText }}</n-alert>
    </div>

    <template #footer>
      <n-button secondary :disabled="saving" @click="emit('close')">取消</n-button>
      <n-button type="primary" :loading="saving" @click="save">保存设置</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NAlert, NButton, NCheckbox, NEmpty, NRadioButton, NRadioGroup, NSwitch } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import type { ConceptVipAccountView, ConceptVipAutoSettings } from "@/types/conceptVip";

const props = defineProps<{
  show: boolean;
  accounts: ConceptVipAccountView[];
  initial?: ConceptVipAutoSettings;
}>();

const emit = defineEmits<{
  close: [];
  saved: [settings: ConceptVipAutoSettings];
}>();

const draft = ref<ConceptVipAutoSettings>();
const startTime = ref("09:00");
const endTime = ref("10:00");
const saving = ref(false);
const errText = ref("");

function fmtMin(minute: number): string {
  const h = Math.floor(minute / 60);
  const m = minute % 60;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

function parseMin(value: string): number | null {
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(value)) return null;
  const [h, m] = value.split(":").map(Number);
  return h * 60 + m;
}

watch(
  () => [props.show, props.initial] as const,
  ([visible, init]) => {
    if (!visible || !init) return;
    const validIds = new Set(props.accounts.map((a) => a.userid));
    draft.value = {
      ...init,
      accounts: init.accounts.filter((u) => validIds.has(u)),
    };
    startTime.value = fmtMin(init.startMinute);
    endTime.value = fmtMin(init.endMinute);
    errText.value = "";
  },
  { immediate: true },
);

const nextPickText = computed(() => {
  const s = draft.value;
  if (!s || !s.autoEnabled || s.nextPickEpochMillis <= Date.now()) {
    return "开启后将在窗口内随机抽定每日执行时刻并持久化保存（重启应用按原时刻恢复）。";
  }
  const formatted = new Intl.DateTimeFormat("zh-CN", {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(s.nextPickEpochMillis);
  return `下次预计执行：${formatted}（设备本地时间）`;
});

function toggleAccount(uid: string, checked: boolean) {
  const s = draft.value;
  if (!s) return;
  if (checked) {
    if (s.accounts.length >= 20 && !s.accounts.includes(uid)) {
      errText.value = "最多选择 20 个账号";
      return;
    }
    s.accounts = [...new Set([...s.accounts, uid])];
  } else {
    s.accounts = s.accounts.filter((u) => u !== uid);
  }
}

function onShowChange(visible: boolean) {
  if (!visible && !saving.value) emit("close");
}

async function save() {
  const d = draft.value;
  if (!d || saving.value) return;
  const startMin = parseMin(startTime.value);
  const endMin = parseMin(endTime.value);
  if (startMin === null || (d.mode === "window" && endMin === null)) {
    errText.value = "请输入有效的执行时间";
    return;
  }
  const resolvedEnd = d.mode === "window" ? (endMin as number) : Math.min(startMin + 60, 1439);
  if (d.autoEnabled && d.mode === "window" && resolvedEnd <= startMin) {
    errText.value = "时间窗口结束时间必须晚于开始时间";
    return;
  }
  if ((d.autoEnabled || d.openToCheckin || d.autoRefreshWeekly) && d.accounts.length === 0) {
    errText.value = "请至少选择一个参与自动领取的账号";
    return;
  }

  saving.value = true;
  errText.value = "";
  try {
    const saved = await electronAPI.conceptVipAutoSettingsSave({
      ...d,
      startMinute: startMin,
      endMinute: resolvedEnd,
    });
    window.$notification?.success({ title: "概念会员", content: "自动领取设置已保存" });
    emit("saved", saved);
    emit("close");
  } catch (e) {
    errText.value = e instanceof Error ? e.message : "自动领取设置保存失败";
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
.auto-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: 60vh;
  overflow: auto;
}
.switch-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.switch-row p {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.mode-row {
  display: flex;
  align-items: center;
}
.time-row {
  display: flex;
  gap: 12px;
}
.time-field {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  color: var(--text-secondary);
}
.time-input {
  background: var(--surface-input);
  color: var(--text-primary);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  padding: 7px 10px;
  font-size: 13px;
}
.next-pick-hint {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.accounts-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.account-checks {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
</style>
