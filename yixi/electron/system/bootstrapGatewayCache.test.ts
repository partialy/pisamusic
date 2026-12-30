import { beforeEach, describe, expect, it, vi } from "vitest";
import { protectBootstrapForCache, restoreBootstrapFromCache } from "./bootstrapGatewayCache";
import type { BootstrapConfig } from "./types";

const storage = vi.hoisted(() => ({
  isEncryptionAvailable: vi.fn(),
  getSelectedStorageBackend: vi.fn(),
  encryptString: vi.fn(),
  decryptString: vi.fn(),
}));
vi.mock("electron", () => ({ safeStorage: storage }));

const gatewaySign = { secret: "fixture-secret", as: "fixture-scope" };
const bootstrap = { endpoints: {}, gatewaySign } as BootstrapConfig;
const encrypted = Buffer.from("test-encrypted-config");

beforeEach(() => {
  vi.resetAllMocks();
  storage.isEncryptionAvailable.mockReturnValue(true);
  storage.getSelectedStorageBackend.mockReturnValue("gnome_libsecret");
  storage.encryptString.mockReturnValue(encrypted);
  storage.decryptString.mockReturnValue(JSON.stringify(gatewaySign));
});

describe("bootstrap gateway signing cache", () => {
  it("rewrites an old plaintext entry in protected form and can restore it", () => {
    const restoredLegacy = restoreBootstrapFromCache(bootstrap);
    const persisted = protectBootstrapForCache(restoredLegacy);
    expect(persisted).not.toHaveProperty("gatewaySign");
    expect(persisted.gatewaySignEncrypted).toBe(encrypted.toString("base64"));
    expect(restoreBootstrapFromCache(persisted)).toEqual(bootstrap);
  });

  it("keeps the public cache usable when secure storage is unavailable", () => {
    storage.isEncryptionAvailable.mockReturnValue(false);
    expect(protectBootstrapForCache(bootstrap)).toEqual({ endpoints: {} });
    expect(storage.encryptString).not.toHaveBeenCalled();
  });

  it("does not fall back to a legacy secret if protected data cannot be opened", () => {
    storage.decryptString.mockImplementation(() => { throw new Error("fixture failure"); });
    expect(restoreBootstrapFromCache({
      ...bootstrap,
      gatewaySignEncrypted: encrypted.toString("base64"),
    })).toEqual({ endpoints: {} });
  });
});
