import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

describe("音频分析实验室布局约束", () => {
  const view = readFileSync(new URL("../views/AudioAnalysisLabView.vue", import.meta.url), "utf8");
  const lab = readFileSync(new URL("../components/audioAnalysis/AudioAnalysisLab.vue", import.meta.url), "utf8");
  const main = readFileSync(new URL("../layout/MainLayout.vue", import.meta.url), "utf8");

  it("页面占满外层 flex 可用宽度并独立滚动", () => {
    const rule = view.match(/\.lab-page\s*\{[^}]+\}/)?.[0];
    expect(rule).toContain("flex:1 1 0%");
    expect(rule).toContain("width:100%");
    expect(rule).toContain("min-width:0");
    expect(rule).toContain("overflow:auto");
  });

  it("图表按容器实际宽度换列，实验室路由归属设置导航", () => {
    expect(lab).toContain("container:audio-analysis / inline-size");
    expect(lab).toContain("grid-template-columns:repeat(2,minmax(0,1fr))");
    expect(lab).toContain("@container audio-analysis (max-width:560px)");
    expect(main).toContain('path === "/audio-analysis-lab") return "setting"');
  });
});
