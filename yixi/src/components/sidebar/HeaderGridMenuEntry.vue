<template>
  <div v-if="sidebarMenuStore.hasGridItems" class="header-grid-entry-wrapper">
    <n-popover
      v-model:show="popoverOpen"
      trigger="click"
      placement="bottom-end"
      :show-arrow="true"
      :style="popoverStyle"
    >
      <template #trigger>
        <n-tooltip trigger="hover" placement="bottom" :disabled="popoverOpen">
          <template #trigger>
            <div class="grid-badge-wrapper">
              <n-button
                secondary
                circle
                class="grid-menu-btn refreshed-glass-btn"
                aria-label="快捷入口"
              >
                <template #icon>
                  <n-icon :component="LayoutGrid" class="icon" />
                </template>
              </n-button>
              <span v-if="sidebarMenuStore.gridRedDotCount > 0" class="count-badge">
                {{ sidebarMenuStore.gridRedDotCount > 99 ? "99+" : sidebarMenuStore.gridRedDotCount }}
              </span>
            </div>
          </template>
          <span>快捷入口</span>
        </n-tooltip>
      </template>

      <div
        class="grid-menu-panel"
        :class="{ 'grid-menu-panel--four-columns': sidebarMenuStore.gridColumns === 4 }"
        role="menu"
        aria-label="快捷入口"
      >
        <button
          v-for="item in sidebarMenuStore.gridItems"
          :key="item.id"
          type="button"
          role="menuitem"
          class="grid-menu-cell"
          @click="handleItemClick(item)"
        >
          <SidebarDynamicIcon
            :icon-type="item.iconType"
            :icon-value="item.iconValue"
            :icon-color="item.iconColor"
            :size="26"
            :fallback-text="item.name"
            class="cell-icon"
          />
          <span class="cell-label-row">
            <span v-if="sidebarMenuStore.shouldShowRedDot(item)" class="cell-red-dot" />
            <span class="cell-title">{{ item.name }}</span>
          </span>
        </button>
      </div>
    </n-popover>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useRouter } from "vue-router";
import { NButton, NIcon, NPopover, NTooltip } from "naive-ui";
import { LayoutGrid } from "lucide-vue-next";
import SidebarDynamicIcon from "./SidebarDynamicIcon.vue";
import { useSidebarMenuStore } from "@/store/sidebarMenu";
import { executeSidebarMenuItem } from "@/sidebar/sidebarMenuActions";
import type { PublicSidebarMenuItem } from "@/types/sidebarMenu";

defineOptions({ name: "HeaderGridMenuEntry" });

const router = useRouter();
const sidebarMenuStore = useSidebarMenuStore();
const popoverOpen = ref(false);

const popoverStyle = computed(() => ({
  width: sidebarMenuStore.gridColumns === 4 ? "320px" : "246px",
  padding: "12px",
  background: "var(--surface-solid)",
  border: "1px solid var(--border-subtle)",
  borderRadius: "var(--radius-control)",
  boxShadow: "var(--shadow-elevated)",
}));

function handleItemClick(item: PublicSidebarMenuItem) {
  popoverOpen.value = false;
  executeSidebarMenuItem(item, router);
}
</script>

<style scoped lang="scss">
.header-grid-entry-wrapper {
  display: inline-flex;
  align-items: center;
  margin-right: 16px;
  -webkit-app-region: no-drag;
}

.grid-badge-wrapper {
  position: relative;
  display: inline-flex;
  align-items: center;
}

.grid-menu-btn {
  position: relative;
  -webkit-app-region: no-drag;
  cursor: pointer;

  .icon {
    transition: color 0.2s ease-in-out;
  }

  &:hover {
    .icon {
      color: var(--color-primary);
    }
  }
}

.count-badge {
  position: absolute;
  top: -4px;
  right: -4px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 8px;
  background: #ef4444;
  color: #ffffff;
  font-size: 10px;
  line-height: 16px;
  text-align: center;
  font-weight: 600;
  pointer-events: none;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.25);
}

.grid-menu-panel {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.grid-menu-panel--four-columns {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}

.grid-menu-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 0;
  padding: 10px 4px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--text-primary);
  cursor: pointer;
  transition: background-color 0.16s ease, color 0.16s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-accent);
  }
}

.cell-icon {
  flex-shrink: 0;
}

.cell-label-row {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  max-width: 100%;
  min-width: 0;
}

.cell-red-dot {
  width: 6px;
  height: 6px;
  margin-right: 4px;
  border-radius: 999px;
  background: #ef4444;
  flex-shrink: 0;
}

.cell-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  line-height: 1.3;
}
</style>
