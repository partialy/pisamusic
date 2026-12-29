<template>
  <n-modal
    :show="settingsVisible"
    transform-origin="center"
    :internal-appear="true"
    :auto-focus="false"
    :trap-focus="false"
    :mask-closable="true"
    :close-on-esc="true"
    @update:show="handleUpdateShow"
  >
    <section
      class="settings-modal-shell"
      role="dialog"
      aria-modal="true"
      aria-label="设置"
    >
      <div class="settings-modal-surface">
      <aside class="modal-nav" aria-label="设置分类">
        <div class="modal-nav-head">
          <div class="modal-brand">
            <n-icon :component="Settings" :size="18" class="modal-brand-icon" />
            <span>设置</span>
          </div>
          <n-input
            v-model:value="search"
            size="small"
            placeholder="搜索设置项…"
            clearable
            aria-label="搜索设置"
          >
            <template #prefix>
              <n-icon :component="Search" :size="14" />
            </template>
          </n-input>
        </div>

        <div class="modal-nav-scroll">
          <div v-if="search.trim()" class="search-results">
            <button
              v-for="item in results"
              :key="item.id"
              type="button"
              class="search-result-btn"
              @click="locate(item)"
            >
              <span class="search-result-title">{{ item.title }}</span>
              <small class="search-result-meta">
                {{ groupTitle(item.group) }}{{ item.appearanceTab === "player" ? " · 主播放器主题" : item.appearanceTab === "window" ? " · 窗口主题" : item.scene === "desktop" ? " · 桌面歌词" : item.scene === "playerbar" ? " · 底栏歌词" : "" }}
              </small>
            </button>
            <p v-if="!results.length" class="search-empty">未找到匹配的设置项</p>
          </div>

          <nav v-else>
            <template v-for="section in SETTING_NAV_SECTIONS" :key="section.label">
              <div class="nav-group-label">{{ section.label }}</div>
              <button
                v-for="item in section.items"
                :key="item.id"
                type="button"
                class="nav-btn"
                :class="{ active: activeGroup === item.id }"
                :aria-current="activeGroup === item.id ? 'page' : undefined"
                @click="selectGroup(item.id)"
              >
                <n-icon :component="GROUP_ICONS[item.id]" :size="16" class="nav-icon" />
                <span class="nav-label">{{ item.title }}</span>
                <span
                  v-if="item.id === 'account' && expiredAccountCount > 0"
                  class="nav-badge"
                  :title="`${expiredAccountCount} 个三方账号已过期`"
                >
                  {{ expiredAccountCount }}
                </span>
              </button>
            </template>
          </nav>
        </div>
      </aside>

      <main class="modal-content-wrap">
        <header class="modal-content-head">
          <div class="modal-content-title-wrap">
            <h2 class="modal-content-title">{{ activeMeta.title }}</h2>
            <span class="modal-content-sub">{{ activeMeta.subtitle }}</span>
          </div>
          <button
            type="button"
            class="modal-close-btn"
            title="关闭 (Esc)"
            aria-label="关闭设置"
            @click="closeSettingsDialog"
          >
            <n-icon :component="X" :size="18" />
          </button>
        </header>

        <div ref="scrollRef" class="modal-scroll">
          <div v-if="activeGroup === 'account'" class="settings-stack">
            <div data-setting-id="account-sync">
              <SyncSetting />
            </div>
            <div data-setting-id="third-party">
              <AllAccount @expired-change="expiredAccountCount = $event" />
            </div>
          </div>

          <BasicSetting
            v-else-if="activeGroup === 'appearance'"
            section="appearance"
            :appearance-tab="appearanceTab"
            @update:appearance-tab="appearanceTab = $event"
          />

          <div v-else-if="activeGroup === 'playback'" class="settings-stack">
            <PlaybackSettings />
            <BasicSetting section="playback" />
            <SettingSection
              data-setting-id="dsp"
              title="DSP V2 音效"
              description="打开软件 DSP 均衡器、声场与混响面板。"
            >
              <template #actions>
                <n-button type="primary" size="small" round @click="equalizer.openModal">
                  <template #icon>
                    <n-icon :component="Sliders" :size="14" />
                  </template>
                  打开音效面板
                </n-button>
              </template>
            </SettingSection>
          </div>

          <div v-else-if="activeGroup === 'lyric'" class="settings-stack">
            <AppSegmentedControl v-model="scene" label="歌词场景" :options="scenes" />
            <MainPlayerSettings v-if="scene === 'player'" />
            <DesktopLyricSettings v-else-if="scene === 'desktop'" />
            <PlayerBarLyricSettings v-else />
          </div>

          <LocalSetting v-else-if="activeGroup === 'download'" section="download" />

          <div v-else-if="activeGroup === 'shortcut'" data-setting-id="shortcut-bind">
            <ShortcutSetting />
          </div>

          <div v-else-if="activeGroup === 'storage'" class="settings-stack">
            <div data-setting-id="storage-summary">
              <StorageSettings />
            </div>
            <LocalSetting section="storage" />
            <div data-setting-id="backup" class="settings-stack">
              <DataManagementSettings />
            </div>
          </div>

          <div v-else-if="activeGroup === 'lab'" class="settings-stack">
            <AdvanceSetting />
          </div>

          <div v-else class="settings-stack">
            <div data-setting-id="about">
              <AboutSetting />
            </div>
            <div data-setting-id="announcements">
              <AnnouncementSetting />
            </div>
          </div>
        </div>
      </main>
      </div>
    </section>
  </n-modal>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch, type Component } from "vue";
