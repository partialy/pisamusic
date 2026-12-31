import { copyFile, readFile, rename, rm, writeFile } from "node:fs/promises";
import { randomUUID } from "node:crypto";
import { constants } from "node:fs";
import { sniffAudioFile } from "./audioContainerSniffer";
import path from "node:path";
import { parseFile } from "music-metadata";
import { writeCoverImageToFile, writeTags } from "@yortyrh/tagpilot-lib";

export type AudioMetadata = {
  title: string;
  artist: string;
  album: string;
  source: string;
  songId: string;
  qualityKey: string;
  lyrics: string;
  cover: {
    data: Buffer;
    mimeType: string;
  } | null;
};

export type AudioMetadataWriteOptions = {
  embedTags: boolean;
  embedCover: boolean;
  embedLyrics: boolean;
  customFields?: "preserve" | "missing";
  targetId3Major?: 3 | 4;
};

export type AudioMetadataWriteResult = {
  ok: boolean;
  warnings: string[];
};

const PM_INFO_FIELD = "pm-info";
const PM_QUALITY_FIELD = "pm-quality";
const MP4_PM_INFO_MEAN = "cn.partialy.pm";
const FLAC_MAX_BLOCK_LENGTH = 0xffffff;
const VALID_PM_QUALITIES = new Set([
  "dsd", "32bit", "192k", "96k", "dolby", "hires", "24bit", "sq", "hq", "mp3", "aac", "ogg", "opus",
]);

export function sanitizeMetadataText(value: string): string {
  return value
    .replace(/\uFEFF/g, "")
    .replace(/\uFFFE/g, "")
    .replace(/\r\n/g, "\n")
    .replace(/\r/g, "\n")
    .trim();
}

export function formatPmInfo(source: string, songId: string) {
  const normalizedSource = source.trim().toLowerCase();
  const normalizedId = songId.trim();
  if (!normalizedSource || normalizedSource === "local" || !normalizedId) return "";
  return `${normalizedSource}:${normalizedId}`;
}

export function formatPmQuality(qualityKey: string): string {
  const raw = qualityKey.trim().toLowerCase();
  if (!raw) return "";
  const sep = raw.indexOf(":");
  const value = sep >= 0 ? raw.slice(sep + 1) : raw;
  switch (value) {
    case "jymaster":
    case "master":
    case "viper_tape":
    case "super":
      return "96k";
    case "dolby":
    case "spatial":
    case "jyeffect":
    case "sky":
    case "vivid":
    case "viper_atmos":
    case "atmos":
    case "atmos_51":
    case "atmos_71":
    case "dts_x":
    case "multichannel":
      return "dolby";
    case "hires":
    case "high_res":
    case "viper_hifi":
      return "hires";
    case "high":
      return raw.startsWith("kg:") || raw.startsWith("kg-lite:") ? "hires" : "hq";
    case "lossless":
    case "flac":
    case "999000":
    case "sq":
    case "viper_clear":
      return "sq";
    case "320":
    case "320000":
    case "exhigh":
    case "ogg_320":
    case "ultra":
      return "hq";
    case "aac_48":
    case "aac_96":
    case "aac_192":
      return "aac";
    case "ogg_96":
    case "ogg_192":
      return "ogg";
    case "128":
    case "128000":
    case "192000":
    case "standard":
    case "higher":
    case "low":
      return "mp3";
    default:
      return VALID_PM_QUALITIES.has(value) ? value : "";
  }
}

/** 修复专用补缺入口：只传缺失普通字段与 pm-info，已有歌词帧及标签由写后核验兜底保护。 */
export async function fillMissingAudioMetadata(filePath: string, metadata: AudioMetadata, options: AudioMetadataWriteOptions) {
  const before = await parseFile(filePath, { duration: false });
  const common = before.common;
  const isMp3 = path.extname(filePath).toLowerCase() === ".mp3";
  const beforeMp3 = isMp3 ? parseId3Tag(await readFile(filePath)) : null;
  const originalMp3Lyrics = beforeMp3 ? beforeMp3.frames.filter(frame => frame.id === "USLT") : [];
  const targetId3Major: 3 | 4 = beforeMp3?.major === 4 ? 4 : 3;
  const cleanTitle = sanitizeMetadataText(metadata.title);
  const cleanArtist = sanitizeMetadataText(metadata.artist);
  const cleanAlbum = sanitizeMetadataText(metadata.album);
  const tags: Parameters<typeof writeTags>[1] = {};
  if (!common.title && cleanTitle) tags.title = cleanTitle;
  if (!common.artist && !common.artists?.length && cleanArtist) tags.artists = [cleanArtist];
  if (!common.album && cleanAlbum) tags.album = cleanAlbum;
  if (options.embedTags && Object.keys(tags).length) {
    if (path.extname(filePath).toLowerCase() === ".flac") {
      await ensureFlacVorbisCommentBlock(filePath);
    }
    await writeTags(filePath, tags);
  }
  const pmInfo = formatPmInfo(metadata.source, metadata.songId);
  const pmQuality = formatPmQuality(metadata.qualityKey);
  const result = await writeAudioMetadata(filePath, metadata,
    { embedTags: false, embedCover: options.embedCover && !common.picture?.length,
    customFields: pmInfo || pmQuality ? "missing" : "preserve",
    embedLyrics: options.embedLyrics && !common.lyrics?.length && originalMp3Lyrics.length === 0,
    targetId3Major });
  if (!result.ok) throw new Error(result.warnings.join("；"));
  if (originalMp3Lyrics.length) {
    const parsed = parseId3Tag(await readFile(filePath));
    await writeFile(filePath, Buffer.concat([buildId3Tag([...parsed.frames.filter(frame => frame.id !== "USLT"), ...originalMp3Lyrics], targetId3Major), parsed.audio]));
  }
  const parsedAfter = await parseFile(filePath, { duration: false });
  const after = parsedAfter.common;
  // 原生字段含未映射到 common 的私有、多值与图片元信息，逐项计数保护，禁止折叠丢值。
  for (const [format, tags] of Object.entries(before.native)) {
    const remaining = new Map<string, number>();
    for (const tag of parsedAfter.native[format] || []) {
      const key = JSON.stringify(tag); remaining.set(key, (remaining.get(key) || 0) + 1);
    }
    for (const tag of tags) {
      const key = JSON.stringify(tag), count = remaining.get(key) || 0;
      if (!count) throw new Error(`修复副本改变已有原生标签 ${format}/${tag.id}，已放弃替换`);
      remaining.set(key, count - 1);
    }
  }
  // 已有有效字段必须保持；不接受原生库意外清空/改写元数据的副本。
  for (const [field, value] of Object.entries(common)) {
    if (value == null || value === "" || (Array.isArray(value) && value.length === 0)) continue;
    if (JSON.stringify(value) !== JSON.stringify((after as unknown as Record<string, unknown>)[field])) throw new Error(`修复副本改变已有 ${field}，已放弃替换`);
  }
}

