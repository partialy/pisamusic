import fs from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";

export type NativeDesktopCrypto = {
  nativeRandomHex(byteCount: number): string;
  nativeSha256Hex(input: Buffer): string;
  nativeSignRequest(
    method: string,
    encodedPath: string,
    sortedEncodedQuery: string,
    bodyHashHex: string,
    ts: string,
    nonce: string,
    randomHex: string,
  ): string;
  nativeEncryptRequest(
    randomHex: string,
    method: string,
    encodedPath: string,
    ts: string,
    nonce: string,
    plainUtf8: Buffer,
  ): string;
  nativeDecryptResponse(randomHex: string, encDataB64Url: string): Buffer;
  nativeSha256Base64(input: Buffer): string;
  nativeSignGateway(
    method: string,
    encodedPath: string,
    canonicalQuery: string,
    bodySha256B64: string,
    timestamp: string,
    nonce: string,
    asValue: string,
    secret: string,
  ): string;
  nativeDecryptLegacyGateway(fullKeyHex: string, encDataB64Url: string): Buffer;
};

let cachedAddon: NativeDesktopCrypto | null = null;

function candidatePaths(): string[] {
  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const candidates: string[] = [];
  if (typeof process.resourcesPath === "string" && process.resourcesPath.length > 0) {
    candidates.push(
      path.join(
        process.resourcesPath,
        "app.asar.unpacked",
        "native",
        "dist",
        "pm_crypto_desktop.node",
      ),
    );
  }
  candidates.push(path.resolve(currentDir, "../../native/dist/pm_crypto_desktop.node"));
  candidates.push(path.resolve(process.cwd(), "native/dist/pm_crypto_desktop.node"));
  return candidates;
}

export function loadNativeDesktopCrypto(): NativeDesktopCrypto {
  if (cachedAddon) return cachedAddon;
  const candidates = candidatePaths();
  const found = candidates.find((filePath) => fs.existsSync(filePath));
  if (!found) {
    throw new Error(
      `未找到 PC 原生加密模块 pm_crypto_desktop.node，请先执行 pnpm --dir yixi build:native（已查找: ${candidates.join(", ")}）`,
    );
  }
  const req = createRequire(import.meta.url);
  cachedAddon = req(found) as NativeDesktopCrypto;
  return cachedAddon;
}
