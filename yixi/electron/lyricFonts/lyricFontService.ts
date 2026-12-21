import { BrowserWindow, dialog } from "electron";
import { createHash, randomBytes } from "crypto";
import { existsSync, mkdirSync, readFileSync, rmSync, renameSync, writeFileSync, copyFileSync } from "fs";
import path from "path";
import { getAppDataPath } from "../core/appPaths";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import type {
  ActiveLyricFontBinaryPayload,
  InstalledLyricFontRecord,
  LyricFontFormat,
  LyricFontStateSnapshot,
  RemoteLyricFontFile,
  RemoteLyricFontItem,
} from "../../src/types/lyricFont";

const MAX_LYRIC_FONT_BYTES = 25 * 1024 * 1024;
const STATE_FILE = "state.json";

type PersistedState = {
  activeFontId: string;
  installed: InstalledLyricFontRecord[];
  remote: RemoteLyricFontItem[];
};

let versionSeq = 1;
const inFlightDownloads = new Set<string>();
let stateCache: PersistedState | null = null;

function fontsRootDir(): string {
  return getAppDataPath("lyric-fonts");
}

function stateFilePath(): string {
  return path.join(fontsRootDir(), STATE_FILE);
}

function sanitizeId(raw: string): string {
  return raw.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 64) || "font";
}

function fontDir(fontId: string): string {
  return path.join(fontsRootDir(), sanitizeId(fontId));
}

function detectFontFormat(buf: Buffer): LyricFontFormat | null {
  if (buf.length < 4) return null;
  if (buf[0] === 0x00 && buf[1] === 0x01 && buf[2] === 0x00 && buf[3] === 0x00) {
    return "ttf";
  }
  const tag = buf.subarray(0, 4).toString("ascii");
  if (tag === "true") return "ttf";
  if (tag === "OTTO") return "otf";
  return null;
}

function sha256Buffer(buf: Buffer): string {
  return createHash("sha256").update(buf).digest("hex");
}

function isValidInstalledRecord(rec: InstalledLyricFontRecord): boolean {
  if (!rec?.id || !rec?.regularFileName) return false;
  return existsSync(path.join(fontDir(rec.id), rec.regularFileName));
}

function loadState(): PersistedState {
  if (stateCache) return stateCache;
  const fp = stateFilePath();
  let next: PersistedState = { activeFontId: "", installed: [], remote: [] };
  if (existsSync(fp)) {
    try {
      const parsed = JSON.parse(readFileSync(fp, "utf8")) as Partial<PersistedState>;
      const installed = Array.isArray(parsed.installed)
        ? parsed.installed.filter((item) => item && isValidInstalledRecord(item))
        : [];
      const activeFontId =
        typeof parsed.activeFontId === "string" && installed.some((i) => i.id === parsed.activeFontId)
          ? parsed.activeFontId
          : "";
      const remote = Array.isArray(parsed.remote) ? parsed.remote : [];
      next = { activeFontId, installed, remote };
    } catch {
      next = { activeFontId: "", installed: [], remote: [] };
    }
  }
  stateCache = next;
  return next;
}

function saveState(state: PersistedState) {
  stateCache = state;
  const fp = stateFilePath();
  const tmp = fp + ".tmp";
  writeFileSync(tmp, JSON.stringify(state, null, 2), "utf8");
  renameSync(tmp, fp);
}

function toSnapshot(state: PersistedState): LyricFontStateSnapshot {
  return {
    activeFontId: state.activeFontId,
    installed: [...state.installed],
    remote: [...state.remote],
    version: versionSeq,
  };
}

function broadcastLyricFontChanged() {
  const snapshot = toSnapshot(loadState());
  for (const win of BrowserWindow.getAllWindows()) {
    if (win.isDestroyed() || win.webContents.isDestroyed()) continue;
    win.webContents.send("lyric-font:changed", snapshot);
    win.webContents.send("desktop-lyric-window:lyric-font-changed", snapshot.version);
  }
}

