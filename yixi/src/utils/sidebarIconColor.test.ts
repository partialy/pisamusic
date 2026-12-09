import { describe, expect, it } from "vitest";
import {
  hasExplicitSvgColor,
  isValidSidebarIconColor,
  normalizeSidebarIconColor,
  resolveSidebarIconColor,
} from "./sidebarIconColor";

describe("sidebar iconColor validation & resolution", () => {
  it("accepts standard #RRGGBB hex colors and normalizes to uppercase", () => {
    expect(isValidSidebarIconColor("#2196f3")).toBe(true);
    expect(isValidSidebarIconColor("  #aB12cD  ")).toBe(true);
    expect(normalizeSidebarIconColor("#2196f3")).toBe("#2196F3");
    expect(normalizeSidebarIconColor("  #aB12cD  ")).toBe("#AB12CD");
  });

  it("rejects empty, shorthand, alpha, named, or injected colors", () => {
    const invalidValues: unknown[] = [
      "",
      "   ",
      undefined,
      null,
      123456,
      "#fff",
      "#2196f3ff",
      "2196f3",
      "rgb(33, 150, 243)",
      "blue",
      "#2196F3; background: red",
      "var(--text-accent)",
    ];
    for (const value of invalidValues) {
      expect(isValidSidebarIconColor(value)).toBe(false);
      expect(normalizeSidebarIconColor(value)).toBeNull();
    }
  });

  it("applies valid iconColor to preset icons and falls back to null when invalid/missing", () => {
    expect(resolveSidebarIconColor("preset", "#e69a24")).toBe("#E69A24");
    expect(resolveSidebarIconColor("preset", "")).toBeNull();
    expect(resolveSidebarIconColor("preset", "#fff")).toBeNull();
  });

  it("applies valid iconColor to currentColor SVGs while preserving explicit SVG colors", () => {
    const currentColorSvg =
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor"><path d="M1 1"/></svg>';
    const explicitFillSvg =
      '<svg viewBox="0 0 24 24"><path fill="#E11D48" d="M1 1"/></svg>';
    const explicitColorAttrSvg =
      '<svg viewBox="0 0 24 24" style="color: #10B981" stroke="currentColor"><path d="M1 1"/></svg>';
    const mixedCurrentColorSvg =
      '<svg viewBox="0 0 24 24"><path fill="#F59E0B" d="M1 1"/><path stroke="currentColor" d="M2 2"/></svg>';

    expect(hasExplicitSvgColor(currentColorSvg)).toBe(false);
    expect(hasExplicitSvgColor(explicitFillSvg)).toBe(true);
    expect(hasExplicitSvgColor(explicitColorAttrSvg)).toBe(true);
    expect(hasExplicitSvgColor(mixedCurrentColorSvg)).toBe(false);

    expect(resolveSidebarIconColor("svg", "#2196f3", currentColorSvg)).toBe("#2196F3");
    expect(resolveSidebarIconColor("svg", "#2196f3", explicitFillSvg)).toBeNull();
    expect(resolveSidebarIconColor("svg", "#2196f3", explicitColorAttrSvg)).toBeNull();
    expect(resolveSidebarIconColor("svg", "#2196f3", mixedCurrentColorSvg)).toBe("#2196F3");
    expect(resolveSidebarIconColor("svg", "invalid", currentColorSvg)).toBeNull();
  });

  it("never tints image or none icon types", () => {
    expect(resolveSidebarIconColor("image", "#2196F3")).toBeNull();
    expect(resolveSidebarIconColor("none", "#2196F3")).toBeNull();
  });
});
