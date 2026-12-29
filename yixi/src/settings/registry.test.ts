import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  SETTING_GROUPS,
  SETTING_NAV_SECTIONS,
  SETTING_PROTOCOL_MAP,
  SETTING_REGISTRY,
  resolveSettingGroup,
  searchSettings,
} from "./registry";
import { allowedParamValues, schema } from "../action/protocol";

describe("设置搜索", () => {
  it("所有标识及定位锚点唯一且分类有效", () => {
    expect(SETTING_GROUPS).toHaveLength(9);
    expect(SETTING_NAV_SECTIONS.flatMap((section) => section.items)).toHaveLength(9);
    expect(new Set(SETTING_REGISTRY.map((item) => item.id)).size).toBe(SETTING_REGISTRY.length);
    expect(new Set(SETTING_REGISTRY.map((item) => item.anchor)).size).toBe(SETTING_REGISTRY.length);
    expect(SETTING_REGISTRY.every((item) => SETTING_GROUPS.some((group) => group.id === item.group))).toBe(true);
  });

  it("兼容旧路由别名与非法参数", () => {
    expect(resolveSettingGroup("basic")).toBe("appearance");
    expect(resolveSettingGroup(["sync"])).toBe("account");
    expect(resolveSettingGroup("announcements")).toBe("about");
    expect(resolveSettingGroup("sound")).toBe("playback");
    expect(resolveSettingGroup("data")).toBe("storage");
    expect(resolveSettingGroup("__proto__")).toBe("appearance");
  });

  it("匹配关键词、场景和多个词并过滤不可见项", () => {
    expect(searchSettings("均衡器", "color").some((item) => item.id === "dsp")).toBe(true);
    expect(searchSettings("桌面歌词 配色", "color").some((item) => item.id === "desktop-presets")).toBe(true);
    expect(searchSettings("KL 导入", "color").some((item) => item.id === "kl-accounts")).toBe(true);
    expect(searchSettings("   ", "color")).toEqual([]);
    expect(searchSettings("不存在123", "image")).toEqual([]);
    for (const item of SETTING_REGISTRY.filter((entry) => entry.visible)) {
      expect(searchSettings(item.id, item.visible === "color" ? "image" : "color").some((x) => x.id === item.id)).toBe(
        false,
      );
      expect(searchSettings(item.id, item.visible!).some((x) => x.id === item.id)).toBe(true);
    }
  });

  it("快捷动作设置协议映射与注册表及共享协议保持一致", () => {
    for (const target of Object.values(SETTING_PROTOCOL_MAP)) {
      const entry = SETTING_REGISTRY.find((item) => item.group === target.group && item.anchor === target.anchor);
      expect(entry).toBeDefined();
      if (target.scene) expect(entry?.scene).toBe(target.scene);
    }
    const sections = Object.keys(schema.actions.open_setting.params.section.options);
    for (const section of sections) {
      const items = allowedParamValues("open_setting", "item", { section }, "desktop");
      for (const item of items) {
        expect(SETTING_PROTOCOL_MAP[`${section}:${item}`]).toBeDefined();
      }
    }
  });
});

describe("设置中心 Modal 布局约束", () => {
  const modalVue = readFileSync(new URL("../components/setting/SettingsModal.vue", import.meta.url), "utf8");

  it("弹窗壳层声明容器查询并具备固定侧栏与独立滚动正文", () => {
    const shellBlock = modalVue.match(/\.settings-modal-shell\s*\{[^}]*\}/)?.[0] ?? "";
    const surfaceBlock = modalVue.match(/\.settings-modal-surface\s*\{[^}]*\}/)?.[0] ?? "";
    expect(shellBlock).not.toBe("");
    expect(shellBlock).not.toMatch(/overflow\s*:\s*hidden/);
    expect(shellBlock).not.toMatch(/container(-type)?\s*:/);
    expect(surfaceBlock).toContain("overflow: hidden;");
    expect(surfaceBlock).toContain("container: settings-modal / inline-size;");
    expect(modalVue).toContain("@container settings-modal (max-width: 720px)");
    expect(modalVue).toContain("overflow-y: auto;");
    expect(modalVue).toContain("min-height: 0;");
    expect(modalVue).toContain("min-width: 0;");
  });
});
