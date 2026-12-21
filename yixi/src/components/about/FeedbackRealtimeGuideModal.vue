<template>
  <AppModal
    :show="show"
    title="反馈建议"
    :icon="MessageCircle"
    :width="440"
    :mask-closable="true"
    :close-on-esc="true"
    @update:show="handleVisibleChange"
  >
    <p class="guide-message">
      现已上线「联系作者」实时反馈功能，沟通更高效。表单反馈仅作为兜底方式保留，建议优先前往实时反馈。
    </p>
    <template #footer-options>
      <n-checkbox v-model:checked="dontShowAgain">不再提示</n-checkbox>
    </template>
    <template #footer>
      <n-button round @click="handleCancel">取消</n-button>
      <n-button round type="primary" @click="handleConfirm">立即前往</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { NButton, NCheckbox } from "naive-ui";
import { MessageCircle } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";

defineOptions({ name: "FeedbackRealtimeGuideModal" });

const props = defineProps<{
  show: boolean;
}>();

const emit = defineEmits<{
  (event: "confirm", dontShowAgain: boolean): void;
  (event: "cancel", dontShowAgain: boolean): void;
}>();

const dontShowAgain = ref(false);

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      dontShowAgain.value = false;
    }
  },
);

function handleVisibleChange(visible: boolean) {
  if (!visible) {
    emit("cancel", dontShowAgain.value);
  }
}

function handleCancel() {
  emit("cancel", dontShowAgain.value);
}

function handleConfirm() {
  emit("confirm", dontShowAgain.value);
}
</script>

<style scoped lang="scss">
.guide-message {
  margin: 0;
  color: var(--text-secondary);
  font-size: 14px;
  line-height: 1.7;
}
</style>
