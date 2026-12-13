import type { LyricLine as AmLyricLine, LyricWord as AmLyricWord } from "@applemusic-like-lyrics/core";
// ============================================================
// lyric-parser.ts — 多格式歌词解析工具
// 支持：LRC 单行歌词 / KRC 逐字歌词 / YRC 逐字歌词（Y 格式）
// 用法：LyricParser.parseLrc(text) / LyricParser.parseKrc(text) / LyricParser.parseYrc(text)
// ============================================================

/** 副歌词（共用槽位）显示模式 */
export type SecondaryLyricMode = "off" | "translation" | "romanization";

/** 一个歌词单词 */
export interface LyricWord {
  /** 单词的起始时间，单位为毫秒 */
  startTime: number;
  /** 单词的结束时间，单位为毫秒 */
  endTime: number;
  /** 单词内容 */
  word: string;
}

/** 一行歌词，存储多个单词 */
export interface LyricLine {
  /**
   * 该行的所有单词
   * 如果是 LyRiC 等只能表达一行歌词的格式，这里就只会有一个单词，
   * 且通常其始末时间和本结构的 `startTime` 和 `endTime` 相同
   */
  words: LyricWord[];
  /** 句子的起始时间，单位为毫秒 */
  startTime: number;
  /** 句子的结束时间，单位为毫秒 */
  endTime: number;
  /** 该行的翻译歌词 */
  translatedLyric?: string;
  /** 该行的音译歌词 */
  romanLyric?: string;
}

export interface TimedLyricEntry {
  time: number;
  text: string;
}

interface KrcLanguageTrack {
  type?: number;
  language?: number;
  lyricContent?: unknown;
}

interface KrcLanguagePayload {
  content?: KrcLanguageTrack[];
}

const EXACT_MATCH_TOLERANCE_MS = 50;
const FALLBACK_MATCH_TOLERANCE_MS = 800;
const ENHANCED_LRC_TIME_TAG = /<(\d{1,4}:[0-5]?\d(?:\.\d{1,3})?)>/g;

export class LyricParser {
  // ─────────────────────────────────────────────────────────
  // 工具：统一换行符，兼容以下两种情况：
  //   1. 真实换行符  \r\n / \n（正常文件读取）
  //   2. 字面量转义  \\r\\n / \\n（JSON 字符串、网络传输等场景）
  // ─────────────────────────────────────────────────────────
  private static normalizeNewlines(text: string): string {
    return text
      .replace(/\\r\\n/g, "\n")
      .replace(/\\n/g, "\n")
      .replace(/\r\n/g, "\n");
  }

  // ─────────────────────────────────────────────────────────
  // 工具：将 "mm:ss"、"mm:ss.xx" 或 "mm:ss.xxx" 格式时间戳转换为毫秒
  // ─────────────────────────────────────────────────────────
  private static parseTimestamp(ts: string): number {
    const m = ts.match(/^(\d+):(\d+)(?:\.(\d+))?$/);
    if (!m) return 0;
    const minutes = parseInt(m[1], 10);
    const seconds = parseInt(m[2], 10);
    const ms = m[3] ? parseInt(m[3].padEnd(3, "0").slice(0, 3), 10) : 0;
    return minutes * 60_000 + seconds * 1_000 + ms;
  }