export function getLyricFontState(): LyricFontStateSnapshot {
  return toSnapshot(loadState());
}

function normalizeRemoteFile(baseUrl: string, raw: unknown): RemoteLyricFontFile | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = raw as Record<string, unknown>;
  const rawUrl = typeof obj.url === "string" ? obj.url.trim() : "";
  if (!rawUrl) return null;
  const resolvedUrl = /^https?:\/\//i.test(rawUrl)
    ? rawUrl
    : baseUrl + (rawUrl.startsWith("/") ? rawUrl : "/" + rawUrl);
  const format: LyricFontFormat = String(obj.format || "ttf").toLowerCase() === "otf" ? "otf" : "ttf";
  return {
    url: resolvedUrl,
    sha256: typeof obj.sha256 === "string" ? obj.sha256.trim() : "",
    sizeBytes: Number(obj.sizeBytes) || 0,
    format,
  };
}

export async function refreshLyricFontCatalog(): Promise<LyricFontStateSnapshot> {
  const baseUrl = (getServiceDiscoverySnapshot().apiBaseUrl || "").replace(/\/+$/, "");
  if (!baseUrl) {
    throw new Error("服务端地址尚未就绪");
  }
  const res = await fetch(`${baseUrl}/api/client/lyric-fonts/catalog?offset=0&limit=100`, {
    method: "GET",
    signal: AbortSignal.timeout(15000),
  });
  if (!res.ok) {
    throw new Error(`获取歌词字体列表失败（HTTP ${res.status}）`);
  }
  const json = (await res.json()) as {
    success?: boolean;
    msg?: string;
    data?: { list?: Record<string, unknown>[] };
  };
  if (!json?.success) {
    throw new Error(json?.msg || "获取歌词字体列表失败");
  }
  const list = Array.isArray(json.data?.list) ? json.data!.list! : [];
  const remote: RemoteLyricFontItem[] = [];
  for (const row of list) {
    const id = typeof row.id === "string" ? row.id.trim() : "";
    const regular = normalizeRemoteFile(baseUrl, row.regular);
    if (!id || !regular) continue;
    remote.push({
      id,
      name: typeof row.name === "string" && row.name.trim() ? row.name.trim() : id,
      author: typeof row.author === "string" ? row.author : "",
      license: typeof row.license === "string" ? row.license : "",
      description: typeof row.description === "string" ? row.description : "",
      previewText: typeof row.previewText === "string" ? row.previewText : "",
      sortOrder: Number(row.sortOrder) || 0,
      updatedAt: Number(row.updatedAt) || 0,
      regular,
      bold: normalizeRemoteFile(baseUrl, row.bold),
    });
  }
  const current = loadState();
  const next: PersistedState = { ...current, remote };
  saveState(next);
  return toSnapshot(next);
}

async function fetchFontBytes(
  url: string,
  expectedSha256: string,
  onBytes: (received: number) => void
): Promise<{ bytes: Buffer; format: LyricFontFormat; sha256: string }> {
  const res = await fetch(url, {
    method: "GET",
    signal: AbortSignal.timeout(60000),
  });
  if (!res.ok || !res.body) {
    throw new Error(`下载字体失败（HTTP ${res.status}）`);
  }
  const chunks: Buffer[] = [];
  let total = 0;
  const reader = res.body.getReader();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > MAX_LYRIC_FONT_BYTES) {
        throw new Error("字体文件超过 25 MiB 上限");
      }
      chunks.push(Buffer.from(value));
      onBytes(total);
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  const bytes = Buffer.concat(chunks, total);
  const format = detectFontFormat(bytes);
  if (!format) {
    throw new Error("下载内容不是有效的 TTF 或 OTF 字体文件");
  }
  const sha256 = sha256Buffer(bytes);
  if (expectedSha256 && sha256.toLowerCase() !== expectedSha256.toLowerCase()) {
    throw new Error("字体文件校验值不匹配，请重试");
  }
  return { bytes, format, sha256 };
}