export async function writeAudioMetadata(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
): Promise<AudioMetadataWriteResult> {
  if (path.extname(filePath).toLowerCase() === ".ogg") {
    // 原文件作为备份保留，只有副本通过回读校验才原子替换。
    const staged = path.join(path.dirname(filePath), `.pm-${randomUUID()}.ogg`);
    try {
      await copyFile(filePath, staged, constants.COPYFILE_EXCL);
      const before = await parseFile(filePath, { duration: true });
      const result = await writeAudioMetadataInPlace(staged, metadata, options);
      if (!result.ok) return result;
      const after = await parseFile(staged, { duration: true });
      if (await sniffAudioFile(staged) !== "ogg" || !before.format.duration
        || !after.format.duration || before.format.codec !== after.format.codec
        || before.format.sampleRate!==after.format.sampleRate || before.format.numberOfChannels!==after.format.numberOfChannels
        || Math.abs(before.format.duration - after.format.duration) > 0.01) {
        throw new Error("OGG 写入后音频校验失败");
      }
      if(options.embedTags){for(const [wanted,actual] of [[metadata.title,after.common.title],[metadata.artist,after.common.artist],[metadata.album,after.common.album]]){if(sanitizeMetadataText(wanted??"")&&sanitizeMetadataText(wanted??"")!==sanitizeMetadataText(actual??""))throw new Error("OGG 标签回读不一致");}}
      await rename(staged, filePath);
      return result;
    } catch (error) {
      return { ok: false, warnings: [error instanceof Error ? error.message : String(error)] };
    } finally { await rm(staged, { force: true }).catch(() => undefined); }
  }
  return writeAudioMetadataInPlace(filePath, metadata, options);
}

async function writeAudioMetadataInPlace(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
): Promise<AudioMetadataWriteResult> {
  const warnings: string[] = [];
  const extension = path.extname(filePath).toLowerCase();
  const protectContainer = [".mp3", ".flac", ".m4a", ".mp4", ".aac", ".ogg"].includes(extension);
  const backup = protectContainer ? await readFile(filePath) : null;
  const sanitized: AudioMetadata = {
    ...metadata,
    title: sanitizeMetadataText(metadata.title),
    artist: sanitizeMetadataText(metadata.artist),
    album: sanitizeMetadataText(metadata.album),
    lyrics: sanitizeMetadataText(metadata.lyrics),
  };
  const targetId3Major: 3 | 4 = options.targetId3Major ?? 3;

  try {
    // 原生普通标签写入会重序列化 USLT（连语言字段也会改变），关闭歌词时恢复原帧。
    const preserveMp3Lyrics = extension === ".mp3"
      && (!options.embedLyrics || !sanitized.lyrics);
    const originalLyrics = preserveMp3Lyrics
      ? parseId3Tag(backup ?? await readFile(filePath)).frames.filter(frame => frame.id === "USLT") : null;
    await writeBaseTags(filePath, sanitized, options);
    if (originalLyrics && originalLyrics.length > 0) {
      const parsed = parseId3Tag(await readFile(filePath));
      await writeFile(filePath, Buffer.concat([
        buildId3Tag([...parsed.frames.filter(frame => frame.id !== "USLT"), ...originalLyrics], targetId3Major), parsed.audio,
      ]));
    }

    const pmInfo = formatPmInfo(sanitized.source, sanitized.songId);
    const pmQuality = formatPmQuality(sanitized.qualityKey);
    const needCustom = (options.embedLyrics && Boolean(sanitized.lyrics))
      || (options.customFields !== "preserve" && (Boolean(pmInfo) || Boolean(pmQuality)));
    if (needCustom) {
      const customResult = await writeFormatSpecificMetadata(filePath, sanitized, options, targetId3Major);
      warnings.push(...customResult.warnings);
    } else if (extension === ".mp3" && !(originalLyrics && originalLyrics.length > 0)) {
      // tagpilot-lib 默认写出 ID3v2.4(UTF-8)；必要时转为规范 ID3v2.3 保证跨播放器封面/文本兼容。
      const parsed = parseId3Tag(await readFile(filePath));
      if (parsed.major > 0 && parsed.major !== targetId3Major && parsed.frames.length > 0) {
        await writeFile(filePath, Buffer.concat([buildId3Tag(parsed.frames, targetId3Major), parsed.audio]));
      }
    }

    if (protectContainer && backup) {
      const expectCover = Boolean(options.embedCover && sanitized.cover);
      const parsedAfter = await parseFile(filePath, { skipCovers: !expectCover, duration: true });
      if (
        !parsedAfter.format.container
        || !parsedAfter.format.codec
        || !(parsedAfter.format.duration && parsedAfter.format.duration > 0)
      ) {
        throw new Error(`${extension.toUpperCase().slice(1)} 元数据写入后音频校验失败`);
      }
      if (expectCover && !parsedAfter.common.picture?.length) {
        throw new Error(`${extension.toUpperCase().slice(1)} 封面写入后校验失败`);
      }
    }
  } catch (error) {
    if (backup) {
      await writeFile(filePath, backup).catch(() => undefined);
      return {
        ok: false,
        warnings: [error instanceof Error ? error.message : String(error)],
      };
    }
    throw error;
  }

  return {
    ok: warnings.length === 0,
    warnings,
  };
}

