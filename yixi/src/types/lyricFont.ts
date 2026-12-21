export type LyricFontSource = "system" | "remote" | "local_import";
export type LyricFontFormat = "ttf" | "otf";

export interface RemoteLyricFontFile {
  url: string;
  sha256: string;
  sizeBytes: number;
  format: LyricFontFormat;
}

export interface RemoteLyricFontItem {
  id: string;
  name: string;
  author: string;
  license: string;
  description: string;
  previewText: string;
  sortOrder: number;
  updatedAt: number;
  regular: RemoteLyricFontFile;
  bold: RemoteLyricFontFile | null;
}

export interface InstalledLyricFontRecord {
  id: string;
  name: string;
  author: string;
  license: string;
  description: string;
  previewText: string;
  source: LyricFontSource;
  regularFileName: string;
  regularSha256: string;
  regularSizeBytes: number;
  boldFileName: string | null;
  boldSha256: string | null;
  boldSizeBytes: number;
  installedAt: number;
}

export interface LyricFontStateSnapshot {
  activeFontId: string;
  installed: InstalledLyricFontRecord[];
  remote: RemoteLyricFontItem[];
  version: number;
}

export interface ActiveLyricFontBinaryPayload {
  fontId: string;
  displayName: string;
  version: number;
  regularBytes: Uint8Array | null;
  boldBytes: Uint8Array | null;
}
