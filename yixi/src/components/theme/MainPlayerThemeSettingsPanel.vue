<template>
  <div class="mp-theme-settings">
    <!-- 0. 快捷套装与个人混搭 -->
    <SettingSection
      title="主播放器主题套装"
      description="一键切换全屏主播放器视觉套装，或保存你的自由混搭方案（最多 12 套）。"
    >
      <div class="setting-item single-column">
        <div class="setting-info">
          <div data-setting-id="player-theme-presets" class="setting-title">内置预设套装</div>
          <div class="setting-desc">包含雪夜、雨窗、暗夜雨海、深海、星轨与封面流光 6 套快捷预设。</div>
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

      <ThemePresetManager
        data-setting-id="player-theme-custom"
        :presets="cfg.customPresets"
        :active-preset-id="cfg.activePresetId"
        :max-count="MAX_CUSTOM_MAIN_PLAYER_PRESETS"
        placeholder="输入主播放器套装名称（留空自动生成）"
        @save="handleSaveCustom"
        @apply="handleApplyCustom"
        @overwrite="handleOverwriteCustom"
        @rename="handleRenameCustom"
        @delete="handleDeleteCustom"
        @reset="handleReset"
      />
    </SettingSection>

    <!-- 1. 模块：背景氛围 -->
    <SettingSection
      title="背景氛围"
      description="独立选择动态氛围画布、封面流光、封面动态或图片壁纸。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-backdrop" class="setting-title">背景类型</div>
          <div class="setting-desc">支持雪夜极光、雨窗夜景、暗夜雨海、深海、星云、封面取色流光或图片壁纸。</div>
        </div>
        <n-select
          data-setting-id="player-background"
          class="slot-select"
          :value="normalizedBackdrop"
          :options="backdropOptions"
          @update:value="(v) => handleSlotChange({ backdrop: v })"
        />
      </div>

      <!-- 图片壁纸细项 -->
      <RefreshedImageBackdropControls
        v-if="normalizedBackdrop === 'image'"
        :image-url="playerEffectiveImageUrl"
        :blur="playerImageCfg.blur"
        :brightness="playerImageCfg.brightness"
        :mask="playerImageCfg.mask"
        description="独立选用预制壁纸或本地图片替换主播放器底图，保留粒子、进度条与光学玻璃控件。"
        @select-image="handleSelectPlayerImage"
        @update:blur="(v) => handleUpdatePlayerImage({ blur: v })"
        @update:brightness="(v) => handleUpdatePlayerImage({ brightness: v })"
        @update:mask="(v) => handleUpdatePlayerImage({ mask: v })"
      />

      <!-- 封面流光 / 动态背景细项 -->
      <template v-else-if="normalizedBackdrop === 'flow' || normalizedBackdrop === 'dynamic'">
        <div class="setting-item">
          <div class="setting-info">
            <div class="setting-title">流动速度</div>
            <div class="setting-desc">
              {{ normalizedBackdrop === "dynamic" ? "0 为停止流动。" : "以 1 倍为基准调整运动速度。" }}
            </div>
          </div>
          <n-input-number
            class="slot-select"
            :value="coverMotionCfg.speed"
            :min="normalizedBackdrop === 'dynamic' ? 0 : 0.5"
            :max="normalizedBackdrop === 'dynamic' ? 4 : 2"
            :step="0.1"
            @update:value="(v) => handleUpdateCoverMotion({ speed: v ?? defaultCoverMotion.speed })"
          />
        </div>

        <template v-if="normalizedBackdrop === 'flow'">
          <div v-for="ctrl in flowControls" :key="ctrl.key" class="setting-item">
            <div class="setting-info">
              <div class="setting-title">{{ ctrl.title }}</div>
            </div>
            <SettingAdjustment
              :value="lyricBgCfg.flow[ctrl.key]"
              :label="ctrl.title"
              @update:value="(v) => lyricStore.updateBackgroundSetting({ flow: { [ctrl.key]: v } })"
            />
          </div>

          <div class="setting-item">
            <div class="setting-info">
              <div class="setting-title">色彩风格</div>
            </div>
            <n-select
              class="slot-select"
              :value="lyricBgCfg.flow.colorMode"
              :options="flowColorOptions"
              @update:value="(v) => lyricStore.updateBackgroundSetting({ flow: { colorMode: v } })"
            />
          </div>
        </template>

        <template v-else>
          <div class="setting-item">
            <div class="setting-info">
              <div class="setting-title">背景亮度</div>
            </div>
            <SettingAdjustment
              :value="lyricBgCfg.dynamic.brightness"
              label="动态背景亮度"
              @update:value="(v) => lyricStore.updateBackgroundSetting({ dynamic: { brightness: v } })"
            />
          </div>

          <div class="setting-item">
            <div class="setting-info">
              <div class="setting-title">遮罩强度</div>
            </div>
            <SettingAdjustment
              :value="lyricBgCfg.dynamic.mask"
              :max="80"
              label="动态背景遮罩强度"
              @update:value="(v) => lyricStore.updateBackgroundSetting({ dynamic: { mask: v } })"
            />
          </div>
        </template>

        <div class="setting-item">
          <div class="setting-info">
            <div class="setting-title">流光动画帧率</div>
            <div class="setting-desc">较高帧率会增加图形资源占用。</div>
          </div>
          <div class="fps-pills">
            <button
              v-for="fps in coverMotionFpsOptions"
              :key="fps"
              type="button"
              class="fps-pill"
              :class="{ active: coverMotionCfg.fps === fps }"
              @click="handleUpdateCoverMotion({ fps })"
            >
              {{ fps }}
            </button>
          </div>
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div class="setting-title">渲染清晰度</div>
          </div>
          <n-select
            class="slot-select"
            :value="coverMotionCfg.scale"
            :options="coverScaleOptions"
            @update:value="(v) => handleUpdateCoverMotion({ scale: v })"
          />
        </div>

        <div class="setting-item">
          <div class="setting-info">
            <div class="setting-title">暂停时继续流动</div>
            <div class="setting-desc">关闭时暂停音乐会保留当前画面，恢复播放后继续。</div>
          </div>
          <n-switch
            :value="coverMotionCfg.continueWhenPaused"
            @update:value="(v) => handleUpdateCoverMotion({ continueWhenPaused: v })"
          />
        </div>
      </template>

      <!-- 暗夜雨海专属参数 -->
      <template v-else-if="normalizedBackdrop === 'rainy-sea'">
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

      <!-- 动态氛围画布帧率 -->
      <div v-if="themeStore.hasMainPlayerDynamicBackdrop" class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-backdrop-fps" class="setting-title">背景画布帧率</div>
          <div class="setting-desc">独立调节氛围背景画布的刷新上限（默认 30 FPS）。</div>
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

    <!-- 2. 模块：精细粒子层 -->
    <SettingSection
      title="精细粒子层"
      description="独立叠加三层雪晶、玻璃雨珠、虹彩气泡或星尘微芒。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-particles" class="setting-title">粒子特效类型</div>
          <div class="setting-desc">支持三层雪晶、玻璃雨珠溅花、虹彩气泡或星尘微芒。</div>
        </div>
        <n-select
          class="slot-select"
          :value="cfg.particles"
          :options="particleOptions"
          @update:value="(v) => handleSlotChange({ particles: v })"
        />
      </div>

      <template v-if="cfg.particles !== 'none' || normalizedBackdrop === 'rainy-sea'">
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
            <div class="setting-desc">调节粒子飘落/上升与波纹速率（30%-180%）。</div>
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
            <div data-setting-id="player-theme-fps" class="setting-title">粒子与波纹帧率上限</div>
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
      </template>
    </SettingSection>

    <!-- 3. 模块：主题进度条 -->
    <SettingSection
      title="主题进度条"
      description="单独配置主播放器进度条风格与天体指示器。"
    >
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-progress" class="setting-title">进度条样式</div>
          <div class="setting-desc">支持冰裂雪脊雪花、雨涟动态浪花、气泡水波管、深空星轨与经典简洁轨。</div>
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

      <div v-if="cfg.progressStyle !== 'classic'" class="setting-item">
        <div class="setting-info">
          <div data-setting-id="player-theme-progress-fps" class="setting-title">主题进度条帧率</div>
          <div class="setting-desc">控制主题进度条动效的刷新上限（默认 60 FPS）。</div>
        </div>
        <div class="fps-pills">
          <button
            v-for="fps in REFRESHED_TARGET_FPS_OPTIONS"
            :key="fps"
            type="button"
            class="fps-pill"
            :class="{ active: cfg.progressFps === fps }"
            @click="handleOptionChange({ progressFps: fps })"
          >
            {{ fps }}
          </button>
        </div>
      </div>
    </SettingSection>

    <!-- 4. 模块：控件与封面材质 -->
    <SettingSection
      title="控件与封面材质"
      description="设置控制按钮玻璃材质、大封面框样式与点睛配色。"
    >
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
          <div class="setting-desc">用于进度条辉光、星轨天体与点击波纹点睛。</div>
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
    </SettingSection>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NInputNumber, NSelect, NSlider, NSwitch } from "naive-ui";
