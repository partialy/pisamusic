<template>
  <div class="refreshed-settings">
    <!-- 0. 快捷套装与个人混搭 -->
    <SettingSection
      title="窗口主题套装"
      description="一键切换整窗视觉套装，或保存你的自由混搭方案（最多 12 套）。"
    >
      <div class="setting-item single-column">
        <div class="setting-info">
          <div data-setting-id="refreshed-presets" class="setting-title">内置预设套装</div>
          <div class="setting-desc">包含动态氛围、经典纯色与通透壁纸 6 套快捷预设。</div>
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

      <ThemePresetManager
        data-setting-id="refreshed-custom-presets"
        :presets="cfg.customPresets"
        :active-preset-id="cfg.activePresetId"
        :max-count="MAX_CUSTOM_WINDOW_PRESETS"
        placeholder="输入窗口套装名称（留空自动生成）"
        @save="handleSaveCustom"
        @apply="handleApplyCustom"
        @overwrite="handleOverwriteCustom"
        @rename="handleRenameCustom"
        @delete="handleDeleteCustom"
        @reset="handleResetRefreshed"
      />
    </SettingSection>

    <!-- 1. 模块：窗口背景 -->
    <SettingSection
      title="窗口背景"
      description="独立选择纯色渐变、图片壁纸或动态氛围画布。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="refreshed-backdrop" class="setting-title">背景类型</div>
          <div class="setting-desc">贯通侧栏、主内容区与底栏的全窗底图方案。</div>
        </div>
        <n-select
          data-setting-id="app-background"
          class="slot-select"
          :value="cfg.backdrop"
          :options="backdropOptions"
          @update:value="(v) => handleSlotChange({ backdrop: v })"
        />
      </div>

      <!-- 纯色 / 渐变细项 -->
      <template v-if="cfg.backdrop === 'color'">
        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="auto-background" class="setting-title">自动生成背景渐变</div>
            <div class="setting-desc">开启后根据主题强调色自动生成柔和渐变背景。</div>
          </div>
          <n-switch
            :value="themeStore.autoBackground"
            @update:value="(v) => void themeStore.setAutoBackground(v)"
          />
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="gradient-direction" class="setting-title">渐变方向</div>
            <div class="setting-desc">控制侧栏与应用轨道背景的渐变方向。</div>
          </div>
          <n-select
            class="slot-select"
            :value="themeStore.gradientDirection"
            :options="gradientDirectionOptions"
            @update:value="(v) => void themeStore.setGradientDirection(v)"
          />
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="gradient-color" class="setting-title">渐变颜色</div>
            <div class="setting-desc">关闭自动背景后可编辑，最多 5 个颜色。</div>
          </div>
          <div class="inline-controls">
            <AppColorPicker
              :single-color="false"
              :value="gradientColorItems"
              title="应用背景渐变颜色"
              :min-count="2"
              :max-count="5"
              :max-display-count="3"
              :allow-edit-count="true"
              :disabled="themeStore.autoBackground"
              @confirm="handleGradientColorsConfirm"
            />
            <n-button secondary size="small" @click="void themeStore.resetBackground()">
              恢复默认
            </n-button>
          </div>
        </div>
      </template>

      <!-- 图片壁纸细项 -->
      <RefreshedImageBackdropControls
        v-else-if="cfg.backdrop === 'image'"
        :image-url="themeStore.backgroundImage"
        :blur="themeStore.backgroundBlur"
        :brightness="themeStore.backgroundBrightness"
        :mask="cfg.imageMask"
        @select-image="(url) => void themeStore.setBackgroundImage(url)"
        @update:blur="(v) => void themeStore.setBackgroundBlur(v)"
        @update:brightness="(v) => void themeStore.setBackgroundBrightness(v)"
        @update:mask="(v) => handleOptionChange({ imageMask: v })"
      />

      <!-- 动态画布细项 -->
      <div v-if="themeStore.hasWindowDynamicBackdrop" class="setting-item">
        <div class="setting-info">
          <div data-setting-id="refreshed-backdrop-fps" class="setting-title">动态背景帧率</div>
          <div class="setting-desc">独立调节全窗动态背景画布的刷新上限（默认 30 FPS）。</div>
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
    </SettingSection>

    <!-- 2. 模块：前景天气特效 -->
    <SettingSection
      title="前景天气特效"
      description="可叠加在任意背景之上，控制业务区落雨飘雪与底栏积雪渗水。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="refreshed-weather" class="setting-title">天气特效类型</div>
          <div class="setting-desc">雨天落雨砸条向下渗水；雪天进度条积雪并蔓延冰冻窗花。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.weatherEffect"
          :options="weatherOptions"
          @update:value="(v) => handleSlotChange({ weatherEffect: v })"
        />
      </div>

      <template v-if="cfg.weatherEffect !== 'none'">
        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="refreshed-upper-weather" class="setting-title">业务区前景落雨/飘雪</div>
            <div class="setting-desc">开启后粒子穿过业务界面并落在底栏进度条上；关闭时仅保留底栏轻特效。</div>
          </div>
          <n-switch
            :value="cfg.upperWeatherEnabled"
            @update:value="(v) => handleOptionChange({ upperWeatherEnabled: v })"
          />
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="refreshed-density" class="setting-title">粒子密度（{{ cfg.density }}%）</div>
            <div class="setting-desc">控制上方天气密度、积雪速率与渗水水珠频次（25%-125%）。</div>
          </div>
          <SettingAdjustment
            :value="cfg.density"
            :min="25"
            :max="125"
            label="天气粒子密度"
            @update:value="(v) => handleOptionChange({ density: v })"
          />
        </div>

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
      </template>
    </SettingSection>

    <!-- 3. 模块：底栏进度条 -->
    <SettingSection
      title="底栏进度条"
      description="单独配置迷你播放器进度条样式与流光配色。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="refreshed-progress" class="setting-title">进度条样式</div>
          <div class="setting-desc">支持物理特效进度条、三色流光霓虹与经典纯色细条。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.progressStyle"
          :options="progressOptions"
          @update:value="(v) => handleSlotChange({ progressStyle: v })"
        />
      </div>

      <div v-if="cfg.progressStyle === 'colorful'" class="setting-item">
        <div class="setting-info">
          <div data-setting-id="color-progress" class="setting-title">三色流光配色</div>
          <div class="setting-desc">自定义底部播放器流光进度条的 3 段渐变色彩。</div>
        </div>
        <div class="inline-controls">
          <n-button
            secondary
            circle
            size="small"
            title="重置流光颜色"
            aria-label="重置流光颜色"
            @click="void themeStore.resetColorfulProgressColors()"
          >
            <template #icon>
              <n-icon :size="15"><RefreshCw /></n-icon>
            </template>
          </n-button>
          <AppColorPicker
            :single-color="false"
            :value="colorfulProgressColorItems"
            title="彩色进度条颜色"
            :min-count="3"
            :max-count="3"
            :max-display-count="3"
            :allow-edit-count="false"
            @confirm="handleColorfulProgressColorsConfirm"
          />
        </div>
      </div>
    </SettingSection>

    <!-- 4. 模块：底栏与按钮玻璃材质 -->
    <SettingSection
      title="玻璃窗与按钮材质"
      description="独立组合底栏玻璃窗与顶栏/底栏按钮的光学材质。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="refreshed-surface" class="setting-title">底栏玻璃窗材质</div>
          <div class="setting-desc">切换经典毛玻璃、真磨砂漫射、SVG 折射真液态玻璃或冰冻结霜质感。</div>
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
          <div data-setting-id="refreshed-button-mat" class="setting-title">按钮玻璃材质</div>
          <div class="setting-desc">为顶栏右上角、用户胶囊与底栏按钮应用统一光学玻璃材质。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.barButtonMaterial"
          :options="buttonMatOptions"
          @update:value="(v) => handleSlotChange({ barButtonMaterial: v })"
        />
      </div>

      <div
        v-if="themeStore.hasWindowBarGlassFx || themeStore.hasWindowThemeProgress"
        class="setting-item"
      >
        <div class="setting-info">
          <div data-setting-id="refreshed-bar-fx-fps" class="setting-title">底栏特效与进度条帧率</div>
          <div class="setting-desc">控制底栏结霜/渗水玻璃与主题进度条的渲染上限（默认 60 FPS）。</div>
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
    </SettingSection>

    <!-- 5. 模块：色彩与明暗 -->
    <SettingSection
      title="色彩与明暗"
      description="设置主题强调色、明暗外观与封面自动取色。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="theme-mode" class="setting-title">明暗模式</div>
          <div class="setting-desc">
            {{
              themeStore.hasWindowDynamicBackdrop
                ? "动态夜景背景下自动采用深色通透面板；切至纯色背景时立即生效。"
                : "选择浅色、深色，或跟随系统外观。"
            }}
          </div>
        </div>
        <ThemeModeSegmented
          :model-value="themeStore.mode"
          @update:model-value="(v) => void themeStore.setMode(v)"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="theme-accent" class="setting-title">主题强调色 / 点睛配色</div>
          <div class="setting-desc">用于按钮高亮、进度条、歌词高亮与选中态。</div>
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
          <n-button secondary size="small" @click="void themeStore.resetAccentColor()">
            恢复默认
          </n-button>
        </div>
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="song-accent" class="setting-title">跟随歌曲自动换色</div>
          <div class="setting-desc">开启后，切歌时会根据封面自动更新主题强调色。</div>
        </div>
        <n-switch
          :value="themeStore.followSongAccent"
          @update:value="(v) => void themeStore.setFollowSongAccent(v)"
        />
      </div>
    </SettingSection>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon, NSelect, NSwitch } from "naive-ui";
