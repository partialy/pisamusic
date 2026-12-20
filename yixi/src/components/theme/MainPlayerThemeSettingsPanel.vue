<template>
  <div class="mp-theme-settings">
    <!-- 1. 独立模式切换（经典 vs 焕新） -->
    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="player-theme-mode" class="setting-title">主播放器外观模式</div>
        <div class="setting-desc">独立于业务界面背景，可自由选择焕新主题或保留经典背景。</div>
      </div>
      <div class="mode-seg">
        <button
          type="button"
          class="seg-btn"
          :class="{ active: cfg.mode === 'classic' }"
          @click="handleModeChange('classic')"
        >
          经典
        </button>
        <button
          type="button"
          class="seg-btn"
          :class="{ active: cfg.mode === 'refreshed' }"
          @click="handleModeChange('refreshed')"
        >
          焕新
        </button>
      </div>
    </div>

    <template v-if="cfg.mode === 'refreshed'">
      <!-- 2. 内置套装 -->
      <div class="setting-item single-column">
        <div class="setting-info">
          <div data-setting-id="player-theme-presets" class="setting-title">主播放器内置套装</div>
          <div class="setting-desc">一键切换全屏主播放器的氛围背景、三层粒子、主题进度条与光学玻璃按钮。</div>
        </div>
        <div class="preset-grid">
          <button
            v-for="preset in MAIN_PLAYER_BUILTIN_PRESETS"
            :key="preset.id"
            type="button"
            class="preset-card"
            :class="[`preset-${preset.id}`, { active: cfg.activePresetId === preset.id }]"
            @click="handleApplyPreset(preset.id)"
          >
            <span class="preset-bar" />
            <strong class="preset-name">{{ preset.name }}</strong>
            <span class="preset-desc">{{ preset.description }}</span>
          </button>
        </div>
      </div>

      <!-- 3. 槽位自由混搭 -->
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-backdrop" class="setting-title">背景氛围</div>
          <div class="setting-desc">选择雪夜极光、雨窗夜景、暗夜雨海、深海光束、深空星云、封面流光或自定义/预制图片背景。</div>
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
        :image-url="playerEffectiveImageUrl"
        :blur="playerImageCfg.blur"
        :brightness="playerImageCfg.brightness"
        :mask="playerImageCfg.mask"
        description="独立选用预制壁纸或本地图片替换主播放器底图，保留粒子、波纹、进度条与光学玻璃按钮。"
        @select-image="handleSelectPlayerImage"
        @update:blur="(v) => handleUpdatePlayerImage({ blur: v })"
        @update:brightness="(v) => handleUpdatePlayerImage({ brightness: v })"
        @update:mask="(v) => handleUpdatePlayerImage({ mask: v })"
      />

      <!-- 3.5 暗夜雨海专属参数 -->
      <template v-if="cfg.backdrop === 'rainy-sea'">
        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="player-theme-rainy-sea-lightning" class="setting-title">云间闪电</div>
            <div class="setting-desc">积雨云内部随机双闪弥散光晕与海面倒影（约 6–18 秒）。</div>
          </div>
          <div class="action-row">
            <n-button size="small" secondary @click="handleTriggerRainySeaLightning">
              触发一次
            </n-button>
            <n-switch
              :value="cfg.rainySeaLightningEnabled"
              @update:value="(v) => handleOptionChange({ rainySeaLightningEnabled: v })"
            />
          </div>
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="player-theme-rainy-sea-wind" class="setting-title">自然风力</div>
            <div class="setting-desc">开启后风向同步驱动雨幕倾角、云层漂移与海面涌浪；关闭时雨线垂直下落。</div>
          </div>
          <n-switch
            :value="cfg.rainySeaWindEnabled"
            @update:value="(v) => handleOptionChange({ rainySeaWindEnabled: v })"
          />
        </div>

        <div class="setting-item" :class="{ 'is-disabled': !cfg.rainySeaWindEnabled }">
          <div class="setting-info">
            <div data-setting-id="player-theme-rainy-sea-wind-angle" class="setting-title">
              风向与倾角（{{ cfg.rainySeaWindAngleDeg > 0 ? `+${cfg.rainySeaWindAngleDeg}` : cfg.rainySeaWindAngleDeg }}°）
            </div>
            <div class="setting-desc">调节雨丝倾斜角度（-28° ~ +28°），关闭自然风力时禁用。</div>
          </div>
          <div class="rainy-sea-slider-box">
            <n-slider
              :value="cfg.rainySeaWindAngleDeg"
              :min="-28"
              :max="28"
              :step="1"
              :disabled="!cfg.rainySeaWindEnabled"
              @update:value="(v) => handleOptionChange({ rainySeaWindAngleDeg: v })"
            />
          </div>
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="player-theme-rainy-sea-drop-scale" class="setting-title">
              雨滴大小（{{ cfg.rainySeaDropScale.toFixed(2) }}x）
            </div>
            <div class="setting-desc">同步缩放雨线粗细长度与水面椭圆波纹扩散半径（0.5x ~ 2.0x）。</div>
          </div>
          <div class="rainy-sea-slider-box">
            <n-slider
              :value="cfg.rainySeaDropScale"
              :min="0.5"
              :max="2.0"
              :step="0.05"
              @update:value="(v) => handleOptionChange({ rainySeaDropScale: v })"
            />
          </div>
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div data-setting-id="player-theme-rainy-sea-fg" class="setting-title">歌词前景雨丝</div>
            <div class="setting-desc">在歌词上方叠加少量低透明度高速近景雨丝，增强空间纵深感。</div>
          </div>
          <n-switch
            :value="cfg.rainySeaForegroundRain"
            @update:value="(v) => handleOptionChange({ rainySeaForegroundRain: v })"
          />
        </div>
      </template>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-particles" class="setting-title">精细粒子层</div>
          <div class="setting-desc">支持三层雪晶、玻璃雨珠溅花、虹彩气泡或星尘微芒。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.particles"
          :options="particleOptions"
          @update:value="(v) => handleSlotChange({ particles: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-progress" class="setting-title">主题进度条</div>
          <div class="setting-desc">支持冰裂雪脊雪花、雨涟动态浪花、气泡水波管与深空星轨。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.progressStyle"
          :options="progressOptions"
          @update:value="(v) => handleSlotChange({ progressStyle: v })"
        />
      </div>

      <div v-if="cfg.progressStyle === 'planet'" class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-planet-thumb" class="setting-title">星轨天体滑块</div>
          <div class="setting-desc">为星轨进度条选择不同的发光天体指示器。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.planetThumb"
          :options="planetThumbOptions"
          @update:value="(v) => handleSlotChange({ planetThumb: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-btn-mat" class="setting-title">控制按钮玻璃材质</div>
          <div class="setting-desc">支持真液态玻璃折射、真磨砂漫射、真冰冻结霜或原生无壳。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.buttonMaterial"
          :options="buttonMatOptions"
          @update:value="(v) => handleSlotChange({ buttonMaterial: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-cover-frame" class="setting-title">封面框样式</div>
          <div class="setting-desc">切换主播放器大封面外框的材质风格（默认磨砂，可选高透液态玻璃相框）。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.coverFrameStyle"
          :options="coverFrameOptions"
          @update:value="(v) => handleOptionChange({ coverFrameStyle: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-tint" class="setting-title">点睛配色</div>
          <div class="setting-desc">用于星轨辉光、点击波纹与经典流光点睛。</div>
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

      <!-- 4. 帧率、密度与互动 -->
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-fps" class="setting-title">渲染帧率上限</div>
          <div class="setting-desc">默认 120 FPS，收起主播放器或低功耗时自动停绘。</div>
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
          <div data-setting-id="player-theme-density" class="setting-title">粒子密度（{{ cfg.density }}%）</div>
          <div class="setting-desc">调节雪花、雨丝、气泡与星尘的数量规模（20%-120%）。</div>
        </div>
        <SettingAdjustment
          :value="cfg.density"
          :min="20"
          :max="120"
          label="主播放器粒子密度"
          @update:value="(v) => handleOptionChange({ density: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-speed" class="setting-title">动画速率（{{ (cfg.speed / 100).toFixed(1) }}x）</div>
          <div class="setting-desc">调节背景流动与粒子飘落/上升速度（30%-180%）。</div>
        </div>
        <SettingAdjustment
          :value="cfg.speed"
          :min="30"
          :max="180"
          label="主播放器动画速率"
          @update:value="(v) => handleOptionChange({ speed: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-wind" class="setting-title">鼠标风场与气泡推开</div>
          <div class="setting-desc">光标移动时轻柔偏转雨雪风向并推开附近气泡。</div>
        </div>
        <n-switch
          :value="cfg.mouseField"
          @update:value="(v) => handleOptionChange({ mouseField: v })"
        />
      </div>

      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-pause-freeze" class="setting-title">暂停播放时冻结动效</div>
          <div class="setting-desc">暂停音乐后保持当前静止画面，恢复播放时继续流动。</div>
        </div>
        <n-switch
          :value="cfg.pauseFreeze"
          @update:value="(v) => handleOptionChange({ pauseFreeze: v })"
        />
      </div>

      <!-- 5. 个人自定义搭配 -->
      <div class="setting-item single-column">
        <div class="custom-header">
          <div class="setting-info">
            <div data-setting-id="player-theme-custom" class="setting-title">个人自定义搭配</div>
            <div class="setting-desc">独立保存主播放器专属槽位搭配，互不影响业务界面设置。</div>
          </div>
          <div class="action-row">
            <n-button type="primary" size="small" @click="handleSaveCustom">保存搭配</n-button>
            <n-button secondary size="small" @click="handleReset">恢复默认</n-button>
          </div>
        </div>
        <div v-if="cfg.customPresets.length" class="custom-preset-list">
          <div
            v-for="item in cfg.customPresets"
            :key="item.id"
            class="custom-preset-chip"
            :class="{ active: cfg.activePresetId === item.id }"
          >
            <button type="button" class="chip-apply" @click="handleApplyCustom(item.id)">
              <span class="chip-dot" :style="{ background: item.slots.tint }" />
              <span>{{ item.name }}</span>
            </button>
            <button type="button" class="chip-del" title="删除搭配" @click="handleDeleteCustom(item.id)">
              ×
            </button>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NSelect, NSlider, NSwitch } from "naive-ui";