import AppColorPicker from "@/components/common/AppColorPicker.vue";
import SettingSection from "@/components/setting/SettingSection.vue";
import SettingAdjustment from "@/components/setting/SettingAdjustment.vue";
import RefreshedImageBackdropControls from "@/components/theme/RefreshedImageBackdropControls.vue";
import ThemePresetManager from "@/components/theme/ThemePresetManager.vue";
import { useLyricStore } from "@/store/lyricStore";
import { useThemeStore } from "@/store/theme";
import { getDefaultBackgroundConfig, type PlayerBackgroundConfig } from "@/playerBackground/backgroundConfig";
import {
  MAIN_PLAYER_BUILTIN_PRESETS,
  MAIN_PLAYER_PLANET_THUMB_OPTIONS,
  MAX_CUSTOM_MAIN_PLAYER_PRESETS,
} from "@/theme/refreshed/mainPlayerPresets";
import {
  REFRESHED_TARGET_FPS_OPTIONS,
  REFRESHED_TINT_SWATCHES,
} from "@/theme/refreshed/presets";
import { triggerRainySeaLightning } from "@/theme/refreshed/rainySeaEngine";
import type {
  MainPlayerBackdropId,
  MainPlayerPresetExtras,
  MainPlayerPresetId,
  MainPlayerThemeSetting,
  MainPlayerThemeSlots,
} from "@/theme/refreshed/mainPlayerTypes";