import { RefreshCw } from "lucide-vue-next";
import AppColorPicker from "@/components/common/AppColorPicker.vue";
import SettingSection from "@/components/setting/SettingSection.vue";
import SettingAdjustment from "@/components/setting/SettingAdjustment.vue";
import ThemeModeSegmented from "@/components/setting/basic/ThemeModeSegmented.vue";
import RefreshedImageBackdropControls from "@/components/theme/RefreshedImageBackdropControls.vue";
import ThemePresetManager from "@/components/theme/ThemePresetManager.vue";
import type { ColorGroupItem } from "@/utils/colorHex";
import { useThemeStore, type GradientDirection } from "@/store/theme";
import {
  MAX_CUSTOM_WINDOW_PRESETS,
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
  { label: "冬日雪夜极光", value: "winter" },
  { label: "听雨夜景光斑", value: "rainy" },
  { label: "深海焦散光束", value: "water" },
  { label: "深空星云流星", value: "planet" },
  { label: "纯色 / 渐变色彩", value: "color" },
  { label: "图片壁纸（自定义 / 预制）", value: "image" },
];

const gradientDirectionOptions: { label: string; value: GradientDirection }[] = [
  { label: "自上而下", value: "to bottom" },
  { label: "自左向右", value: "to right" },
  { label: "左上到右下", value: "135deg" },
  { label: "左下到右上", value: "45deg" },
];

