import { afterEach, describe, expect, it, vi } from "vitest";
import { createAndUploadSubmission, replaceSubmitCover } from "./cloudSubmitAPI";

afterEach(() => vi.unstubAllGlobals());

function fixture() {
  const bytes = new Uint8Array([82, 73, 70, 70, 3, 4, 5, 6]);
  const compressCoverImage = vi.fn(async () => bytes.buffer);
  const createCloudMusicSubmitSession = vi.fn(async () => ({
    track: { uuid: "track" },
    tickets: [
      { kind: "audio", method: "PUT", sessionId: "audio" },
      { kind: "cover-uploaded", method: "PUT", sessionId: "cover" },
    ],
  }));
  const reserveCloudMusicSubmitAsset = vi.fn(async () => ({ method: "PUT", sessionId: "cover" }));
  const cloudMusicUploadR2Blob = vi.fn(async () => ({}));
  const completeCloudMusicSubmitAsset = vi.fn(async () => ({ uuid: "track" }));
  vi.stubGlobal("window", { electronAPI: {
    compressCoverImage, createCloudMusicSubmitSession, reserveCloudMusicSubmitAsset,
    cloudMusicUploadR2Blob, completeCloudMusicSubmitAsset,
  }});
  return { bytes, compressCoverImage, createCloudMusicSubmitSession, reserveCloudMusicSubmitAsset, cloudMusicUploadR2Blob, completeCloudMusicSubmitAsset };
}

const audio = () => new File([new Uint8Array([1, 2, 3])], "song.mp3", { type: "audio/mpeg" });
const cover = () => new File([new Uint8Array(32)], "original.png", { type: "image/png" });

describe("投稿封面上传契约", () => {
  it("首次投稿在申请凭证前压缩一次，声明与上传字节一致", async () => {
    const f = fixture();
    await createAndUploadSubmission({ audio: audio(), cover: cover() });
    expect(f.compressCoverImage).toHaveBeenCalledTimes(1);
    expect(f.createCloudMusicSubmitSession).toHaveBeenCalledWith(expect.objectContaining({
      cover: { fileName: "cover.webp", fileSize: f.bytes.length, mimeType: "image/webp" },
    }));
    expect(f.cloudMusicUploadR2Blob).toHaveBeenCalledWith({ id: "cover", data: f.bytes.buffer, partNumber: null });
    expect(f.compressCoverImage.mock.invocationCallOrder[0]).toBeLessThan(f.createCloudMusicSubmitSession.mock.invocationCallOrder[0]);
  });

  it("更换封面同样使用压缩产物申请凭证", async () => {
    const f = fixture();
    await replaceSubmitCover("track", cover());
    expect(f.reserveCloudMusicSubmitAsset).toHaveBeenCalledWith({
      uuid: "track", input: { fileName: "cover.webp", fileSize: f.bytes.length, mimeType: "image/webp", kind: "cover-uploaded" },
    });
    expect(f.cloudMusicUploadR2Blob).toHaveBeenCalledWith({ id: "cover", data: f.bytes.buffer, partNumber: null });
  });

  it("压缩失败不得申请凭证或回退原图上传", async () => {
    const f = fixture();
    f.compressCoverImage.mockRejectedValueOnce(new Error("压缩失败"));
    await expect(createAndUploadSubmission({ audio: audio(), cover: cover() })).rejects.toThrow("压缩失败");
    expect(f.createCloudMusicSubmitSession).not.toHaveBeenCalled();
    expect(f.cloudMusicUploadR2Blob).not.toHaveBeenCalled();
    f.compressCoverImage.mockRejectedValueOnce(new Error("压缩失败"));
    await expect(replaceSubmitCover("track", cover())).rejects.toThrow("压缩失败");
    expect(f.reserveCloudMusicSubmitAsset).not.toHaveBeenCalled();
  });

  it("无自定义封面时保持原音频投稿", async () => {
    const f = fixture();
    await createAndUploadSubmission({ audio: audio() });
    expect(f.compressCoverImage).not.toHaveBeenCalled();
    expect(f.createCloudMusicSubmitSession).toHaveBeenCalledWith(expect.objectContaining({ cover: undefined }));
  });
});
