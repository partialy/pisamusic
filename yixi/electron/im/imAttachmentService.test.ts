import sharp from "sharp";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { createImAttachmentToken, completeImAttachmentUpload } from "./imClient";
import { uploadStorageObject } from "../system/uploadStorageObject";
import { uploadImAttachment } from "./imAttachmentService";

vi.mock("electron", () => ({ dialog: {}, shell: {} }));
vi.mock("../core/appPaths", () => ({ getAppDataPath: vi.fn() }));
vi.mock("../clientLogs/diagnosticFetch", () => ({ diagnosticFetch: vi.fn() }));
vi.mock("../system/uploadStorageObject", () => ({
  storageHttpsAddress: vi.fn(),
  uploadStorageObject: vi.fn(),
}));
vi.mock("./imClient", () => ({
  abortImUpload: vi.fn(),
  completeImAttachmentUpload: vi.fn(),
  createImAttachmentToken: vi.fn(),
  requestImUploadParts: vi.fn(),
}));

const requestTicket = vi.mocked(createImAttachmentToken);
const sendBytes = vi.mocked(uploadStorageObject);
const completeUpload = vi.mocked(completeImAttachmentUpload);
const ticket = {
  sessionId: "im-upload-session",
  method: "PUT" as const,
  uploadUrl: "https://storage.example.invalid/image",
  uploadToken: "",
  key: "im/image",
};
let source: ArrayBuffer;

beforeAll(async () => {
  const png = await sharp({
    create: { width: 2400, height: 350, channels: 3, background: "#b56f42" },
  }).png({ compressionLevel: 0 }).toBuffer();
  source = Uint8Array.from(png).buffer;
});

beforeEach(() => {
  vi.resetAllMocks();
  requestTicket.mockResolvedValue(ticket);
  sendBytes.mockResolvedValue(undefined);
});

function imageInput() {
  return {
    uploadId: "test-upload",
    conversationId: "test-conversation",
    kind: "image" as const,
    fileName: "photo.png",
    mimeType: "image/png",
    data: source,
  };
}

describe("IM 图片上传", () => {
  it("默认申请压缩产物的凭证，上传实际 WebP 字节并记录输出尺寸", async () => {
    await uploadImAttachment(imageInput(), vi.fn());

    expect(sendBytes).toHaveBeenCalledTimes(1);
    const [uploadTicket, bytes, name, mime] = sendBytes.mock.calls[0];
    expect(uploadTicket).toEqual(ticket);
    expect(name).toBe("photo.webp");
    expect(mime).toBe("image/webp");
    expect(bytes.byteLength).toBeLessThan(source.byteLength);
    expect(await sharp(Buffer.from(bytes)).metadata()).toMatchObject({
      format: "webp",
      width: 1920,
      height: 280,
    });
    expect(requestTicket).toHaveBeenCalledExactlyOnceWith({
      conversationId: "test-conversation",
      kind: "image",
      fileName: name,
      fileSize: bytes.byteLength,
      mimeType: mime,
    });
    expect(requestTicket.mock.invocationCallOrder[0]).toBeLessThan(sendBytes.mock.invocationCallOrder[0]);
    expect(completeUpload).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
      fileName: "photo.webp",
      width: 1920,
      height: 280,
      isOriginal: false,
    }));
  });

  it("显式选择原图时按原文件申请凭证，上传字节不变", async () => {
    await uploadImAttachment({ ...imageInput(), sendOriginal: true }, vi.fn());

    expect(requestTicket).toHaveBeenCalledExactlyOnceWith({
      conversationId: "test-conversation",
      kind: "image",
      fileName: "photo.png",
      fileSize: source.byteLength,
      mimeType: "image/png",
    });
    expect(sendBytes).toHaveBeenCalledExactlyOnceWith(ticket, source, "photo.png", "image/png");
    expect(completeUpload).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
      fileName: "photo.png",
      width: 2400,
      height: 350,
      isOriginal: true,
    }));
  });

  it("原图选择仍遵守上传大小限制", async () => {
    await expect(uploadImAttachment({
      ...imageInput(),
      sendOriginal: true,
      policy: { imageMaxSizeBytes: 1024 },
    }, vi.fn())).rejects.toThrow();

    expect(requestTicket).not.toHaveBeenCalled();
    expect(sendBytes).not.toHaveBeenCalled();
  });
});
