import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { reactive, ref } from "vue";
import { cloneForIpc } from "@/utils/electron";

type SettingEntry = { key: string; value: unknown; version: number; updatedAt: string };

const dbStore = new Map<string, SettingEntry>();

function installMockWindow() {
  const prevWindow = (globalThis as { window?: unknown }).window;
  const prevDocument = (globalThis as { document?: unknown }).document;
  const prevLocalStorage = (globalThis as { localStorage?: unknown }).localStorage;

  const ls = new Map<string, string>();
  const mockLocalStorage = {
    getItem: (k: string) => ls.get(k) ?? null,
    setItem: (k: string, v: string) => ls.set(k, v),
    removeItem: (k: string) => ls.delete(k),
    clear: () => ls.clear(),
  };

  const styleMap = new Map<string, string>();
  const classSet = new Set<string>();
  const mockDocEl = {
    dataset: {} as Record<string, string>,
    classList: {
      add: (...names: string[]) => names.forEach((n) => classSet.add(n)),
      remove: (...names: string[]) => names.forEach((n) => classSet.delete(n)),
      toggle: (name: string, force?: boolean) => {
        if (force === undefined) {
          if (classSet.has(name)) {
            classSet.delete(name);
            return false;
          }
          classSet.add(name);
          return true;
        }
        if (force) classSet.add(name);
        else classSet.delete(name);
        return force;
      },
      contains: (name: string) => classSet.has(name),
    },
    style: {
      setProperty: (k: string, v: string) => styleMap.set(k, v),
      removeProperty: (k: string) => styleMap.delete(k),
      getPropertyValue: (k: string) => styleMap.get(k) ?? "",
    },
  };

  const mockElectronApi = {
    getSetting: vi.fn(async (key: string) => dbStore.get(key) ?? null),
    setSetting: vi.fn(async (key: string, value: unknown, version = 1) => {
      // 真实 Electron contextBridge 会在进入 preload 前执行 structuredClone
      const cloned = structuredClone(value);
      const entry: SettingEntry = {
        key,
        value: cloned,
        version,
        updatedAt: new Date().toISOString(),
      };
      dbStore.set(key, entry);
      return entry;
    }),
    reportError: vi.fn(async () => undefined),
  };

  const prevImage = (globalThis as { Image?: unknown }).Image;
  (globalThis as { Image: unknown }).Image = class {};
  (globalThis as { window: unknown }).window = {
    electronAPI: mockElectronApi,
    location: { href: "http://localhost/" },
    matchMedia: () => ({
      matches: false,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
    }),
  };
  (globalThis as { document: unknown }).document = {
    documentElement: mockDocEl,
    createElement: () => ({ style: {} }),
  };
  (globalThis as { localStorage: unknown }).localStorage = mockLocalStorage;

  return {
    mockElectronApi,
    restore: () => {
      (globalThis as { Image?: unknown }).Image = prevImage;
      (globalThis as { window?: unknown }).window = prevWindow;
      (globalThis as { document?: unknown }).document = prevDocument;
      (globalThis as { localStorage?: unknown }).localStorage = prevLocalStorage;
    },
  };
}