import { NButton, NIcon, NInput, NModal } from "naive-ui";
import {
  Database,
  Disc3,
  Download,
  FlaskConical,
  Info,
  Keyboard,
  Music2,
  Palette,
  Search,
  Settings,
  Sliders,
  UserRound,
  X,
} from "lucide-vue-next";
import {
  AboutSetting,
  AdvanceSetting,
  AnnouncementSetting,
  BasicSetting,
  LocalSetting,
  ShortcutSetting,
  SyncSetting,
} from "@/components/setting";
import SettingSection from "@/components/setting/SettingSection.vue";
import AllAccount from "@/components/setting/account/AllAccount.vue";
import MainPlayerSettings from "@/components/setting/lyric/MainPlayerSettings.vue";
import DesktopLyricSettings from "@/components/setting/lyric/DesktopLyricSettings.vue";
import PlayerBarLyricSettings from "@/components/setting/lyric/PlayerBarLyricSettings.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import PlaybackSettings from "@/components/setting/PlaybackSettings.vue";
import DataManagementSettings from "@/components/setting/DataManagementSettings.vue";
import StorageSettings from "@/components/setting/StorageSettings.vue";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useEqualizerStore } from "@/store";
import { useThemeStore } from "@/store/theme";
import {
  SETTING_GROUPS,
  SETTING_NAV_SECTIONS,
  SETTING_REGISTRY,
  searchSettings,
  type AppearanceTab,
  type LyricScene,
  type SettingEntry,
  type SettingGroup,
} from "@/settings/registry";

defineOptions({ name: "SettingsModal" });

const GROUP_ICONS: Record<SettingGroup, Component> = {
  account: UserRound,
  appearance: Palette,
  playback: Disc3,
  lyric: Music2,
  download: Download,
  shortcut: Keyboard,
  storage: Database,
  lab: FlaskConical,
  about: Info,
};

const theme = useThemeStore();
const equalizer = useEqualizerStore();
const {
  settingsVisible,
  activeGroup,
  generation: dialogGeneration,
  closeSettingsDialog,
  consumePendingNavigation,
} = useSettingsDialog();

const search = ref("");
const scrollRef = ref<HTMLElement | null>(null);
const scene = ref<LyricScene>("player");
const appearanceTab = ref<AppearanceTab>("window");
const expiredAccountCount = ref(0);

