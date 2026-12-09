import { open } from "node:fs/promises";

export type AudioContainer = "mp3" | "flac" | "m4a" | "aac" | "ogg" | "wav";

export function isNonAudioContentType(value: string) {
  const mime = value.split(";")[0].trim().toLowerCase();
  return /^(text|image|video|font|multipart)\//.test(mime)
    || /(?:json|xml|javascript|pdf|zip|gzip)/.test(mime);
}

export function sniffAudioHeader(head: Buffer): AudioContainer | null {
  if (head.length < 4) return null;
  const at = (offset: number, magic: string) => head.toString("latin1", offset, offset + magic.length) === magic;
  if (at(0, "fLaC")) return "flac";
  if (head.length >= 12 && at(4, "ftyp")) return "m4a";
  if (head.length >= 27 && at(0, "OggS") && head[4] === 0) return "ogg";
  if (head.length >= 12 && (at(0, "RIFF") || at(0, "RF64")) && at(8, "WAVE")) return "wav";
  if (head.length >= 7 && head[0] === 0xff && (head[1] & 0xf6) === 0xf0
      && ((head[2] >> 2) & 15) < 13) {
    const length = ((head[3] & 3) << 11) | (head[4] << 3) | (head[5] >> 5);
    if (length >= ((head[1] & 1) ? 7 : 9)) return "aac";
  }
  if (head[0] === 0xff && (head[1] & 0xe0) === 0xe0
      && (head[1] & 0x18) !== 0x08 && (head[1] & 6) !== 0
      && (head[2] & 0xf0) !== 0 && (head[2] & 0xf0) !== 0xf0
      && (head[2] & 0x0c) !== 0x0c) return "mp3";
  return null;
}

/** ID3 is not itself an audio container. Seek past it before recognizing the stream. */
export async function sniffAudioFile(filePath: string): Promise<AudioContainer | null> {
  const fd = await open(filePath, "r");
  try {
    const read = async (position: number) => {
      const buffer = Buffer.alloc(64);
      const { bytesRead } = await fd.read(buffer, 0, buffer.length, position);
      return buffer.subarray(0, bytesRead);
    };
    let head = await read(0);
    if (head.length >= 10 && head.toString("latin1", 0, 3) === "ID3") {
      if (![2, 3, 4].includes(head[3]) || head.subarray(6, 10).some(byte => byte & 0x80)) return null;
      const size = head.subarray(6, 10).reduce((n, byte) => n * 128 + byte, 0);
      head = await read(10 + size + (head[3] === 4 && (head[5] & 0x10) ? 10 : 0));
    }
    return sniffAudioHeader(head);
  } finally { await fd.close(); }
}