describe("settings persistence & contextBridge structuredClone safety", () => {
  let env: ReturnType<typeof installMockWindow>;

  beforeEach(() => {
    dbStore.clear();
    vi.resetModules();
    env = installMockWindow();
    setActivePinia(createPinia());
  });

  afterEach(() => {
    env.restore();
  });

  it("cloneForIpc strips nested Vue reactive Proxies so structuredClone succeeds", () => {
    const nested = ref({
      activePresetId: "rainy",
      customPresets: reactive([
        { id: "c1", name: "自定义", slots: { tint: "#ff00aa" }, createdAt: 1 },
      ]),
    });

    expect(() => structuredClone(nested.value)).toThrow();
    const plain = cloneForIpc(nested.value);
    expect(() => structuredClone(plain)).not.toThrow();
    expect(plain).toEqual({
      activePresetId: "rainy",
      customPresets: [
        { id: "c1", name: "自定义", slots: { tint: "#ff00aa" }, createdAt: 1 },
      ],
    });
  });

  it("persists and restores all theme, refreshed, and mainPlayerTheme settings across restarts", async () => {
    const { useThemeStore } = await import("@/store/theme");
    const theme = useThemeStore();

    // 首次启动迁移：不应因 Vue Proxy 抛 DataCloneError
    await theme.init();
    expect(env.mockElectronApi.reportError).not.toHaveBeenCalled();
    expect(dbStore.has("app-theme")).toBe(true);

    await theme.setMode("dark");
    await theme.setAccentColor("#ff5588");
    await theme.setBackgroundMode("color");
    await theme.applyRefreshedPreset("rainy");
    await theme.updateRefreshedSlots({ tint: "#22cc88" });
    await theme.updateRefreshedOptions({ density: 105, targetFps: 90 });
    await theme.saveCustomRefreshedPreset("我的雨夜");
    const savedWinId = theme.refreshed.customPresets[0].id;
    await theme.renameCustomRefreshedPreset(savedWinId, "我的雨夜精修");

    await theme.applyMainPlayerPreset("planet");
    await theme.updateMainPlayerOptions({ speed: 135, coverFrameStyle: "liquid" });
    await theme.saveCustomMainPlayerPreset("我的星轨");
    const savedMpId = theme.mainPlayerTheme.customPresets[0].id;
    await theme.renameCustomMainPlayerPreset(savedMpId, "我的星轨精修");

    await theme.setPerfPanelEnabled(true);
    await theme.setBackgroundMode("color");
    expect(theme.hasWindowCanvasEngine).toBe(true);

    expect(env.mockElectronApi.reportError).not.toHaveBeenCalled();

    // 模拟重启：新建全新 Pinia 实例重新 init()
    setActivePinia(createPinia());
    const restarted = useThemeStore();
    await restarted.init();

    expect(restarted.mode).toBe("dark");
    expect(restarted.accentColor).toBe("#22cc88");
    expect(restarted.backgroundMode).toBe("color");
    expect(restarted.refreshed.backdrop).toBe("color");
    expect(restarted.refreshed.customPresets).toHaveLength(1);
    expect(restarted.refreshed.customPresets[0].name).toBe("我的雨夜精修");
    expect(restarted.refreshed.customPresets[0].slots.backdrop).toBe("rainy");
    expect(restarted.refreshed.customPresets[0].slots.tint).toBe("#22cc88");
    expect(restarted.refreshed.customPresets[0].extras?.density).toBe(105);
    expect(restarted.refreshed.customPresets[0].extras?.targetFps).toBe(90);

    // 先把强调色改为其他值，再应用窗口自定义套装，验证完整恢复槽位与细项
    await restarted.setAccentColor("#ff5588");
    expect(restarted.accentColor).toBe("#ff5588");
    await restarted.applyCustomRefreshedPreset(savedWinId);
    expect(restarted.backgroundMode).toBe("refreshed");
    expect(restarted.accentColor).toBe("#22cc88");
    expect(restarted.refreshed.backdrop).toBe("rainy");
    expect(restarted.refreshed.tint).toBe("#22cc88");
    expect(restarted.refreshed.density).toBe(105);
    expect(restarted.refreshed.targetFps).toBe(90);

    expect(restarted.mainPlayerTheme.backdrop).toBe("planet");
    expect(restarted.mainPlayerTheme.customPresets).toHaveLength(1);
    expect(restarted.mainPlayerTheme.customPresets[0].name).toBe("我的星轨精修");
    expect(restarted.mainPlayerTheme.customPresets[0].extras?.speed).toBe(135);
    expect(restarted.mainPlayerTheme.customPresets[0].extras?.coverFrameStyle).toBe("liquid");
    expect(restarted.perfPanelEnabled).toBe(true);
  }, 20000);

  it("reads discover dismissed badges from SettingRecord.value", async () => {
    dbStore.set("discover-service-dismissed-badges", {
      key: "discover-service-dismissed-badges",
      value: ["svc-1:2026-12-22", "svc-2:once"],
      version: 1,
      updatedAt: new Date().toISOString(),
    });
    const { useDiscoverStore } = await import("@/store/discover");
    const discover = useDiscoverStore();
    await discover.loadDismissedBadges();
    expect(discover.dismissedBadgeKeys).toEqual(["svc-1:2026-12-22", "svc-2:once"]);
  });
});
