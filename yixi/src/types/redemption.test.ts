import { describe, expect, it } from "vitest";
import { normalizeRedemptionCode, validRedemptionCode } from "./redemption";

describe("redemption code", () => {
  it("normalizes and validates the server contract", () => {
    expect(normalizeRedemptionCode("  ab-cd_1 ")).toBe("AB-CD_1");
    expect(normalizeRedemptionCode(null)).toBe("");
    for (const code of ["AB-CD_1", "A".repeat(32)]) expect(validRedemptionCode(code)).toBe(true);
    for (const code of ["ABC", "AB C", "测试ABCD", "A".repeat(33)]) expect(validRedemptionCode(code)).toBe(false);
  });
});