const themeStore = useThemeStore();
const lyricStore = useLyricStore();
const cfg = computed(() => themeStore.mainPlayerTheme);
const normalizedBackdrop = computed<MainPlayerBackdropId>(() =>
  cfg.value.backdrop === "classic" ? "flow" : cfg.value.backdrop
);
const lyricBgCfg = computed(() => lyricStore.setting.background);
const playerImageCfg = computed(() => lyricStore.setting.background.image);
const playerEffectiveImageUrl = computed(
  () => playerImageCfg.value.url || themeStore.backgroundImage || ""
);

const defaultBg = getDefaultBackgroundConfig();
const coverMotionCfg = computed(() =>
  normalizedBackdrop.value === "dynamic" ? lyricBgCfg.value.dynamic : lyricBgCfg.value.flow
);
const defaultCoverMotion = computed(() =>
  normalizedBackdrop.value === "dynamic" ? defaultBg.dynamic : defaultBg.flow
);

const backdropOptions = [
  { label: "冬日雪夜极光", value: "winter" },
  { label: "听雨夜景光斑", value: "rainy" },
  { label: "暗夜雨海", value: "rainy-sea" },
  { label: "深海焦散光束", value: "water" },
  { label: "深空星云流星", value: "planet" },
  { label: "封面流光", value: "flow" },
  { label: "封面动态", value: "dynamic" },
  { label: "图片壁纸（自定义 / 预制）", value: "image" },
];