import AppColorPicker from "@/components/common/AppColorPicker.vue";
import SettingAdjustment from "@/components/setting/SettingAdjustment.vue";
import RefreshedImageBackdropControls from "@/components/theme/RefreshedImageBackdropControls.vue";
import { useLyricStore } from "@/store/lyricStore";
import { useThemeStore } from "@/store/theme";
import type { PlayerBackgroundConfig } from "@/playerBackground/backgroundConfig";
import {
  MAIN_PLAYER_BUILTIN_PRESETS,
  MAIN_PLAYER_PLANET_THUMB_OPTIONS,
} from "@/theme/refreshed/mainPlayerPresets";
import {
  REFRESHED_TARGET_FPS_OPTIONS,
  REFRESHED_TINT_SWATCHES,
} from "@/theme/refreshed/presets";
import { triggerRainySeaLightning } from "@/theme/refreshed/rainySeaEngine";
import type {
  MainPlayerAppearanceMode,
  MainPlayerPresetId,
  MainPlayerThemeSetting,
  MainPlayerThemeSlots,
} from "@/theme/refreshed/mainPlayerTypes";

const themeStore = useThemeStore();
const lyricStore = useLyricStore();
const cfg = computed(() => themeStore.mainPlayerTheme);
const playerImageCfg = computed(() => lyricStore.setting.background.image);
const playerEffectiveImageUrl = computed(
  () => playerImageCfg.value.url || themeStore.backgroundImage || ""
);

