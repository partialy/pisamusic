<template>
  <div class="settings-stack setting-con">
    <template v-if="!section || section === 'appearance'">
      <AppSegmentedControl
        :model-value="appearanceTab"
        label="主题配置作用域"
        :options="appearanceTabs"
        @update:model-value="handleAppearanceTabChange"
      />

      <template v-if="appearanceTab === 'window'">
        <RefreshedThemeSettingsPanel />

        <SettingSection title="动效与交互" description="控制标志动效、页面切换与启动过渡。">
          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="logo-animation" class="setting-title">logo动画</div>
              <div class="setting-desc">左上角Logo文字动画</div>
            </div>
            <n-switch
              :value="themeStore.logoAnimation"
              aria-label="logo动画"
              @update:value="handleLogoAnimationChange"
            />
          </div>

          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="page-animation" class="setting-title">页面切换动画</div>
              <div class="setting-desc">{{ currentPageTransitionMeta.description }}</div>
            </div>
            <n-select
              class="startup-animation-select"
              :value="themeStore.pageTransition"
              :options="pageTransitionSelectOptions"
              @update:value="handlePageTransitionChange"
            />
          </div>

          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="startup-animation" class="setting-title">启动动画</div>
              <div class="setting-desc">{{ currentStartupMeta.description }}（下次启动时生效）</div>
            </div>
            <n-select
              class="startup-animation-select"
              :value="themeStore.startupAnimation"
              :options="startupAnimationSelectOptions"
              @update:value="handleStartupAnimationChange"
            />
          </div>

          <n-collapse class="startup-preview-collapse">
            <n-collapse-item :title="`预览效果：${currentStartupMeta.label}`" name="preview">
              <StartupAnimationPreview
                :style-id="themeStore.startupAnimation"
                :default-surface="themeStore.resolvedColorScheme"
              />
            </n-collapse-item>
          </n-collapse>
        </SettingSection>

        <SettingSection title="性能与能耗" description="管理后台省资源策略与低能耗模式。">
          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="low-power" class="setting-title">自动低能耗</div>
              <div class="setting-desc">最小化超过10分钟进入低能耗模式，节省资源，开启后app被最小化、关闭到托盘，10分钟后进入低能耗模式</div>
            </div>
            <n-switch
              :value="lowPowerStore.autoLowPowerOnMinimize"
              @update:value="handleAutoLowPowerChange"
            />
          </div>
          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="perf-panel" class="setting-title">渲染性能监控面板</div>
              <div class="setting-desc">在窗口右上角显示实时悬浮面板，查看渲染进程/GPU 进程 CPU 占用与各渲染器毫秒耗时排行。</div>
            </div>
            <n-switch
              :value="themeStore.perfPanelEnabled"
              @update:value="handlePerfPanelChange"
            />
          </div>
        </SettingSection>

        <SettingSection title="窗口与退出" description="设置点击关闭按钮时的默认行为。">
          <div class="setting-item">
            <div class="setting-info">
              <div data-setting-id="close-action" class="setting-title">退出App时执行操作</div>
              <div class="setting-desc">非选择“每次询问”时，关闭按钮将直接执行对应操作而不再弹出确认框。</div>
            </div>
            <n-select
              class="close-action-select"
              :value="settingStore.basic.closeAppAction"
              :options="closeAppActionOptions"
              @update:value="handleCloseAppActionChange"
            />
          </div>
        </SettingSection>
      </template>

      <MainPlayerThemeSettingsPanel v-else />
    </template>

    <SettingSection v-if="!section || section === 'playback'" title="播放设置" description="管理播放失败后的自动处理。">
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="skip-no-source" class="setting-title">无源自动下一曲</div>
          <div class="setting-desc">全部可用音源取链失败时，自动尝试下一首；一起听和账号配额异常不跳过。</div>
        </div>
        <n-switch :value="settingStore.basic.autoSkipNoSource" @update:value="settingStore.updateAutoSkipNoSource" />
      </div>
    </SettingSection>
  </div>
