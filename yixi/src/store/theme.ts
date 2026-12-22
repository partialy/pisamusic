import demoBg from "@/assets/bg/demo.webp";
import anime01Bg from "@/assets/bg/anime-01-coastal-dusk.webp";
import anime02Bg from "@/assets/bg/anime-02-rainy-window.webp";
import anime03Bg from "@/assets/bg/anime-03-summer-breeze.webp";
import anime04Bg from "@/assets/bg/anime-04-moonlit-vinyl.webp";
import anime05Bg from "@/assets/bg/anime-05-autumn-riverside.webp";
import art01Bg from "@/assets/bg/art-01-watercolor-waterside.webp";
import art02Bg from "@/assets/bg/art-02-paper-mountain-nocturne.webp";
import art03Bg from "@/assets/bg/art-03-clay-listening-room.webp";
import art04Bg from "@/assets/bg/art-04-ink-distant-sails.webp";
import art05Bg from "@/assets/bg/art-05-film-lakeside-evening.webp";
import art06Bg from "@/assets/bg/art-06-minimal-dune-rhythm.webp";
import art07Bg from "@/assets/bg/art-07-dream-starlit-ocean.webp";
import landscape01Bg from "@/assets/bg/landscape-01-misty-lake.webp";
import landscape02Bg from "@/assets/bg/landscape-02-gentle-tide.webp";
import landscape03Bg from "@/assets/bg/landscape-03-forest-stream.webp";
import landscape04Bg from "@/assets/bg/landscape-04-spring-hills.webp";
import landscape05Bg from "@/assets/bg/landscape-05-winter-nocturne.webp";
import sky01Bg from "@/assets/bg/sky-01-cloud-piano.webp";
import sky02Bg from "@/assets/bg/sky-02-rainforest-lantern.webp";
import sky03Bg from "@/assets/bg/sky-03-starlit-flight.webp";
import skyRainforestBg from "@/assets/bg/sky-rainforest-loop-source.webp";
import electronAPI, { cloneForIpc } from "@/utils/electron";
import { analyzeImageBrightness, type ImageColorAnalysis } from "@/utils/imageColor";
import { applyThemeRuntime as applyThemeRuntimeToDom } from "@/theme/applyThemeRuntime";
import { createNaiveThemeOverrides, resolveNaiveTheme } from "@/theme/naiveThemeAdapter";
import { resolveThemeProfile } from "@/theme/resolveThemeProfile";
import type { BackgroundMode, ThemeRuntimeProfile, ActiveThemeStyle, ResolvedColorScheme, GradientDirection } from "@/theme/types";
import {
  DEFAULT_ACCENT_COLOR,
  DEFAULT_GRADIENT_DIRECTION,
  DEFAULT_LIGHT_GRADIENT_COLORS,
  MAX_GRADIENT_COLOR_COUNT,
  isGradientDirection,
  normalizeGradientColors,
  normalizeHexColor,
  resolveColorBackground,
} from "@/theme/gradientThemeAdapter";
import {
  DEFAULT_STARTUP_ANIMATION_STYLE,
  normalizeStartupAnimationStyle,
  type StartupAnimationStyle,
} from "@/startup/startupAnimationOptions";
import {
  DEFAULT_PAGE_TRANSITION_STYLE,
  normalizePageTransitionStyle,
  type PageTransitionStyle,
} from "@/theme/pageTransitionOptions";
import {
  REFRESHED_DEFAULT_MIGRATION_VERSION,
  createDefaultRefreshedSetting,
  isWindowDynamicBackdrop,
} from "@/theme/refreshed/presets";
import {
  applyBuiltinPresetToSetting,
  applyCustomPresetToSetting,
  deleteCustomPresetFromSetting,
  normalizeDensity,
  normalizeImageMask,
  normalizeTargetFps,
  patchRefreshedSlots,
  renameCustomPresetInSetting,
  resolveOneTimeRefreshedDefaultMigration,
  saveCustomPresetToSetting,
  updateCustomPresetInSetting,
} from "@/theme/refreshed/configPolicy";
import { createDefaultMainPlayerThemeSetting } from "@/theme/refreshed/mainPlayerPresets";
import {
  applyMainPlayerBuiltinPreset,
  applyMainPlayerCustomPreset,
  deleteMainPlayerCustomPreset,
  normalizeMainPlayerDensity,
  normalizeMainPlayerSpeed,
  normalizeMainPlayerThemeSetting,
  normalizeRainySeaDropScale,
  normalizeRainySeaWindAngle,
  patchMainPlayerSlots,
  renameMainPlayerCustomPreset,
  saveMainPlayerCustomPreset,
  updateMainPlayerCustomPreset,
} from "@/theme/refreshed/mainPlayerPolicy";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";
import type {
  MainPlayerAppearanceMode,
  MainPlayerPresetExtras,
  MainPlayerPresetId,
  MainPlayerThemeSetting,
  MainPlayerThemeSlots,
} from "@/theme/refreshed/mainPlayerTypes";
import type {
  RefreshedBackdropId,
  RefreshedPresetId,
  RefreshedTargetFps,
  RefreshedThemeSetting,
  RefreshedThemeSlots,
  WindowThemePresetExtras,
} from "@/theme/refreshed/types";
import type { GlobalTheme, GlobalThemeOverrides } from "naive-ui";
import { computed, ref } from "vue";
import { defineStore } from "pinia";

export type ThemeMode = "light" | "dark" | "system";
export type ResolvedThemeMode = "light" | "dark";
export type { GradientDirection };
export type { BackgroundMode, ThemeRuntimeProfile, ActiveThemeStyle, ResolvedColorScheme };

export interface PresetBackgroundImage {
  id: string;
  name: string;
  url: string;
}

