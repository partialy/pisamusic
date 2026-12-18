import { describe, expect, it } from "vitest";
import {
  IM_DEFAULT_FILE_MAX_SIZE_BYTES,
  IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
  isImExtensionAllowed,
  shouldSkipImImageCompression,
  validateImAttachment,
} from "../../src/types/im";

describe("im attachment policy rules", () => {
  it("allows all extensions by default with empty blacklist", () => {
    expect(isImExtensionAllowed("jpg", "blacklist", [])).toBe(true);
    expect(isImExtensionAllowed("zip", "blacklist", [])).toBe(true);
  });

  it("treats jpg and jpeg as aliases in both blacklist and whitelist", () => {
    expect(isImExtensionAllowed("jpeg", "blacklist", ["jpg"])).toBe(false);
    expect(isImExtensionAllowed("jpg", "whitelist", ["jpeg"])).toBe(true);
    expect(isImExtensionAllowed("png", "whitelist", [])).toBe(false);
  });

  it("validates image/file limits and blacklist rejection", () => {
    const ok = validateImAttachment({
      kind: "image",
      fileName: "photo.jpeg",
      mimeType: "image/jpeg",
      fileSize: 512 * 1024,
      policy: {
        imageMaxSizeBytes: IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
        fileMaxSizeBytes: IM_DEFAULT_FILE_MAX_SIZE_BYTES,
        filterMode: "blacklist",
        filterTypes: [],
      },
    });
    expect(ok).toBeNull();

    const blocked = validateImAttachment({
      kind: "image",
      fileName: "photo.jpeg",
      mimeType: "image/jpeg",
      fileSize: 512 * 1024,
      policy: { filterMode: "blacklist", filterTypes: ["jpg"] },
    });
    expect(blocked).toContain(".jpeg");

    const tooBig = validateImAttachment({
      kind: "file",
      fileName: "archive.zip",
      mimeType: "application/zip",
      fileSize: 2 * 1024 * 1024,
      policy: { fileMaxSizeBytes: 1024 * 1024 },
    });
    expect(tooBig).toContain("1.00 MB");
  });

  it("skips compression for original, gif, <300KB, or when webp is disallowed", () => {
    expect(
      shouldSkipImImageCompression({ ext: "jpg", fileSize: 2 * 1024 * 1024, sendOriginal: true }),
    ).toBe(true);
    expect(
      shouldSkipImImageCompression({ ext: "gif", fileSize: 2 * 1024 * 1024, sendOriginal: false }),
    ).toBe(true);
    expect(
      shouldSkipImImageCompression({ ext: "png", fileSize: 120 * 1024, sendOriginal: false }),
    ).toBe(true);
    expect(
      shouldSkipImImageCompression({
        ext: "jpg",
        fileSize: 2 * 1024 * 1024,
        sendOriginal: false,
        policy: { filterMode: "blacklist", filterTypes: ["webp"] },
      }),
    ).toBe(true);
    expect(
      shouldSkipImImageCompression({ ext: "jpg", fileSize: 2 * 1024 * 1024, sendOriginal: false }),
    ).toBe(false);
  });
});