async function writeBaseTags(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  if (
    path.extname(filePath).toLowerCase() === ".flac"
    && (options.embedTags || (options.embedCover && metadata.cover))
  ) {
    await ensureFlacVorbisCommentBlock(filePath);
  }
  if (options.embedTags) {
    await writeTags(filePath, {
      title: metadata.title,
      artists: metadata.artist ? [metadata.artist] : [],
      album: metadata.album,
    });
  }
  if (options.embedCover && metadata.cover) {
    await writeCoverImageToFile(filePath, metadata.cover.data);
  }
}

async function writeFormatSpecificMetadata(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions,
  targetId3Major: 3 | 4
): Promise<AudioMetadataWriteResult> {
  const extension = path.extname(filePath).toLowerCase();
  try {
    if (extension === ".mp3") {
      await writeMp3CustomMetadata(filePath, metadata, options, targetId3Major);
      return { ok: true, warnings: [] };
    }
    if (extension === ".flac") {
      await writeFlacCustomMetadata(filePath, metadata, options);
      return { ok: true, warnings: [] };
    }
    if (extension === ".m4a" || extension === ".aac" || extension === ".mp4") {
      await writeM4aCustomMetadata(filePath, metadata, options);
      return { ok: true, warnings: [] };
    }
    return {
      ok: false,
      warnings: [`${extension || "未知格式"} 暂不支持歌词和自定义字段写入`],
    };
  } catch (error) {
    return {
      ok: false,
      warnings: [error instanceof Error ? error.message : String(error)],
    };
  }
}

async function writeMp3CustomMetadata(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions,
  targetId3Major: 3 | 4
) {
  const buffer = await readFile(filePath);
  const parsed = parseId3Tag(buffer);
  const pmInfo = formatPmInfo(metadata.source, metadata.songId);
  const pmQuality = formatPmQuality(metadata.qualityKey);
  const replaceLyrics = Boolean(options.embedLyrics && metadata.lyrics);
  const replacePmInfo = Boolean(pmInfo) && options.customFields !== "preserve" && options.customFields !== "missing";
  const replacePmQuality = Boolean(pmQuality) && options.customFields !== "preserve" && options.customFields !== "missing";
  const hasPmInfo = parsed.frames.some(
    (frame) => frame.id === "TXXX" && readId3TxxxDescription(frame.data).toLowerCase() === PM_INFO_FIELD
  );
  const hasPmQuality = parsed.frames.some(
    (frame) => frame.id === "TXXX" && readId3TxxxDescription(frame.data).toLowerCase() === PM_QUALITY_FIELD
  );
  const frames = parsed.frames.filter((frame) => {
    if (frame.id === "USLT") return !replaceLyrics;
    if (frame.id === "TXXX") {
      const desc = readId3TxxxDescription(frame.data).toLowerCase();
      if (replacePmInfo && desc === PM_INFO_FIELD) return false;
      if (replacePmQuality && desc === PM_QUALITY_FIELD) return false;
    }
    return true;
  });
  if (pmInfo && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmInfo)) {
    frames.push(createTxxxFrame(PM_INFO_FIELD, pmInfo));
  }
  if (pmQuality && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmQuality)) {
    frames.push(createTxxxFrame(PM_QUALITY_FIELD, pmQuality));
  }
  if (replaceLyrics) {
    frames.push(createUsltFrame(metadata.lyrics));
  }
  const tag = buildId3Tag(frames, targetId3Major);
  await writeFile(filePath, Buffer.concat([tag, parsed.audio]));
}

type Id3Frame = {
  id: string;
  data: Buffer;
  flags?: number;
};

function deunsyncId3(buffer: Buffer): Buffer {
  const out: number[] = [];
  for (let i = 0; i < buffer.length; i += 1) {
    out.push(buffer[i]);
    if (buffer[i] === 0xff && i + 1 < buffer.length && buffer[i + 1] === 0x00) {
      i += 1;
    }
  }
  return Buffer.from(out);
}

