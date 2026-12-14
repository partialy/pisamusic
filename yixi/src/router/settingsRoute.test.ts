import { describe, expect, it, vi } from "vitest";
import { createMemoryHistory, createRouter, isNavigationFailure, NavigationFailureType } from "vue-router";
import { consumeLegacySettingsRoute, resolveLegacySettingsOptions } from "./settingsRoute";
import type { OpenSettingsOptions } from "../composables/useSettingsDialog";

function setup() {
  const open = vi.fn<(options?: OpenSettingsOptions) => void>();
  const component = {};
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/", name: "home", component },
      { path: "/discover", name: "discover", component },
      { path: "/setting", name: "setting", component },
      { path: "/about", name: "about", component },
    ],
  });
  router.beforeEach((to, from) => consumeLegacySettingsRoute(to, from, open));
  return { router, open };
}

describe("legacy settings route", () => {
  it("resolves legacy tab aliases, anchors, scene, and one-shot flags", () => {
    expect(resolveLegacySettingsOptions({ tab: "sync", anchor: "third-party" })).toEqual({
      group: "account",
      anchor: "third-party",
    });
    expect(resolveLegacySettingsOptions({ tab: "sound" })).toEqual({ group: "playback" });
    expect(resolveLegacySettingsOptions({ tab: "data" })).toEqual({ group: "storage" });
    expect(resolveLegacySettingsOptions({ tab: "announcements" })).toEqual({
      group: "about",
      anchor: "announcements",
    });
    expect(resolveLegacySettingsOptions({ tab: "lyric", scene: "desktop", anchor: "desktop-enabled" })).toEqual({
      group: "lyric",
      anchor: "desktop-enabled",
      scene: "desktop",
    });
  });

  it("opens the settings modal without replacing the current route", async () => {
    const { router, open } = setup();
    await router.push("/discover?tab=faq");
    const result = await router.push("/setting?tab=account&anchor=third-party");
    expect(isNavigationFailure(result, NavigationFailureType.aborted)).toBe(true);
    expect(router.currentRoute.value.fullPath).toBe("/discover?tab=faq");
    expect(open).toHaveBeenCalledWith({ group: "account", anchor: "third-party" });
  });

  it("replaces a cold legacy route with home and opens the modal", async () => {
    const { router, open } = setup();
    await router.push("/about");
    expect(router.currentRoute.value.path).toBe("/");
    expect(open).toHaveBeenCalledWith({ group: "about" });
  });
});