const scenes: { value: LyricScene; label: string }[] = [
  { value: "player", label: "主播放器" },
  { value: "desktop", label: "桌面歌词" },
  { value: "playerbar", label: "底栏歌词" },
];

const results = computed(() => searchSettings(search.value, theme.backgroundMode));
const groupTitle = (group: SettingGroup) => SETTING_GROUPS.find((item) => item.id === group)?.title ?? "";
const activeMeta = computed(
  () => SETTING_GROUPS.find((item) => item.id === activeGroup.value) ?? SETTING_GROUPS[0],
);

let revealGen = 0;
let highlightTimer: ReturnType<typeof setTimeout> | undefined;
let highlightedEl: HTMLElement | null = null;

function clearHighlight() {
  if (highlightTimer) clearTimeout(highlightTimer);
  highlightTimer = undefined;
  highlightedEl?.classList.remove("setting-search-pulse");
  highlightedEl = null;
}

async function reveal(anchor: string) {
  const id = ++revealGen;
  clearHighlight();
  await nextTick();
  await nextTick();
  if (id !== revealGen || !settingsVisible.value) return;
  const target = scrollRef.value?.querySelector<HTMLElement>(`[data-setting-id="${anchor}"]`);
  if (!target) return;
  highlightedEl = target.closest<HTMLElement>(".setting-item, .lyric-setting-row") ?? target;
  highlightedEl.scrollIntoView({ block: "center", behavior: "auto" });
  highlightedEl.classList.add("setting-search-pulse");
  highlightTimer = setTimeout(clearHighlight, 1800);
}

function selectGroup(group: SettingGroup) {
  activeGroup.value = group;
  search.value = "";
  ++revealGen;
  clearHighlight();
  void nextTick(() => {
    if (scrollRef.value) scrollRef.value.scrollTop = 0;
  });
}

function locate(item: SettingEntry) {
  activeGroup.value = item.group;
  if (item.scene) scene.value = item.scene;
  if (item.appearanceTab) appearanceTab.value = item.appearanceTab;
  search.value = "";
  void reveal(item.anchor);
}

function handleUpdateShow(show: boolean) {
  if (!show) {
    clearHighlight();
    search.value = "";
    closeSettingsDialog();
  }
}

watch(
  () => [settingsVisible.value, dialogGeneration.value] as const,
  ([visible]) => {
    if (!visible) {
      clearHighlight();
      return;
    }
    search.value = "";
    const pending = consumePendingNavigation();
    if (pending.scene) {
      scene.value = pending.scene;
    }
    if (pending.appearanceTab) {
      appearanceTab.value = pending.appearanceTab;
    }
    if (pending.anchor) {
      const entry = SETTING_REGISTRY.find(
        (item) => item.anchor === pending.anchor && item.group === activeGroup.value,
      );
      if (entry?.scene) scene.value = entry.scene;
      if (entry?.appearanceTab) appearanceTab.value = entry.appearanceTab;
      void reveal(pending.anchor);
    } else {
      ++revealGen;
      clearHighlight();
      void nextTick(() => {
        if (scrollRef.value) scrollRef.value.scrollTop = 0;
      });
    }
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  ++revealGen;
  clearHighlight();
});
</script>

<style scoped lang="scss">
// 根节点作为 Naive UI 模态浮层挂载点（modalBodyInjectionKey），禁止设置 overflow: hidden 或 container-type，避免裁切下拉框等浮层。
.settings-modal-shell {
  width: min(960px, calc(100vw - 32px));
  height: min(660px, calc(100vh - 48px));
  min-height: 460px;
  display: flex;
  border-radius: 14px;
  -webkit-app-region: no-drag;
  background: var(--surface-modal);
  color: var(--text-primary);
  border: 1px solid var(--border-modal);
  box-shadow: var(--shadow-modal);
  backdrop-filter: var(--filter-panel, blur(18px));
  -webkit-backdrop-filter: var(--filter-panel, blur(18px));
}