export async function downloadLyricFont(
  item: RemoteLyricFontItem,
  onProgress: (percent: number) => void
): Promise<LyricFontStateSnapshot> {
  if (!item?.id || !item?.regular?.url) {
    throw new Error("字体参数无效");
  }
  if (inFlightDownloads.has(item.id)) {
    throw new Error("该字体正在下载中");
  }
  inFlightDownloads.add(item.id);
  const safeId = sanitizeId(item.id);
  const dir = fontDir(safeId);
  try {
    mkdirSync(dir, { recursive: true });
    const expectedTotal = Math.max(1, (item.regular.sizeBytes || 0) + (item.bold?.sizeBytes || 0));
    let completedBefore = 0;
    onProgress(0);

    const reg = await fetchFontBytes(item.regular.url, item.regular.sha256, (received) => {
      const pct = Math.min(99, Math.round(((completedBefore + received) / expectedTotal) * 100));
      onProgress(pct);
    });
    completedBefore += reg.bytes.length;

    let boldFileName: string | null = null;
    let boldSha256: string | null = null;
    let boldSizeBytes = 0;
    if (item.bold?.url) {
      const bold = await fetchFontBytes(item.bold.url, item.bold.sha256, (received) => {
        const pct = Math.min(99, Math.round(((completedBefore + received) / expectedTotal) * 100));
        onProgress(pct);
      });
      boldFileName = `bold.${bold.format}`;
      boldSha256 = bold.sha256;
      boldSizeBytes = bold.bytes.length;
      writeFileSync(path.join(dir, boldFileName), bold.bytes);
    }

    const regularFileName = `regular.${reg.format}`;
    writeFileSync(path.join(dir, regularFileName), reg.bytes);

    const record: InstalledLyricFontRecord = {
      id: safeId,
      name: item.name,
      author: item.author,
      license: item.license,
      description: item.description,
      previewText: item.previewText,
      source: "remote",
      regularFileName,
      regularSha256: reg.sha256,
      regularSizeBytes: reg.bytes.length,
      boldFileName,
      boldSha256,
      boldSizeBytes,
      installedAt: Date.now(),
    };

    const current = loadState();
    const installed = [record, ...current.installed.filter((r) => r.id !== safeId)];
    const next: PersistedState = { ...current, installed };
    saveState(next);
    onProgress(100);
    broadcastLyricFontChanged();
    return toSnapshot(next);
  } finally {
    inFlightDownloads.delete(item.id);
  }
}

export async function importLocalLyricFont(
  parentWindow: BrowserWindow | null
): Promise<{ canceled: boolean; record?: InstalledLyricFontRecord; state: LyricFontStateSnapshot }> {
  const options: Electron.OpenDialogOptions = {
    title: "导入本地歌词字体",
    properties: ["openFile"],
    filters: [{ name: "字体文件 (.ttf, .otf)", extensions: ["ttf", "otf"] }],
  };
  const result = parentWindow
    ? await dialog.showOpenDialog(parentWindow, options)
    : await dialog.showOpenDialog(options);

  if (result.canceled || !result.filePaths.length) {
    return { canceled: true, state: toSnapshot(loadState()) };
  }
  const sourcePath = result.filePaths[0];
  const rawBytes = readFileSync(sourcePath);
  if (rawBytes.length < 4 || rawBytes.length > MAX_LYRIC_FONT_BYTES) {
    throw new Error("字体文件大小须在 1 字节至 25 MiB 之间");
  }
  const format = detectFontFormat(rawBytes);
  if (!format) {
    throw new Error("暂不支持该字体文件，请选择有效的单文件 .ttf 或 .otf 字体");
  }

  const fontId = `local-${randomBytes(4).toString("hex")}`;
  const dir = fontDir(fontId);
  mkdirSync(dir, { recursive: true });
  const regularFileName = `regular.${format}`;
  copyFileSync(sourcePath, path.join(dir, regularFileName));

  const baseName = path.basename(sourcePath).replace(/\.(ttf|otf)$/i, "").trim() || `本地 ${format.toUpperCase()} 字体`;
  const record: InstalledLyricFontRecord = {
    id: fontId,
    name: baseName,
    author: "本地导入",
    license: "个人本地文件",
    description: "从电脑本地导入的歌词字体",
    previewText: "",
    source: "local_import",
    regularFileName,
    regularSha256: sha256Buffer(rawBytes),
    regularSizeBytes: rawBytes.length,
    boldFileName: null,
    boldSha256: null,
    boldSizeBytes: 0,
    installedAt: Date.now(),
  };

  const current = loadState();
  const next: PersistedState = {
    ...current,
    activeFontId: record.id,
    installed: [record, ...current.installed],
  };
  versionSeq += 1;
  saveState(next);
  broadcastLyricFontChanged();
  return { canceled: false, record, state: toSnapshot(next) };
}

