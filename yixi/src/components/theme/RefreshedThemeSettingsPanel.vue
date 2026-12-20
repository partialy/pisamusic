<template>
  <div class="refreshed-settings">
    <!-- 1. 内置套装选择 -->
    <div class="setting-item single-column">
      <div class="setting-info">
        <div data-setting-id="refreshed-presets" class="setting-title">焕新主题套装</div>
        <div class="setting-desc">一键切换整窗动态氛围、业务区天气与玻璃窗迷你播放器物理特效。</div>
      </div>
      <div class="preset-grid">
        <button
          v-for="preset in REFRESHED_BUILTIN_PRESETS"
          :key="preset.id"
          type="button"
          class="preset-card"
          :class="[`preset-${preset.id}`, { active: cfg.activePresetId === preset.id }]"
          @click="handleApplyPreset(preset.id)"
        >
          <span class="preset-accent-bar" />
          <strong class="preset-name">{{ preset.name }}</strong>
          <span class="preset-desc">{{ preset.description }}</span>
        </button>
      </div>
    </div>

    <!-- 2. 槽位自由混搭 -->
    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-backdrop" class="setting-title">整窗动态背景</div>
        <div class="setting-desc">贯通侧栏、内容区与底栏的动态氛围画布，或复用图片库与预制壁纸仅替换底图。</div>
      </div>
      <n-select
        class="slot-select"
        :value="cfg.backdrop"
        :options="backdropOptions"
        @update:value="(v) => handleSlotChange({ backdrop: v })"
      />
    </div>

    <RefreshedImageBackdropControls
      v-if="cfg.backdrop === 'image'"
      :image-url="themeStore.backgroundImage"
      :blur="themeStore.backgroundBlur"
      :brightness="themeStore.backgroundBrightness"
      :mask="cfg.imageMask"
      @select-image="(url) => void themeStore.setBackgroundImage(url)"
      @update:blur="(v) => void themeStore.setBackgroundBlur(v)"
      @update:brightness="(v) => void themeStore.setBackgroundBrightness(v)"
      @update:mask="(v) => handleOptionChange({ imageMask: v })"
    />

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-weather" class="setting-title">玻璃窗天气特效</div>
        <div class="setting-desc">雨天落雨砸条向下渗水；雪天进度条积雪并自上而下蔓延冰冻窗花。</div>
      </div>
      <n-select
        class="slot-select"
        :value="cfg.weatherEffect"
        :options="weatherOptions"
        @update:value="(v) => handleSlotChange({ weatherEffect: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-progress" class="setting-title">迷你播放器进度条样式</div>
        <div class="setting-desc">跨骑于玻璃窗底栏顶边，支持浪花头部、旋转雪花、水波与星轨。</div>
      </div>
      <n-select
        class="slot-select"
        :value="cfg.progressStyle"
        :options="progressOptions"
        @update:value="(v) => handleSlotChange({ progressStyle: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-surface" class="setting-title">底栏玻璃窗材质</div>
        <div class="setting-desc">切换真磨砂漫射、SVG 折射真液态玻璃或冰冻结霜质感。</div>
      </div>
      <n-select
        class="slot-select"
        :value="cfg.barSurface"
        :options="surfaceOptions"
        @update:value="(v) => handleSlotChange({ barSurface: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-button-mat" class="setting-title">按钮样式</div>
        <div class="setting-desc">为顶栏右上角、用户胶囊与底栏按钮应用统一光学玻璃材质。</div>
      </div>
      <n-select
        class="slot-select"
        :value="cfg.barButtonMaterial"
        :options="buttonMatOptions"
        @update:value="(v) => handleSlotChange({ barButtonMaterial: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-tint" class="setting-title">点睛配色</div>
        <div class="setting-desc">仅用于进度条、歌词高亮与选中指示，不脏染中性毛玻璃底色。</div>
      </div>
      <div class="tint-controls">
        <button
          v-for="hex in REFRESHED_TINT_SWATCHES"
          :key="hex"
          type="button"
          class="tint-swatch"
          :class="{ active: cfg.tint.toLowerCase() === hex.toLowerCase() }"
          :style="{ background: hex }"
          :title="hex"
          @click="handleSlotChange({ tint: hex })"
        />
        <AppColorPicker
          :value="cfg.tint"
          @update:value="(v) => handleSlotChange({ tint: v })"
        />
      </div>
    </div>

    <!-- 3. 物理互动与性能帧率 -->
    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-fps" class="setting-title">天气粒子帧率上限</div>
        <div class="setting-desc">控制前景落雨/飘雪与物理步进帧率（默认 120 FPS），进入全屏播放器自动休眠。</div>
      </div>
      <div class="fps-pills">
        <button
          v-for="fps in REFRESHED_TARGET_FPS_OPTIONS"
          :key="fps"
          type="button"
          class="fps-pill"
          :class="{ active: cfg.targetFps === fps }"
          @click="handleOptionChange({ targetFps: fps })"
        >
          {{ fps }}
        </button>
      </div>
    </div>

    <div v-if="cfg.backdrop !== 'image'" class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-backdrop-fps" class="setting-title">全窗动态背景帧率</div>
        <div class="setting-desc">独立调节全窗动态背景画布的刷新上限（默认 30 FPS，越高越丝滑、越低越省 GPU）。</div>
      </div>
      <div class="fps-pills">
        <button
          v-for="fps in REFRESHED_TARGET_FPS_OPTIONS"
          :key="fps"
          type="button"
          class="fps-pill"
          :class="{ active: cfg.backdropFps === fps }"
          @click="handleOptionChange({ backdropFps: fps })"
        >
          {{ fps }}
        </button>
      </div>
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-bar-fx-fps" class="setting-title">冰冻特效与底栏进度条帧率</div>
        <div class="setting-desc">控制底栏结霜/渗水玻璃与迷你播放器进度条的渲染上限（默认 60 FPS）。</div>
      </div>
      <div class="fps-pills">
        <button
          v-for="fps in REFRESHED_TARGET_FPS_OPTIONS"
          :key="fps"
          type="button"
          class="fps-pill"
          :class="{ active: cfg.barFxFps === fps }"
          @click="handleOptionChange({ barFxFps: fps })"
        >
          {{ fps }}
        </button>
      </div>
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-density" class="setting-title">雨雪粒子密度（{{ cfg.density }}%）</div>
        <div class="setting-desc">控制上方天气密度、积雪速率与渗水水珠频次（25%-125%）。</div>
      </div>
      <SettingAdjustment
        :value="cfg.density"
        :min="25"
        :max="125"
        label="雨雪粒子密度"
        @update:value="(v) => handleOptionChange({ density: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-upper-weather" class="setting-title">业务区前景落雨/飘雪</div>
        <div class="setting-desc">开启后雨雪穿过业务界面并落在底栏进度条上；关闭时仅保留底栏轻特效。</div>
      </div>
      <n-switch
        :value="cfg.upperWeatherEnabled"
        @update:value="(v) => handleOptionChange({ upperWeatherEnabled: v })"
      />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="refreshed-pause-freeze" class="setting-title">暂停播放时冻结动效</div>
        <div class="setting-desc">暂停音乐后保持当前雨雪与冰霜画面，继续播放时恢复流动。</div>
      </div>
      <n-switch
        :value="cfg.pauseFreeze"
        @update:value="(v) => handleOptionChange({ pauseFreeze: v })"
      />
    </div>

    <!-- 天气物理快捷操作（积雪融化 / 擦净水痕） -->
    <div v-if="cfg.weatherEffect === 'snow' || cfg.weatherEffect === 'rain'" class="setting-item">
      <div class="setting-info">
        <div class="setting-title">
          {{ cfg.weatherEffect === "snow" ? "积雪与冰冻控制" : "雨窗水痕控制" }}
        </div>
        <div class="setting-desc">
          {{
            cfg.weatherEffect === "snow"
              ? "切歌默认保留积雪与冰霜；也可手动融雪或立即体验厚雪满霜。"
              : "切歌默认保留玻璃水痕；也可立即触发一波渗水或擦净玻璃。"
          }}
        </div>
      </div>
      <div class="action-row">
        <template v-if="cfg.weatherEffect === 'snow'">
          <n-button secondary size="small" @click="handleMeltSnow">融雪重来</n-button>
          <n-button secondary size="small" @click="handleFullFrost">厚雪满霜</n-button>
        </template>
        <template v-else>
          <n-button secondary size="small" @click="handleBurstSeep">触发渗水</n-button>
          <n-button secondary size="small" @click="handleClearGlass">擦净玻璃</n-button>
        </template>
      </div>
    </div>

    <!-- 4. 个人自定义搭配管理 -->
    <div class="setting-item single-column">
      <div class="custom-header">
        <div class="setting-info">
          <div data-setting-id="refreshed-custom-presets" class="setting-title">个人自定义搭配</div>
          <div class="setting-desc">保存当前 6 项槽位混搭方案，随时一键切换。</div>
        </div>
        <div class="action-row">
          <n-button type="primary" size="small" @click="handleSaveCustom">保存当前搭配</n-button>
          <n-button secondary size="small" @click="handleResetRefreshed">恢复默认</n-button>
        </div>
      </div>
      <div v-if="cfg.customPresets.length" class="custom-preset-list">
        <div
          v-for="item in cfg.customPresets"
          :key="item.id"
          class="custom-preset-chip"
          :class="{ active: cfg.activePresetId === item.id }"
        >
          <button
            type="button"
            class="chip-apply"
            @click="handleApplyCustom(item.id)"
          >
            <span class="chip-dot" :style="{ background: item.slots.tint }" />
            <span>{{ item.name }}</span>
          </button>
          <button
            type="button"
            class="chip-del"
            title="删除搭配"
            @click="handleDeleteCustom(item.id)"
          >
            ×
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NSelect, NSwitch } from "naive-ui";
import AppColorPicker from "@/components/common/AppColorPicker.vue";
import SettingAdjustment from "@/components/setting/SettingAdjustment.vue";
import RefreshedImageBackdropControls from "@/components/theme/RefreshedImageBackdropControls.vue";
import { useThemeStore } from "@/store/theme";
import {
  REFRESHED_BUILTIN_PRESETS,
  REFRESHED_TARGET_FPS_OPTIONS,
  REFRESHED_TINT_SWATCHES,
} from "@/theme/refreshed/presets";
import type {
  RefreshedPresetId,
  RefreshedThemeSetting,
  RefreshedThemeSlots,
} from "@/theme/refreshed/types";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";

