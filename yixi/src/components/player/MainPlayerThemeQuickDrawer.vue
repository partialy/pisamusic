<template>
  <Transition name="mp-drawer-fade">
    <aside
      v-if="show"
      class="mp-theme-quick-drawer"
      @pointerdown.stop
      @click.stop
    >
      <div class="drawer-head">
        <div>
          <div class="drawer-title">主播放器外观主题</div>
          <div class="drawer-sub">独立于业务界面 · 默认 120 FPS</div>
        </div>
        <button type="button" class="drawer-close-btn" title="关闭" @click="emit('update:show', false)">
          <X :size="16" />
        </button>
      </div>
      <div class="drawer-body">
        <MainPlayerThemeSettingsPanel compact />
      </div>
    </aside>
  </Transition>
</template>

<script setup lang="ts">
import { X } from "lucide-vue-next";
import MainPlayerThemeSettingsPanel from "@/components/theme/MainPlayerThemeSettingsPanel.vue";

defineProps<{ show: boolean }>();
const emit = defineEmits<{ "update:show": [value: boolean] }>();
</script>

<style lang="scss" scoped>
.mp-theme-quick-drawer {
  position: fixed;
  top: 64px;
  left: 24px;
  bottom: 120px;
  width: 356px;
  max-width: calc(100vw - 48px);
  z-index: 120;
  border-radius: 20px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  background: rgba(12, 19, 34, 0.78);
  border: 1px solid rgba(255, 255, 255, 0.18);
  backdrop-filter: blur(28px) saturate(165%);
  -webkit-backdrop-filter: blur(28px) saturate(165%);
  box-shadow:
    0 24px 64px rgba(0, 0, 0, 0.56),
    inset 0 1px 1px rgba(255, 255, 255, 0.24);
  color: rgba(255, 255, 255, 0.94);
}

.drawer-head {
  padding: 14px 16px 10px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-shrink: 0;
}

.drawer-title {
  font-size: 14px;
  font-weight: 700;
}

.drawer-sub {
  font-size: 11px;
  color: rgba(196, 214, 238, 0.72);
  margin-top: 2px;
}

.drawer-close-btn {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.08);
  color: rgba(255, 255, 255, 0.88);
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: background-color 0.18s ease, transform 0.14s ease;

  &:hover {
    background: rgba(255, 255, 255, 0.18);
  }

  &:active {
    transform: scale(0.92);
  }
}

.drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 12px 16px 20px;

  &::-webkit-scrollbar {
    width: 5px;
  }

  &::-webkit-scrollbar-thumb {
    background: rgba(255, 255, 255, 0.2);
    border-radius: 99px;
  }
}

.mp-drawer-fade-enter-active,
.mp-drawer-fade-leave-active {
  transition: opacity 0.24s ease, transform 0.26s cubic-bezier(0.22, 1, 0.36, 1);
}

.mp-drawer-fade-enter-from,
.mp-drawer-fade-leave-to {
  opacity: 0;
  transform: translateX(-18px);
}
</style>
