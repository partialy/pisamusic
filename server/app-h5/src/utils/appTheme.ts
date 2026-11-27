import { useEffect, useState } from "react";
import { getHostBridge, isPcPlatform, type DesktopHostTheme } from "./hostBridge";
import { getAdminPreviewState, PREVIEW_CONTEXT_EVENT, readCombinedQueryParam } from "./previewBridge";

const DEFAULT_YIXI_PRIMARY = "#2897ff";

function parseHexColor(hex: string): { r: number; g: number; b: number } | null {
  const clean = hex.trim().replace("#", "");
  if (!/^[0-9a-fA-F]{3}$|^[0-9a-fA-F]{6}$/.test(clean)) return null;
  if (clean.length === 3) {
    return {
      r: parseInt(clean[0]! + clean[0]!, 16),
      g: parseInt(clean[1]! + clean[1]!, 16),
      b: parseInt(clean[2]! + clean[2]!, 16),
    };
  }
  return {
    r: parseInt(clean.slice(0, 2), 16),
    g: parseInt(clean.slice(2, 4), 16),
    b: parseInt(clean.slice(4, 6), 16),
  };
}

function normalizeHexColor(raw?: string | null, fallback = DEFAULT_YIXI_PRIMARY): string {
  const clean = (raw ?? "").trim();
  if (/^#[0-9a-fA-F]{6}$/.test(clean)) return clean;
  const parsed = parseHexColor(clean);
  if (!parsed) return fallback;
  const toHex = (n: number) => n.toString(16).padStart(2, "0");
  return `#${toHex(parsed.r)}${toHex(parsed.g)}${toHex(parsed.b)}`;
}

function mixHex(hex1: string, hex2: string, weight: number): string {
  const c1 = parseHexColor(hex1) ?? { r: 40, g: 151, b: 255 };
  const c2 = parseHexColor(hex2) ?? { r: 255, g: 255, b: 255 };
  const w = Math.max(0, Math.min(1, weight));
  const r = Math.round(c1.r * (1 - w) + c2.r * w);
  const g = Math.round(c1.g * (1 - w) + c2.g * w);
  const b = Math.round(c1.b * (1 - w) + c2.b * w);
  return `#${((1 << 24) + (r << 16) + (g << 8) + b).toString(16).slice(1)}`;
}

function hexToRgba(hex: string, alpha: number): string {
  const c = parseHexColor(hex) ?? { r: 40, g: 151, b: 255 };
  return `rgba(${c.r}, ${c.g}, ${c.b}, ${alpha})`;
}

function normalizeDesktopTheme(raw: unknown): DesktopHostTheme | null {
  let obj: unknown = raw;
  if (typeof obj === "string") {
    try {
      obj = JSON.parse(obj);
    } catch {
      return null;
    }
  }
  if (!obj || typeof obj !== "object" || Array.isArray(obj)) return null;
  const rec = obj as Record<string, unknown>;
  const surfaceScheme = rec.surfaceScheme === "dark" || (rec.surfaceScheme !== "light" && rec.isDark === true)
    ? "dark"
    : "light";
  const colorScheme = rec.colorScheme === "dark" ? "dark" : "light";
  const backgroundMode = rec.backgroundMode === "image" ? "image" : "color";
  const imageTone = rec.imageTone === "dark" ? "dark" : "light";
  const accentColor = normalizeHexColor(typeof rec.accentColor === "string" ? rec.accentColor : undefined);
  return {
    isDark: surfaceScheme === "dark",
    surfaceScheme,
    colorScheme,
    backgroundMode,
    imageTone,
    accentColor,
  };
}

/** 解析桌面端完整主题快照（Admin 预览优先 -> PisaDesktopHost -> 降级默认值）。 */
export function resolveDesktopHostTheme(): DesktopHostTheme {
  const preview = getAdminPreviewState();
  if (preview.authorized && preview.theme) {
    const scheme = preview.theme;
    return {
      isDark: scheme === "dark",
      surfaceScheme: scheme,
      colorScheme: scheme,
      backgroundMode: "color",
      imageTone: scheme,
      accentColor: DEFAULT_YIXI_PRIMARY,
    };
  }
  try {
    const host = typeof window !== "undefined" ? window.PisaDesktopHost : undefined;
    if (host && typeof host.getHostTheme === "function") {
      const parsed = normalizeDesktopTheme(host.getHostTheme());
      if (parsed) return parsed;
    }
  } catch {
    // 忽略桥接异常
  }
  const isDark = resolveAppDarkMode();
  const scheme = isDark ? "dark" : "light";
  return {
    isDark,
    surfaceScheme: scheme,
    colorScheme: scheme,
    backgroundMode: "color",
    imageTone: scheme,
    accentColor: DEFAULT_YIXI_PRIMARY,
  };
}

/** 按预览上下文 -> App 桥接 -> URL Query -> 系统偏好的优先级解析是否深色模式。 */
export function resolveAppDarkMode(): boolean {
  try {
    const preview = getAdminPreviewState();
    if (preview.authorized && preview.theme) {
      return preview.theme === "dark";
    }
    const bridge = getHostBridge();
    if (bridge && typeof bridge.isDarkMode === "function") {
      return Boolean(bridge.isDarkMode());
    }
    const theme = readCombinedQueryParam("theme");
    if (theme === "dark") return true;
    if (theme === "light") return false;
  } catch {
    // 忽略桥接异常
  }
  if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
    return window.matchMedia("(prefers-color-scheme: dark)").matches;
  }
  return false;
}

