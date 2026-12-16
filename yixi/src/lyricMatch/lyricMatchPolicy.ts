import { canMusicSource, getKuwoRouteConfig, getMusicServiceBaseUrl, type BootstrapConfigLike } from "../musicQuality/musicSourceRuntime";
import { LOCAL_LYRIC_SOURCES, type LocalLyricPayload, type LocalLyricSource } from "../types/localLyricMatch";
import type { Song } from "../types/song";
import { LyricParser, type LyricLine } from "../utils/common/LyricParser";

export interface LyricPreviewLine {
  startTime: number;
  timeText: string;
  text: string;
  translation?: string;
  romanization?: string;
}

export interface LyricPreviewResult {
  text: string;
  format: "YRC" | "KRC" | "LRC";
  translation: boolean;
  romanization: boolean;
  lines: LyricPreviewLine[];
}

export function resolveLyricMatchSources(bootstrap: BootstrapConfigLike | null | undefined, localMode: boolean): LocalLyricSource[] {
  if (localMode) return [];
  return LOCAL_LYRIC_SOURCES.filter(
    (source) =>
      canMusicSource(source, "search", bootstrap, false) &&
      canMusicSource(source, "lyrics", bootstrap, false) &&
      (source === "kg" || source === "wy" || Boolean(getMusicServiceBaseUrl(source, bootstrap))) &&
      (source !== "kw" || getKuwoRouteConfig(bootstrap).musicServiceSearch)
  );
}

export function normalizeLocalPath(value: string) {
  const p = value.replace(/\\/g, "/");
  return /^[a-z]:\//i.test(p) || p.startsWith("//") ? p.toLowerCase() : p;
}

export function hasDurationMismatch(local: number, remote: number) {
  return local > 0 && remote > 0 && Math.abs(local - remote) > Math.max(8000, local * 0.05);
}

export function lyricMatchSongDurationMs(
  song: Pick<Song, "duration" | "durationMs" | "source"> | null,
  playbackDurationMs = 0,
): number {
  if (!song) return 0;
  if (Number.isFinite(playbackDurationMs) && playbackDurationMs > 0) return playbackDurationMs;
  // 旧在线曲目可能把秒数保存成毫秒。无法可靠识别这些值时不参与比较。
  const minimum = song.source === "local" || song.source === "cloud" ? 1 : 1000;
  for (const value of [song.durationMs, song.duration]) {
    if (typeof value === "number" && Number.isFinite(value) && value >= minimum) return value;
  }
  return 0;
}

export function formatLyricTimestamp(ms: number): string {
  const safeSec = Math.max(0, Math.floor((Number.isFinite(ms) ? ms : 0) / 1000));
  return `${String(Math.floor(safeSec / 60)).padStart(2, "0")}:${String(safeSec % 60).padStart(2, "0")}`;
}

function attachSecondaryTrack(
  lines: LyricLine[],
  primaryRaw: string | undefined,
  fallbackRaw: string | undefined,
  field: "translatedLyric" | "romanLyric"
): LyricLine[] {
  if (lines.some((line) => Boolean(line[field]?.trim()))) return lines;
  for (const raw of [primaryRaw, fallbackRaw]) {
    if (!raw?.trim()) continue;
    const merged = LyricParser.attachSecondaryLyrics(lines, raw, field);
    if (merged.some((line) => Boolean(line[field]?.trim()))) return merged;
  }
  return lines;
}

export function lyricPreview(lyric: LocalLyricPayload): LyricPreviewResult | null {
  const fields = [lyric.krc, lyric.lrc, lyric.tlyric, lyric.romalrc, lyric.ytlrc, lyric.yromalrc];
  if (fields.reduce((n, s) => n + new TextEncoder().encode(s || "").length, 0) > 4 * 1024 * 1024) return null;
  const format = lyric.krc ? (/^\s*\[\d+,\d+\]\(\d+,\d+,\d+\)/m.test(lyric.krc) ? "YRC" : "KRC") : "LRC";
  let parsed = lyric.krc ? (format === "YRC" ? LyricParser.parseYrc(lyric.krc) : LyricParser.parseKrc(lyric.krc)) : [];
  const actual: "YRC" | "KRC" | "LRC" = parsed.length ? format : "LRC";
  if (!parsed.length && lyric.lrc) parsed = LyricParser.parseLrc(lyric.lrc);

  if (parsed.length) {
    parsed = attachSecondaryTrack(
      parsed,
      actual === "YRC" ? lyric.ytlrc : lyric.tlyric,
      actual === "YRC" ? lyric.tlyric : lyric.ytlrc,
      "translatedLyric"
    );
    parsed = attachSecondaryTrack(
      parsed,
      actual === "YRC" ? lyric.yromalrc : lyric.romalrc,
      actual === "YRC" ? lyric.romalrc : lyric.yromalrc,
      "romanLyric"
    );
  }

  const lines: LyricPreviewLine[] = [];
  for (const line of parsed) {
    const lineText = line.words.map((word) => word.word).join("");
    if (!lineText.trim()) continue;
    const translated = line.translatedLyric?.trim();
    const roman = line.romanLyric?.trim();
    lines.push({
      startTime: line.startTime,
      timeText: formatLyricTimestamp(line.startTime),
      text: lineText,
      ...(translated ? { translation: translated } : {}),
      ...(roman ? { romanization: roman } : {}),
    });
  }

  if (!lines.length) return null;
  const text = lines.map((line) => line.text).join("\n");
  const translation = Boolean(lyric.tlyric || lyric.ytlrc || lines.some((l) => l.translation));
  const romanization = Boolean(lyric.romalrc || lyric.yromalrc || lines.some((l) => l.romanization));
  return { text, format: actual, translation, romanization, lines };
}

export function makeLimiter(max: number) {
  let active = 0;
  const waiting: (() => void)[] = [];
  const release = () => {
    const next = waiting.shift();
    if (next) next();
    else active--;
  };
  return async function run<T>(work: () => Promise<T>, stillCurrent: () => boolean = () => true): Promise<T> {
    if (active >= max) await new Promise<void>((resolve) => waiting.push(resolve));
    else active++;
    if (!stillCurrent()) {
      release();
      throw new Error("请求已失效");
    }
    let timer: ReturnType<typeof setTimeout> | undefined;
    const task = Promise.resolve().then(work);
    task.then(release, release);
    try {
      return await Promise.race([
        task,
        new Promise<never>((_, reject) => {
          timer = setTimeout(() => reject(new Error("请求超时")), 15000);
        }),
      ]);
    } finally {
      if (timer) clearTimeout(timer);
    }
  };
}
