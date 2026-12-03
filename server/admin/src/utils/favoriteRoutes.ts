import { useCallback, useEffect, useState } from "react";
import { findAdminRouteByKey, type AdminRouteKey } from "../router/adminRoutes";

export const FAVORITE_ROUTES_STORAGE_KEY = "pisa-admin-favorite-routes";
const FAVORITE_ROUTES_CHANGE_EVENT = "pisa-admin:favorite-routes-change";

export function readFavoriteRoutes(): AdminRouteKey[] {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(FAVORITE_ROUTES_STORAGE_KEY) ?? "[]");
    if (Array.isArray(saved)) {
      return [...new Set(saved.flatMap((key) => {
        const route = typeof key === "string" ? findAdminRouteByKey(key) : undefined;
        return route && route.key !== "dashboard" ? [route.key] : [];
      }))];
    }
  } catch {
    // 存储不可用时返回空列表。
  }
  return [];
}

export function writeFavoriteRoutes(keys: AdminRouteKey[]): void {
  const normalized = [...new Set(keys.filter((key) => key !== "dashboard" && Boolean(findAdminRouteByKey(key))))];
  try {
    localStorage.setItem(FAVORITE_ROUTES_STORAGE_KEY, JSON.stringify(normalized));
  } catch {
    // 存储不可用时仅同步当前页状态。
  }
  window.dispatchEvent(new CustomEvent<AdminRouteKey[]>(FAVORITE_ROUTES_CHANGE_EVENT, { detail: normalized }));
}

export function useFavoriteRoutes() {
  const [favorites, setFavorites] = useState<AdminRouteKey[]>(readFavoriteRoutes);

  useEffect(() => {
    const handleLocalChange = (event: Event) => {
      const custom = event as CustomEvent<AdminRouteKey[]>;
      if (Array.isArray(custom.detail)) {
        setFavorites(custom.detail);
      } else {
        setFavorites(readFavoriteRoutes());
      }
    };
    const handleStorage = (event: StorageEvent) => {
      if (event.key === null || event.key === FAVORITE_ROUTES_STORAGE_KEY) {
        setFavorites(readFavoriteRoutes());
      }
    };
    window.addEventListener(FAVORITE_ROUTES_CHANGE_EVENT, handleLocalChange);
    window.addEventListener("storage", handleStorage);
    return () => {
      window.removeEventListener(FAVORITE_ROUTES_CHANGE_EVENT, handleLocalChange);
      window.removeEventListener("storage", handleStorage);
    };
  }, []);

  const toggleFavorite = useCallback((key: AdminRouteKey) => {
    if (key === "dashboard") return;
    const current = readFavoriteRoutes();
    const next = current.includes(key)
      ? current.filter((item) => item !== key)
      : [...current, key];
    setFavorites(next);
    writeFavoriteRoutes(next);
  }, []);

  return { favorites, toggleFavorite };
}
