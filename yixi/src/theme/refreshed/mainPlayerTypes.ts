import type {
  RefreshedButtonMaterial,
  RefreshedPresetId,
  RefreshedProgressStyle,
  RefreshedTargetFps,
  RefreshedWeatherEffect,
} from "./types";

export type MainPlayerAppearanceMode = "classic" | "refreshed";
export type MainPlayerBackdropId = "winter" | "rainy" | "water" | "planet" | "rainy-sea" | "classic" | "image";
export type MainPlayerPresetId = RefreshedPresetId | "rainy-sea";
export type MainPlayerPlanetThumbShape = "saturn" | "moon" | "sun" | "star" | "comet" | "nebula";
export type MainPlayerCoverFrameStyle = "frosted" | "liquid";

export interface MainPlayerThemeSlots {
  backdrop: MainPlayerBackdropId;
  particles: RefreshedWeatherEffect;
  progressStyle: RefreshedProgressStyle;
  planetThumb: MainPlayerPlanetThumbShape;
  buttonMaterial: RefreshedButtonMaterial;
  tint: string;
}

export interface MainPlayerBuiltinPreset extends MainPlayerThemeSlots {
  id: MainPlayerPresetId;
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
  /** 鼠标风场与气泡流体推开 */
  mouseField: boolean;
  /** 暂停播放时冻结动效 */
  pauseFreeze: boolean;
  /** 暗夜雨海：云间闪电开关（默认 true） */
  rainySeaLightningEnabled: boolean;
  /** 暗夜雨海：自然风力开关（默认 true） */
  rainySeaWindEnabled: boolean;
  /** 暗夜雨海：风向与倾角（-28..+28°，默认 +10°） */
  rainySeaWindAngleDeg: number;
  /** 暗夜雨海：雨滴大小倍率（0.5..2.0，默认 1.0） */
  rainySeaDropScale: number;
  /** 暗夜雨海：歌词前景雨丝开关（默认 true） */
  rainySeaForegroundRain: boolean;
  /** 主播放器大封面外框材质（默认磨砂，可选高透液态玻璃） */
  coverFrameStyle: MainPlayerCoverFrameStyle;
  /** 主播放器独立个人自定义搭配列表 */
  customPresets: CustomMainPlayerPreset[];
}