export function applyDocumentTheme(isDark: boolean, desktopTheme?: DesktopHostTheme | null) {
  if (typeof document === "undefined") return;
  const root = document.documentElement;
  const pcMode = isPcPlatform();
  const resolvedDesktop = desktopTheme ?? (pcMode ? resolveDesktopHostTheme() : null);

  const effectiveDark = resolvedDesktop ? resolvedDesktop.surfaceScheme === "dark" : Boolean(isDark);
  root.setAttribute("data-theme", effectiveDark ? "dark" : "light");
  root.classList.toggle("dark", effectiveDark);

  if (resolvedDesktop) {
    root.setAttribute("data-bg-mode", resolvedDesktop.backgroundMode);
    root.setAttribute("data-image-tone", resolvedDesktop.imageTone);
    root.setAttribute("data-color-scheme", resolvedDesktop.colorScheme);
    const primary = normalizeHexColor(resolvedDesktop.accentColor);
    root.style.setProperty("--yixi-primary", primary);
    root.style.setProperty("--yixi-primary-hover", mixHex(primary, "#ffffff", 0.18));
    root.style.setProperty("--yixi-primary-pressed", mixHex(primary, "#000000", 0.16));
    root.style.setProperty("--yixi-primary-soft", hexToRgba(primary, effectiveDark ? 0.18 : 0.12));
    root.style.setProperty("--yixi-primary-soft-hover", hexToRgba(primary, effectiveDark ? 0.25 : 0.18));
    root.style.setProperty("--yixi-primary-soft-border", hexToRgba(primary, effectiveDark ? 0.36 : 0.28));
    root.style.setProperty(
      "--yixi-primary-soft-fg",
      effectiveDark ? mixHex(primary, "#ffffff", 0.34) : mixHex(primary, "#000000", 0.18),
    );
  }
}

/** 跟随宿主 App 深色模式（支持 AndroidWebHost / PisaDesktopHost 主动注入与 pmThemeChanged 事件同步）。 */
export function useAppTheme(): boolean {
  const [isDark, setIsDark] = useState<boolean>(() => {
    const initial = resolveAppDarkMode();
    applyDocumentTheme(initial);
    return initial;
  });

  useEffect(() => {
    applyDocumentTheme(isDark);
  }, [isDark]);

  useEffect(() => {
    if (typeof window === "undefined") return;

    const handleApply = (dark: boolean, desktopTheme?: DesktopHostTheme | null) => {
      const next = Boolean(desktopTheme ? desktopTheme.surfaceScheme === "dark" : dark);
      applyDocumentTheme(next, desktopTheme);
      setIsDark(next);
    };

    const handleApplyDesktop = (theme: DesktopHostTheme) => {
      const normalized = normalizeDesktopTheme(theme);
      if (!normalized) return;
      handleApply(normalized.surfaceScheme === "dark", normalized);
    };

    window.pmApplyAppTheme = (dark: boolean) => handleApply(dark, isPcPlatform() ? resolveDesktopHostTheme() : null);
    window.pmApplyDesktopTheme = handleApplyDesktop;

    const onThemeChanged = (event: Event) => {
      const detail = (event as CustomEvent<Record<string, unknown>>).detail;
      const desktop = normalizeDesktopTheme(detail);
      if (desktop && (typeof detail?.surfaceScheme === "string" || typeof detail?.accentColor === "string")) {
        handleApply(desktop.surfaceScheme === "dark", desktop);
        return;
      }
      if (detail && typeof detail.isDark === "boolean") {
        handleApply(detail.isDark, isPcPlatform() ? resolveDesktopHostTheme() : null);
      } else if (detail && typeof detail.dark === "boolean") {
        handleApply(detail.dark, isPcPlatform() ? resolveDesktopHostTheme() : null);
      } else {
        handleApply(resolveAppDarkMode(), isPcPlatform() ? resolveDesktopHostTheme() : null);
      }
    };

    window.addEventListener("pmThemeChanged", onThemeChanged);
    const onPreviewContext = () => handleApply(resolveAppDarkMode(), isPcPlatform() ? resolveDesktopHostTheme() : null);
    window.addEventListener(PREVIEW_CONTEXT_EVENT, onPreviewContext);
    const onUrlChange = () => handleApply(resolveAppDarkMode(), isPcPlatform() ? resolveDesktopHostTheme() : null);
    window.addEventListener("hashchange", onUrlChange);
    window.addEventListener("popstate", onUrlChange);

    let mql: MediaQueryList | null = null;
    const onMediaChange = () => {
      handleApply(resolveAppDarkMode(), isPcPlatform() ? resolveDesktopHostTheme() : null);
    };
    if (typeof window.matchMedia === "function") {
      mql = window.matchMedia("(prefers-color-scheme: dark)");
      if (typeof mql.addEventListener === "function") {
        mql.addEventListener("change", onMediaChange);
      }
    }

    return () => {
      if (window.pmApplyAppTheme) {
        delete window.pmApplyAppTheme;
      }
      if (window.pmApplyDesktopTheme === handleApplyDesktop) {
        delete window.pmApplyDesktopTheme;
      }
      window.removeEventListener("pmThemeChanged", onThemeChanged);
      window.removeEventListener(PREVIEW_CONTEXT_EVENT, onPreviewContext);
      window.removeEventListener("hashchange", onUrlChange);
      window.removeEventListener("popstate", onUrlChange);
      if (mql && typeof mql.removeEventListener === "function") {
        mql.removeEventListener("change", onMediaChange);
      }
    };
  }, []);

  return isDark;
}
