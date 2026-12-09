<template>
  <div v-if="sidebarMenuStore.hasListSections" class="sidebar-dynamic-sections">
    <template v-for="section in sidebarMenuStore.listSections" :key="section.id">
      <div v-if="!collapsed && section.title.trim()" class="section-title">
        {{ section.title.trim() }}
      </div>
      <div v-else class="section-divider" />

      <div class="section-items">
        <template v-for="item in section.items" :key="item.id">
          <n-tooltip v-if="collapsed" placement="right" trigger="hover">
            <template #trigger>
              <button
                type="button"
                class="dynamic-item is-collapsed"
                :class="{ 'is-active': isItemActive(item) }"
                :aria-label="item.name"
                @click="handleClick(item)"
              >
                <span class="collapsed-icon-wrap">
                  <SidebarDynamicIcon
                    :icon-type="item.iconType"
                    :icon-value="item.iconValue"
                    :icon-color="item.iconColor"
                    :size="20"
                    :fallback-text="item.name"
                  />
                  <span v-if="sidebarMenuStore.shouldShowRedDot(item)" class="red-dot is-corner" />
                </span>
              </button>
            </template>
            <span>{{ tooltipText(item) }}</span>
          </n-tooltip>

          <button
            v-else
            type="button"
            class="dynamic-item"
            :class="{ 'is-active': isItemActive(item) }"
            @click="handleClick(item)"
          >
            <SidebarDynamicIcon
              v-if="item.iconType !== 'none'"
              :icon-type="item.iconType"
              :icon-value="item.iconValue"
              :icon-color="item.iconColor"
              :size="18"
              class="item-icon"
            />
            <span class="item-label-group">
              <span class="item-title">{{ item.name }}</span>
              <span
                v-if="
                  item.badgeType === 'text' &&
                  item.subtitleText.trim() &&
                  !sidebarMenuStore.shouldShowRedDot(item)
                "
                class="item-subtitle"
              >
                {{ item.subtitleText.trim() }}
              </span>
            </span>
            <span v-if="sidebarMenuStore.shouldShowRedDot(item)" class="red-dot" />
          </button>
        </template>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { useRoute, useRouter } from "vue-router";
import { NTooltip } from "naive-ui";
import SidebarDynamicIcon from "./SidebarDynamicIcon.vue";
import { useSidebarMenuStore } from "@/store/sidebarMenu";
import { executeSidebarMenuItem } from "@/sidebar/sidebarMenuActions";
import type { PublicSidebarMenuItem } from "@/types/sidebarMenu";

defineOptions({ name: "SidebarDynamicSections" });

defineProps<{
  collapsed: boolean;
}>();

const route = useRoute();
const router = useRouter();
const sidebarMenuStore = useSidebarMenuStore();

function isItemActive(item: PublicSidebarMenuItem): boolean {
  return route.path === "/web" && route.query.menuKey === `dynamic:${item.id}`;
}

function tooltipText(item: PublicSidebarMenuItem): string {
  const sub =
    item.badgeType === "text" &&
    item.subtitleText.trim() &&
    !sidebarMenuStore.shouldShowRedDot(item)
      ? ` · ${item.subtitleText.trim()}`
      : "";
  return `${item.name}${sub}`;
}

function handleClick(item: PublicSidebarMenuItem) {
  executeSidebarMenuItem(item, router);
}
</script>

<style scoped lang="scss">
.sidebar-dynamic-sections {
  display: flex;
  flex-direction: column;
  padding-bottom: 12px;
}

.section-title {
  padding: 10px 18px 4px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.section-divider {
  height: 1px;
  margin: 8px 16px;
  background: var(--border-subtle);
}

.section-items {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.dynamic-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 42px;
  padding: 0 14px 0 18px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--text-primary);
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.18s ease, color 0.18s ease;

  &:hover {
    background: var(--surface-row-hover);
  }

  &.is-active {
    background: var(--surface-row-selected);
    color: var(--text-accent);
    font-weight: 500;

    .item-subtitle {
      color: var(--text-accent);
      opacity: 0.8;
    }
  }

  &.is-collapsed {
    justify-content: center;
    padding: 0;
  }
}

.item-icon {
  flex-shrink: 0;
}

.item-label-group {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  flex: 1 1 auto;
}

.item-title {
  flex: 0 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-subtitle {
  flex: 0 1 auto;
  min-width: 0;
  max-width: 84px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--text-secondary);
}

.collapsed-icon-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.red-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: #ef4444;
  flex-shrink: 0;

  &.is-corner {
    position: absolute;
    top: -2px;
    right: -4px;
    width: 7px;
    height: 7px;
  }
}
</style>
