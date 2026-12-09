import { describe, expect, it } from "vitest";
import sharp from "sharp";
import bmp from "bmp-js";
import { compressImage, imagePolicies, MAX_IMAGE_SOURCE_BYTES } from "./imageCompression";

const png = (width = 40, height = 24) => sharp({
  create: { width, height, channels: 4, background: { r: 32, g: 80, b: 160, alpha: 0.4 } },
}).png().toBuffer();

describe("统一图片预处理", () => {
  it("头像支持 WebP 输入并输出 WebP，不放大小图片且保留透明度", async () => {
    const input = await sharp(await png()).webp().toBuffer();
    const bytes = await compressImage(input, imagePolicies.avatar);
    const meta = await sharp(bytes).metadata();
    expect(meta.format).toBe("webp");
    expect(meta.width).toBe(40);
    expect(meta.height).toBe(24);
    expect(meta.hasAlpha).toBe(true);
    expect(bytes.length).toBeLessThanOrEqual(imagePolicies.avatar.maxBytes);
  });

  it("歌单封面仍为 JPEG，按 EXIF 修正方向并去除元数据", async () => {
    const input = await sharp(await png(1200, 800)).flatten().jpeg().withMetadata({ orientation: 6 }).toBuffer();
    const bytes = await compressImage(input, imagePolicies.playlist);
    const meta = await sharp(bytes).metadata();
    expect(meta.format).toBe("jpeg");
    expect(meta.height).toBe(1024);
    expect(meta.width).toBe(683);
    expect(meta.exif).toBeUndefined();
    expect(meta.hasAlpha).toBe(false);
    expect(bytes.length).toBeLessThanOrEqual(imagePolicies.playlist.maxBytes);
  });

  it("反馈服从更小的后端目标，必要时继续降低尺寸", async () => {
    const w = 1000, h = 750;
    let seed = 7;
    const noise = Buffer.alloc(w * h * 3);
    for (let i = 0; i < noise.length; i++) {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
      noise[i] = seed >>> 24;
    }
    const input = await sharp(noise, { raw: { width: w, height: h, channels: 3 } }).png().toBuffer();
    const bytes = await compressImage(input, { ...imagePolicies.feedback, maxBytes: 32 * 1024 });
    expect(bytes.length).toBeLessThanOrEqual(32 * 1024);
    const meta = await sharp(bytes).metadata();
    expect(meta.width).toBeLessThan(w);
    expect(meta.format).toBe("webp");
  }, 20000);

  it("投稿支持 BMP、AVIF，产物统一 WebP", async () => {
    const bitmap = bmp.encode({ width: 2, height: 2, data: Buffer.from([0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255]) }).data;
    const avif = await sharp(await png()).avif().toBuffer();
    for (const input of [bitmap, avif]) {
      const encoded = await compressImage(input, imagePolicies.cover);
      expect((await sharp(encoded).metadata()).format).toBe("webp");
      expect(encoded.length).toBeLessThanOrEqual(imagePolicies.cover.maxBytes);
    }
  });

  it("背景动画 GIF 转为动画 WebP，投稿只取首帧", async () => {
    const pixels = Buffer.alloc(4 * 4 * 2 * 3);
    pixels.fill(255, 0, 4 * 4 * 3);
    const gif = await sharp(pixels, { raw: { width: 4, height: 8, channels: 3, pageHeight: 4 } }).gif({ delay: [100, 200], loop: 0 }).toBuffer();
    const background = await compressImage(gif, imagePolicies.background);
    const animated = await sharp(background, { animated: true }).metadata();
    expect(animated.format).toBe("webp");
    expect(animated.pages).toBe(2);
    expect(animated.delay).toEqual([100, 200]);
    const cover = await compressImage(gif, imagePolicies.cover);
    expect((await sharp(cover).metadata()).pages ?? 1).toBe(1);
  });

  it("拒绝空、伪造、超源文件、超像素或无法达标的图片", async () => {
    for (const invalid of [Buffer.alloc(0), Buffer.from("not image"), Buffer.alloc(MAX_IMAGE_SOURCE_BYTES + 1)]) {
      await expect(compressImage(invalid, imagePolicies.avatar)).rejects.toThrow();
    }
    const extreme = await png(17000, 1);
    await expect(compressImage(extreme, imagePolicies.avatar)).rejects.toThrow();
    await expect(compressImage(await png(), { ...imagePolicies.avatar, maxBytes: 1 })).rejects.toThrow();
  });
});
