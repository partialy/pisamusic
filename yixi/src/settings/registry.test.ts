import { describe, expect, it } from "vitest";
import { SETTING_GROUPS, SETTING_REGISTRY, resolveSettingGroup, searchSettings } from "./registry";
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
});
