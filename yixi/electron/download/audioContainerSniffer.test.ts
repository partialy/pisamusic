import { describe, expect, it } from "vitest";
import { sniffAudioHeader, isNonAudioContentType, sniffAudioFile } from "./audioContainerSniffer";
import { mkdtemp, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

describe("audio container sniffing", () => {
  it("identifies actual formats independently of URL and MIME", () => {
    expect(sniffAudioHeader(Buffer.from([0xff, 0xfb, 0x90, 0]))).toBe("mp3");
    expect(sniffAudioHeader(Buffer.from("fLaC"))).toBe("flac");
    expect(sniffAudioHeader(Buffer.from("0000ftypM4A "))).toBe("m4a");
    expect(sniffAudioHeader(Buffer.from([0xff,0xf1,0x50,0x80,0x01,0x7f,0xfc]))).toBe("aac");
    expect(sniffAudioHeader(Buffer.concat([Buffer.from("OggS"),Buffer.alloc(23)]))).toBe("ogg");
    expect(sniffAudioHeader(Buffer.from("RIFF0000WAVE"))).toBe("wav");
  });
  it("rejects fake audio and non-audio MIME", () => {
    for (const value of ["<html>bad</html>",'{"error":1}',"RIFF0000WEBP"]) expect(sniffAudioHeader(Buffer.from(value))).toBeNull();
    for (const value of ["image/jpeg","application/problem+json","text/html; charset=utf-8","application/xml"]) expect(isNonAudioContentType(value)).toBe(true);
    expect(isNonAudioContentType("application/octet-stream")).toBe(false);
  });
  it("seeks past ID3 rather than trusting a fake tag", async () => {
    const dir = await mkdtemp(path.join(tmpdir(),"yixi-sniff-"));
    try {
      const file = path.join(dir,"audio.part");
      const id3 = Buffer.from([73,68,51,3,0,0,0,0,0,4]);
      await writeFile(file,Buffer.concat([id3,Buffer.alloc(4),Buffer.from("fLaC")]));
      expect(await sniffAudioFile(file)).toBe("flac");
      await writeFile(file,Buffer.concat([id3,Buffer.alloc(4),Buffer.from("<html>")]));
      expect(await sniffAudioFile(file)).toBeNull();
    } finally { await rm(dir,{recursive:true,force:true}); }
  });
});