.settings-modal-surface {
  flex: 1 1 0%;
  width: 100%;
  height: 100%;
  min-width: 0;
  min-height: 0;
  display: flex;
  border-radius: 13px;
  overflow: hidden;
  container: settings-modal / inline-size;
}

.modal-nav {
  width: 224px;
  flex: 0 0 224px;
  background: var(--surface-panel);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.modal-nav-head {
  padding: 18px 14px 12px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  flex-shrink: 0;
}

.modal-brand {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 4px;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.modal-brand-icon {
  color: var(--text-accent);
}

.modal-nav-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 4px 10px 16px;
}

.nav-group-label {
  padding: 12px 10px 5px;
  font-size: 11px;
  font-weight: 600;
  color: var(--text-tertiary);
  letter-spacing: 0.4px;

  &:first-child {
    padding-top: 4px;
  }
}

.nav-btn {
  width: 100%;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  border-radius: var(--radius-control);
  padding: 9px 10px;
  margin-bottom: 2px;
  font: inherit;
  font-size: 13.5px;
  font-weight: 500;
  display: flex;
  align-items: center;
  gap: 9px;
  cursor: pointer;
  text-align: left;
  position: relative;
  transition: background-color 0.15s ease, color 0.15s ease;

  &:hover {
    background: var(--surface-hover);
    color: var(--text-primary);
  }

  &.active {
    background: var(--surface-row-selected);
    color: var(--text-accent);
    font-weight: 600;

    &::before {
      content: "";
      position: absolute;
      left: 0;
      top: 9px;
      bottom: 9px;
      width: 3px;
      border-radius: 0 3px 3px 0;
      background: var(--text-accent);
    }
  }
}

.nav-icon {
  flex-shrink: 0;
}

.nav-label {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav-badge {
  margin-left: auto;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: rgba(245, 158, 11, 0.16);
  color: #d97706;
  font-weight: 700;
  line-height: 1.4;
}

.search-results {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.search-result-btn {
  width: 100%;
  border: 0;
  background: transparent;
  border-radius: var(--radius-control);
  padding: 8px 10px;
  text-align: left;
  cursor: pointer;
  color: var(--text-primary);
  font: inherit;
  transition: background-color 0.14s ease;

  &:hover {
    background: var(--surface-hover);
  }
}

.search-result-title {
  display: block;
  font-size: 13px;
  font-weight: 600;
}

.search-result-meta {
  display: block;
  font-size: 11.5px;
  color: var(--text-secondary);
  margin-top: 2px;
}

.search-empty {
  margin: 0;
  padding: 20px 10px;
  text-align: center;
  font-size: 12.5px;
  color: var(--text-tertiary);
}

.modal-content-wrap {
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.modal-content-head {
  height: 58px;
  flex-shrink: 0;
  padding: 0 18px 0 24px;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.modal-content-title-wrap {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
}

.modal-content-title {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
  color: var(--text-primary);
  white-space: nowrap;
}

.modal-content-sub {
  font-size: 12px;
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.modal-close-btn {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  display: grid;
  place-items: center;
  cursor: pointer;
  flex-shrink: 0;
  transition: background-color 0.15s ease, color 0.15s ease;

  &:hover {
    background: var(--surface-hover);
    color: var(--text-primary);
  }
}

.modal-scroll {
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 24px 28px;
  container-type: inline-size;
}

.settings-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.modal-scroll :deep(.setting-search-pulse) {
  outline: 2px solid var(--text-accent);
  outline-offset: 2px;
  border-radius: var(--radius-control);
}

@container settings-modal (max-width: 720px) {
  .modal-nav {
    width: 168px;
    flex-basis: 168px;
  }

  .modal-content-head {
    padding: 0 14px 0 16px;
  }

  .modal-content-sub {
    display: none;
  }

  .modal-scroll {
    padding: 16px 16px 24px;
  }
}
</style>