export function parseId3Tag(buffer: Buffer) {
  if (buffer.length < 10 || buffer.subarray(0, 3).toString("latin1") !== "ID3") {
    return { major: 0, frames: [] as Id3Frame[], audio: buffer };
  }
  const major = buffer[3];
  const headerFlags = buffer[5];
  const tagSize = decodeSynchsafe(buffer.subarray(6, 10));
  const hasFooter = major === 4 && (headerFlags & 0x10) !== 0;
  const tagBodyEnd = Math.min(10 + tagSize, buffer.length);
  const audioStart = Math.min(10 + tagSize + (hasFooter ? 10 : 0), buffer.length);
  if (major !== 3 && major !== 4) {
    return { major, frames: [] as Id3Frame[], audio: buffer.subarray(audioStart) };
  }
  let frameBuffer = buffer.subarray(10, tagBodyEnd);
  const tagUnsync = (headerFlags & 0x80) !== 0;
  if (major === 3 && tagUnsync) {
    frameBuffer = deunsyncId3(frameBuffer);
  }
  let offset = 0;
  if ((headerFlags & 0x40) !== 0 && frameBuffer.length >= 4) {
    if (major === 3) {
      const extSize = frameBuffer.readUInt32BE(0);
      offset = Math.min(4 + extSize, frameBuffer.length);
    } else {
      const extSize = decodeSynchsafe(frameBuffer.subarray(0, 4));
      offset = Math.min(Math.max(extSize, 4), frameBuffer.length);
    }
  }
  const frames: Id3Frame[] = [];
  while (offset + 10 <= frameBuffer.length) {
    const id = frameBuffer.subarray(offset, offset + 4).toString("latin1");
    if (!/^[A-Z0-9]{4}$/.test(id)) break;
    const size = major === 4
      ? decodeSynchsafe(frameBuffer.subarray(offset + 4, offset + 8))
      : frameBuffer.readUInt32BE(offset + 4);
    if (size <= 0 || offset + 10 + size > frameBuffer.length) break;
    const flag1 = frameBuffer[offset + 8];
    let flag2 = frameBuffer[offset + 9];
    let data = frameBuffer.subarray(offset + 10, offset + 10 + size);
    if (major === 4) {
      const frameUnsync = (flag2 & 0x02) !== 0;
      const hasDli = (flag2 & 0x01) !== 0;
      if (frameUnsync || tagUnsync) {
        data = deunsyncId3(data);
      }
      if (hasDli && data.length >= 4) {
        data = data.subarray(4);
      }
      flag2 &= ~0x03;
    }
    frames.push({
      id,
      data,
      flags: (flag1 << 8) | flag2,
    });
    offset += 10 + size;
  }
  return { major, frames, audio: buffer.subarray(audioStart) };
}

function decodeEncodedString(encoding: number, raw: Buffer): string {
  if (encoding === 3) return raw.toString("utf8");
  if (encoding === 0) return raw.toString("latin1");
  if (encoding === 2 || (raw.length >= 2 && raw[0] === 0xfe && raw[1] === 0xff)) {
    const sliced = raw.length >= 2 && raw[0] === 0xfe && raw[1] === 0xff ? raw.subarray(2) : raw;
    const swapped = Buffer.from(sliced);
    for (let i = 0; i + 1 < swapped.length; i += 2) {
      const tmp = swapped[i];
      swapped[i] = swapped[i + 1];
      swapped[i + 1] = tmp;
    }
    return swapped.toString("utf16le");
  }
  const sliced = raw.length >= 2 && raw[0] === 0xff && raw[1] === 0xfe ? raw.subarray(2) : raw;
  return sliced.toString("utf16le");
}

function splitTerminatedEncodedString(encoding: number, payload: Buffer): { text: string; rest: Buffer } {
  if (encoding === 1 || encoding === 2) {
    let end = 0;
    while (end + 1 < payload.length) {
      if (payload[end] === 0 && payload[end + 1] === 0) break;
      end += 2;
    }
    const raw = payload.subarray(0, end);
    const nextStart = end + 1 < payload.length && payload[end] === 0 && payload[end + 1] === 0 ? end + 2 : payload.length;
    return { text: decodeEncodedString(encoding, raw), rest: payload.subarray(nextStart) };
  }
  const nullIndex = payload.indexOf(0);
  if (nullIndex < 0) return { text: decodeEncodedString(encoding, payload), rest: Buffer.alloc(0) };
  return {
    text: decodeEncodedString(encoding, payload.subarray(0, nullIndex)),
    rest: payload.subarray(nullIndex + 1),
  };
}

function isPureLatin1Ascii(value: string): boolean {
  for (let i = 0; i < value.length; i += 1) {
    if (value.charCodeAt(i) > 0x7f) return false;
  }
  return true;
}

function encodeUtf16LeWithBom(value: string): Buffer {
  return Buffer.concat([Buffer.from([0xff, 0xfe]), Buffer.from(value, "utf16le")]);
}