const themeStore = useThemeStore();
const cfg = computed(() => themeStore.refreshed);

const backdropOptions = [
  { label: "听雨夜景光斑", value: "rainy" },
  { label: "冬日雪夜极光", value: "winter" },
  { label: "深海焦散光束", value: "water" },
  { label: "深空星云流星", value: "planet" },
  { label: "图片背景（自定义 / 预制）", value: "image" },
];

const weatherOptions = [
  { label: "雨窗渗水（溅花 + 水痕）", value: "rain" },
  { label: "雪窗冰冻（积雪 + 结霜窗花）", value: "snow" },
  { label: "深海虹彩气泡", value: "bubbles" },
  { label: "深空星尘微芒", value: "stardust" },
  { label: "关闭天气粒子", value: "none" },
];

const progressOptions = [
  { label: "雨涟流水 + 动态浪花", value: "rainy" },
  { label: "冰裂积雪 + 旋转雪花", value: "winter" },
  { label: "水波流动 + 气泡液珠", value: "water" },
  { label: "星轨能量 + 发光星核", value: "planet" },
  { label: "经典纯色细条", value: "classic" },
];

const surfaceOptions = [
  { label: "真磨砂玻璃窗", value: "frosted" },
  { label: "真液态玻璃窗（折射）", value: "liquid" },
  { label: "真冰冻玻璃窗", value: "frozen" },
  { label: "经典毛玻璃", value: "classic" },
];

