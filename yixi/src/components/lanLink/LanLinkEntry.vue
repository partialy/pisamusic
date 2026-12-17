<template>
  <button
    type="button"
    class="lan-entry"
    :class="{ active: lanLink.isActive, overlay: variant === 'overlay' }"
    :title="entryTitle"
    @click="showPanel = true">
    <Radio :size="18" />
    <span v-if="lanLink.isHost && lanLink.snapshot.members.length > 0" class="lan-count">
      {{ lanLink.snapshot.members.length }}
    </span>
  </button>

  <AppModal
    v-model:show="showPanel"
    title="局域网联动"
    :icon="Radio"
    :width="lanLink.isHost ? 660 : 520">
    <LanLinkPanel />
  </AppModal>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { Radio } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useLanLinkStore } from "@/store";
import LanLinkPanel from "./LanLinkPanel.vue";

withDefaults(
  defineProps<{
    variant?: "default" | "overlay";
  }>(),
  { variant: "default" },
);

const lanLink = useLanLinkStore();
const showPanel = ref(false);

const entryTitle = computed(() => {
  if (lanLink.isHost) return `局域网主设备（${lanLink.snapshot.members.length} 台已连）`;
  if (lanLink.isClient) return "局域网同步播放中";
  return "局域网多设备联动";
});

onMounted(() => {
  void lanLink.init();
});
</script>

<style scoped>
.lan-entry {
  display: inline-flex;
  min-width: 34px;
  height: 34px;
  align-items: center;
  justify-content: center;
  gap: 5px;
  padding: 0 9px;
  border: 1px solid transparent;
  border-radius: 999px;
  color: var(--color-text-secondary);
  background: transparent;
  cursor: pointer;
  transition: 0.2s ease;
}

.lan-entry:hover,
.lan-entry.active {
  border-color: color-mix(in srgb, var(--color-primary) 30%, transparent);
  color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 10%, transparent);
}

.lan-entry.overlay {
  color: #ffffffb3;
  background: #ffffff10;
}

.lan-entry.overlay:hover,
.lan-entry.overlay.active {
  border-color: #ffffff40;
  color: #fff;
  background: #ffffff20;
}

.lan-count {
  font-size: 11.5px;
  font-weight: 700;
  line-height: 1;
}
</style>
