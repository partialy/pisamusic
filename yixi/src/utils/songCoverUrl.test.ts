import { describe, expect, it } from "vitest";
import { isDynamicCoverVideoUrl, sanitizeDynamicCoverUrl } from "./songCoverUrl";

describe("dynamic cover URL detection", () => {
  it("rejects static image URLs including query params", () => {
    expect(
      isDynamicCoverVideoUrl("https://p2.music.126.net/MXlOzPi3H2FHpgy9VcX3nQ==/109951168306190053.jpg?param=480y480"),
    ).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/cover.jpeg")).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/cover.png?w=500")).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/cover.webp")).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/cover.gif")).toBe(false);
    expect(isDynamicCoverVideoUrl("data:image/jpeg;base64,/9j/4AAQ")).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/media?format=webp")).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/media?mime=image/png")).toBe(false);
  });

  it("accepts video URLs and data video URIs", () => {
    expect(isDynamicCoverVideoUrl("https://vodkgeyttp8.vod.126.net/cloudmusic/demo.mp4?wsSecret=abc")).toBe(true);
    expect(isDynamicCoverVideoUrl("//cdn.example.com/loop.webm")).toBe(true);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/stream.m3u8?token=1")).toBe(true);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/cover.mov")).toBe(true);
    expect(isDynamicCoverVideoUrl("data:video/mp4;base64,AAAA")).toBe(true);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/media?format=mp4")).toBe(true);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/media?mime=video/webm")).toBe(true);
  });

  it("rejects empty, unknown, or unsafe URLs", () => {
    expect(isDynamicCoverVideoUrl("")).toBe(false);
    expect(isDynamicCoverVideoUrl("   ")).toBe(false);
    expect(isDynamicCoverVideoUrl(undefined)).toBe(false);
    expect(isDynamicCoverVideoUrl(null)).toBe(false);
    expect(isDynamicCoverVideoUrl("https://cdn.example.com/resource?id=123")).toBe(false);
    expect(isDynamicCoverVideoUrl("javascript:alert(1)")).toBe(false);
    expect(isDynamicCoverVideoUrl("blob:https://example.com/123")).toBe(false);
  });

  it("sanitizes dynamic cover URLs conservatively", () => {
    const videoUrl = "  https://cdn.example.com/dynamic.mp4?auth=1  ";
    expect(sanitizeDynamicCoverUrl(videoUrl)).toBe("https://cdn.example.com/dynamic.mp4?auth=1");
    expect(
      sanitizeDynamicCoverUrl("https://p2.music.126.net/MXlOzPi3H2FHpgy9VcX3nQ==/109951168306190053.jpg?param=480y480"),
    ).toBeUndefined();
  });
});