const buttonMatOptions = [
  { label: "真磨砂玻璃", value: "frosted" },
  { label: "真液态玻璃", value: "liquid" },
  { label: "真冰冻结霜", value: "frozen" },
  { label: "原生无壳", value: "none" },
];

function handleApplyPreset(id: RefreshedPresetId) {
  void themeStore.applyRefreshedPreset(id);
}

function handleSlotChange(patch: Partial<RefreshedThemeSlots>) {
  void themeStore.updateRefreshedSlots(patch);
}

function handleOptionChange(
  patch: Partial<
    Pick<
      RefreshedThemeSetting,
      | "upperWeatherEnabled"
      | "pauseFreeze"
      | "density"
      | "targetFps"
      | "backdropFps"
      | "barFxFps"
      | "imageMask"
    >
  >
) {
  void themeStore.updateRefreshedOptions(patch);
}

function handleSaveCustom() {
  void themeStore.saveCustomRefreshedPreset();
}

function handleApplyCustom(id: string) {
  void themeStore.applyCustomRefreshedPreset(id);
}

function handleDeleteCustom(id: string) {
  void themeStore.deleteCustomRefreshedPreset(id);
}

function handleResetRefreshed() {
  void themeStore.resetRefreshedSetting();
}

function handleMeltSnow() {
  sharedWeatherPhysics.resetSnowAndFrost(0);
}

