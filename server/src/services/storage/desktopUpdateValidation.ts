import { parse } from "yaml";
import { desktopAssetFromRecord, readDesktopUpdateAssets, readFileRecordById } from "../../db/configStore";
import { storageReadUrl } from "./objectStorage";

const MAX_MANIFEST_BYTES = 256 * 1024;

function manifestFileName(value: unknown): string {
  if (typeof value !== "string" || !value || /[\\/?#]/.test(value)) return "";
  try {
    const decoded = decodeURIComponent(value);
    return /[\\/?#]/.test(decoded) ? "" : decoded;
  } catch {
    return "";
  }
}

export async function validateDesktopUpdateManifest(input: { version: string; platform: "win32"; arch: "x64"; assetIds?: string[] }) {
  const assets = input.assetIds?.length
    ? (await Promise.all(input.assetIds.map(id => readFileRecordById(id))))
      .map(file => file?.status === "uploaded" ? desktopAssetFromRecord(file) : null)
    : await readDesktopUpdateAssets(input.version, input.platform, input.arch);
  if (assets.some(asset => asset?.status !== "uploaded" || (asset.platform !== input.platform || asset.arch !== input.arch))) {
    throw new Error("更新文件不可用或平台不一致");
  }
  const manifest = assets.find(asset => asset?.fileType === "latest-yml");
  const installer = assets.find(asset => asset?.fileType === "installer");
  const blockmap = assets.find(asset => asset?.fileType === "blockmap");
  if (!manifest || !installer || manifest.fileSize <= 0 || manifest.fileSize > MAX_MANIFEST_BYTES) {
    throw new Error("需要提供安装包和有效的 latest.yml");
  }
  const response = await fetch(await storageReadUrl(manifest, 60), { redirect: "error", signal: AbortSignal.timeout(15_000) });
  if (!response.ok || !response.body) throw new Error("无法读取 latest.yml");
  const reader = response.body.getReader();
  const data = Buffer.alloc(manifest.fileSize);
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (size + value.byteLength > data.length) throw new Error("latest.yml 大小与登记记录不符");
      data.set(value, size);
      size += value.byteLength;
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  if (size !== manifest.fileSize) throw new Error("latest.yml 返回内容不完整");

  let document: { version?: unknown; path?: unknown; sha512?: unknown; files?: unknown } | null;
  try { document = parse(data.toString("utf8"), { maxAliasCount: 0, uniqueKeys: true }); }
  catch { throw new Error("latest.yml 格式无效，请使用 electron-builder 生成的文件"); }
  const version = typeof document?.version === "string" ? document.version.replace(/^v/i, "") : "";
  if (version !== input.version.replace(/^v/i, "")) throw new Error("latest.yml 中的版本与发布版本不一致");
  const declared = (Array.isArray(document?.files) ? document.files : [{ url: document?.path, sha512: document?.sha512 }])
    .find(file => file && typeof file === "object" && manifestFileName(file.url) === installer.fileName);
  if (!declared || typeof declared.sha512 !== "string" || !/^[A-Za-z0-9+/]{86}==$/.test(declared.sha512) ||
      (declared.size !== undefined && declared.size !== installer.fileSize)) throw new Error("latest.yml 的安装包名称、大小或 SHA-512 无效");
  if (blockmap && blockmap.fileName !== installer.fileName + ".blockmap") throw new Error("blockmap 名称与安装包不匹配");
}
