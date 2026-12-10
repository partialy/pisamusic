import type {
  CloudMusicAssetReserveRequest,
  CloudMusicTrackDto,
  CloudMusicUploadSession,
  CloudMusicUploadSessionRequest,
  CloudMusicUserSubmitInput,
} from "@/types/cloudMusic";

import type { StorageUploadTicket } from "@/types/storageUpload";

async function prepareSubmitCover(file: File): Promise<File> {
  if (!file.size || file.size > 32 * 1024 * 1024) throw new Error("封面原图不能超过 32MiB");
  const data = await window.electronAPI.compressCoverImage(await file.arrayBuffer());
  return new File([data], "cover.webp", { type: "image/webp" });
}

export async function uploadCloudAsset(
  file: File,
  ticket: StorageUploadTicket,
  onProgress?: (percent: number) => void,
): Promise<{ key?: string; hash?: string }> {
  if (ticket.method === "PUT" || ticket.method === "MULTIPART") {
    const id = ticket.sessionId;
    if (!id) throw new Error("缺少网盘上传会话");
    onProgress?.(0);
    if (ticket.method === "PUT") {
      await window.electronAPI.cloudMusicUploadR2Blob({ id, data: await file.arrayBuffer(), partNumber: null });
    } else {
      const { partCount, partSize } = ticket;
      if (!partCount || !partSize || Math.ceil(file.size / partSize) !== partCount) throw new Error("网盘上传分片声明无效");
      let bytes = 0;
      for (let partNumber = 1; partNumber <= partCount; partNumber++) {
        const part = file.slice((partNumber - 1) * partSize, partNumber * partSize);
        const data = await part.arrayBuffer();
        for (let attempt = 0; attempt < 3; attempt++) {
          try {
            await window.electronAPI.cloudMusicUploadR2Blob({ id, data, partNumber });
            break;
          } catch (error) {
            if (attempt === 2) throw error;
          }
        }
        bytes += part.size;
        onProgress?.(Math.min(99, Math.round(bytes * 100 / file.size)));
      }
    }
    onProgress?.(100);
    return { key: ticket.key };
  }
  const formData = new FormData();
  formData.append("token", ticket.uploadToken);
  formData.append("key", ticket.key);
  formData.append("x:name", file.name);
  formData.append("file", file);
  onProgress?.(0);

  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", ticket.uploadUrl);

    xhr.upload.onprogress = (event) => {
      if (!event.lengthComputable || event.total <= 0) return;
      const progress = Math.min(99, Math.max(0, Math.round((event.loaded / event.total) * 100)));
      onProgress?.(progress);
    };

    xhr.onload = () => {
      let body: { key?: string; hash?: string; error?: string } = {};
      try {
        body = JSON.parse(xhr.responseText || "{}");
      } catch {
        body = {};
      }
      if (xhr.status < 200 || xhr.status >= 300) {
        reject(new Error(body.error || `七牛上传失败：HTTP ${xhr.status}`));
        return;
      }
      onProgress?.(100);
      resolve(body);
    };

    xhr.onerror = () => reject(new Error("七牛直传网络异常"));
    xhr.onabort = () => reject(new Error("七牛直传已取消"));
    xhr.send(formData);
  });
}

async function createSubmitSession(files: {
  audio: File;
  cover?: File | null;
  lyrics?: File | null;
}): Promise<CloudMusicUploadSession> {
  const payload: CloudMusicUploadSessionRequest = {
    audio: {
      fileName: files.audio.name,
      fileSize: files.audio.size,
      mimeType: files.audio.type || "audio/mpeg",
    },
    cover: files.cover
      ? {
          fileName: files.cover.name,
          fileSize: files.cover.size,
          mimeType: files.cover.type || "application/octet-stream",
        }
      : undefined,
    lyrics: files.lyrics
      ? {
          fileName: files.lyrics.name,
          fileSize: files.lyrics.size,
          mimeType: files.lyrics.type || "application/octet-stream",
        }
      : undefined,
  };

  return window.electronAPI.createCloudMusicSubmitSession(payload);
}