function handleFullFrost() {
  sharedWeatherPhysics.resetSnowAndFrost(1);
}

function handleBurstSeep() {
  sharedWeatherPhysics.burstRainSeepage(10);
}

function handleClearGlass() {
  sharedWeatherPhysics.clearRainGlass();
}
</script>

<style lang="scss" scoped>
@use "../setting/settingLayout.scss";

.refreshed-settings {
  display: flex;
  flex-direction: column;
  min-width: 0;
  container-type: inline-size;
}

.preset-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  width: 100%;
  margin-top: 4px;
}

.preset-card {
  position: relative;
  overflow: hidden;
  text-align: left;
  padding: 11px 12px;
  border-radius: 12px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  color: var(--text-primary);
  display: flex;
  flex-direction: column;
  gap: 3px;
  cursor: pointer;
  transition: transform 0.16s ease, border-color 0.2s ease, background-color 0.2s ease;

  &:hover {
    background: var(--surface-control-hover);
  }

  &:active {
    transform: scale(0.97);
  }

  &.active {
    border-color: var(--color-primary);
    background: var(--surface-control-active);
  }
}

.preset-accent-bar {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
}

.preset-rainy .preset-accent-bar {
  background: linear-gradient(90deg, #0ea5e9, #818cf8);
}

.preset-winter .preset-accent-bar {
  background: linear-gradient(90deg, #60a5fa, #e0f2fe);
}

.preset-water .preset-accent-bar {
  background: linear-gradient(90deg, #06b6d4, #67e8f9);
}

.preset-planet .preset-accent-bar {
  background: linear-gradient(90deg, #8b5cf6, #f59e0b);
}

.preset-name {
  font-size: 13px;
  font-weight: 600;
}

.preset-desc {
  font-size: 11.5px;
  color: var(--text-secondary);
}

.slot-select {
  width: 180px;
  flex-shrink: 0;
}

.tint-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
  flex-shrink: 0;
}

.tint-swatch {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
  transition: transform 0.16s ease, border-color 0.2s ease;

  &:hover {
    transform: scale(1.1);
  }

  &.active {
    border-color: var(--text-primary);
    transform: scale(1.12);
  }
}

.fps-pills {
  display: inline-flex;
  padding: 3px;
  border-radius: 10px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  gap: 2px;
}

.fps-pill {
  padding: 4px 10px;
  border-radius: 7px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: background-color 0.18s ease, color 0.18s ease;

  &.active {
    background: var(--surface-control-active);
    color: var(--text-primary);
    font-weight: 600;
  }
}

.action-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.custom-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.custom-preset-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  width: 100%;
  margin-top: 6px;
}

.custom-preset-chip {
  display: inline-flex;
  align-items: center;
  border-radius: 999px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  overflow: hidden;

  &.active {
    border-color: var(--color-primary);
    background: var(--surface-control-active);
  }
}

.chip-apply {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border: none;
  background: transparent;
  color: var(--text-primary);
  font-size: 12px;
  cursor: pointer;
}

.chip-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.chip-del {
  padding: 4px 9px 4px 4px;
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  font-size: 14px;
  line-height: 1;
  cursor: pointer;

  &:hover {
    color: #f87171;
  }
}
</style>