function normalizeFrameForId3v23(frame: Id3Frame): Id3Frame {
  const { id, data } = frame;
  if (data.length === 0) return { id, data, flags: 0 };
  const encoding = data[0];
  if (encoding !== 2 && encoding !== 3) {
    return { id, data, flags: 0 };
  }

  if (id === "APIC") {
    const mimeEnd = data.indexOf(0, 1);
    if (mimeEnd < 0 || mimeEnd + 2 > data.length) return { id, data, flags: 0 };
    const mimeBytes = data.subarray(1, mimeEnd);
    const picType = data[mimeEnd + 1];
    const { text: desc, rest: imageData } = splitTerminatedEncodedString(encoding, data.subarray(mimeEnd + 2));
    if (isPureLatin1Ascii(desc)) {
      return {
        id,
        flags: 0,
        data: Buffer.concat([
          Buffer.from([0]),
          mimeBytes,
          Buffer.from([0, picType]),
          Buffer.from(desc, "latin1"),
          Buffer.from([0]),
          imageData,
        ]),
      };
    }
    return {
      id,
      flags: 0,
      data: Buffer.concat([
        Buffer.from([1]),
        mimeBytes,
        Buffer.from([0, picType]),
        encodeUtf16LeWithBom(desc),
        Buffer.from([0, 0]),
        imageData,
      ]),
    };
  }

  if (id === "TXXX") {
    const { text: desc, rest } = splitTerminatedEncodedString(encoding, data.subarray(1));
    const val = decodeEncodedString(encoding, rest).replace(/\0+$/, "");
    return createTxxxFrame(desc, val);
  }

  if (id === "USLT" || id === "COMM") {
    if (data.length < 5) return { id, data, flags: 0 };
    const lang = data.subarray(1, 4);
    const { text: desc, rest } = splitTerminatedEncodedString(encoding, data.subarray(4));
    const body = decodeEncodedString(encoding, rest).replace(/\0+$/, "");
    return {
      id,
      flags: 0,
      data: Buffer.concat([
        Buffer.from([1]),
        lang,
        encodeUtf16LeWithBom(desc),
        Buffer.from([0, 0]),
        encodeUtf16LeWithBom(body),
      ]),
    };
  }

  if (id === "WXXX") {
    const { text: desc, rest: urlBytes } = splitTerminatedEncodedString(encoding, data.subarray(1));
    return {
      id,
      flags: 0,
      data: Buffer.concat([
        Buffer.from([1]),
        encodeUtf16LeWithBom(desc),
        Buffer.from([0, 0]),
        urlBytes,
      ]),
    };
  }

  if (/^T[A-Z0-9]{3}$/.test(id)) {
    const text = decodeEncodedString(encoding, data.subarray(1)).replace(/\0+$/, "");
    if (isPureLatin1Ascii(text)) {
      return { id, flags: 0, data: Buffer.concat([Buffer.from([0]), Buffer.from(text, "latin1")]) };
    }
    return { id, flags: 0, data: Buffer.concat([Buffer.from([1]), encodeUtf16LeWithBom(text)]) };
  }

  return { id, data, flags: 0 };
}

function readId3TxxxDescription(frameData: Buffer) {
  if (frameData.length < 2) return "";
  return splitTerminatedEncodedString(frameData[0], frameData.subarray(1)).text.trim();
}

function createTxxxFrame(description: string, value: string): Id3Frame {
  return {
    id: "TXXX",
    flags: 0,
    data: Buffer.concat([
      Buffer.from([1]),
      encodeUtf16LeWithBom(description),
      Buffer.from([0, 0]),
      encodeUtf16LeWithBom(value),
    ]),
  };
}

function createUsltFrame(lyrics: string): Id3Frame {
  return {
    id: "USLT",
    flags: 0,
    data: Buffer.concat([
      Buffer.from([1]),
      Buffer.from("chi", "latin1"),
      Buffer.from([0xff, 0xfe, 0, 0]),
      encodeUtf16LeWithBom(lyrics),
    ]),
  };
}

export function buildId3Tag(frames: Id3Frame[], major: 3 | 4 = 3) {
  const normalized = major === 3 ? frames.map(normalizeFrameForId3v23) : frames;
  const body = Buffer.concat(normalized.map((frame) => {
    const header = Buffer.alloc(10);
    header.write(frame.id, 0, 4, "latin1");
    if (major === 4) {
      encodeSynchsafe(frame.data.length).copy(header, 4);
    } else {
      header.writeUInt32BE(frame.data.length, 4);
    }
    header.writeUInt16BE(major === 3 ? 0 : (frame.flags ?? 0), 8);
    return Buffer.concat([header, frame.data]);
  }));
  const header = Buffer.alloc(10);
  header.write("ID3", 0, 3, "latin1");
  header[3] = major;
  header[4] = 0;
  header[5] = 0;
  encodeSynchsafe(body.length).copy(header, 6);
  return Buffer.concat([header, body]);
}

function decodeSynchsafe(buffer: Buffer) {
  return ((buffer[0] & 0x7f) << 21) | ((buffer[1] & 0x7f) << 14) | ((buffer[2] & 0x7f) << 7) | (buffer[3] & 0x7f);
}

function encodeSynchsafe(value: number) {
  return Buffer.from([
    (value >> 21) & 0x7f,
    (value >> 14) & 0x7f,
    (value >> 7) & 0x7f,
    value & 0x7f,
  ]);
}

