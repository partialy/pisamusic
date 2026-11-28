<template>
  <div class="webview-error-overlay" role="alert">
    <div class="error-card">
      <div class="error-icon-wrap">
        <n-icon :component="WifiOff" :size="28" />
      </div>
      <h2 class="error-title">{{ title }}</h2>
      <p class="error-detail">{{ detail }}</p>
      <p v-if="retrying" class="error-retrying-hint">正在重新连接，请稍候…</p>
      <div class="error-actions">
        <n-button
          type="primary"
          round
          :loading="retrying"
          @click="emit('retry')">
          {{ retrying ? "重试中..." : "重新加载" }}
        </n-button>
        <n-button
          v-if="showBack"
          secondary
          round
          @click="emit('back')">
          返回
        </n-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { NButton, NIcon } from "naive-ui";
import { WifiOff } from "lucide-vue-next";

defineOptions({ name: "WebViewErrorOverlay" });

withDefaults(
  defineProps<{
    title: string;
    detail: string;
    retrying?: boolean;
    showBack?: boolean;
  }>(),
  {
    retrying: false,
    showBack: false,
  },
);

const emit = defineEmits<{
  (event: "retry"): void;
  (event: "back"): void;
}>();
</script>

<style scoped lang="scss">
.webview-error-overlay {
  position: absolute;
  inset: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: var(--surface-solid);
  color: var(--text-primary);
}

.error-card {
  width: min(380px, 100%);
  padding: 28px 24px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}

.error-icon-wrap {
  width: 52px;
  height: 52px;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 12%, transparent);
}

.error-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.error-detail {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-secondary);
}

.error-retrying-hint {
  margin: 0;
  font-size: 12px;
  color: var(--color-primary);
}

.error-actions {
  margin-top: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
}
</style>
