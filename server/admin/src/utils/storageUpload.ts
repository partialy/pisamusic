export type StorageUploadTicket = {
  provider?: "qiniu" | "r2";
  method?: "POST" | "PUT" | "MULTIPART";
  sessionId?: string;
  key: string;
  bucket?: string;
  uploadUrl: string;
  uploadToken: string;
  headers?: Record<string, string>;
  partSize?: number;
  partCount?: number;
  expiresAt?: number;
};

type Progress = (percent: number) => void;

function put(url: string, data: Blob, headers: Record<string, string>, onBytes: (bytes: number) => void, signal?: AbortSignal) {
  return new Promise<number>((resolve, reject) => {
    signal?.throwIfAborted();
    const xhr = new XMLHttpRequest();
    const cancel = () => xhr.abort();
    xhr.open("PUT", url);
    for (const [key, value] of Object.entries(headers)) xhr.setRequestHeader(key, value);
    xhr.upload.onprogress = event => onBytes(event.loaded);
    xhr.onload = () => resolve(xhr.status);
    xhr.onerror = () => reject(new Error("对象存储上传网络异常"));
    xhr.onabort = () => reject(new Error("上传已取消"));
    xhr.onloadend = () => signal?.removeEventListener("abort", cancel);
    signal?.addEventListener("abort", cancel, { once: true });
    xhr.send(data);
  });
}

type Parts = (id: string, partNumbers: number[]) => Promise<Array<{ partNumber: number; uploadUrl: string }>>;
type Renew = (id: string) => Promise<StorageUploadTicket>;

export async function uploadR2File(file: File, ticket: StorageUploadTicket, parts: Parts, renew: Renew, onProgress?: Progress, signal?: AbortSignal) {
  if (!ticket.sessionId) throw new Error("缺少对象存储上传会话");
  const report = (bytes: number) => onProgress?.(Math.min(99, Math.round(bytes * 100 / file.size)));
  if (ticket.method === "PUT") {
    let current = ticket;
    for (let attempt = 0; attempt < 3; attempt++) {
      if (attempt || (current.expiresAt && current.expiresAt < Date.now() + 5_000)) current = await renew(ticket.sessionId);
      let status: number;
      try { status = await put(current.uploadUrl, file, current.headers ?? {}, report, signal); }
      catch (error) { if (signal?.aborted || attempt === 2) throw error; else continue; }
      if ((status >= 200 && status < 300) || status === 412) { onProgress?.(100); return; }
      if (![401, 403, 408, 429, 500, 502, 503, 504].includes(status) || attempt === 2) throw new Error("对象上传失败：HTTP " + status);
    }
    return;
  }
  const { partSize, partCount, sessionId } = ticket;
  if (!partSize || !partCount || Math.ceil(file.size / partSize) !== partCount) throw new Error("对象分片声明无效");
  const completed = new Map<number, number>();
  const progress = new Map<number, number>();
  const update = () => report([...completed.values(), ...progress.values()].reduce((sum, size) => sum + size, 0));
  for (let first = 1; first <= partCount; first += 3) {
    const numbers = Array.from({ length: Math.min(3, partCount - first + 1) }, (_, index) => first + index);
    const signed = await parts(sessionId, numbers);
    await Promise.all(numbers.map(async number => {
      const slice = file.slice((number - 1) * partSize, number * partSize);
      let url = signed.find(item => item.partNumber === number)?.uploadUrl;
      for (let attempt = 0; attempt < 3; attempt++) {
        signal?.throwIfAborted();
        if (attempt) url = (await parts(sessionId, [number]))[0]?.uploadUrl;
        if (!url) throw new Error("分片上传凭证缺失");
        progress.delete(number);
        update();
        try {
          const status = await put(url, slice, {}, bytes => { progress.set(number, bytes); update(); }, signal);
          if (status < 200 || status >= 300) throw new Error("分片上传失败：HTTP " + status);
          completed.set(number, slice.size);
          progress.delete(number);
          update();
          return;
        } catch (error) {
          if (attempt === 2 || signal?.aborted) throw error;
        }
      }
    }));
  }
  onProgress?.(100);
}