/** tagpilot-lib 在 FLAC 缺少 VORBIS_COMMENT(type=4) 块时会静默跳过标签与封面写入；写入前先补空块。 */
async function ensureFlacVorbisCommentBlock(filePath: string) {
  const buffer = await readFile(filePath);
  const flacStart = findFlacStreamStart(buffer);
  if (flacStart < 0) return;
  const prefix = buffer.subarray(0, flacStart);
  const flacBuffer = buffer.subarray(flacStart);
  const { blocks, audioOffset } = parseFlacBlocks(flacBuffer);
  if (blocks.some((block) => block.type === 4)) return;
  const emptyComment: FlacBlock = {
    type: 4,
    data: buildVorbisComment("PisaMusic", []),
  };
  const [first, ...rest] = blocks;
  const nextBlocks = first ? [first, emptyComment, ...rest] : [emptyComment];
  await writeFile(filePath, Buffer.concat([
    prefix,
    Buffer.from("fLaC", "latin1"),
    ...serializeFlacBlocks(nextBlocks),
    flacBuffer.subarray(audioOffset),
  ]));
}

async function writeFlacCustomMetadata(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  const buffer = await readFile(filePath);
  const flacStart = findFlacStreamStart(buffer);
  if (flacStart < 0) {
    throw new Error("FLAC 文件头无效，跳过自定义元数据写入");
  }
  const prefix = buffer.subarray(0, flacStart);
  const flacBuffer = buffer.subarray(flacStart);
  const { blocks, audioOffset } = parseFlacBlocks(flacBuffer);
  const nextBlocks = upsertVorbisCommentBlock(blocks, metadata, options);
  await writeFile(filePath, Buffer.concat([
    prefix,
    Buffer.from("fLaC", "latin1"),
    ...serializeFlacBlocks(nextBlocks),
    flacBuffer.subarray(audioOffset),
  ]));
}

function findFlacStreamStart(buffer: Buffer): number {
  if (buffer.length >= 4 && buffer.subarray(0, 4).toString("latin1") === "fLaC") {
    return 0;
  }
  // 兼容带前导 ID3v2 头的 FLAC 文件。
  if (buffer.length >= 14 && buffer.subarray(0, 3).toString("latin1") === "ID3") {
    const id3Size = decodeSynchsafe(buffer.subarray(6, 10));
    const hasFooter = buffer[3] === 4 && (buffer[5] & 0x10) !== 0;
    const offset = 10 + id3Size + (hasFooter ? 10 : 0);
    if (offset + 4 <= buffer.length && buffer.subarray(offset, offset + 4).toString("latin1") === "fLaC") {
      return offset;
    }
  }
  return -1;
}

type FlacBlock = {
  type: number;
  data: Buffer;
};

function parseFlacBlocks(buffer: Buffer) {
  const blocks: FlacBlock[] = [];
  let offset = 4;
  while (offset + 4 <= buffer.length) {
    const header = buffer[offset];
    const length = buffer.readUIntBE(offset + 1, 3);
    if (offset + 4 + length > buffer.length) {
      throw new Error("FLAC 元数据块长度越界");
    }
    blocks.push({
      type: header & 0x7f,
      data: buffer.subarray(offset + 4, offset + 4 + length),
    });
    offset += 4 + length;
    if ((header & 0x80) !== 0) break;
  }
  return { blocks, audioOffset: offset };
}

function upsertVorbisCommentBlock(
  blocks: FlacBlock[],
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  const index = blocks.findIndex((block) => block.type === 4);
  let entries: { key: string; value: string }[] = [];
  let vendor = "PisaMusic";
  if (index >= 0) {
    const parsed = parseVorbisComment(blocks[index].data);
    vendor = parsed.vendor || vendor;
    entries = parsed.entries;
  }
  const pmInfo = formatPmInfo(metadata.source, metadata.songId);
  const pmQuality = formatPmQuality(metadata.qualityKey);
  const hasPmInfo = entries.some((entry) => entry.key.toLowerCase() === PM_INFO_FIELD);
  const hasPmQuality = entries.some((entry) => entry.key.toLowerCase() === PM_QUALITY_FIELD);
  if (pmInfo && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmInfo)) {
    entries = entries.filter((entry) => entry.key.toLowerCase() !== PM_INFO_FIELD);
    entries.push({ key: PM_INFO_FIELD, value: pmInfo });
  }
  if (pmQuality && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmQuality)) {
    entries = entries.filter((entry) => entry.key.toLowerCase() !== PM_QUALITY_FIELD);
    entries.push({ key: PM_QUALITY_FIELD, value: pmQuality });
  }
  if (options.embedLyrics && metadata.lyrics) {
    entries = entries.filter((entry) => entry.key.toUpperCase() !== "LYRICS");
    entries.push({ key: "LYRICS", value: metadata.lyrics });
  }
  const block: FlacBlock = {
    type: 4,
    data: buildVorbisComment(vendor, entries),
  };
  if (index >= 0) {
    return blocks.map((item, itemIndex) => itemIndex === index ? block : item);
  }
  const [first, ...rest] = blocks;
  return first ? [first, block, ...rest] : [block];
}

function parseVorbisComment(buffer: Buffer) {
  let offset = 0;
  const vendorLength = buffer.readUInt32LE(offset);
  offset += 4;
  const vendor = buffer.subarray(offset, offset + vendorLength).toString("utf8");
  offset += vendorLength;
  const count = buffer.readUInt32LE(offset);
  offset += 4;
  const entries: { key: string; value: string }[] = [];
  for (let index = 0; index < count && offset + 4 <= buffer.length; index += 1) {
    const length = buffer.readUInt32LE(offset);
    offset += 4;
    const raw = buffer.subarray(offset, offset + length).toString("utf8");
    offset += length;
    const separator = raw.indexOf("=");
    if (separator > 0) {
      entries.push({ key: raw.slice(0, separator), value: raw.slice(separator + 1) });
    }
  }
  return { vendor, entries };
}

