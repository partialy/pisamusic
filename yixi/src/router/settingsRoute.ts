import type { LocationQuery, RouteLocationNormalized, RouteLocationRaw } from "vue-router";
import { useSettingsDialog, type OpenSettingsOptions } from "@/composables/useSettingsDialog";
import { resolveSettingGroup, type LyricScene } from "@/settings/registry";

function readQueryString(query: LocationQuery, key: string): string | undefined {
  const raw = query[key];
  const value = Array.isArray(raw) ? raw[0] : raw;
  return typeof value === "string" && value.trim() ? value.trim() : undefined;
}

export function resolveLegacySettingsOptions(query: LocationQuery): OpenSettingsOptions {
  const tab = readQueryString(query, "tab");
  const group = tab ? resolveSettingGroup(tab, "account") : "account";
  const rawAnchor = readQueryString(query, "anchor");
  const anchor = rawAnchor ?? (tab === "announcements" ? "announcements" : undefined);
  const rawScene = readQueryString(query, "scene");
  const scene: LyricScene | undefined =
    rawScene === "player" || rawScene === "desktop" || rawScene === "playerbar" ? rawScene : undefined;
  const autoCheckUpdate = readQueryString(query, "autoCheckUpdate");
  const feedback = readQueryString(query, "feedback");

  return {
    group,
    ...(anchor ? { anchor } : {}),
    ...(scene ? { scene } : {}),
    ...(autoCheckUpdate ? { autoCheckUpdate } : {}),
    ...(feedback ? { feedback } : {}),
  };
}

/** Returning false preserves the current view/history; a cold entry needs a real page. */
export function consumeLegacySettingsRoute(
  to: Pick<RouteLocationNormalized, "path" | "query">,
  from: Pick<RouteLocationNormalized, "path" | "name">,
  open: (options?: OpenSettingsOptions) => void = useSettingsDialog().openSettingsDialog,
): false | RouteLocationRaw | undefined {
  if (to.path !== "/setting" && to.path !== "/about") return;
  open(to.path === "/about" ? { group: "about" } : resolveLegacySettingsOptions(to.query));
  if (from.name && from.path !== "/setting" && from.path !== "/about") return false;
  return { path: "/", replace: true };
}