const weatherOptions = [
  { label: "关闭天气粒子", value: "none" },
  { label: "雪窗冰冻（积雪 + 结霜窗花）", value: "snow" },
  { label: "雨窗渗水（溅花 + 水痕）", value: "rain" },
  { label: "深海虹彩气泡", value: "bubbles" },
  { label: "深空星尘微芒", value: "stardust" },
];

const progressOptions = [
  { label: "冰裂积雪 + 旋转雪花", value: "winter" },
  { label: "雨涟流水 + 动态浪花", value: "rainy" },
  { label: "水波流动 + 气泡液珠", value: "water" },
  { label: "星轨能量 + 发光星核", value: "planet" },
  { label: "三色流光霓虹", value: "colorful" },
  { label: "经典纯色细条", value: "classic" },
];

const surfaceOptions = [
  { label: "经典毛玻璃", value: "classic" },
  { label: "真磨砂玻璃窗", value: "frosted" },
  { label: "真液态玻璃窗（折射）", value: "liquid" },
  { label: "真冰冻玻璃窗", value: "frozen" },
];

const buttonMatOptions = [
  { label: "原生无壳", value: "none" },
  { label: "真磨砂玻璃", value: "frosted" },
  { label: "真液态玻璃", value: "liquid" },
  { label: "真冰冻结霜", value: "frozen" },
];

const gradientColorItems = computed<ColorGroupItem[]>(() =>
  themeStore.gradientColors.map((color, index) => ({
    id: index,
    value: color,
  }))
);

const colorfulProgressColorItems = computed<ColorGroupItem[]>(() =>
  themeStore.colorfulProgressColors.map((color, index) => ({
    id: index,
    value: color,
  }))
);

function handleGradientColorsConfirm(_before: ColorGroupItem[], after: ColorGroupItem[]) {
  void themeStore.setGradientColors(after.map((item) => item.value));
}

function handleColorfulProgressColorsConfirm(_before: ColorGroupItem[], after: ColorGroupItem[]) {
  void themeStore.setColorfulProgressColors(after.map((item) => item.value));
}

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

function handleSaveCustom(name: string) {
  void themeStore.saveCustomRefreshedPreset(name || undefined);
}

function handleApplyCustom(id: string) {
  void themeStore.applyCustomRefreshedPreset(id);
}

function handleOverwriteCustom(id: string) {
  void themeStore.updateCustomRefreshedPreset(id);
}

function handleRenameCustom(id: string, name: string) {
  void themeStore.renameCustomRefreshedPreset(id, name);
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
  gap: 16px;
  min-width: 0;
  container-type: inline-size;
}

.preset-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  width: 100%;
  margin-top: 4px;
}

@container (max-width: 560px) {
  .preset-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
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

.preset-classic-color .preset-accent-bar {
  background: linear-gradient(90deg, #2897ff, #60a5fa);
}

.preset-wallpaper .preset-accent-bar {
  background: linear-gradient(90deg, #34d399, #38bdf8);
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
  width: 200px;
  flex-shrink: 0;
}

.inline-controls {
  display: flex;
  align-items: center;
  gap: 8px;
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
  flex-shrink: 0;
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
</style>
