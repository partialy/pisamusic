import { useEffect, useLayoutEffect, useState } from "react";
import type { AdminThemeMode } from "../utils/themeStorage";

const MEDIA_QUERY = "(prefers-color-scheme: dark)";

function readPrefersDark(): boolean {
  if (typeof window === "undefined" || typeof window.matchMedia !== "function") {
    return false;
  }
  return window.matchMedia(MEDIA_QUERY).matches;
}

function syncRootTheme(isDark: boolean) {
  if (typeof document === "undefined") return;
  document.documentElement.classList.toggle("dark", isDark);
  document.documentElement.setAttribute("data-theme", isDark ? "dark" : "light");
}

export function usePrefersDark(mode: AdminThemeMode): boolean {
  const [prefersDark, setPrefersDark] = useState(readPrefersDark);
  const isDark = mode === "system" ? prefersDark : mode === "dark";

  useLayoutEffect(() => {
    syncRootTheme(isDark);
  }, [isDark]);

  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return;
    const mql = window.matchMedia(MEDIA_QUERY);
    const onChange = (e: MediaQueryListEvent) => {
      setPrefersDark(e.matches);
    };
    setPrefersDark(mql.matches);
    if (typeof mql.addEventListener === "function") {
      mql.addEventListener("change", onChange);
      return () => mql.removeEventListener("change", onChange);
    }
    mql.addListener(onChange);
    return () => mql.removeListener(onChange);
  }, []);

  return isDark;
}
