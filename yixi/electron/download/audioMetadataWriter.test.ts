import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { parseFile } from "music-metadata";
import {
  buildId3Tag,
  fillMissingAudioMetadata,
  parseId3Tag,
  sanitizeMetadataText,
  writeAudioMetadata,
  type AudioMetadata,
} from "./audioMetadataWriter";

const tempDirs: string[] = [];

afterEach(async () => {
  while (tempDirs.length) {
    const dir = tempDirs.pop()!;
    await rm(dir, { recursive: true, force: true }).catch(() => undefined);
  }
});

async function makeTempDir() {
  const dir = await mkdtemp(path.join(os.tmpdir(), "yixi-audio-meta-"));
  tempDirs.push(dir);
  return dir;
}

function createMinimalMp3Buffer(): Buffer {
  const frame = Buffer.alloc(417);
  frame[0] = 0xff;
  frame[1] = 0xfb;
  frame[2] = 0x90;
  frame[3] = 0x00;
  return Buffer.concat(Array.from({ length: 24 }, () => frame));
}

function createMinimalFlacBuffer(): Buffer {
  const magic = Buffer.from("fLaC", "latin1");
  const header = Buffer.from([0x80, 0x00, 0x00, 0x22]);
  const streamInfo = Buffer.alloc(34);
  streamInfo[0] = 0x10;
  streamInfo[2] = 0x10;
  streamInfo[10] = 0x0a;
  streamInfo[11] = 0xc4;
  streamInfo[12] = 0x42;
  streamInfo[13] = 0xf0;
  streamInfo[16] = 0xac;
  streamInfo[17] = 0x44;
  const audio = Buffer.alloc(256, 0xff);
  return Buffer.concat([magic, header, streamInfo, audio]);
}

function createMinimalJpegBuffer(width = 320, height = 320): Buffer {
  return Buffer.from([
    0xff, 0xd8,
    0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
    0xff, 0xc0, 0x00, 0x0b, 0x08,
    (height >> 8) & 0xff, height & 0xff,
    (width >> 8) & 0xff, width & 0xff,
    0x01, 0x01, 0x11, 0x00,
    0xff, 0xd9,
  ]);
}

function encodeSynchsafe(value: number): Buffer {
  return Buffer.from([
    (value >> 21) & 0x7f,
    (value >> 14) & 0x7f,
    (value >> 7) & 0x7f,
    value & 0x7f,
  ]);
}