  // ─────────────────────────────────────────────────────────
  // 工具：跨 Node / 浏览器环境解码 UTF-8 Base64（避免依赖 Node Buffer 或 window）
  // ─────────────────────────────────────────────────────────
  private static decodeBase64Utf8(base64: string): string {
    const normalized = base64.replace(/\s+/g, "");
    const binary = atob(normalized);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i += 1) {
      bytes[i] = binary.charCodeAt(i);
    }
    return new TextDecoder("utf-8").decode(bytes);
  }

  // ─────────────────────────────────────────────────────────
  // 工具：提取 KRC 头部 [language:<base64>] 中的翻译/音译行表
  // ─────────────────────────────────────────────────────────
  private static extractKrcLanguageRows(krc: string): {
    transRows: unknown[];
    romaRows: unknown[];
  } {
    const match = krc.match(/\[language:([^\]]+)\]/i);
    if (!match) return { transRows: [], romaRows: [] };
    try {
      const jsonText = this.decodeBase64Utf8(match[1]);
      const parsed = JSON.parse(jsonText) as KrcLanguagePayload;
      if (!Array.isArray(parsed?.content)) return { transRows: [], romaRows: [] };

      const transTrack = parsed.content.find((item) => item?.type === 1);
      const romaTrack = parsed.content.find((item) => item?.type === 0);
      return {
        transRows: Array.isArray(transTrack?.lyricContent) ? transTrack.lyricContent : [],
        romaRows: Array.isArray(romaTrack?.lyricContent) ? romaTrack.lyricContent : [],
      };
    } catch {
      return { transRows: [], romaRows: [] };
    }
  }

  private static normalizeKrcSecondaryRow(row: unknown, collapseWhitespace: boolean): string {
    if (!Array.isArray(row)) return "";
    const joined = row.map((token) => (typeof token === "string" ? token : "")).join("");
    return collapseWhitespace ? joined.replace(/\s+/g, " ").trim() : joined.trim();
  }

  // ─────────────────────────────────────────────────────────
  // 工具：按时间戳将副歌词条目对齐并写入主歌词行（50ms 精确优先 + 800ms 就近容差回退）
  // ─────────────────────────────────────────────────────────
  private static matchSecondaryEntries(
    lines: LyricLine[],
    entries: TimedLyricEntry[],
    field: "translatedLyric" | "romanLyric"
  ): LyricLine[] {
    if (lines.length === 0 || entries.length === 0) return lines;

    const matched: string[] = new Array(lines.length).fill("");
    const used: boolean[] = new Array(entries.length).fill(false);

    // 先占用同时间戳条目，避免相邻的缺词行抢走精确匹配。
    for (let i = 0; i < lines.length; i += 1) {
      const index = entries.findIndex((entry, j) => !used[j] && entry.time === lines[i].startTime);
      if (index < 0) continue;
      used[index] = true;
      matched[i] = entries[index].text;
    }

    // 第一轮回退：匹配 50ms 内的时间戳微差。
    for (let i = 0; i < lines.length; i += 1) {
      if (matched[i]) continue;
      const targetTime = lines[i].startTime;
      let bestIndex = -1;
      let bestDiff = Infinity;
      for (let j = 0; j < entries.length; j += 1) {
        if (used[j]) continue;
        const diff = Math.abs(entries[j].time - targetTime);
        if (diff <= EXACT_MATCH_TOLERANCE_MS && diff < bestDiff) {
          bestDiff = diff;
          bestIndex = j;
        }
      }
      if (bestIndex !== -1) {
        used[bestIndex] = true;
        matched[i] = entries[bestIndex].text;
      }
    }

    // 第二轮回退：在 800ms 容差内就近匹配，且不越界抢占相邻主歌词行。
    for (let i = 0; i < lines.length; i += 1) {
      if (matched[i]) continue;
      const targetTime = lines[i].startTime;
      const prevTime = i > 0 ? lines[i - 1].startTime : -Infinity;
      const nextTime = i < lines.length - 1 ? lines[i + 1].startTime : Infinity;

      let bestIndex = -1;
      let bestDiff = Infinity;
      for (let j = 0; j < entries.length; j += 1) {
        if (used[j]) continue;
        const entryTime = entries[j].time;
        const diff = Math.abs(entryTime - targetTime);
        if (
          diff <= FALLBACK_MATCH_TOLERANCE_MS &&
          diff <= Math.abs(entryTime - prevTime) &&
          diff <= Math.abs(entryTime - nextTime) &&
          diff < bestDiff
        ) {
          bestDiff = diff;
          bestIndex = j;
        }
      }
      if (bestIndex !== -1) {
        used[bestIndex] = true;
        matched[i] = entries[bestIndex].text;
      }
    }

    return lines.map((line, index) => {
      const text = matched[index];
      return text ? { ...line, [field]: text } : { ...line };
    });
  }

  /**
   * 解析 LRC 文本为带毫秒时间戳的纯净条目（自动跳过 JSON 元数据行、非时间标签与空文本行）
   */
  static parseLrcEntries(lrc: string): TimedLyricEntry[] {
    const rawLines = this.normalizeNewlines(lrc).split("\n");
    const tagRegex = /\[(\d+:\d+(?:\.\d+)?)\]/g;
    const entries: TimedLyricEntry[] = [];

    for (const raw of rawLines) {
      const line = raw.trim();
      if (!line || line.startsWith("{")) continue;

      const times: number[] = [];
      let lastTagEnd = 0;
      let match: RegExpExecArray | null;
      tagRegex.lastIndex = 0;

      while ((match = tagRegex.exec(line)) !== null) {
        // 仅收集行首连续的时间标签，避免正文里的方括号被误判
        if (match.index !== lastTagEnd) break;
        times.push(this.parseTimestamp(match[1]));
        lastTagEnd = tagRegex.lastIndex;
      }

      if (times.length === 0) continue;
      const text = line.slice(lastTagEnd).trim();
      if (!text) continue;

      for (const time of times) {
        entries.push({ time, text });
      }
    }

    entries.sort((a, b) => a.time - b.time);
    return entries;
  }

  /**
   * 解析 LRC 格式歌词（单行歌词，每行只有整句时间戳）
   */
  static parseLrc(lrc: string): LyricLine[] {
    const entries = this.parseLrcEntries(lrc);
    return entries.map((entry, idx) => {
      const startTime = entry.time;
      const endTime = idx < entries.length - 1 ? entries[idx + 1].time : entry.time;
      return {
        startTime,
        endTime,
        words: [{ startTime, endTime, word: entry.text }],
      };
    });
  }

  static parseEnhancedLrc(lrc: string): LyricLine[] {
    if (!lrc.includes("<")) return [];
    const entriesByTime = new Map<number, TimedLyricEntry[]>();
    for (const entry of this.parseLrcEntries(lrc.replace(/^\uFEFF/, ""))) {
      const group = entriesByTime.get(entry.time);
      if (group) group.push(entry);
      else entriesByTime.set(entry.time, [entry]);
    }
    const groups = [...entriesByTime.values()];
    let hasEnhancedLine = false;
    const lines: LyricLine[] = [];
    for (const [index, [first, ...secondary]] of groups.entries()) {
      const entry = { time: first.time, text: this.cleanEnhancedLrcText(first.text) };
      const fallbackEnd = groups[index + 1]?.[0].time ?? entry.time + 5_000;
      let line = this.parseEnhancedLrcLine(entry, fallbackEnd);
      if (line) {
        hasEnhancedLine = true;
      } else {
        const word = entry.text.replace(ENHANCED_LRC_TIME_TAG, "").trim();
        if (!word) continue;
        line = { startTime: entry.time, endTime: fallbackEnd, words: [{ startTime: entry.time, endTime: fallbackEnd, word }] };
      }

      const [firstSecondary, secondSecondary] = secondary.flatMap((row) => {
        const body = this.cleanEnhancedLrcText(row.text);
        const untagged = body.replace(ENHANCED_LRC_TIME_TAG, "");
        const text = untagged.trim();
        return text ? [{ text, timed: untagged !== body }] : [];
      });
      // 两条副词依次为音译和翻译。只有一条时用逐字标签识别音译。
      if (firstSecondary) {
        if (secondSecondary || firstSecondary.timed) line.romanLyric = firstSecondary.text;
        else line.translatedLyric = firstSecondary.text;
        if (secondSecondary) line.translatedLyric = secondSecondary.text;
      }
      lines.push(line);
    }
    return hasEnhancedLine ? lines : [];
  }

  private static cleanEnhancedLrcText(text: string): string {
    return text.replace(/\\$/, "").replace(/\\([()])/g, "$1").trimEnd();
  }

  private static parseEnhancedLrcLine(entry: TimedLyricEntry, fallbackEnd: number): LyricLine | null {
    const words: LyricWord[] = [];
    let startTime = entry.time;
    let cursor = 0;
    for (const tag of entry.text.matchAll(ENHANCED_LRC_TIME_TAG)) {
      const endTime = this.parseTimestamp(tag[1]);
      if (endTime < startTime) return null;
      const word = entry.text.slice(cursor, tag.index);
      if (word) words.push({ startTime, endTime, word });
      startTime = endTime;
      cursor = tag.index + tag[0].length;
    }
    if (!cursor) return null;
    const tail = entry.text.slice(cursor);
    // 只有时间标签的行尾给上一字收尾。
    if (tail.trim()) {
      words.push({ startTime, endTime: Math.max(startTime + 1, fallbackEnd), word: tail });
    }
    if (!words.some(({ word }) => word.trim())) return null;
    const endTime = Math.max(entry.time + 1, startTime, words[words.length - 1].endTime);
    return { startTime: entry.time, endTime, words };
  }

  static toLrc(lines: LyricLine[], field?: "translatedLyric" | "romanLyric"): string {
    return lines.flatMap((line) => {
      const { startTime, words } = line;
      const text = field ? line[field] : words.map(({ word }) => word).join("");
      if (!text) return [];
      const minutes = String(Math.floor(startTime / 60_000)).padStart(2, "0");
      const seconds = String(Math.floor(startTime / 1_000) % 60).padStart(2, "0");
      const millis = String(startTime % 1_000).padStart(3, "0");
      return [`[${minutes}:${seconds}.${millis}]${text}`];
    }).join("\n");
  }

  static toYrc(lines: LyricLine[]): string {
    return lines.map(line => {
      const duration = Math.max(1, line.endTime - line.startTime);
      const words = line.words.map(({ startTime, endTime, word }) => {
        return `(${startTime},${Math.max(0, endTime - startTime)},0)${word}`;
      }).join("");
      return `[${line.startTime},${duration}]${words}`;
    }).join("\n");
  }

  /**
   * 将 LRC 格式的副歌词（翻译/音译）按时间戳对齐并挂载到主歌词行
   */
  static attachSecondaryLyrics(
    lines: LyricLine[],
    secondaryLrc: string,
    field: "translatedLyric" | "romanLyric"
  ): LyricLine[] {
    if (!lines.length || !secondaryLrc.trim()) return lines;
    const entries = this.parseLrcEntries(secondaryLrc);
    if (!entries.length) return lines;
    return this.matchSecondaryEntries(lines, entries, field);
  }

  /**
   * 将已带翻译/音译的歌词行（如 KG KRC）合并到另一套时间轴歌词行（如 KG LRC）
   */
  static mergeSecondaryFromTimedLines(
    targetLines: LyricLine[],
    sourceLines: LyricLine[]
  ): LyricLine[] {
    if (!targetLines.length || !sourceLines.length) return targetLines;

    if (targetLines.length === sourceLines.length) {
      let sumDiff = 0;
      let maxDiff = 0;
      for (let i = 0; i < targetLines.length; i += 1) {
        const diff = Math.abs(targetLines[i].startTime - sourceLines[i].startTime);
        sumDiff += diff;
        if (diff > maxDiff) maxDiff = diff;
      }
      const avgDiff = sumDiff / targetLines.length;
      if (avgDiff <= 500 && maxDiff <= 1500) {
        return targetLines.map((line, index) => {
          const source = sourceLines[index];
          const translated = source?.translatedLyric?.trim() || line.translatedLyric;
          const roman = source?.romanLyric?.trim() || line.romanLyric;
          return {
            ...line,
            ...(translated ? { translatedLyric: translated } : {}),
            ...(roman ? { romanLyric: roman } : {}),
          };
        });
      }
    }

    const transEntries: TimedLyricEntry[] = [];
    const romaEntries: TimedLyricEntry[] = [];
    for (const source of sourceLines) {
      const translated = source.translatedLyric?.trim();
      if (translated) transEntries.push({ time: source.startTime, text: translated });
      const roman = source.romanLyric?.trim();
      if (roman) romaEntries.push({ time: source.startTime, text: roman });
    }

    let merged = targetLines;
    if (transEntries.length > 0) {
      merged = this.matchSecondaryEntries(merged, transEntries, "translatedLyric");
    }
    if (romaEntries.length > 0) {
      merged = this.matchSecondaryEntries(merged, romaEntries, "romanLyric");
    }
    return merged;
  }

  /**
   * 解析 KRC 格式歌词（逐字歌词，酷狗格式，并自动解码头部 [language:...] 内的翻译与音译）
   *
   * KRC 行格式：`[行起始ms,行时长ms]<字偏移ms,字时长ms,0>字符...`
   */
  static parseKrc(krc: string): LyricLine[] {
    const normalized = this.normalizeNewlines(krc);
    const { transRows, romaRows } = this.extractKrcLanguageRows(normalized);
    const rawLines = normalized.split("\n");
    const lines: LyricLine[] = [];

    const lineHeaderRegex = /^\[(\d+),(\d+)\]/;
    const wordBlockRegex = /<(\d+),(\d+),\d+>([^<]*)/g;
    let rawTimedLineIndex = 0;

    for (const raw of rawLines) {
      const line = raw.trim();
      if (!line) continue;

      const headerMatch = line.match(lineHeaderRegex);
      if (!headerMatch) continue;

      // 保持与 KRC 头部 [language:...] lyricContent 数组下标严格一一对应
      const langIndex = rawTimedLineIndex;
      rawTimedLineIndex += 1;

      const lineStart = parseInt(headerMatch[1], 10);
      const lineDuration = parseInt(headerMatch[2], 10);
      const lineEnd = lineStart + lineDuration;

      const wordsPart = line.slice(headerMatch[0].length);
      const words: LyricWord[] = [];

      let wm: RegExpExecArray | null;
      wordBlockRegex.lastIndex = 0;
      while ((wm = wordBlockRegex.exec(wordsPart)) !== null) {
        const relOffset = parseInt(wm[1], 10);
        const wordDuration = parseInt(wm[2], 10);
        const wordText = wm[3];

        if (!wordText) continue;

        const wordStart = lineStart + relOffset;
        const wordEnd = wordStart + wordDuration;
        words.push({ startTime: wordStart, endTime: wordEnd, word: wordText });
      }

      if (words.length === 0) continue;

      const parsedLine: LyricLine = { startTime: lineStart, endTime: lineEnd, words };
      const translatedLyric = this.normalizeKrcSecondaryRow(transRows[langIndex], false);
      const romanLyric = this.normalizeKrcSecondaryRow(romaRows[langIndex], true);
      if (translatedLyric) parsedLine.translatedLyric = translatedLyric;
      if (romanLyric) parsedLine.romanLyric = romanLyric;

      lines.push(parsedLine);
    }

    lines.sort((a, b) => a.startTime - b.startTime);
    return lines;
  }

  /**
   * 解析 YRC 格式歌词（逐字歌词，网易云音乐 Y 格式）
   *
   * YRC 行格式：`[行起始ms,行时长ms](字起始ms,字时长ms,0)字符...`
   */
  static parseYrc(yrc: string): LyricLine[] {
    const rawLines = this.normalizeNewlines(yrc).split("\n");
    const lines: LyricLine[] = [];

    const lineHeaderRegex = /^\[(\d+),(\d+)\]/;
    const wordBlockRegex = /\((\d+),(\d+),\d+\)(.*?)(?=\(\d+,\d+,\d+\)|$)/g;

    for (const raw of rawLines) {
      const line = raw.trim();
      if (!line) continue;

      const headerMatch = line.match(lineHeaderRegex);
      if (!headerMatch) continue;

      const lineStart = parseInt(headerMatch[1], 10);
      const lineDuration = parseInt(headerMatch[2], 10);
      const lineEnd = lineStart + lineDuration;

      const wordsPart = line.slice(headerMatch[0].length);
      const words: LyricWord[] = [];

      let wm: RegExpExecArray | null;
      wordBlockRegex.lastIndex = 0;
      while ((wm = wordBlockRegex.exec(wordsPart)) !== null) {
        const wordStart = parseInt(wm[1], 10);
        const wordDuration = parseInt(wm[2], 10);
        const wordText = wm[3];

        if (!wordText) continue;

        const wordEnd = wordStart + wordDuration;
        words.push({ startTime: wordStart, endTime: wordEnd, word: wordText });
      }

      if (words.length === 0) continue;

      lines.push({ startTime: lineStart, endTime: lineEnd, words });
    }

    lines.sort((a, b) => a.startTime - b.startTime);
    return lines;
  }

  /**
   * 纯文本歌词（无时间轴）按行生成稳定的 5 秒区间
   */
  static parsePlainText(text: string, lineDurationMs = 5000): LyricLine[] {
    const rawLines = this.normalizeNewlines(text).split("\n");
    const lines: LyricLine[] = [];
    let index = 0;
    for (const raw of rawLines) {
      const trimmed = raw.trim();
      if (!trimmed) continue;
      const startTime = index * lineDurationMs;
      const endTime = startTime + lineDurationMs;
      lines.push({
        startTime,
        endTime,
        words: [{ startTime, endTime, word: trimmed }],
      });
      index += 1;
    }
    return lines;
  }

  /**
   * 转换为 Apple Music Like Lyrics（AMLL）库使用的格式（译/音互斥占用副歌词槽位）
   * @param lines LyricLine 数组
   * @param mode 共用副歌词槽位模式
   * @returns AmLyricLine 数组
   */
  static toAmLyric(lines: LyricLine[], mode: SecondaryLyricMode = "off"): AmLyricLine[] {
    return lines.map((line) => ({
      startTime: line.startTime,
      endTime: line.endTime,
      words: line.words.map((word) => {
        const amWord: AmLyricWord = {
          startTime: word.startTime,
          endTime: word.endTime,
          word: word.word,
        };
        return amWord;
      }),
      translatedLyric: mode === "translation" ? line.translatedLyric?.trim() || "" : "",
      romanLyric: mode === "romanization" ? line.romanLyric?.trim() || "" : "",
      isBG: false,
      isDuet: false,
    }));
  }
}
