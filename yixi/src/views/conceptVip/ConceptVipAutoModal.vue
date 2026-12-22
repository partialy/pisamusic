<template>
  <AppModal
    :show="show"
    title="自动领取设置"
    :width="500"
    :close-disabled="saving"
    @update:show="onShowChange"
  >
    <div v-if="draft" class="auto-panel">
      <div class="group-card">
        <div class="switch-row">
          <div>
            <strong>每日自动领取</strong>
          </div>
          <n-switch v-model:value="draft.autoEnabled" :disabled="saving" />
        </div>

        <div v-if="draft.autoEnabled" class="schedule-detail">
          <AppSegmentedControl
            v-model="draft.mode"
            label="定时模式"
            block
            size="compact"
            :options="[
              { value: 'window', label: '窗口随机' },
              { value: 'fixed', label: '固定时刻' },
            ]"
          />

          <div class="time-row">
            <label class="time-field">
              <span>{{ draft.mode === "window" ? "开始时间" : "执行时刻" }}</span>
              <n-time-picker
                v-model:formatted-value="startTime"
                format="HH:mm"
                value-format="HH:mm"
                :actions="['confirm']"
                :disabled="saving"
              />
            </label>
            <label v-if="draft.mode === 'window'" class="time-field">
              <span>结束时间</span>
              <n-time-picker
                v-model:formatted-value="endTime"
                format="HH:mm"
                value-format="HH:mm"
                :actions="['confirm']"
                :disabled="saving"
              />
            </label>
          </div>

          <p v-if="nextPickText" class="next-pick-hint">{{ nextPickText }}</p>
        </div>
      </div>

      <div class="group-card">
        <div class="switch-row">
          <div>
            <strong>启动应用自动补领</strong>
            <p>今日未领时自动补领</p>
          </div>
          <n-switch v-model:value="draft.openToCheckin" :disabled="saving" />
        </div>

        <div class="switch-row">
          <div>
            <strong>每周日自动续票</strong>
            <p>防止账号凭据过期</p>
          </div>
          <n-switch v-model:value="draft.autoRefreshWeekly" :disabled="saving" />
        </div>

        <div class="switch-row">
          <div>
            <strong>领取结果通知</strong>
          </div>
          <n-switch v-model:value="draft.notify" :disabled="saving" />
        </div>
      </div>

      <div class="group-card">
        <strong class="block-title">生效账号（已选 {{ draft.accounts.length }}/{{ accounts.length }}）</strong>
        <n-empty v-if="!accounts.length" description="暂无本地账号" />
        <div v-else class="account-switches">
          <div
            v-for="acc in accounts"
            :key="acc.userid"
            class="switch-row"
            @click="!saving && toggleAccount(acc.userid, !draft.accounts.includes(acc.userid))"
          >
            <div>
              <strong>{{ acc.nickname || "KLAUTO 账号" }}</strong>
              <p>UID {{ acc.userid }}</p>
            </div>
            <n-switch
              :value="draft.accounts.includes(acc.userid)"
              :disabled="saving"
              @update:value="(v) => toggleAccount(acc.userid, v)"
              @click.stop
            />
          </div>
        </div>
      </div>

      <n-alert v-if="errText" type="warning" :bordered="false">{{ errText }}</n-alert>
    </div>

    <template #footer>
      <n-button secondary :disabled="saving" @click="emit('close')">取消</n-button>
      <n-button type="primary" :loading="saving" @click="save">保存</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NAlert, NButton, NEmpty, NSwitch, NTimePicker } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import electronAPI, { cloneForIpc } from "@/utils/electron";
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
const startTime = ref<string | null>("09:00");
const endTime = ref<string | null>("10:00");
const saving = ref(false);
const errText = ref("");

function fmtMin(minute: number): string {
  const h = Math.floor(minute / 60);
  const m = minute % 60;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

function parseMin(value: string | null): number | null {
  if (!value || !/^([01]\d|2[0-3]):[0-5]\d$/.test(value)) return null;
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
  if (!s || !s.autoEnabled || s.nextPickEpochMillis <= Date.now()) return "";
  const formatted = new Intl.DateTimeFormat("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  }).format(s.nextPickEpochMillis);
  return `下次预计 ${formatted}`;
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
    errText.value = "请选择有效的执行时间";
    return;
  }
  const resolvedEnd = d.mode === "window" ? (endMin as number) : Math.min(startMin + 60, 1439);
  if (d.autoEnabled && d.mode === "window" && resolvedEnd <= startMin) {
    errText.value = "结束时间必须晚于开始时间";
    return;
  }
  if ((d.autoEnabled || d.openToCheckin || d.autoRefreshWeekly) && d.accounts.length === 0) {
    errText.value = "请至少选择一个生效账号";
    return;
  }

  saving.value = true;
  errText.value = "";
  try {
    const saved = await electronAPI.conceptVipAutoSettingsSave(cloneForIpc({
      ...d,
      startMinute: startMin,
      endMinute: resolvedEnd,
    }));
    window.$notification?.success({ title: "KLAUTO", content: "设置已保存" });
    emit("saved", saved);
    emit("close");
  } catch (e) {
    errText.value = e instanceof Error ? e.message : "设置保存失败";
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
.group-card {
  background: var(--surface-panel);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.schedule-detail {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 4px;
}
.block-title {
  font-size: 13px;
}
.switch-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  cursor: pointer;
}
.switch-row p {
  margin: 2px 0 0;
  font-size: 12px;
  color: var(--text-secondary);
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
.next-pick-hint {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.account-switches {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
</style>