export const PRESET_BACKGROUND_IMAGES: PresetBackgroundImage[] = [
  { id: "anime-01", name: "海岸黄昏", url: anime01Bg },
  { id: "anime-02", name: "雨窗静谧", url: anime02Bg },
  { id: "anime-03", name: "夏日微风", url: anime03Bg },
  { id: "anime-04", name: "月下黑胶", url: anime04Bg },
  { id: "anime-05", name: "秋日水畔", url: anime05Bg },
  { id: "art-01", name: "水彩水岸", url: art01Bg },
  { id: "art-02", name: "纸雕夜山", url: art02Bg },
  { id: "art-03", name: "陶土音室", url: art03Bg },
  { id: "art-04", name: "水墨远帆", url: art04Bg },
  { id: "art-05", name: "胶片暮色", url: art05Bg },
  { id: "art-06", name: "极简沙丘", url: art06Bg },
  { id: "art-07", name: "梦幻星海", url: art07Bg },
  { id: "landscape-01", name: "晨雾薄湖", url: landscape01Bg },
  { id: "landscape-02", name: "静谧潮汐", url: landscape02Bg },
  { id: "landscape-03", name: "林间清泉", url: landscape03Bg },
  { id: "landscape-04", name: "春意山峦", url: landscape04Bg },
  { id: "landscape-05", name: "冬日夜影", url: landscape05Bg },
  { id: "sky-01", name: "云端琴键", url: sky01Bg },
  { id: "sky-02", name: "雨林暖灯", url: sky02Bg },
  { id: "sky-03", name: "星空飞掠", url: sky03Bg },
  { id: "sky-rainforest", name: "雨林秘境", url: skyRainforestBg },
  { id: "demo", name: "经典壁纸", url: demoBg },
];

export type AppThemeSetting = {
  mode: ThemeMode;
  accentColor: string;
  followSongAccent: boolean;
  colorfulProgressBar?: boolean;
  colorfulProgressColors?: string[];
  logoAnimation?: boolean;
  startupAnimation?: StartupAnimationStyle;
  pageTransition?: PageTransitionStyle;
  autoBackground: boolean;
  gradientDirection: GradientDirection;
  gradientColors: string[];
  backgroundMode?: BackgroundMode;
  backgroundImage?: string;
  customBackgroundImage?: string;
  backgroundBlur?: number;
  backgroundBrightness?: number;
  refreshed?: RefreshedThemeSetting;
  refreshedDefaultMigrationVersion?: number;
  mainPlayerTheme?: MainPlayerThemeSetting;
  perfPanelEnabled?: boolean;
};

const THEME_SETTING_KEY = "app-theme";
const DEFAULT_BACKGROUND_MODE: BackgroundMode = "refreshed";
const DEFAULT_BACKGROUND_IMAGE = PRESET_BACKGROUND_IMAGES[0].url;
const DEFAULT_BACKGROUND_BLUR = 0;
const DEFAULT_BACKGROUND_BRIGHTNESS = 100;
const DEFAULT_COLORFUL_PROGRESS_COLORS: [string, string, string] = [
  "#20b46b",
  "#38bdf8",
  "#a78bfa",
];

const DEFAULT_THEME: AppThemeSetting = {
  mode: "system",
  accentColor: DEFAULT_ACCENT_COLOR,
  followSongAccent: false,
  colorfulProgressBar: false,
  colorfulProgressColors: [...DEFAULT_COLORFUL_PROGRESS_COLORS],
  logoAnimation: true,
  startupAnimation: DEFAULT_STARTUP_ANIMATION_STYLE,
  pageTransition: DEFAULT_PAGE_TRANSITION_STYLE,
  autoBackground: false,
  gradientDirection: DEFAULT_GRADIENT_DIRECTION,
  gradientColors: DEFAULT_LIGHT_GRADIENT_COLORS,
  backgroundMode: DEFAULT_BACKGROUND_MODE,
  backgroundImage: DEFAULT_BACKGROUND_IMAGE,
  customBackgroundImage: "",
  backgroundBlur: DEFAULT_BACKGROUND_BLUR,
  backgroundBrightness: DEFAULT_BACKGROUND_BRIGHTNESS,
};

