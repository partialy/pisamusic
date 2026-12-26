import { darkTheme, lightTheme, type GlobalTheme, type GlobalThemeOverrides } from "naive-ui";
import type { ThemeRuntimeProfile } from "./types";

export function resolveNaiveTheme(profile: ThemeRuntimeProfile): GlobalTheme | null {
  return profile.surfaceScheme === "dark" ? darkTheme : lightTheme;
}

export function createNaiveThemeOverrides(
  profile: ThemeRuntimeProfile,
  accentColor: string,
  trackColors: string[]
): GlobalThemeOverrides {
  const isImage = profile.backgroundMode === "image" || profile.backgroundMode === "refreshed";
  const isDark = profile.surfaceScheme === "dark";
  const railColor = trackColors[0] || (isDark ? "#1e293b" : "#edf4ff");

  const commonOverrides: NonNullable<GlobalThemeOverrides["common"]> = {
    borderRadius: "12px",
    borderRadiusSmall: "12px",
    primaryColor: accentColor,
    primaryColorHover: mixColor(accentColor, "#ffffff", 0.18),
    primaryColorPressed: mixColor(accentColor, "#000000", 0.16),
    primaryColorSuppl: mixColor(accentColor, "#ffffff", 0.1),
  };

  if (isImage) {
    // 图片模式下 Naive UI 组件的半透明中性毛玻璃覆写
    if (isDark) {
      commonOverrides.popoverColor = "rgba(24, 30, 44, 0.92)";
      commonOverrides.cardColor = "rgba(20, 26, 38, 0.55)";
      commonOverrides.modalColor = "rgba(26, 32, 44, 0.92)";
      commonOverrides.bodyColor = "transparent";
      commonOverrides.borderColor = "rgba(255, 255, 255, 0.12)";
    } else {
      commonOverrides.popoverColor = "rgba(255, 255, 255, 0.94)";
      commonOverrides.cardColor = "rgba(255, 255, 255, 0.65)";
      commonOverrides.modalColor = "rgba(255, 255, 255, 0.94)";
      commonOverrides.bodyColor = "transparent";
      commonOverrides.borderColor = "rgba(0, 0, 0, 0.10)";
    }
  }

  const buttonOverrides: NonNullable<GlobalThemeOverrides["Button"]> = {
    borderRadiusTiny: "999px",
    borderRadiusSmall: "999px",
    borderRadiusMedium: "999px",
    borderRadiusLarge: "999px",
  };

  if (isDark) {
    // 深色主题下 Naive UI 实心按钮文字默认取 baseColor（黑），与浅色语义底色对比突兀；
    // 统一反白文字并压深语义底色，保证实心按钮与自定义 color 按钮的可读性。
    const solidTextColor = "#fff";
    Object.assign(buttonOverrides, {
      textColorPrimary: solidTextColor,
      textColorHoverPrimary: solidTextColor,
      textColorPressedPrimary: solidTextColor,
      textColorFocusPrimary: solidTextColor,
      textColorDisabledPrimary: solidTextColor,
      colorError: "#d03050",
      colorHoverError: "#de576d",
      colorPressedError: "#bd2a45",
      colorFocusError: "#de576d",
      textColorError: solidTextColor,
      textColorHoverError: solidTextColor,
      textColorPressedError: solidTextColor,
      textColorFocusError: solidTextColor,
      textColorDisabledError: solidTextColor,
      colorWarning: "#c47f17",
      colorHoverWarning: "#d4922c",
      colorPressedWarning: "#a86c12",
      colorFocusWarning: "#d4922c",
      textColorWarning: solidTextColor,
      textColorHoverWarning: solidTextColor,
      textColorPressedWarning: solidTextColor,
      textColorFocusWarning: solidTextColor,
      textColorDisabledWarning: solidTextColor,
      colorSuccess: "#18a058",
      colorHoverSuccess: "#36ad6a",
      colorPressedSuccess: "#0c7a43",
      colorFocusSuccess: "#36ad6a",
      textColorSuccess: solidTextColor,
      textColorHoverSuccess: solidTextColor,
      textColorPressedSuccess: solidTextColor,
      textColorFocusSuccess: solidTextColor,
      textColorDisabledSuccess: solidTextColor,
      colorInfo: "#2080f0",
      colorHoverInfo: "#4098fc",
      colorPressedInfo: "#1060c9",
      colorFocusInfo: "#4098fc",
      textColorInfo: solidTextColor,
      textColorHoverInfo: solidTextColor,
      textColorPressedInfo: solidTextColor,
      textColorFocusInfo: solidTextColor,
      textColorDisabledInfo: solidTextColor,
    });
  }

  const overrides: GlobalThemeOverrides = {
    common: commonOverrides,
    // 导航保留专用圆角，复选框统一圆形，不继承普通容器圆角。
    Tabs: { tabBorderRadius: "3px", closeBorderRadius: "3px" },
    Checkbox: { borderRadius: "50%" },
    Button: buttonOverrides,
    Menu: {
      borderRadius: "12px",
    },
    Progress: {
      railColor: isImage ? (isDark ? "rgba(255, 255, 255, 0.16)" : "rgba(0, 0, 0, 0.12)") : railColor,
      fillColor: accentColor,
    },
  };

  if (isImage) {
    if (isDark) {
      overrides.Card = {
        color: "rgba(20, 26, 38, 0.55)",
        borderColor: "rgba(255, 255, 255, 0.10)",
      };
      overrides.Modal = {
        color: "rgba(26, 32, 44, 0.92)",
        borderColor: "rgba(255, 255, 255, 0.14)",
      };
      overrides.Input = {
        color: "rgba(255, 255, 255, 0.08)",
        colorFocus: "rgba(255, 255, 255, 0.12)",
        border: "1px solid rgba(255, 255, 255, 0.12)",
        borderHover: "1px solid rgba(255, 255, 255, 0.24)",
        borderFocus: `1px solid ${accentColor}`,
      };
      overrides.Dropdown = {
        color: "rgba(24, 30, 44, 0.94)",
      };
    } else {
      overrides.Card = {
        color: "rgba(255, 255, 255, 0.65)",
        borderColor: "rgba(0, 0, 0, 0.08)",
      };
      overrides.Modal = {
        color: "rgba(255, 255, 255, 0.94)",
        borderColor: "rgba(0, 0, 0, 0.10)",
      };
      overrides.Input = {
        color: "rgba(255, 255, 255, 0.70)",
        colorFocus: "rgba(255, 255, 255, 0.85)",
        border: "1px solid rgba(0, 0, 0, 0.12)",
        borderHover: "1px solid rgba(0, 0, 0, 0.24)",
        borderFocus: `1px solid ${accentColor}`,
      };
      overrides.Dropdown = {
        color: "rgba(255, 255, 255, 0.96)",
      };
    }
  }

  return overrides;
}

function mixColor(color1: string, color2: string, weight: number): string {
  const w = Math.max(0, Math.min(1, weight));
  const c1 = parseHex(color1);
  const c2 = parseHex(color2);
  const r = Math.round(c1.r * (1 - w) + c2.r * w);
  const g = Math.round(c1.g * (1 - w) + c2.g * w);
  const b = Math.round(c1.b * (1 - w) + c2.b * w);
  return `#${((1 << 24) + (r << 16) + (g << 8) + b).toString(16).slice(1)}`;
}

function parseHex(hex: string): { r: number; g: number; b: number } {
  const clean = hex.replace("#", "");
  if (clean.length === 3) {
    return {
      r: parseInt(clean[0] + clean[0], 16) || 0,
      g: parseInt(clean[1] + clean[1], 16) || 0,
      b: parseInt(clean[2] + clean[2], 16) || 0,
    };
  }
  return {
    r: parseInt(clean.slice(0, 2), 16) || 0,
    g: parseInt(clean.slice(2, 4), 16) || 0,
    b: parseInt(clean.slice(4, 6), 16) || 0,
  };
}