export function selectLyricFont(fontId: string): LyricFontStateSnapshot {
  const trimmed = (fontId || "").trim();
  const current = loadState();
  if (!trimmed) {
    versionSeq += 1;
    const next: PersistedState = { ...current, activeFontId: "" };
    saveState(next);
    broadcastLyricFontChanged();
    return toSnapshot(next);
  }
  const target = current.installed.find((r) => r.id === trimmed);
  if (!target || !isValidInstalledRecord(target)) {
    throw new Error("所选字体不存在或文件已缺失");
  }
  versionSeq += 1;
  const next: PersistedState = { ...current, activeFontId: target.id };
  saveState(next);
  broadcastLyricFontChanged();
  return toSnapshot(next);
}

export function deleteLyricFont(fontId: string): LyricFontStateSnapshot {
  const safeId = sanitizeId(fontId || "");
  const current = loadState();
  const installed = current.installed.filter((r) => r.id !== safeId);
  const activeFontId = current.activeFontId === safeId ? "" : current.activeFontId;
  const dir = fontDir(safeId);
  if (existsSync(dir)) {
    rmSync(dir, { recursive: true, force: true });
  }
  if (activeFontId !== current.activeFontId) {
    versionSeq += 1;
  }
  const next: PersistedState = { ...current, activeFontId, installed };
  saveState(next);
  broadcastLyricFontChanged();
  return toSnapshot(next);
}

export function readActiveLyricFontBinary(): ActiveLyricFontBinaryPayload {
  const current = loadState();
  if (!current.activeFontId) {
    return { fontId: "", displayName: "系统默认", version: versionSeq, regularBytes: null, boldBytes: null };
  }
  const rec = current.installed.find((r) => r.id === current.activeFontId);
  if (!rec) {
    return { fontId: "", displayName: "系统默认", version: versionSeq, regularBytes: null, boldBytes: null };
  }
  const regPath = path.join(fontDir(rec.id), rec.regularFileName);
  if (!existsSync(regPath)) {
    return { fontId: "", displayName: "系统默认", version: versionSeq, regularBytes: null, boldBytes: null };
  }
  const regularBuf = readFileSync(regPath);
  let boldBytes: Uint8Array | null = null;
  if (rec.boldFileName) {
    const boldPath = path.join(fontDir(rec.id), rec.boldFileName);
    if (existsSync(boldPath)) {
      const boldBuf = readFileSync(boldPath);
      boldBytes = new Uint8Array(boldBuf.buffer, boldBuf.byteOffset, boldBuf.byteLength);
    }
  }
  return {
    fontId: rec.id,
    displayName: rec.name,
    version: versionSeq,
    regularBytes: new Uint8Array(regularBuf.buffer, regularBuf.byteOffset, regularBuf.byteLength),
    boldBytes,
  };
}
