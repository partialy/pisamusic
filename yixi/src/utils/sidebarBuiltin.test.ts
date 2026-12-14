import { describe, expect, it } from "vitest";
import type { PublicSidebarBuiltinItem, SidebarBuiltinKey } from "@/types/sidebarMenu";
import { isSidebarBuiltinVisible, resolveSidebarBuiltin, sidebarBuiltinLabel } from "./sidebarBuiltin";

const keys: SidebarBuiltinKey[] = ["import_playlists", "link_import", "sleep_timer", "theme", "firefly", "kl_auto"];
describe("PC builtin sidebar policy", () => {
  it.each(keys)("honors %s visibility, label and icon metadata", (key) => {
    const source: PublicSidebarBuiltinItem = { key, enabled: false, name: " 自定义 ", iconType: "preset", iconValue: "alarm", iconColor: "#aabbcc" };
    const item = resolveSidebarBuiltin([source], key, false);
    expect(isSidebarBuiltinVisible(item, key, false)).toBe(false);
    expect(sidebarBuiltinLabel(item, "默认")).toBe("自定义");
    expect(item).toMatchObject({ iconType: "preset", iconValue: "alarm", iconColor: "#AABBCC" });
    expect(source.iconColor).toBe("#aabbcc");
  });
  it.each(keys)("keeps legacy defaults for %s without config", (key) => {
    const item = resolveSidebarBuiltin(undefined, key, false);
    expect(isSidebarBuiltinVisible(item, key, false)).toBe(key !== "kl_auto");
    expect(sidebarBuiltinLabel(item, "默认")).toBe("默认");
    expect(isSidebarBuiltinVisible(null, key, true)).toBe(key !== "firefly" && key !== "kl_auto");
  });
  it("shows KLAUTO only when the active server configuration enables it", () => {
    const item: PublicSidebarBuiltinItem = { key: "kl_auto", enabled: true, name: "", iconType: "default", iconValue: "" };
    expect(isSidebarBuiltinVisible(resolveSidebarBuiltin([item], "kl_auto", false), "kl_auto", false)).toBe(true);
    expect(isSidebarBuiltinVisible(resolveSidebarBuiltin([item], "kl_auto", true), "kl_auto", true)).toBe(false);
  });
  it("ignores remote config in local mode and normalizes invalid colors", () => {
    const item: PublicSidebarBuiltinItem = { key: "theme", enabled: false, name: "", iconType: "none", iconValue: "", iconColor: "red" };
    expect(resolveSidebarBuiltin([item], "theme", true)).toBeNull();
    expect(resolveSidebarBuiltin([item], "theme", false)?.iconColor).toBe("");
    expect(resolveSidebarBuiltin([item], "link_import", false)).toBeNull();
  });
});