describe("audioMetadataWriter", () => {
  it("strips UTF-8/UTF-16 BOM and normalizes CRLF", () => {
    expect(sanitizeMetadataText("\uFEFF[00:00.00]稻香\r\n[00:05.00]还记得\r\n")).toBe(
      "[00:00.00]稻香\n[00:05.00]还记得",
    );
  });

  it("writes spec-compliant ID3v2.3 frames (no illegal UTF-8 0x03) with cover, lyrics and pm-info", async () => {
    const dir = await makeTempDir();
    const mp3Path = path.join(dir, "daoxiang.mp3");
    await writeFile(mp3Path, createMinimalMp3Buffer());

    const metadata: AudioMetadata = {
      title: "\uFEFF稻香",
      artist: "周杰伦",
      album: "魔杰座",
      source: "kg",
      songId: "8909e1809908cd8e3bf6cf85d98b93f0",
      qualityKey: "kg:320",
      lyrics: "\uFEFF[00:00.00]周杰伦 - 稻香\r\n[00:09.47]作词：周杰伦",
      cover: { data: createMinimalJpegBuffer(), mimeType: "image/jpeg" },
    };

    const result = await writeAudioMetadata(mp3Path, metadata, {
      embedTags: true,
      embedCover: true,
      embedLyrics: true,
    });

    expect(result.warnings).toEqual([]);
    expect(result.ok).toBe(true);
    const raw = await readFile(mp3Path);
    const parsedId3 = parseId3Tag(raw);
    expect(parsedId3.major).toBe(3);

    // Every text/APIC/USLT/TXXX frame in ID3v2.3 must NOT carry encoding byte 0x03 (UTF-8)
    for (const frame of parsedId3.frames) {
      if (frame.id === "APIC" || frame.id === "USLT" || frame.id === "TXXX" || /^T[A-Z0-9]{3}$/.test(frame.id)) {
        expect(frame.data[0]).not.toBe(3);
      }
    }

    const meta = await parseFile(mp3Path, { duration: true });
    expect(meta.common.title).toBe("稻香");
    expect(meta.common.artist).toBe("周杰伦");
    expect(meta.common.album).toBe("魔杰座");
    expect(meta.common.picture?.length).toBe(1);
    expect(meta.common.picture?.[0].format).toBe("image/jpeg");
    expect(meta.common.lyrics?.[0]?.text).toBe("[00:00.00]周杰伦 - 稻香\n[00:09.47]作词：周杰伦");
    const pmInfoTag = (meta.native["ID3v2.3"] || []).find((tag) => tag.id === "TXXX:pm-info");
    expect(pmInfoTag?.value).toBe("kg:8909e1809908cd8e3bf6cf85d98b93f0");
  });

  it("parses ID3v2.3 extended header & unsync, and ID3v2.4 DLI + frame unsync without dropping APIC", () => {
    const jpeg = createMinimalJpegBuffer();
    const apicPayload = Buffer.concat([
      Buffer.from([3]),
      Buffer.from("image/jpeg\0", "latin1"),
      Buffer.from([3]),
      Buffer.from("Cover\0", "utf8"),
      jpeg,
    ]);
    // Simulate ID3v2.4 frame with DLI (4 bytes prefix) + frame unsync (0xFF 0x00 inserted after 0xFF)
    const dliPrefix = encodeSynchsafe(apicPayload.length);
    const unsyncedData: number[] = [];
    for (const byte of Buffer.concat([dliPrefix, apicPayload])) {
      unsyncedData.push(byte);
      if (byte === 0xff) unsyncedData.push(0x00);
    }
    const frameBody = Buffer.from(unsyncedData);
    const frameHeader = Buffer.alloc(10);
    frameHeader.write("APIC", 0, 4, "latin1");
    encodeSynchsafe(frameBody.length).copy(frameHeader, 4);
    frameHeader[8] = 0;
    frameHeader[9] = 0x03; // frame unsync + DLI

    const extHeader = Buffer.from([0x00, 0x00, 0x00, 0x06, 0x01, 0x00]); // v2.4 6-byte extended header
    const body = Buffer.concat([extHeader, frameHeader, frameBody]);
    const tagHeader = Buffer.alloc(10);
    tagHeader.write("ID3", 0, 3, "latin1");
    tagHeader[3] = 4;
    tagHeader[4] = 0;
    tagHeader[5] = 0x40; // extended header flag
    encodeSynchsafe(body.length).copy(tagHeader, 6);

    const mp3 = Buffer.concat([tagHeader, body, createMinimalMp3Buffer()]);
    const parsed = parseId3Tag(mp3);
    expect(parsed.major).toBe(4);
    expect(parsed.frames.length).toBe(1);
    expect(parsed.frames[0].id).toBe("APIC");
    expect(parsed.frames[0].data.equals(apicPayload)).toBe(true);

    // Converting to ID3v2.3 normalizes encoding 3 -> 0 (ASCII description) while preserving exact JPEG payload
    const v23Tag = buildId3Tag(parsed.frames, 3);
    const reparsed = parseId3Tag(Buffer.concat([v23Tag, parsed.audio]));
    expect(reparsed.major).toBe(3);
    expect(reparsed.frames[0].data[0]).toBe(0);
    expect(reparsed.frames[0].data.subarray(reparsed.frames[0].data.length - jpeg.length).equals(jpeg)).toBe(true);
  });

  it("rolls back OGG if unsupported custom metadata is requested", async()=>{
    const dir=await makeTempDir(),file=path.join(dir,"original.ogg");
    // 100ms synthetic silent Opus, generated with FFmpeg, no copyrighted audio.
    const original=Buffer.from("T2dnUwACAAAAAAAAAAADxWfkAAAAACn6n5ABE09wdXNIZWFkAQE4AYC7AAAAAABPZ2dTAAAAAAAAAAAAAAPFZ+QBAAAAIY+uzAE+T3B1c1RhZ3MNAAAATGF2ZjYyLjE1LjEwMAEAAAAdAAAAZW5jb2Rlcj1MYXZjNjIuMzAuMTAwIGxpYm9wdXNPZ2dTAAT4EwAAAAAAAAPFZ+QCAAAAct3etAYHBgYGBgYIC+S5oLyECAfGsw7GCAfGsw7GCAfGsw7GCAfGsw7GCAfGsw7G","base64");
    await writeFile(file,original);expect((await parseFile(file,{duration:true})).format.duration).toBeGreaterThan(0);
    const result=await writeAudioMetadata(file,{title:"sample",artist:"test",album:"",source:"kg",songId:"test",qualityKey:"kg:standard",lyrics:"[00:00]sample",cover:null},{embedTags:true,embedCover:false,embedLyrics:true});
    expect(result.ok).toBe(false);expect(await readFile(file)).toEqual(original);expect((await parseFile(file,{duration:true})).format.duration).toBeGreaterThan(0);
  });

  it("handles bare FLAC without VORBIS_COMMENT block and writes JPEG cover, sanitized lyrics and pm-info", async () => {
    const dir = await makeTempDir();
    const flacPath = path.join(dir, "bare.flac");
    await writeFile(flacPath, createMinimalFlacBuffer());

    const result = await writeAudioMetadata(
      flacPath,
      {
        title: "烟花易冷",
        artist: "周杰伦",
        album: "跨时代",
        source: "kg",
        songId: "flac123",
        qualityKey: "kg:lossless",
        lyrics: "\uFEFF[00:00.00]烟花易冷\r\n",
        cover: { data: createMinimalJpegBuffer(640, 640), mimeType: "image/jpeg" },
      },
      { embedTags: true, embedCover: true, embedLyrics: true },
    );

    expect(result.warnings).toEqual([]);
    expect(result.ok).toBe(true);
    const meta = await parseFile(flacPath, { duration: true });
    expect(meta.common.title).toBe("烟花易冷");
    expect(meta.common.artist).toBe("周杰伦");
    expect(meta.common.album).toBe("跨时代");
    expect(meta.common.picture?.length).toBe(1);
    expect(meta.common.picture?.[0].format).toBe("image/jpeg");
    const vorbisLyrics = (meta.native.vorbis || []).find((tag) => tag.id.toUpperCase() === "LYRICS");
    expect(vorbisLyrics?.value).toBe("[00:00.00]烟花易冷");
    const pmInfo = (meta.native.vorbis || []).find((tag) => tag.id.toLowerCase() === "pm-info");
    expect(pmInfo?.value).toBe("kg:flac123");
  });

  it("handles FLAC with leading ID3v2 prefix and writes JPEG cover, sanitized lyrics and pm-info", async () => {
    const dir = await makeTempDir();
    const flacPath = path.join(dir, "prefixed.flac");
    const id3Prefix = Buffer.from([0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00]);
    await writeFile(flacPath, Buffer.concat([id3Prefix, createMinimalFlacBuffer()]));

    const result = await writeAudioMetadata(
      flacPath,
      {
        title: "夜曲",
        artist: "周杰伦",
        album: "十一月的萧邦",
        source: "wy",
        songId: "flac-prefixed",
        qualityKey: "wy:lossless",
        lyrics: "\uFEFF[00:00.00]一群嗜血的蚂蚁\r\n",
        cover: { data: createMinimalJpegBuffer(640, 640), mimeType: "image/jpeg" },
      },
      { embedTags: true, embedCover: true, embedLyrics: true },
    );

    expect(result.warnings).toEqual([]);
    expect(result.ok).toBe(true);
    const meta = await parseFile(flacPath, { duration: true });
    expect(meta.common.title).toBe("夜曲");
    expect(meta.common.picture?.length).toBe(1);
    expect(meta.common.picture?.[0].format).toBe("image/jpeg");
    const vorbisLyrics = (meta.native.vorbis || []).find((tag) => tag.id.toUpperCase() === "LYRICS");
    expect(vorbisLyrics?.value).toBe("[00:00.00]一群嗜血的蚂蚁");
    const pmInfo = (meta.native.vorbis || []).find((tag) => tag.id.toLowerCase() === "pm-info");
    expect(pmInfo?.value).toBe("wy:flac-prefixed");
  });

  it("fillMissingAudioMetadata repairs bare FLAC without VORBIS_COMMENT block", async () => {
    const dir = await makeTempDir();
    const flacPath = path.join(dir, "repair-bare.flac");
    await writeFile(flacPath, createMinimalFlacBuffer());

    await fillMissingAudioMetadata(
      flacPath,
      {
        title: "晴天",
        artist: "周杰伦",
        album: "叶惠美",
        source: "kg",
        songId: "flac-repair",
        qualityKey: "kg:lossless",
        lyrics: "\uFEFF[00:00.00]故事的小黄花",
        cover: { data: createMinimalJpegBuffer(480, 480), mimeType: "image/jpeg" },
      },
      { embedTags: true, embedCover: true, embedLyrics: true },
    );

    const meta = await parseFile(flacPath, { duration: false });
    expect(meta.common.title).toBe("晴天");
    expect(meta.common.artist).toBe("周杰伦");
    expect(meta.common.album).toBe("叶惠美");
    expect(meta.common.picture?.length).toBe(1);
    const vorbisLyrics = (meta.native.vorbis || []).find((tag) => tag.id.toUpperCase() === "LYRICS");
    expect(vorbisLyrics?.value).toBe("[00:00.00]故事的小黄花");
    const pmInfo = (meta.native.vorbis || []).find((tag) => tag.id.toLowerCase() === "pm-info");
    expect(pmInfo?.value).toBe("kg:flac-repair");
  });

  it("fillMissingAudioMetadata preserves existing ID3v2.3 tags and fills missing cover & pm-info", async () => {
    const dir = await makeTempDir();
    const mp3Path = path.join(dir, "repair.mp3");
    const existingTag = buildId3Tag([
      {
        id: "TIT2",
        data: Buffer.concat([Buffer.from([1, 0xff, 0xfe]), Buffer.from("稻香", "utf16le")]),
      },
    ], 3);
    await writeFile(mp3Path, Buffer.concat([existingTag, createMinimalMp3Buffer()]));

    await fillMissingAudioMetadata(
      mp3Path,
      {
        title: "不会被覆盖的标题",
        artist: "周杰伦",
        album: "魔杰座",
        source: "kg",
        songId: "repair123",
        qualityKey: "kg:320",
        lyrics: "\uFEFF[00:00.00]稻香",
        cover: { data: createMinimalJpegBuffer(), mimeType: "image/jpeg" },
      },
      { embedTags: true, embedCover: true, embedLyrics: true },
    );

    const meta = await parseFile(mp3Path, { duration: false });
    expect(meta.common.title).toBe("稻香");
    expect(meta.common.artist).toBe("周杰伦");
    expect(meta.common.picture?.length).toBe(1);
    expect(meta.common.lyrics?.[0]?.text).toBe("[00:00.00]稻香");
    const pmInfoTag = (meta.native["ID3v2.3"] || []).find((tag) => tag.id === "TXXX:pm-info");
    expect(pmInfoTag?.value).toBe("kg:repair123");
  });
});