const flowControls = [
  { key: "amplitude", title: "运动幅度" },
  { key: "intensity", title: "流光强度" },
  { key: "brightness", title: "亮度" },
  { key: "saturation", title: "饱和度" },
] as const;
const flowColorOptions = [
  { label: "跟随封面", value: "cover" },
  { label: "柔和", value: "soft" },
  { label: "鲜艳", value: "vivid" },
];
const coverMotionFpsOptions = [30, 60, 120] as const;
const coverScaleOptions = [0.25, 0.5, 0.75, 1].map((value) => ({
  label: `${value * 100}%`,
  value,
}));

const particleOptions = [
  { label: "关闭粒子", value: "none" },
  { label: "三层雪花晶簇", value: "snow" },
  { label: "细雨 + 玻璃水珠 + 溅花", value: "rain" },
  { label: "虹彩折射气泡", value: "bubbles" },
  { label: "星尘微粒与星芒", value: "stardust" },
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
  { label: "原生无壳", value: "none" },
  { label: "真磨砂玻璃（漫射）", value: "frosted" },
  { label: "真液态玻璃（折射）", value: "liquid" },
  { label: "真冰冻结霜", value: "frozen" },
];

const coverFrameOptions = [
  { label: "磨砂玻璃（默认）", value: "frosted" },
  { label: "真液态玻璃", value: "liquid" },
];

function buildPlayerBgExtras(): MainPlayerPresetExtras {
  const bg = lyricStore.setting.background;
  return {
    backgroundImage: { ...bg.image },
    backgroundFlow: { ...bg.flow },
    backgroundDynamic: { ...bg.dynamic },
  };
}

function applyPlayerBgExtras(extras?: MainPlayerPresetExtras) {
  if (!extras) return;
  if (extras.backgroundImage) {
    lyricStore.updateBackgroundSetting({ image: extras.backgroundImage });
  }
  if (extras.backgroundFlow) {
    lyricStore.updateBackgroundSetting({ flow: extras.backgroundFlow });
  }
  if (extras.backgroundDynamic) {
    lyricStore.updateBackgroundSetting({ dynamic: extras.backgroundDynamic });
  }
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

function handleUpdateCoverMotion(patch: Partial<PlayerBackgroundConfig["dynamic"]>) {
  if (normalizedBackdrop.value === "dynamic") {
    lyricStore.updateBackgroundSetting({ dynamic: patch });
  } else {
    lyricStore.updateBackgroundSetting({ flow: patch });
  }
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

function handleSaveCustom(name: string) {
  void themeStore.saveCustomMainPlayerPreset(name || undefined, buildPlayerBgExtras());
}

async function handleApplyCustom(id: string) {
  const extras = await themeStore.applyCustomMainPlayerPreset(id);
  applyPlayerBgExtras(extras);
}

function handleOverwriteCustom(id: string) {
  void themeStore.updateCustomMainPlayerPreset(id, buildPlayerBgExtras());
}

function handleRenameCustom(id: string, name: string) {
  void themeStore.renameCustomMainPlayerPreset(id, name);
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

.preset-rainy-sea .preset-bar {
  background: linear-gradient(90deg, #38bdf8, #1e3a8a);
}

.preset-water .preset-bar {
  background: linear-gradient(90deg, #06b6d4, #67e8f9);
}

.preset-planet .preset-bar {
  background: linear-gradient(90deg, #8b5cf6, #f59e0b);
}

.preset-cover-flow .preset-bar {
  background: linear-gradient(90deg, #38bdf8, #a78bfa);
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
</style>
