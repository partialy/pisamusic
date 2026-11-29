const STORAGE_KEY = "pisa-admin-theme";

export type StoredTheme = {
  themeColor: string;
};

const defaultTheme: StoredTheme = {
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
    return { themeColor };
  } catch {
    return defaultTheme;
  }
}

export function saveTheme(t: StoredTheme): void {
  if (typeof window === "undefined") return;
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(t));
  } catch {
    /* 无痕模式或配额 */
  }
}
