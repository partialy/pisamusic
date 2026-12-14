import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { SETTING_GROUPS, SETTING_PROTOCOL_MAP, SETTING_REGISTRY, resolveSettingGroup, searchSettings } from "./registry";
import { allowedParamValues, schema } from "../action/protocol";
describe("设置搜索", () => {
  it("所有标识及定位锚点唯一且分类有效", () => {
    expect(SETTING_GROUPS).toHaveLength(11);
    expect(new Set(SETTING_REGISTRY.map(item => item.id)).size).toBe(SETTING_REGISTRY.length);
    expect(new Set(SETTING_REGISTRY.map(item => item.anchor)).size).toBe(SETTING_REGISTRY.length);
    expect(SETTING_REGISTRY.every(item => SETTING_GROUPS.some(group => group.id === item.group))).toBe(true);
  });
  it("兼容旧路由与非法参数", () => {
    expect(resolveSettingGroup("basic")).toBe("appearance");
    expect(resolveSettingGroup(["sync"])).toBe("account");
    expect(resolveSettingGroup("announcements")).toBe("about");
    expect(resolveSettingGroup("__proto__")).toBe("appearance");
  });
  it("匹配关键词、场景和多个词并过滤不可见项", () => {
    expect(searchSettings("均衡器", "color").some(item => item.id === "dsp")).toBe(true);
    expect(searchSettings("桌面歌词 配色", "color").some(item => item.id === "desktop-presets")).toBe(true);
    expect(searchSettings("   ", "color")).toEqual([]);
    expect(searchSettings("不存在123", "image")).toEqual([]);
    for (const item of SETTING_REGISTRY.filter(item => item.visible)) {
      expect(searchSettings(item.id, item.visible === "color" ? "image" : "color").some(x => x.id === item.id)).toBe(false);
      expect(searchSettings(item.id, item.visible!).some(x => x.id === item.id)).toBe(true);
    }
  });
  it("快捷动作设置协议映射与注册表及共享协议保持一致", () => {
    for (const target of Object.values(SETTING_PROTOCOL_MAP)) {
      const entry = SETTING_REGISTRY.find(item => item.group === target.group && item.anchor === target.anchor);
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

describe("设置中心布局约束", () => {
  const css = readFileSync(new URL("../views/setting.vue", import.meta.url), "utf8");
  const rule = (selector: string) => {
    const start = css.indexOf(selector + "{");
    expect(start).toBeGreaterThanOrEqual(0);
    return css.slice(start, css.indexOf("}", start) + 1);
  };
  it("页面根容器占满 MainLayout 的 flex 可用宽度", () => {
    const root = rule(".settings-center");
    expect(root).toContain("flex:1 1 0%");
    expect(root).toContain("width:100%");
    expect(root).toContain("min-width:0");
    expect(root).toContain("overflow:hidden");
  });
  it("右侧独立滚动，窄窗按页面实际可用宽度适配", () => {
    const body = rule(".settings-body");
    expect(body).toContain("flex:1 1 0%");
    expect(body).toContain("min-width:0");
    expect(body).toContain("min-height:0");
    expect(body).toContain("overflow:auto");
    expect(rule(".settings-center")).toContain("container:settings-center / inline-size");
    expect(css).toContain("@container settings-center (max-width:680px)");
  });
});