const backdropOptions = [
  { label: "冬日雪夜极光", value: "winter" },
  { label: "听雨夜景光斑", value: "rainy" },
  { label: "暗夜雨海", value: "rainy-sea" },
  { label: "深海焦散光束", value: "water" },
  { label: "深空星云流星", value: "planet" },
  { label: "经典封面流光", value: "classic" },
  { label: "图片背景（自定义 / 预制）", value: "image" },
];

const particleOptions = [
  { label: "三层雪花晶簇", value: "snow" },
  { label: "细雨 + 玻璃水珠 + 溅花", value: "rain" },
  { label: "虹彩折射气泡", value: "bubbles" },
  { label: "星尘微粒与星芒", value: "stardust" },
  { label: "关闭粒子", value: "none" },
];

const progressOptions = [
  { label: "冰裂雪脊 + 旋转雪花", value: "winter" },
  { label: "雨涟流水 + 动态浪花", value: "rainy" },
  { label: "双波气泡玻璃管", value: "water" },
  { label: "星轨能量波 + 天体滑块", value: "planet" },
  { label: "经典简洁轨", value: "classic" },
];

const planetThumbOptions = [...MAIN_PLAYER_PLANET_THUMB_OPTIONS];

const buttonMatOptions = [
  { label: "真冰冻结霜", value: "frozen" },
  { label: "真液态玻璃（折射）", value: "liquid" },
  { label: "真磨砂玻璃（漫射）", value: "frosted" },
  { label: "原生无壳", value: "none" },
];