function buildVorbisComment(vendor: string, commentEntries: { key: string; value: string }[]) {
  const vendorBuffer = Buffer.from(vendor, "utf8");
  const entries = commentEntries.map(({ key, value }) => Buffer.from(`${key}=${value}`, "utf8"));
  const header = Buffer.alloc(8);
  header.writeUInt32LE(vendorBuffer.length, 0);
  header.writeUInt32LE(entries.length, 4);
  return Buffer.concat([
    header.subarray(0, 4),
    vendorBuffer,
    header.subarray(4),
    ...entries.flatMap((entry) => {
      const length = Buffer.alloc(4);
      length.writeUInt32LE(entry.length, 0);
      return [length, entry];
    }),
  ]);
}

function serializeFlacBlocks(blocks: FlacBlock[]) {
  return blocks.map((block, index) => {
    if (block.data.length > FLAC_MAX_BLOCK_LENGTH) {
      throw new Error(`FLAC 元数据块（type=${block.type}）超过 16MB 协议上限`);
    }
    const header = Buffer.alloc(4);
    header[0] = block.type | (index === blocks.length - 1 ? 0x80 : 0);
    header.writeUIntBE(block.data.length, 1, 3);
    return Buffer.concat([header, block.data]);
  });
}

async function writeM4aCustomMetadata(
  filePath: string,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  const buffer = await readFile(filePath);
  const atoms = parseMp4Atoms(buffer, 0, buffer.length);
  const moovIndex = atoms.findIndex((atom) => atom.type === "moov");
  if (moovIndex < 0) throw new Error("M4A 文件缺少 moov atom，跳过自定义元数据写入");

  const nextTopLevel = atoms.map((atom, index) => {
    if (index !== moovIndex) return atom.raw;
    const nextContent = upsertMoovMetadata(atom.content, metadata, options);
    const nextAtom = rebuildMp4Atom(atom, nextContent);
    const sizeDelta = nextAtom.length - atom.raw.length;
    return sizeDelta === 0
      ? nextAtom
      : rebuildMp4Atom(atom, adjustMp4ChunkOffsets(nextContent, sizeDelta, atom.start));
  });
  await writeFile(filePath, Buffer.concat(nextTopLevel));
}

type Mp4Atom = {
  type: string;
  start: number;
  raw: Buffer;
  content: Buffer;
};

function upsertMoovMetadata(
  moovContent: Buffer,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  return upsertChildAtom(moovContent, "udta", (udtaContent) =>
    upsertChildAtom(udtaContent, "meta", (metaContent) => {
      const fullHeader = metaContent.length >= 4 ? metaContent.subarray(0, 4) : Buffer.alloc(4);
      const children = metaContent.length >= 4 ? metaContent.subarray(4) : Buffer.alloc(0);
      return Buffer.concat([
        fullHeader,
        upsertChildAtom(children, "ilst", (ilstContent) => upsertIlstMetadata(ilstContent, metadata, options)),
      ]);
    })
  );
}

function upsertIlstMetadata(
  ilstContent: Buffer,
  metadata: AudioMetadata,
  options: AudioMetadataWriteOptions
) {
  const atoms = parseMp4Atoms(ilstContent, 0, ilstContent.length);
  const pmInfo = formatPmInfo(metadata.source, metadata.songId);
  const pmQuality = formatPmQuality(metadata.qualityKey);
  const replaceLyrics = Boolean(options.embedLyrics && metadata.lyrics);
  const replacePmInfo = Boolean(pmInfo) && options.customFields !== "preserve" && options.customFields !== "missing";
  const replacePmQuality = Boolean(pmQuality) && options.customFields !== "preserve" && options.customFields !== "missing";
  const hasPmInfo = atoms.some((atom) => isPmFieldAtom(atom, PM_INFO_FIELD));
  const hasPmQuality = atoms.some((atom) => isPmFieldAtom(atom, PM_QUALITY_FIELD));
  const filtered = atoms.filter((atom) => {
    if (atom.type === "©lyr") return !replaceLyrics;
    if (replacePmInfo && isPmFieldAtom(atom, PM_INFO_FIELD)) return false;
    if (replacePmQuality && isPmFieldAtom(atom, PM_QUALITY_FIELD)) return false;
    return true;
  });
  const additions: Buffer[] = [];
  if (pmInfo && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmInfo)) {
    additions.push(createFreeformAtom(PM_INFO_FIELD, pmInfo, MP4_PM_INFO_MEAN));
  }
  if (pmQuality && options.customFields !== "preserve" && !(options.customFields === "missing" && hasPmQuality)) {
    additions.push(createFreeformAtom(PM_QUALITY_FIELD, pmQuality, MP4_PM_INFO_MEAN));
  }
  if (replaceLyrics) {
    additions.push(createMp4TextAtom("©lyr", metadata.lyrics));
  }
  return Buffer.concat([...filtered.map((atom) => atom.raw), ...additions]);
}

