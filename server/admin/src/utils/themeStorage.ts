const STORAGE_KEY = "pisa-admin-theme";

export type AdminThemeMode = "system" | "light" | "dark";

export type StoredTheme = {
  mode: AdminThemeMode;
  themeColor: string;
};

const defaultTheme: StoredTheme = {
  mode: "system",
  themeColor: "#1677ff",
};

function isHexColor(s: string): boolean {
  return /^#([0-9A-Fa-f]{3}|[0-9A-Fa-f]{6})$/.test(s);
}

export function loadTheme(): StoredTheme {
  if (typeof window === "undefined") return defaultTheme;
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return defaultTheme;
    const o = JSON.parse(raw) as Record<string, unknown>;
    const themeColor =
      typeof o.themeColor === "string" && isHexColor(o.themeColor) ? o.themeColor : defaultTheme.themeColor;
    const mode = o.mode === "light" || o.mode === "dark" ? o.mode : defaultTheme.mode;
    return { mode, themeColor };
  } catch {
    return defaultTheme;
  }
}

export function saveTheme(preferences: Partial<StoredTheme>): void {
  if (typeof window === "undefined") return;
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ ...loadTheme(), ...preferences }));
  } catch {
    /* 无痕模式或配额 */
  }
}