async function uploadAndExtractSession(
  session: CloudMusicUploadSession,
  files: {
    audio: File;
    cover?: File | null;
    lyrics?: File | null;
  },
  onProgress?: (phase: "audio" | "cover" | "lyrics" | "processing", percent: number) => void,
): Promise<CloudMusicTrackDto> {
  const audioTicket = session.tickets.find((t) => t.kind === "audio");
  if (!audioTicket) throw new Error("缺少音频上传凭证");

  onProgress?.("audio", 0);
  await uploadCloudAsset(files.audio, audioTicket, (percent) => {
    onProgress?.("audio", percent);
  });

  const coverTicket = session.tickets.find((t) => t.kind === "cover-uploaded");
  if (coverTicket && files.cover) {
    onProgress?.("cover", 0);
    await uploadCloudAsset(files.cover, coverTicket, (percent) => {
      onProgress?.("cover", percent);
    });
    await window.electronAPI.completeCloudMusicSubmitAsset({
      uuid: session.track.uuid,
      kind: "cover-uploaded",
    });
  }

  const lyricsTicket = session.tickets.find((t) => t.kind === "lyrics");
  if (lyricsTicket && files.lyrics) {
    onProgress?.("lyrics", 0);
    await uploadCloudAsset(files.lyrics, lyricsTicket, (percent) => {
      onProgress?.("lyrics", percent);
    });
    await window.electronAPI.completeCloudMusicSubmitAsset({
      uuid: session.track.uuid,
      kind: "lyrics",
    });
  }

  onProgress?.("processing", 100);
  const track = await window.electronAPI.completeCloudMusicSubmitAsset({
    uuid: session.track.uuid,
    kind: "audio",
  });

  return track;
}

/** 压缩产物只生成一次，凭证声明与实际上传共用同一个 File。 */
export async function createAndUploadSubmission(
  files: { audio: File; cover?: File | null; lyrics?: File | null },
  onProgress?: (phase: "prepare" | "audio" | "cover" | "lyrics" | "processing", percent: number) => void,
): Promise<CloudMusicTrackDto> {
  if (files.cover) onProgress?.("prepare", 0);
  const prepared = { ...files, cover: files.cover ? await prepareSubmitCover(files.cover) : null };
  const session = await createSubmitSession(prepared);
  return uploadAndExtractSession(session, prepared, onProgress);
}

export async function replaceSubmitCover(
  uuid: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<CloudMusicTrackDto> {
  file = await prepareSubmitCover(file);
  const reserveInput: CloudMusicAssetReserveRequest = {
    fileName: file.name,
    fileSize: file.size,
    mimeType: file.type || "application/octet-stream",
    kind: "cover-uploaded",
  };

  const ticket = await window.electronAPI.reserveCloudMusicSubmitAsset({
    uuid,
    input: reserveInput,
  });

  await uploadCloudAsset(file, ticket, onProgress);

  return window.electronAPI.completeCloudMusicSubmitAsset({
    uuid,
    kind: "cover-uploaded",
  });
}

export async function removeSubmitCover(uuid: string): Promise<CloudMusicTrackDto> {
  return window.electronAPI.removeCloudMusicSubmitCover({ uuid });
}

export async function replaceSubmitLyrics(
  uuid: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<CloudMusicTrackDto> {
  const reserveInput: CloudMusicAssetReserveRequest = {
    fileName: file.name,
    fileSize: file.size,
    mimeType: file.type || "application/octet-stream",
    kind: "lyrics",
  };

  const ticket = await window.electronAPI.reserveCloudMusicSubmitAsset({
    uuid,
    input: reserveInput,
  });

  await uploadCloudAsset(file, ticket, onProgress);

  return window.electronAPI.completeCloudMusicSubmitAsset({
    uuid,
    kind: "lyrics",
  });
}

export async function saveSubmitTrack(
  uuid: string,
  input: CloudMusicUserSubmitInput,
): Promise<CloudMusicTrackDto> {
  return window.electronAPI.saveCloudMusicSubmission({
    uuid,
    input,
  });
}

export async function getMySubmissions(
  offset = 0,
  limit = 30,
): Promise<import("@/types/cloudMusic").CloudMusicSubmissionHistoryResult> {
  return window.electronAPI.getMyCloudMusicSubmissions({ offset, limit });
}

export async function resubmitTrack(
  uuid: string,
  input: CloudMusicUserSubmitInput,
): Promise<CloudMusicTrackDto> {
  return window.electronAPI.resubmitCloudMusicTrack({
    uuid,
    input,
  });
}
