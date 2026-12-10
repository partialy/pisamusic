import type {
  RefreshedButtonMaterial,
  RefreshedPresetId,
  RefreshedProgressStyle,
  RefreshedTargetFps,
  RefreshedWeatherEffect,
} from "./types";

export type MainPlayerAppearanceMode = "classic" | "refreshed";
export type MainPlayerBackdropId = "winter" | "rainy" | "water" | "planet" | "classic";
export type MainPlayerPlanetThumbShape = "saturn" | "moon" | "sun" | "star" | "comet" | "nebula";

export interface MainPlayerThemeSlots {
  backdrop: MainPlayerBackdropId;
  particles: RefreshedWeatherEffect;
  progressStyle: RefreshedProgressStyle;
  planetThumb: MainPlayerPlanetThumbShape;
  buttonMaterial: RefreshedButtonMaterial;
  tint: string;
}

export interface MainPlayerBuiltinPreset extends MainPlayerThemeSlots {
  id: RefreshedPresetId;
  name: string;
  description: string;
}

export interface CustomMainPlayerPreset {
  id: string;
  name: string;
  slots: MainPlayerThemeSlots;
  createdAt: number;
}

export interface MainPlayerThemeSetting extends MainPlayerThemeSlots {
  /** 独立于业务界面的外观模式：经典（复用现有背景/进度/按钮）或焕新 */
  mode: MainPlayerAppearanceMode;
  /** 内置套装 id / "custom" / "custom:<ts>" */
  activePresetId: string;
  /** 粒子与波纹帧率上限（默认 120） */
  targetFps: RefreshedTargetFps;
  /** 主播放器背景画布帧率上限（默认 30） */
  backdropFps: RefreshedTargetFps;
  /** 主播放器主题进度条帧率上限（默认 60） */
  progressFps: RefreshedTargetFps;
  /** 粒子密度百分比（20..120） */
  density: number;
  /** 动画速率百分比（30..180） */
  speed: number;
  /** 点击/拖曳背景触发波纹特效 */
  clickRipple: boolean;
  /** 鼠标风场与气泡流体推开 */
  mouseField: boolean;
  /** 暂停播放时冻结动效 */
  pauseFreeze: boolean;
  /** 主播放器独立个人自定义搭配列表 */
  customPresets: CustomMainPlayerPreset[];
}