const coverFrameOptions = [
  { label: "磨砂玻璃（默认）", value: "frosted" },
  { label: "真液态玻璃", value: "liquid" },
];

function handleModeChange(mode: MainPlayerAppearanceMode) {
  void themeStore.setMainPlayerThemeMode(mode);
}

function handleApplyPreset(id: MainPlayerPresetId) {
  void themeStore.applyMainPlayerPreset(id);
}

function handleTriggerRainySeaLightning() {
  triggerRainySeaLightning();
}

function handleSlotChange(patch: Partial<MainPlayerThemeSlots>) {
  void themeStore.updateMainPlayerSlots(patch);
}

function handleSelectPlayerImage(url: string) {
  lyricStore.updateBackgroundSetting({ image: { url } });
}

function handleUpdatePlayerImage(patch: Partial<PlayerBackgroundConfig["image"]>) {
  lyricStore.updateBackgroundSetting({ image: patch });
}

function handleOptionChange(
  patch: Partial<
    Pick<
      MainPlayerThemeSetting,
      | "targetFps"
      | "backdropFps"
      | "progressFps"
      | "density"
      | "speed"
      | "mouseField"
      | "pauseFreeze"
      | "rainySeaLightningEnabled"
      | "rainySeaWindEnabled"
      | "rainySeaWindAngleDeg"
      | "rainySeaDropScale"
      | "rainySeaForegroundRain"
      | "coverFrameStyle"
    >
  >
) {
  void themeStore.updateMainPlayerOptions(patch);
}

function handleSaveCustom() {
  void themeStore.saveCustomMainPlayerPreset();
}

function handleApplyCustom(id: string) {
  void themeStore.applyCustomMainPlayerPreset(id);
}

function handleDeleteCustom(id: string) {
  void themeStore.deleteCustomMainPlayerPreset(id);
}

function handleReset() {
  void themeStore.resetMainPlayerTheme();
}
</script>

<style lang="scss" scoped>
@use "../setting/settingLayout.scss";

.mp-theme-settings {
  display: flex;
  flex-direction: column;
  min-width: 0;
  container-type: inline-size;
}

.mode-seg {
  display: inline-flex;
  padding: 3px;
  border-radius: 10px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  gap: 2px;
  flex-shrink: 0;
}

.seg-btn {
  padding: 5px 14px;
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

.preset-bar {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
}

.preset-winter .preset-bar {
  background: linear-gradient(90deg, #60a5fa, #e0f2fe);
}

.preset-rainy .preset-bar {
  background: linear-gradient(90deg, #0ea5e9, #818cf8);
}

.preset-water .preset-bar {
  background: linear-gradient(90deg, #06b6d4, #67e8f9);
}

.preset-planet .preset-bar {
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

.rainy-sea-slider-box {
  width: 180px;
  flex-shrink: 0;
}

.setting-item.is-disabled {
  opacity: 0.48;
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
