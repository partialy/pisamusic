import { getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import { LyricParser } from "./LyricParser";
import { parseQrcWordLyrics } from "./QQLyricParser";

export const playbackLyricParserOptions = [
  { value: "default", label: "跟随默认" },
  { value: "kg", label: getSourceDisplayName("kg") },
  { value: "wy", label: getSourceDisplayName("wy") },
  { value: "qq", label: getSourceDisplayName("qq") },
] as const;

export type PlaybackLyricParser = typeof playbackLyricParserOptions[number]["value"];

export function parsePlaybackWordLyrics(
  parser: Exclude<PlaybackLyricParser, "default">,
  wordText: string,
  lineText: string,
  normalizedQq: boolean,
) {
  for (const text of [wordText, lineText]) {
    const lines = parser === "kg" ? LyricParser.parseKrc(text)
      : parser === "wy" ? LyricParser.parseYrc(text)
      : parseQrcWordLyrics(text);
    if (lines.length) return lines;
  }
  // QQ 在线接口已将 QRC 的逐字时间归一化为 YRC。
  return parser === "qq" && normalizedQq ? LyricParser.parseYrc(wordText) : [];
}