function isPmFieldAtom(atom: Mp4Atom, fieldName: string) {
  if (atom.type !== "----") return false;
  const children = parseMp4Atoms(atom.content, 0, atom.content.length);
  const mean = children.find((child) => child.type === "mean");
  const name = children.find((child) => child.type === "name");
  if (!name) return false;
  const nameText = readMp4MeanNameText(name.content).trim().toLowerCase();
  if (nameText !== fieldName) return false;
  const meanText = mean ? readMp4MeanNameText(mean.content).trim().toLowerCase() : "";
  return !meanText || meanText === MP4_PM_INFO_MEAN;
}

function upsertChildAtom(
  content: Buffer,
  childType: string,
  update: (childContent: Buffer) => Buffer
) {
  const atoms = parseMp4Atoms(content, 0, content.length);
  const index = atoms.findIndex((atom) => atom.type === childType);
  if (index < 0) {
    return Buffer.concat([...atoms.map((atom) => atom.raw), createMp4Atom(childType, update(Buffer.alloc(0)))]);
  }
  return Buffer.concat(atoms.map((atom, atomIndex) => (
    atomIndex === index ? rebuildMp4Atom(atom, update(atom.content)) : atom.raw
  )));
}

function parseMp4Atoms(buffer: Buffer, start: number, end: number) {
  const atoms: Mp4Atom[] = [];
  let offset = start;
  while (offset + 8 <= end) {
    const size32 = buffer.readUInt32BE(offset);
    const type = buffer.subarray(offset + 4, offset + 8).toString("latin1");
    const headerSize = size32 === 1 ? 16 : 8;
    const size = size32 === 1 ? Number(buffer.readBigUInt64BE(offset + 8)) : size32;
    if (size < headerSize || offset + size > end) break;
    atoms.push({
      type,
      start: offset,
      raw: buffer.subarray(offset, offset + size),
      content: buffer.subarray(offset + headerSize, offset + size),
    });
    offset += size;
  }
  return atoms;
}

function rebuildMp4Atom(atom: Mp4Atom, content: Buffer) {
  return createMp4Atom(atom.type, content);
}

function createMp4Atom(type: string, content: Buffer) {
  const size = content.length + 8;
  if (size > 0xffffffff) throw new Error(`${type} atom 过大，无法写入`);
  const header = Buffer.alloc(8);
  header.writeUInt32BE(size, 0);
  header.write(type, 4, 4, "latin1");
  return Buffer.concat([header, content]);
}

function createMp4TextAtom(type: string, value: string) {
  return createMp4Atom(type, createMp4DataAtom(value));
}

function createFreeformAtom(name: string, value: string, mean = MP4_PM_INFO_MEAN) {
  return createMp4Atom("----", Buffer.concat([
    createMp4MeanNameAtom("mean", mean),
    createMp4MeanNameAtom("name", name),
    createMp4DataAtom(value),
  ]));
}

function createMp4DataAtom(value: string) {
  return createMp4Atom("data", Buffer.concat([
    Buffer.from([0, 0, 0, 1, 0, 0, 0, 0]),
    Buffer.from(value, "utf8"),
  ]));
}

function createMp4MeanNameAtom(type: "mean" | "name", value: string) {
  return createMp4Atom(type, Buffer.concat([
    Buffer.alloc(4),
    Buffer.from(value, "utf8"),
  ]));
}

function readMp4MeanNameText(content: Buffer) {
  if (content.length <= 4) return "";
  return content.subarray(4).toString("utf8");
}

function adjustMp4ChunkOffsets(content: Buffer, delta: number, threshold: number): Buffer {
  const atoms = parseMp4Atoms(content, 0, content.length);
  if (!atoms.length) return content;
  return Buffer.concat(atoms.map((atom) => {
    if (atom.type === "stco") return rebuildMp4Atom(atom, adjustStcoContent(atom.content, delta, threshold));
    if (atom.type === "co64") return rebuildMp4Atom(atom, adjustCo64Content(atom.content, delta, threshold));
    if (isMp4ContainerAtom(atom.type)) {
      const prefixLength = atom.type === "meta" ? 4 : 0;
      const prefix = atom.content.subarray(0, prefixLength);
      const children = atom.content.subarray(prefixLength);
      return rebuildMp4Atom(atom, Buffer.concat([
        prefix,
        adjustMp4ChunkOffsets(children, delta, threshold),
      ]));
    }
    return atom.raw;
  }));
}

function adjustStcoContent(content: Buffer, delta: number, threshold: number) {
  if (content.length < 8) return content;
  const next = Buffer.from(content);
  const count = next.readUInt32BE(4);
  for (let index = 0; index < count; index += 1) {
    const offset = 8 + index * 4;
    if (offset + 4 > next.length) break;
    const value = next.readUInt32BE(offset);
    if (value > threshold) next.writeUInt32BE(value + delta, offset);
  }
  return next;
}

function adjustCo64Content(content: Buffer, delta: number, threshold: number) {
  if (content.length < 8) return content;
  const next = Buffer.from(content);
  const count = next.readUInt32BE(4);
  for (let index = 0; index < count; index += 1) {
    const offset = 8 + index * 8;
    if (offset + 8 > next.length) break;
    const value = next.readBigUInt64BE(offset);
    if (value > BigInt(threshold)) next.writeBigUInt64BE(value + BigInt(delta), offset);
  }
  return next;
}

function isMp4ContainerAtom(type: string) {
  return [
    "moov",
    "trak",
    "mdia",
    "minf",
    "stbl",
    "edts",
    "udta",
    "meta",
    "ilst",
  ].includes(type);
}
