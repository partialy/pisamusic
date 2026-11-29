import type { LyricLine } from "@/utils/common/LyricParser";

const MIN_INTERLUDE_MS = 5000;

export interface PlayerLyricInterlude {
  startMs: number;
  endMs: number;
  nextLineIndex: number;
}

export function buildPlayerLyricInterludes(lines: LyricLine[], hasTimedEnds: boolean): PlayerLyricInterlude[] {
  const interludes: PlayerLyricInterlude[] = [];
  let sungUntilMs = 0;
  let hasConfirmedEnd = true;

  for (const [index, line] of lines.entries()) {
    const sungWords = line.words.filter((word) => word.word.trim());
    if (sungWords.length === 0) continue;

    if (hasConfirmedEnd && line.startTime - sungUntilMs > MIN_INTERLUDE_MS) {
      interludes.push({ startMs: sungUntilMs, endMs: line.startTime, nextLineIndex: index });
    }
    if (!hasTimedEnds) break;

    // 保留重叠歌词中最晚的结束时间，避免还有词在唱时显示间奏。
    const endMs = sungWords.reduce((end, word) => Math.max(end, word.endTime), line.endTime);
    hasConfirmedEnd = endMs > line.startTime;
    sungUntilMs = Math.max(sungUntilMs, endMs);
  }

  return interludes;
}
