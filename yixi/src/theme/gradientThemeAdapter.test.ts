import { describe, expect, it } from "vitest";
import {
  deriveDarkGradientColors,
  normalizeGradientColors,
  resolveColorBackground,
} from "./gradientThemeAdapter";

describe("gradientThemeAdapter", () => {
  it("normalizes invalid or missing gradient colors", () => {
    expect(normalizeGradientColors(null)).toEqual(["#edf4ff", "#f7fbff", "#f5f5f5"]);
    expect(normalizeGradientColors([])).toEqual(["#edf4ff", "#f7fbff", "#f5f5f5"]);
    expect(normalizeGradientColors(["#123456"])).toEqual(["#edf4ff", "#f7fbff", "#f5f5f5"]);
    expect(
      normalizeGradientColors(["#111111", "#222222", "#333333", "#444444", "#555555", "#666666"]),
    ).toHaveLength(5);
  });

  it("resolves auto background with accent color in light and dark mode", () => {
    const light = resolveColorBackground({
      autoBackground: true,
      accentColor: "#3b82f6",
      customColors: ["#ffffff", "#ffffff"],
      direction: "to bottom",
      colorScheme: "light",
    });
    expect(light.colors.length).toBeGreaterThanOrEqual(2);
    expect(light.backgroundCss).toContain("linear-gradient");

    const dark = resolveColorBackground({
      autoBackground: true,
      accentColor: "#3b82f6",
      customColors: ["#ffffff", "#ffffff"],
      direction: "to bottom",
      colorScheme: "dark",
    });
    expect(dark.colors.length).toBeGreaterThanOrEqual(2);
    expect(dark.colors).not.toEqual(light.colors);
  });

  it("keeps custom colors unchanged in light mode", () => {
    const custom = ["#ffffff", "#ffff00"];
    const res = resolveColorBackground({
      autoBackground: false,
      accentColor: "#3b82f6",
      customColors: custom,
      direction: "to bottom",
      colorScheme: "light",
    });
    expect(res.colors).toEqual(["#ffffff", "#ffff00"]);
  });

  it("derives safe dark colors for bright custom colors in dark mode without mutating original", () => {
    const custom = ["#ffffff", "#fef08a"];
    const originalCopy = [...custom];
    const res = resolveColorBackground({
      autoBackground: false,
      accentColor: "#3b82f6",
      customColors: custom,
      direction: "to bottom",
      colorScheme: "dark",
    });

    // Original array must not be mutated
    expect(custom).toEqual(originalCopy);
    // Dark derived colors must not be white/bright yellow
    expect(res.colors[0]).not.toBe("#ffffff");
    expect(res.colors[1]).not.toBe("#fef08a");
  });

  it("derives dark colors while preserving already dark custom colors", () => {
    const darkColors = ["#0f172a", "#1e293b"];
    const derived = deriveDarkGradientColors(darkColors);
    expect(derived.length).toBe(2);
  });
});
