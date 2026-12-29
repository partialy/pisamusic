import { constants, type BigIntStats } from "node:fs";
import { access, stat } from "node:fs/promises";
import { sniffAudioFile } from "../download/audioContainerSniffer";
import { identifyFile, type FileIdentity } from "../download/downloadFileLocks";

export type PlaybackFileExpectation = { identity?: string; size?: number; signature?: string; downloaded?: boolean };

export function localFileSignature(info: BigIntStats): string | undefined {
  if (!info.isFile() || info.ino <= 0n || info.size <= 0n || info.mtimeNs <= 0n || info.ctimeNs <= 0n) return undefined;
  return [info.dev, info.ino, info.size, info.mtimeNs, info.ctimeNs].join(":");
}

export function localFileKey(file: FileIdentity) {
  return file.identity.endsWith(":0") ? file.keys[0] : `inode:${file.identity}`;
}

/** Used again under the shared playback lease before returning a file URL. */
export async function readPlaybackFileVersion(file: FileIdentity, expected: PlaybackFileExpectation = {}) {
  if (file.size <= 0 || (expected.identity && expected.identity !== file.identity) ||
      (expected.size && expected.size !== file.size)) return undefined;
  try {
    await access(file.canonicalPath, constants.R_OK);
    const info = await stat(file.canonicalPath, { bigint: true });
    if (!info.isFile() || Number(info.size) !== file.size || `${info.dev}:${info.ino}` !== file.identity) return undefined;
    const signature = localFileSignature(info);
    if (expected.signature && signature !== expected.signature) return undefined;
    if (expected.downloaded && !await sniffAudioFile(file.canonicalPath)) return undefined;
    return signature ?? `${file.identity}:${info.size}:${info.mtimeNs}:${info.ctimeNs}`;
  } catch {
    return undefined;
  }
}

export async function readPlaybackFile(path: string, expected?: PlaybackFileExpectation) {
  try {
    const file = await identifyFile(path);
    const version = await readPlaybackFileVersion(file, expected);
    return version ? { ...file, version } : undefined;
  } catch {
    return undefined;
  }
}