export const useThemeStore = defineStore("theme", () => {
  const mode = ref<ThemeMode>(DEFAULT_THEME.mode);
  const accentColor = ref(DEFAULT_THEME.accentColor);
  const followSongAccent = ref(DEFAULT_THEME.followSongAccent);
  const colorfulProgressBar = ref(Boolean(DEFAULT_THEME.colorfulProgressBar));
  const colorfulProgressColors = ref<string[]>([...DEFAULT_COLORFUL_PROGRESS_COLORS]);
  const logoAnimation = ref(Boolean(DEFAULT_THEME.logoAnimation));
  const startupAnimation = ref<StartupAnimationStyle>(DEFAULT_STARTUP_ANIMATION_STYLE);
  const pageTransition = ref<PageTransitionStyle>(DEFAULT_PAGE_TRANSITION_STYLE);
  const pageTransitionEnabled = computed(() => pageTransition.value !== "none");
  const autoBackground = ref(DEFAULT_THEME.autoBackground);
  const gradientDirection = ref<GradientDirection>(DEFAULT_THEME.gradientDirection);
  const gradientColors = ref<string[]>([...DEFAULT_THEME.gradientColors]);
  const backgroundMode = ref<BackgroundMode>(DEFAULT_THEME.backgroundMode ?? "refreshed");
  const backgroundImage = ref<string>(DEFAULT_THEME.backgroundImage ?? DEFAULT_BACKGROUND_IMAGE);
  const customBackgroundImage = ref<string>(DEFAULT_THEME.customBackgroundImage ?? "");
  const backgroundBlur = ref<number>(DEFAULT_THEME.backgroundBlur ?? DEFAULT_BACKGROUND_BLUR);
  const backgroundBrightness = ref<number>(
    DEFAULT_THEME.backgroundBrightness ?? DEFAULT_BACKGROUND_BRIGHTNESS
  );
  const refreshed = ref<RefreshedThemeSetting>(createDefaultRefreshedSetting());
  const refreshedDefaultMigrationVersion = ref<number>(REFRESHED_DEFAULT_MIGRATION_VERSION);
  const mainPlayerTheme = ref<MainPlayerThemeSetting>(createDefaultMainPlayerThemeSetting());
  const perfPanelEnabled = ref(false);
  const isRefreshedMode = computed(() => backgroundMode.value === "refreshed");
  const isMainPlayerRefreshed = computed(() => true);
  const hasWindowDynamicBackdrop = computed(() =>
    isWindowDynamicBackdrop(refreshed.value.backdrop)
  );
  const hasWindowWeather = computed(() => refreshed.value.weatherEffect !== "none");
  const hasWindowThemeProgress = computed(
    () =>
      refreshed.value.progressStyle !== "classic" &&
      refreshed.value.progressStyle !== "colorful"
  );
  const hasWindowBarGlassFx = computed(
    () =>
      refreshed.value.barSurface !== "classic" ||
      refreshed.value.weatherEffect !== "none"
  );
  const hasWindowCanvasEngine = computed(
    () =>
      hasWindowDynamicBackdrop.value ||
      hasWindowWeather.value ||
      hasWindowThemeProgress.value ||
      hasWindowBarGlassFx.value
  );
  const needsWindowGlassFilters = computed(
    () =>
      refreshed.value.barSurface === "liquid" ||
      refreshed.value.barButtonMaterial === "liquid"
  );
  const hasMainPlayerDynamicBackdrop = computed(() => {
    const bg = mainPlayerTheme.value.backdrop;
    return (
      bg === "winter" ||
      bg === "rainy" ||
      bg === "rainy-sea" ||
      bg === "water" ||
      bg === "planet"
    );
  });
  const hasMainPlayerCanvasEngine = computed(
    () =>
      hasMainPlayerDynamicBackdrop.value ||
      mainPlayerTheme.value.particles !== "none" ||
      mainPlayerTheme.value.progressStyle !== "classic"
  );
  const needsMainPlayerGlassFilters = computed(
    () =>
      mainPlayerTheme.value.buttonMaterial === "liquid" ||
      mainPlayerTheme.value.coverFrameStyle === "liquid"
  );
  const imageIsDark = ref(false);
  const imageAnalysis = ref<ImageColorAnalysis | null>(null);
  const systemDark = ref(false);
  const initialized = ref(false);
  let mediaQuery: MediaQueryList | null = null;
  let brightnessToken = 0;

  const runtimeProfile = computed<ThemeRuntimeProfile>(() =>
    resolveThemeProfile({
      mode: mode.value,
      systemDark: systemDark.value,
      backgroundMode: backgroundMode.value,
      imageIsDark: imageIsDark.value,
    })
  );

  const resolvedColorScheme = computed(() => runtimeProfile.value.colorScheme);
  const surfaceScheme = computed(() => runtimeProfile.value.surfaceScheme);
  const resolvedMode = computed<ResolvedThemeMode>(() => runtimeProfile.value.surfaceScheme);

  const naiveTheme = computed<GlobalTheme | null>(() =>
    resolveNaiveTheme(runtimeProfile.value)
  );

  const effectiveAccentColor = computed(() =>
    backgroundMode.value === "refreshed"
      ? normalizeHexColor(refreshed.value.tint, DEFAULT_ACCENT_COLOR)
      : normalizeHexColor(accentColor.value, DEFAULT_ACCENT_COLOR)
  );

  const naiveThemeOverrides = computed<GlobalThemeOverrides>(() => {
    return createNaiveThemeOverrides(
      runtimeProfile.value,
      effectiveAccentColor.value,
      getRuntimeGradientColors()
    );
  });

  async function refreshImageBrightness() {
    if (backgroundMode.value !== "image") return;
    const currentToken = ++brightnessToken;
    const currentUrl = backgroundImage.value || customBackgroundImage.value || DEFAULT_BACKGROUND_IMAGE;
    if (!currentUrl) return;

    try {
      const analysis = await analyzeImageBrightness(currentUrl);
      if (currentToken !== brightnessToken) return;
      imageIsDark.value = analysis.isDark;
      imageAnalysis.value = analysis;
      applyRuntimeTheme();
    } catch (error) {
      console.warn("Failed to sample image brightness:", error);
    }
  }

  async function init() {
    if (initialized.value) return;
    initialized.value = true;
    setupSystemListener();

    const savedTheme = await electronAPI.getSetting<AppThemeSetting>(THEME_SETTING_KEY);
    const migratedTheme = savedTheme?.value ?? getLegacyTheme();
    const didMigrate = applyTheme(migratedTheme);
    if (backgroundMode.value === "image") {
      void refreshImageBrightness();
    }

    if (!savedTheme || didMigrate) {
      await persist();
    }
  }

  async function setMode(nextMode: ThemeMode) {
    mode.value = nextMode;
    applyRuntimeTheme();
    await persist();
  }

  async function setAccentColor(nextColor: string) {
    const normalized = normalizeHexColor(nextColor, DEFAULT_ACCENT_COLOR);
    accentColor.value = normalized;
    refreshed.value = {
      ...refreshed.value,
      tint: normalized,
    };
    applyRuntimeTheme();
    await persist();
  }

  async function resetAccentColor() {
    await setAccentColor(DEFAULT_ACCENT_COLOR);
  }

  async function setFollowSongAccent(enabled: boolean) {
    followSongAccent.value = enabled;
    await persist();
  }

  async function setColorfulProgressBar(enabled: boolean) {
    colorfulProgressBar.value = enabled;
    if (enabled) {
      refreshed.value = patchRefreshedSlots(refreshed.value, { progressStyle: "colorful" });
    } else if (refreshed.value.progressStyle === "colorful") {
      refreshed.value = patchRefreshedSlots(refreshed.value, { progressStyle: "classic" });
    }
    applyRuntimeTheme();
    await persist();
  }

  async function setColorfulProgressColor(index: number, nextColor: string) {
    if (index < 0 || index >= DEFAULT_COLORFUL_PROGRESS_COLORS.length) return;
    const next = normalizeColorfulProgressColors(colorfulProgressColors.value);
    next[index] = normalizeHexColor(nextColor, DEFAULT_COLORFUL_PROGRESS_COLORS[index]);
    colorfulProgressColors.value = next;
    applyRuntimeTheme();
    await persist();
  }

  async function setColorfulProgressColors(nextColors: string[]) {
    colorfulProgressColors.value = normalizeColorfulProgressColors(nextColors);
    applyRuntimeTheme();
    await persist();
  }

  async function resetColorfulProgressColors() {
    colorfulProgressColors.value = [...DEFAULT_COLORFUL_PROGRESS_COLORS];
    applyRuntimeTheme();
    await persist();
  }

  async function setLogoAnimation(enabled: boolean) {
    logoAnimation.value = enabled;
    await persist();
  }

  async function setStartupAnimation(style: StartupAnimationStyle) {
    startupAnimation.value = normalizeStartupAnimationStyle(style);
    await persist();
  }

  async function setPageTransition(style: PageTransitionStyle) {
    pageTransition.value = normalizePageTransitionStyle(style);
    await persist();
  }

  async function setAutoBackground(enabled: boolean) {
    autoBackground.value = enabled;
    applyRuntimeTheme();
    await persist();
  }

  async function setGradientDirection(direction: GradientDirection) {
    gradientDirection.value = isGradientDirection(direction)
      ? direction
      : DEFAULT_GRADIENT_DIRECTION;
    applyRuntimeTheme();
    await persist();
  }

  async function setGradientColor(index: number, nextColor: string) {
    if (index < 0 || index >= gradientColors.value.length) return;
    const colors = [...gradientColors.value];
    colors[index] = normalizeHexColor(nextColor, colors[index] ?? DEFAULT_ACCENT_COLOR);
    gradientColors.value = normalizeGradientColors(colors);
    applyRuntimeTheme();
    await persist();
  }

  async function setGradientColors(nextColors: string[]) {
    gradientColors.value = normalizeGradientColors(nextColors);
    applyRuntimeTheme();
    await persist();
  }

  async function addGradientColor() {
    if (gradientColors.value.length >= MAX_GRADIENT_COLOR_COUNT) return;
    const colors = [...gradientColors.value];
    colors.push(colors[colors.length - 1] ?? accentColor.value);
    gradientColors.value = normalizeGradientColors(colors);
    applyRuntimeTheme();
    await persist();
  }

  async function removeGradientColor(index: number) {
    if (gradientColors.value.length <= 2) return;
    gradientColors.value = normalizeGradientColors(
      gradientColors.value.filter((_, colorIndex) => colorIndex !== index)
    );
    applyRuntimeTheme();
    await persist();
  }

  async function resetBackground() {
    autoBackground.value = false;
    gradientDirection.value = DEFAULT_GRADIENT_DIRECTION;
    gradientColors.value = [...DEFAULT_LIGHT_GRADIENT_COLORS];
    applyRuntimeTheme();
    await persist();
  }

  function resolveBackgroundModeForBackdrop(backdrop: RefreshedBackdropId): BackgroundMode {
    if (backdrop === "color") return "color";
    if (backdrop === "image") return "image";
    return "refreshed";
  }

  function buildCurrentWindowExtras(): WindowThemePresetExtras {
    return {
      mode: mode.value,
      accentColor: normalizeHexColor(accentColor.value, DEFAULT_ACCENT_COLOR),
      followSongAccent: followSongAccent.value,
      colorfulProgressColors: normalizeColorfulProgressColors(colorfulProgressColors.value),
      autoBackground: autoBackground.value,
      gradientDirection: gradientDirection.value,
      gradientColors: normalizeGradientColors(gradientColors.value),
      backgroundImage: backgroundImage.value,
      backgroundBlur: backgroundBlur.value,
      backgroundBrightness: backgroundBrightness.value,
      imageMask: refreshed.value.imageMask,
      upperWeatherEnabled: refreshed.value.upperWeatherEnabled,
      pauseFreeze: refreshed.value.pauseFreeze,
      density: refreshed.value.density,
      targetFps: refreshed.value.targetFps,
      backdropFps: refreshed.value.backdropFps,
      barFxFps: refreshed.value.barFxFps,
    };
  }

  function applyWindowExtras(extras?: WindowThemePresetExtras) {
    if (!extras) return;
    if (isThemeMode(extras.mode)) mode.value = extras.mode;
    if (extras.accentColor) {
      accentColor.value = normalizeHexColor(extras.accentColor, DEFAULT_ACCENT_COLOR);
    }
    if (typeof extras.followSongAccent === "boolean") {
      followSongAccent.value = extras.followSongAccent;
    }
    if (Array.isArray(extras.colorfulProgressColors) && extras.colorfulProgressColors.length >= 3) {
      colorfulProgressColors.value = normalizeColorfulProgressColors(extras.colorfulProgressColors);
    }
    if (typeof extras.autoBackground === "boolean") {
      autoBackground.value = extras.autoBackground;
    }
    if (isGradientDirection(extras.gradientDirection)) {
      gradientDirection.value = extras.gradientDirection;
    }
    if (Array.isArray(extras.gradientColors) && extras.gradientColors.length >= 2) {
      gradientColors.value = normalizeGradientColors(extras.gradientColors);
    }
    if (typeof extras.backgroundImage === "string" && extras.backgroundImage) {
      backgroundImage.value = extras.backgroundImage;
    }
    if (typeof extras.backgroundBlur === "number" && Number.isFinite(extras.backgroundBlur)) {
      backgroundBlur.value = Math.max(0, Math.min(100, Math.round(extras.backgroundBlur)));
    }
    if (
      typeof extras.backgroundBrightness === "number" &&
      Number.isFinite(extras.backgroundBrightness)
    ) {
      backgroundBrightness.value = Math.max(
        0,
        Math.min(100, Math.round(extras.backgroundBrightness))
      );
    }
  }

  async function setBackgroundMode(nextMode: BackgroundMode) {
    backgroundMode.value =
      nextMode === "image" ? "image" : nextMode === "refreshed" ? "refreshed" : "color";
    if (backgroundMode.value === "color" && refreshed.value.backdrop !== "color") {
      refreshed.value = patchRefreshedSlots(refreshed.value, { backdrop: "color" });
    } else if (backgroundMode.value === "image" && refreshed.value.backdrop !== "image") {
      refreshed.value = patchRefreshedSlots(refreshed.value, { backdrop: "image" });
    } else if (
      backgroundMode.value === "refreshed" &&
      !isWindowDynamicBackdrop(refreshed.value.backdrop)
    ) {
      refreshed.value = patchRefreshedSlots(refreshed.value, { backdrop: "winter" });
    }
    if (backgroundMode.value === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function applyRefreshedPreset(presetId: RefreshedPresetId) {
    refreshed.value = applyBuiltinPresetToSetting(refreshed.value, presetId);
    backgroundMode.value = resolveBackgroundModeForBackdrop(refreshed.value.backdrop);
    colorfulProgressBar.value = refreshed.value.progressStyle === "colorful";
    accentColor.value = normalizeHexColor(refreshed.value.tint, DEFAULT_ACCENT_COLOR);
    if (backgroundMode.value === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function updateRefreshedSlots(patch: Partial<RefreshedThemeSlots>) {
    refreshed.value = patchRefreshedSlots(refreshed.value, patch);
    if (patch.backdrop !== undefined) {
      backgroundMode.value = resolveBackgroundModeForBackdrop(refreshed.value.backdrop);
    }
    if (patch.progressStyle !== undefined) {
      colorfulProgressBar.value = refreshed.value.progressStyle === "colorful";
    }
    if (patch.tint !== undefined) {
      accentColor.value = normalizeHexColor(refreshed.value.tint, DEFAULT_ACCENT_COLOR);
    }
    if (backgroundMode.value === "image" && patch.backdrop === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function updateRefreshedOptions(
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
    refreshed.value = {
      ...refreshed.value,
      upperWeatherEnabled:
        typeof patch.upperWeatherEnabled === "boolean"
          ? patch.upperWeatherEnabled
          : refreshed.value.upperWeatherEnabled,
      pauseFreeze:
        typeof patch.pauseFreeze === "boolean"
          ? patch.pauseFreeze
          : refreshed.value.pauseFreeze,
      density:
        patch.density !== undefined
          ? normalizeDensity(patch.density, refreshed.value.density)
          : refreshed.value.density,
      targetFps:
        patch.targetFps !== undefined
          ? normalizeTargetFps(patch.targetFps as RefreshedTargetFps, refreshed.value.targetFps)
          : refreshed.value.targetFps,
      backdropFps:
        patch.backdropFps !== undefined
          ? normalizeTargetFps(patch.backdropFps as RefreshedTargetFps, refreshed.value.backdropFps)
          : refreshed.value.backdropFps,
      barFxFps:
        patch.barFxFps !== undefined
          ? normalizeTargetFps(patch.barFxFps as RefreshedTargetFps, refreshed.value.barFxFps)
          : refreshed.value.barFxFps,
      imageMask:
        patch.imageMask !== undefined
          ? normalizeImageMask(patch.imageMask, refreshed.value.imageMask)
          : refreshed.value.imageMask,
    };
    applyRuntimeTheme();
    await persist();
  }

  async function saveCustomRefreshedPreset(name?: string) {
    refreshed.value = saveCustomPresetToSetting(
      refreshed.value,
      name,
      Date.now(),
      buildCurrentWindowExtras()
    );
    applyRuntimeTheme();
    await persist();
  }

  async function updateCustomRefreshedPreset(presetId: string) {
    refreshed.value = updateCustomPresetInSetting(
      refreshed.value,
      presetId,
      buildCurrentWindowExtras()
    );
    applyRuntimeTheme();
    await persist();
  }

  async function renameCustomRefreshedPreset(presetId: string, nextName: string) {
    refreshed.value = renameCustomPresetInSetting(refreshed.value, presetId, nextName);
    await persist();
  }

  async function applyCustomRefreshedPreset(presetId: string) {
    const target = refreshed.value.customPresets.find((item) => item.id === presetId);
    refreshed.value = applyCustomPresetToSetting(refreshed.value, presetId);
    applyWindowExtras(target?.extras);
    backgroundMode.value = resolveBackgroundModeForBackdrop(refreshed.value.backdrop);
    colorfulProgressBar.value = refreshed.value.progressStyle === "colorful";
    if (!target?.extras?.accentColor) {
      accentColor.value = normalizeHexColor(refreshed.value.tint, DEFAULT_ACCENT_COLOR);
    }
    if (backgroundMode.value === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function deleteCustomRefreshedPreset(presetId: string) {
    refreshed.value = deleteCustomPresetFromSetting(refreshed.value, presetId);
    applyRuntimeTheme();
    await persist();
  }

  async function resetRefreshedSetting() {
    const customPresets = refreshed.value.customPresets;
    refreshed.value = {
      ...createDefaultRefreshedSetting(),
      customPresets,
    };
    backgroundMode.value = resolveBackgroundModeForBackdrop(refreshed.value.backdrop);
    colorfulProgressBar.value = refreshed.value.progressStyle === "colorful";
    accentColor.value = normalizeHexColor(refreshed.value.tint, DEFAULT_ACCENT_COLOR);
    applyRuntimeTheme();
    await persist();
  }

  async function setMainPlayerThemeMode(nextMode: MainPlayerAppearanceMode) {
    mainPlayerTheme.value = {
      ...mainPlayerTheme.value,
      mode: nextMode === "classic" ? "classic" : "refreshed",
    };
    await persist();
  }

  async function applyMainPlayerPreset(presetId: MainPlayerPresetId) {
    mainPlayerTheme.value = applyMainPlayerBuiltinPreset(mainPlayerTheme.value, presetId);
    await persist();
  }

  async function updateMainPlayerSlots(patch: Partial<MainPlayerThemeSlots>) {
    mainPlayerTheme.value = patchMainPlayerSlots(mainPlayerTheme.value, patch);
    await persist();
  }

  async function updateMainPlayerOptions(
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
    mainPlayerTheme.value = {
      ...mainPlayerTheme.value,
      targetFps:
        patch.targetFps !== undefined
          ? normalizeTargetFps(patch.targetFps as RefreshedTargetFps, mainPlayerTheme.value.targetFps)
          : mainPlayerTheme.value.targetFps,
      backdropFps:
        patch.backdropFps !== undefined
          ? normalizeTargetFps(
              patch.backdropFps as RefreshedTargetFps,
              mainPlayerTheme.value.backdropFps
            )
          : mainPlayerTheme.value.backdropFps,
      progressFps:
        patch.progressFps !== undefined
          ? normalizeTargetFps(
              patch.progressFps as RefreshedTargetFps,
              mainPlayerTheme.value.progressFps
            )
          : mainPlayerTheme.value.progressFps,
      density:
        patch.density !== undefined
          ? normalizeMainPlayerDensity(patch.density, mainPlayerTheme.value.density)
          : mainPlayerTheme.value.density,
      speed:
        patch.speed !== undefined
          ? normalizeMainPlayerSpeed(patch.speed, mainPlayerTheme.value.speed)
          : mainPlayerTheme.value.speed,
      mouseField:
        typeof patch.mouseField === "boolean"
          ? patch.mouseField
          : mainPlayerTheme.value.mouseField,
      pauseFreeze:
        typeof patch.pauseFreeze === "boolean"
          ? patch.pauseFreeze
          : mainPlayerTheme.value.pauseFreeze,
      rainySeaLightningEnabled:
        typeof patch.rainySeaLightningEnabled === "boolean"
          ? patch.rainySeaLightningEnabled
          : mainPlayerTheme.value.rainySeaLightningEnabled,
      rainySeaWindEnabled:
        typeof patch.rainySeaWindEnabled === "boolean"
          ? patch.rainySeaWindEnabled
          : mainPlayerTheme.value.rainySeaWindEnabled,
      rainySeaWindAngleDeg:
        patch.rainySeaWindAngleDeg !== undefined
          ? normalizeRainySeaWindAngle(
              patch.rainySeaWindAngleDeg,
              mainPlayerTheme.value.rainySeaWindAngleDeg
            )
          : mainPlayerTheme.value.rainySeaWindAngleDeg,
      rainySeaDropScale:
        patch.rainySeaDropScale !== undefined
          ? normalizeRainySeaDropScale(
              patch.rainySeaDropScale,
              mainPlayerTheme.value.rainySeaDropScale
            )
          : mainPlayerTheme.value.rainySeaDropScale,
      rainySeaForegroundRain:
        typeof patch.rainySeaForegroundRain === "boolean"
          ? patch.rainySeaForegroundRain
          : mainPlayerTheme.value.rainySeaForegroundRain,
      coverFrameStyle:
        patch.coverFrameStyle === "liquid" || patch.coverFrameStyle === "frosted"
          ? patch.coverFrameStyle
          : mainPlayerTheme.value.coverFrameStyle,
    };
    await persist();
  }

  async function saveCustomMainPlayerPreset(name?: string, extraInput?: MainPlayerPresetExtras) {
    mainPlayerTheme.value = saveMainPlayerCustomPreset(
      mainPlayerTheme.value,
      name,
      Date.now(),
      extraInput
    );
    await persist();
  }

  async function updateCustomMainPlayerPreset(
    presetId: string,
    extraInput?: MainPlayerPresetExtras
  ) {
    mainPlayerTheme.value = updateMainPlayerCustomPreset(
      mainPlayerTheme.value,
      presetId,
      extraInput
    );
    await persist();
  }

  async function renameCustomMainPlayerPreset(presetId: string, nextName: string) {
    mainPlayerTheme.value = renameMainPlayerCustomPreset(
      mainPlayerTheme.value,
      presetId,
      nextName
    );
    await persist();
  }

  async function applyCustomMainPlayerPreset(presetId: string): Promise<MainPlayerPresetExtras | undefined> {
    const target = mainPlayerTheme.value.customPresets.find((item) => item.id === presetId);
    mainPlayerTheme.value = applyMainPlayerCustomPreset(mainPlayerTheme.value, presetId);
    await persist();
    return target?.extras;
  }

  async function deleteCustomMainPlayerPreset(presetId: string) {
    mainPlayerTheme.value = deleteMainPlayerCustomPreset(mainPlayerTheme.value, presetId);
    await persist();
  }

  async function resetMainPlayerTheme() {
    const customPresets = mainPlayerTheme.value.customPresets;
    mainPlayerTheme.value = {
      ...createDefaultMainPlayerThemeSetting(),
      customPresets,
    };
    await persist();
  }

  async function setPerfPanelEnabled(enabled: boolean) {
    perfPanelEnabled.value = Boolean(enabled);
    renderPerfMonitor.setEnabled(perfPanelEnabled.value);
    await persist();
  }

  async function setBackgroundImage(nextUrl: string) {
    if (!nextUrl) return;
    backgroundImage.value = nextUrl;
    if (backgroundMode.value === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function setCustomBackgroundImage(nextUrl: string) {
    if (!nextUrl) return;
    customBackgroundImage.value = nextUrl;
    backgroundImage.value = nextUrl;
    if (backgroundMode.value === "image") {
      await refreshImageBrightness();
    }
    applyRuntimeTheme();
    await persist();
  }

  async function setBackgroundBlur(blur: number) {
    backgroundBlur.value = Math.max(0, Math.min(100, Math.round(blur)));
    applyRuntimeTheme();
    await persist();
  }

  async function setBackgroundBrightness(brightness: number) {
    backgroundBrightness.value = Math.max(0, Math.min(100, Math.round(brightness)));
    applyRuntimeTheme();
    await persist();
  }

  async function toggleLightDark() {
    await setMode(resolvedColorScheme.value === "dark" ? "light" : "dark");
  }

  function applyTheme(theme?: Partial<AppThemeSetting> | null) {
    mode.value = isThemeMode(theme?.mode) ? theme.mode : DEFAULT_THEME.mode;
    accentColor.value = normalizeHexColor(theme?.accentColor, DEFAULT_ACCENT_COLOR);
    followSongAccent.value =
      typeof theme?.followSongAccent === "boolean"
        ? theme.followSongAccent
        : DEFAULT_THEME.followSongAccent;
    colorfulProgressBar.value =
      typeof theme?.colorfulProgressBar === "boolean"
        ? theme.colorfulProgressBar
        : Boolean(DEFAULT_THEME.colorfulProgressBar);
    colorfulProgressColors.value = normalizeColorfulProgressColors(
      theme?.colorfulProgressColors
    );
    logoAnimation.value =
      typeof theme?.logoAnimation === "boolean"
        ? theme.logoAnimation
        : Boolean(DEFAULT_THEME.logoAnimation);
    startupAnimation.value = normalizeStartupAnimationStyle(theme?.startupAnimation);
    pageTransition.value = normalizePageTransitionStyle(theme?.pageTransition);
    autoBackground.value =
      typeof theme?.autoBackground === "boolean"
        ? theme.autoBackground
        : DEFAULT_THEME.autoBackground;
    gradientDirection.value = isGradientDirection(theme?.gradientDirection)
      ? theme.gradientDirection
      : DEFAULT_GRADIENT_DIRECTION;
    gradientColors.value = normalizeGradientColors(theme?.gradientColors);
    const migration = resolveOneTimeRefreshedDefaultMigration({
      backgroundMode: theme?.backgroundMode,
      refreshed: theme?.refreshed,
      refreshedDefaultMigrationVersion: theme?.refreshedDefaultMigrationVersion,
    });
    backgroundMode.value = migration.backgroundMode;
    refreshed.value = migration.refreshed;
    // 旧版用户若处于纯色/图片模式但 refreshed.backdrop 仍为旧动态值，自动对齐到模块化 backdrop 槽位
    if (backgroundMode.value === "color" && refreshed.value.backdrop !== "color") {
      refreshed.value = { ...refreshed.value, backdrop: "color" };
    } else if (backgroundMode.value === "image" && refreshed.value.backdrop !== "image") {
      refreshed.value = { ...refreshed.value, backdrop: "image" };
    }
    if (
      colorfulProgressBar.value &&
      refreshed.value.progressStyle === "classic"
    ) {
      refreshed.value = { ...refreshed.value, progressStyle: "colorful" };
    } else if (refreshed.value.progressStyle === "colorful") {
      colorfulProgressBar.value = true;
    }
    refreshedDefaultMigrationVersion.value = migration.migrationVersion;
    mainPlayerTheme.value = normalizeMainPlayerThemeSetting(theme?.mainPlayerTheme);
    perfPanelEnabled.value = Boolean(theme?.perfPanelEnabled);
    renderPerfMonitor.setEnabled(perfPanelEnabled.value);
    backgroundImage.value =
      typeof theme?.backgroundImage === "string" && theme.backgroundImage
        ? theme.backgroundImage
        : DEFAULT_THEME.backgroundImage ?? DEFAULT_BACKGROUND_IMAGE;
    customBackgroundImage.value =
      typeof theme?.customBackgroundImage === "string"
        ? theme.customBackgroundImage
        : "";
    backgroundBlur.value =
      typeof theme?.backgroundBlur === "number"
        ? Math.max(0, Math.min(100, Math.round(theme.backgroundBlur)))
        : DEFAULT_BACKGROUND_BLUR;
    backgroundBrightness.value =
      typeof theme?.backgroundBrightness === "number"
        ? Math.max(0, Math.min(100, Math.round(theme.backgroundBrightness)))
        : DEFAULT_BACKGROUND_BRIGHTNESS;
    applyRuntimeTheme();
    if (backgroundMode.value === "image") {
      void refreshImageBrightness();
    }
    return migration.didMigrate;
  }

  function applyRuntimeTheme() {
    const color = effectiveAccentColor.value;
    const bgResult = resolveColorBackground({
      autoBackground: autoBackground.value,
      accentColor: normalizeHexColor(accentColor.value, DEFAULT_ACCENT_COLOR),
      customColors: gradientColors.value,
      direction: gradientDirection.value,
      colorScheme: resolvedColorScheme.value,
    });
    applyThemeRuntimeToDom({
      profile: runtimeProfile.value,
      accentColor: color,
      gradientDirection: gradientDirection.value,
      gradientColors: bgResult.colors,
      colorfulProgressColors: colorfulProgressColors.value,
      backgroundCss: bgResult.backgroundCss,
      backgroundImage: backgroundImage.value,
      backgroundBlur: backgroundBlur.value,
      backgroundBrightness: backgroundBrightness.value,
      refreshedTint: refreshed.value.tint,
      refreshedBackdrop: refreshed.value.backdrop,
      refreshedBarSurface: refreshed.value.barSurface,
      refreshedBarButtonMaterial: refreshed.value.barButtonMaterial,
      refreshedImageMask: refreshed.value.imageMask,
    });
  }

  async function persist() {
    const payload = cloneForIpc({
      mode: mode.value,
      accentColor: normalizeHexColor(accentColor.value, DEFAULT_ACCENT_COLOR),
      followSongAccent: followSongAccent.value,
      colorfulProgressBar: colorfulProgressBar.value,
      colorfulProgressColors: normalizeColorfulProgressColors(
        colorfulProgressColors.value
      ),
      logoAnimation: logoAnimation.value,
      startupAnimation: startupAnimation.value,
      pageTransition: pageTransition.value,
      autoBackground: autoBackground.value,
      gradientDirection: gradientDirection.value,
      gradientColors: normalizeGradientColors(gradientColors.value),
      backgroundMode: backgroundMode.value,
      backgroundImage: backgroundImage.value,
      customBackgroundImage: customBackgroundImage.value,
      backgroundBlur: backgroundBlur.value,
      backgroundBrightness: backgroundBrightness.value,
      refreshed: refreshed.value,
      refreshedDefaultMigrationVersion: refreshedDefaultMigrationVersion.value,
      mainPlayerTheme: mainPlayerTheme.value,
      perfPanelEnabled: perfPanelEnabled.value,
    });
    try {
      await electronAPI.setSetting(THEME_SETTING_KEY, payload, 1);
    } catch (error) {
      void electronAPI.reportError?.(error, { scope: "theme", action: "persist" });
    }
  }

  function setupSystemListener() {
    if (!window.matchMedia) return;
    mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
    systemDark.value = mediaQuery.matches;
    mediaQuery.addEventListener("change", handleSystemThemeChange);
  }

  function dispose() {
    mediaQuery?.removeEventListener("change", handleSystemThemeChange);
    mediaQuery = null;
  }

  function handleSystemThemeChange(event: MediaQueryListEvent) {
    systemDark.value = event.matches;
    applyRuntimeTheme();
  }

  function getRuntimeGradientColors() {
    return resolveColorBackground({
      autoBackground: autoBackground.value,
      accentColor: accentColor.value,
      customColors: gradientColors.value,
      direction: gradientDirection.value,
      colorScheme: resolvedColorScheme.value,
    }).colors;
  }

  function getLegacyTheme(): AppThemeSetting | null {
    const oldPisaTheme = localStorage.getItem("pisa-theme");
    const oldHeaderTheme = localStorage.getItem("theme");
    if (oldPisaTheme === "dark" || oldHeaderTheme === "night") {
      return { ...DEFAULT_THEME, mode: "dark" };
    }
    if (oldPisaTheme === "light" || oldHeaderTheme === "light") {
      return { ...DEFAULT_THEME, mode: "light" };
    }
    return null;
  }

  return {
    mode,
    accentColor,
    followSongAccent,
    colorfulProgressBar,
    colorfulProgressColors,
    logoAnimation,
    startupAnimation,
    pageTransition,
    pageTransitionEnabled,
    autoBackground,
    gradientDirection,
    gradientColors,
    runtimeProfile,
    resolvedColorScheme,
    surfaceScheme,
    resolvedMode,
    naiveTheme,
    naiveThemeOverrides,
    init,
    setMode,
    setAccentColor,
    resetAccentColor,
    setFollowSongAccent,
    setColorfulProgressBar,
    setColorfulProgressColor,
    setColorfulProgressColors,
    resetColorfulProgressColors,
    setLogoAnimation,
    setStartupAnimation,
    setPageTransition,
    setAutoBackground,
    setGradientDirection,
    setGradientColor,
    setGradientColors,
    addGradientColor,
    removeGradientColor,
    resetBackground,
    backgroundMode,
    backgroundImage,
    customBackgroundImage,
    backgroundBlur,
    backgroundBrightness,
    refreshed,
    isRefreshedMode,
    hasWindowDynamicBackdrop,
    hasWindowWeather,
    hasWindowThemeProgress,
    hasWindowBarGlassFx,
    hasWindowCanvasEngine,
    needsWindowGlassFilters,
    mainPlayerTheme,
    isMainPlayerRefreshed,
    hasMainPlayerDynamicBackdrop,
    hasMainPlayerCanvasEngine,
    needsMainPlayerGlassFilters,
    perfPanelEnabled,
    effectiveAccentColor,
    imageIsDark,
    imageAnalysis,
    refreshImageBrightness,
    setBackgroundMode,
    applyRefreshedPreset,
    updateRefreshedSlots,
    updateRefreshedOptions,
    saveCustomRefreshedPreset,
    updateCustomRefreshedPreset,
    renameCustomRefreshedPreset,
    applyCustomRefreshedPreset,
    deleteCustomRefreshedPreset,
    resetRefreshedSetting,
    setMainPlayerThemeMode,
    applyMainPlayerPreset,
    updateMainPlayerSlots,
    updateMainPlayerOptions,
    saveCustomMainPlayerPreset,
    updateCustomMainPlayerPreset,
    renameCustomMainPlayerPreset,
    applyCustomMainPlayerPreset,
    deleteCustomMainPlayerPreset,
    resetMainPlayerTheme,
    setPerfPanelEnabled,
    setBackgroundImage,
    setCustomBackgroundImage,
    setBackgroundBlur,
    setBackgroundBrightness,
    toggleLightDark,
    dispose,
  };
});

function isThemeMode(value: unknown): value is ThemeMode {
  return value === "light" || value === "dark" || value === "system";
}

function normalizeColorfulProgressColors(colors?: unknown): string[] {
  const input = Array.isArray(colors) ? colors : [];
  return DEFAULT_COLORFUL_PROGRESS_COLORS.map((fallback, idx) =>
    normalizeHexColor(typeof input[idx] === "string" ? input[idx] : "", fallback)
  );
}