</template>

<script setup lang="ts">
import SettingSection from "../SettingSection.vue";
import StartupAnimationPreview from "./StartupAnimationPreview.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import RefreshedThemeSettingsPanel from "@/components/theme/RefreshedThemeSettingsPanel.vue";
import MainPlayerThemeSettingsPanel from "@/components/theme/MainPlayerThemeSettingsPanel.vue";
import { computed, onMounted } from "vue";
import {
  NCollapse,
  NCollapseItem,
  NSelect,
  NSwitch,
} from "naive-ui";
import {
  STARTUP_ANIMATION_OPTIONS,
  getStartupAnimationMeta,
  type StartupAnimationStyle,
} from "@/startup/startupAnimationOptions";
import {
  PAGE_TRANSITION_OPTIONS,
  getPageTransitionMeta,
  type PageTransitionStyle,
} from "@/theme/pageTransitionOptions";
import { useThemeStore } from "@/store/theme";
import { useLowPowerStore } from "@/store/lowPower";
import { useSettingStore, type CloseAppAction } from "@/store/settingStore";
import type { AppearanceTab } from "@/settings/registry";

const props = withDefaults(
  defineProps<{
    section?: "appearance" | "playback";
    appearanceTab?: AppearanceTab;
  }>(),
  {
    section: undefined,
    appearanceTab: "window",
  }
);

const emit = defineEmits<{
  "update:appearanceTab": [value: AppearanceTab];
}>();

const themeStore = useThemeStore();
const lowPowerStore = useLowPowerStore();
const settingStore = useSettingStore();

onMounted(() => {
  void settingStore.initBasicSetting();
});

const appearanceTabs: { value: AppearanceTab; label: string }[] = [
  { value: "window", label: "窗口主题" },
  { value: "player", label: "主播放器主题" },
];

const closeAppActionOptions: { label: string; value: CloseAppAction }[] = [
  { label: "每次询问", value: "ask" },
  { label: "隐藏到托盘", value: "tray" },
  { label: "关闭App", value: "quit" },
];

const startupAnimationSelectOptions = STARTUP_ANIMATION_OPTIONS.map((item) => ({
  label: item.label,
  value: item.value,
}));
const currentStartupMeta = computed(() => getStartupAnimationMeta(themeStore.startupAnimation));
const pageTransitionSelectOptions = PAGE_TRANSITION_OPTIONS.map((item) => ({
  label: item.label,
  value: item.value,
}));
const currentPageTransitionMeta = computed(() => getPageTransitionMeta(themeStore.pageTransition));

const handleAppearanceTabChange = (value: string) => {
  emit("update:appearanceTab", value === "player" ? "player" : "window");
};

const handleCloseAppActionChange = (value: CloseAppAction) => {
  void settingStore.updateCloseAppAction(value);
};

const handleAutoLowPowerChange = (value: boolean) => {
  void lowPowerStore.setAutoLowPower(value);
};

const handlePerfPanelChange = (value: boolean) => {
  void themeStore.setPerfPanelEnabled(value);
};

const handleLogoAnimationChange = (value: boolean) => {
  void themeStore.setLogoAnimation(value);
};

const handleStartupAnimationChange = (value: string) => {
  void themeStore.setStartupAnimation(value as StartupAnimationStyle);
};

const handlePageTransitionChange = (value: string) => {
  void themeStore.setPageTransition(value as PageTransitionStyle);
};
</script>

<style lang="scss" scoped>
@use "../settingLayout.scss";

.setting-con {
  .startup-animation-select,
  .close-action-select {
    width: 180px;
    flex-shrink: 0;
  }

  .startup-preview-collapse {
    margin-top: 8px;
    padding-top: 12px;
    border-top: 1px solid var(--border-subtle);
  }
}
</style>
