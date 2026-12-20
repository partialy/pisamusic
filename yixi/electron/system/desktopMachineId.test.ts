import { describe, expect, it } from "vitest";
import {
  isPlaceholderDesktopMachineId,
  normalizeDesktopMachineId,
  parseMacIoPlatformUuidOutput,
  parseWindowsCimUuidOutput,
  parseWindowsMachineGuidOutput,
} from "./desktopMachineId";

describe("desktopMachineId", () => {
  it("过滤常见占位值与非法机器码", () => {
    const placeholders = [
      "",
      "   ",
      "12345",
      "00000000-0000-0000-0000-000000000000",
      "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF",
      "03000200-0400-0500-0006-000700080009",
      "To be filled by O.E.M.",
      "Default string",
      "Not Specified",
      "unknown",
      "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
      "{00000000-0000-0000-0000-000000000000}",
    ];
    for (const value of placeholders) {
      expect(isPlaceholderDesktopMachineId(value)).toBe(true);
      expect(normalizeDesktopMachineId(value)).toBeUndefined();
    }
  });

  it("规范化有效硬件 UUID", () => {
    expect(normalizeDesktopMachineId(" {4C4C4544-0050-5810-8053-B5C04F423233} ")).toBe(
      "4c4c4544-0050-5810-8053-b5c04f423233",
    );
    expect(isPlaceholderDesktopMachineId("4C4C4544-0050-5810-8053-B5C04F423233")).toBe(false);
  });

  it("解析 Windows CIM 与 WMIC UUID 输出", () => {
    expect(parseWindowsCimUuidOutput("4C4C4544-0050-5810-8053-B5C04F423233\r\n")).toBe(
      "4c4c4544-0050-5810-8053-b5c04f423233",
    );
    expect(parseWindowsCimUuidOutput("UUID\r\n\r\nA1B2C3D4-1111-2222-3333-444455556666\r\n")).toBe(
      "a1b2c3d4-1111-2222-3333-444455556666",
    );
    expect(parseWindowsCimUuidOutput("UUID\r\n03000200-0400-0500-0006-000700080009\r\n")).toBeUndefined();
  });

  it("解析 Windows reg query MachineGuid 输出", () => {
    const out = [
      "",
      "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography",
      "    MachineGuid    REG_SZ    d1b2e3f4-5566-7788-99aa-bbccddeeff00",
      "",
    ].join("\r\n");
    expect(parseWindowsMachineGuidOutput(out)).toBe("d1b2e3f4-5566-7788-99aa-bbccddeeff00");
    expect(parseWindowsMachineGuidOutput("ERROR: The system was unable to find the specified registry key.")).toBeUndefined();
  });

  it("解析 macOS ioreg IOPlatformUUID 输出", () => {
    const out = `
      |   "IOPlatformSerialNumber" = "C02XXXXXX"
      |   "IOPlatformUUID" = "8F1A2B3C-4D5E-6F7A-8B9C-0D1E2F3A4B5C"
    `;
    expect(parseMacIoPlatformUuidOutput(out)).toBe("8f1a2b3c-4d5e-6f7a-8b9c-0d1e2f3a4b5c");
    expect(parseMacIoPlatformUuidOutput("no uuid here")).toBeUndefined();
  });
});
