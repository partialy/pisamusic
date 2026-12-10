import { describe, expect, it } from "vitest";
import { applyPreset, colorPatch, captureColors, createPreset, normalizePresets, renamePreset } from "./lyricColorPresets";
describe("歌词配色预设", () => {
  const config = { textColor: "#fff", highlightColor: "#123456", fontSize: 30 };
  it("保存仅颜色并限制样式", () => {
    const preset = createPreset({ id: "p1", name: " 夜间 ", style: "default", common: false, config });
    expect(preset.name).toBe("夜间");
    expect(applyPreset("default", preset)).toEqual({ textColor: "#fff", highlightColor: "#123456" });
    expect(() => applyPreset("neon", preset)).toThrow();
  });
  it("通用槽位跨样式应用，缺少槽位保留原值", () => {
    const preset = createPreset({ id: "p1", name: "通用", style: "default", common: true, config });
    expect(applyPreset("neon", preset)).toEqual({ unlitColor: "#fff", colorStart: "#123456" });
    expect(colorPatch("default", captureColors("default", config))).toEqual({ textColor: "#fff", highlightColor: "#123456" });
  });
  it("重命名与无效或重复记录过滤", () => {
    const preset = createPreset({ id: "p1", name: "通用", style: "default", common: true, config });
    expect(renamePreset([preset], "p1", " 新名称 ")[0].name).toBe("新名称");
    expect(() => renamePreset([preset], "p1", " ")).toThrow();
    expect(normalizePresets([preset, preset, { ...preset, id: "bad", colors: ["url(evil)"] }])).toEqual([preset]);
    expect(normalizePresets([])).toEqual([]);
  });
});
