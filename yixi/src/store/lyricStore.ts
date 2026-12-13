import { normalizeLocalPath } from "@/lyricMatch/lyricMatchPolicy";
import { getDefaultBackgroundConfig, type PlayerBackgroundPatch } from "@/playerBackground/backgroundConfig";
import type { LyricLine as AMLyricLine } from "@applemusic-like-lyrics/core";
import { defineStore } from "pinia";
import type { Song } from "@/types/song";
import type { LocalLyricSource, OnlineLyricTarget } from "@/types/localLyricMatch";
import { fetchLyricsByMusicApi } from "@/utils/api/musicAPI";
import { LyricParser, type LyricLine, type SecondaryLyricMode } from "@/utils/common/LyricParser";
import { parsePlaybackWordLyrics, type PlaybackLyricParser } from "@/utils/common/playbackLyricParser";
import electronAPI from "@/utils/electron";
import { useRuntimeConfigStore } from "./runtimeConfig";
import { getDefaultLyricSetting, normalizeLyricSetting, type LyricSetting } from "@/utils/lyricSettings";
import { getDefaultPlayerLyricStyles, type PlayerLyricStyleId, type PlayerLyricStyleConfigMap } from "@/lyricStyles/playerLyricConfig";
export type { LyricSetting } from "@/utils/lyricSettings";
import {
  findLyricLineIndex,
  getLyricLineText,
  normalizePlaybackTimeToMs,
} from "@/utils/lyricLine";

type WordLyricFormat = "krc" | "yrc" | "qrc" | null;

type LyricPayload = {
  krc: string;
  lrc: string;
  tlyric?: string;
  romalrc?: string;
  ytlrc?: string;
  yromalrc?: string;
};

type LoadedLyric = { payload: LyricPayload; matchedSource?: LocalLyricSource };

type PreferredLyricSource = "word" | "line" | "none";

const emptyLyric = (): LyricPayload => ({
  krc: "",
  lrc: "",
  tlyric: "",
  romalrc: "",
  ytlrc: "",
  yromalrc: "",
});

function resolvePreferredLines(setting: LyricSetting, wordLyrics: LyricLine[], lineLyrics: LyricLine[]): LyricLine[] {
  if (setting.useKRC && wordLyrics.length > 0) return wordLyrics;
  if (lineLyrics.length > 0) return lineLyrics;
  return wordLyrics;
}

function resolveEffectiveSecondaryMode(preferred: SecondaryLyricMode, lines: LyricLine[]): SecondaryLyricMode {
  if (preferred === "off") return "off";
  const hasTrans = lines.some((line) => Boolean(line.translatedLyric?.trim()));
  const hasRoma = lines.some((line) => Boolean(line.romanLyric?.trim()));
  if (preferred === "translation") {
    return hasTrans ? "translation" : hasRoma ? "romanization" : "off";
  }
  return hasRoma ? "romanization" : hasTrans ? "translation" : "off";
}

export const useLyricStore = defineStore("lyric", {
  state: () => ({
    rawWordLyric: "",
    rawLineLyric: "",
    wordLyricFormat: null as WordLyricFormat,
    wordLyrics: [] as LyricLine[],
    lineLyrics: [] as LyricLine[],
    AMWordLyrics: [] as AMLyricLine[],
    AMLineLyrics: [] as AMLyricLine[],
    currentId: "",
    currentLyricKey: "",
    currentTime: 0,
    lyricLoading: false,
    lyricLoaded: false,
    lyricRequestRevision: 0,
    playbackLyricRevision: 0,
    playbackLyricParser: "default" as PlaybackLyricParser,
    rawLyricPayload: null as LyricPayload | null,
    onlineLyricMatchSource: null as LocalLyricSource | null,
    currentSong: null as Song | null,
    setting: getDefaultLyricSetting(),
  }),

  getters: {
    rawKrc: (state) => state.rawWordLyric,
    rawLrc: (state) => state.rawLineLyric,
    AMKrc: (state) => state.AMWordLyrics,
    AMLrc: (state) => state.AMLineLyrics,
    currentTimeMs: (state) => normalizePlaybackTimeToMs(state.currentTime),
    hasLyric: (state) => state.wordLyrics.length > 0 || state.lineLyrics.length > 0,
    isKaraokeLyricEnabled: (state) => state.setting.useKRC && state.wordLyrics.length > 0,
    preferredLyrics(state): LyricLine[] {
      return resolvePreferredLines(state.setting, state.wordLyrics, state.lineLyrics);
    },
    hasTranslation(): boolean {
      return this.preferredLyrics.some((line) => Boolean(line.translatedLyric?.trim()));
    },
    hasRomanization(): boolean {
      return this.preferredLyrics.some((line) => Boolean(line.romanLyric?.trim()));
    },
    hasSecondaryLyric(): boolean {
      return this.hasTranslation || this.hasRomanization;
    },
    availableSecondaryLyricModes(): SecondaryLyricMode[] {
      const modes: SecondaryLyricMode[] = [];
      if (this.hasTranslation) modes.push("translation");
      if (this.hasRomanization) modes.push("romanization");
      modes.push("off");
      return modes;
    },
    effectiveSecondaryLyricMode(state): SecondaryLyricMode {
      const lines = resolvePreferredLines(state.setting, state.wordLyrics, state.lineLyrics);
      return resolveEffectiveSecondaryMode(state.setting.secondaryLyricMode, lines);
    },
    preferredAmLyrics(state): AMLyricLine[] {
      const lines = resolvePreferredLines(state.setting, state.wordLyrics, state.lineLyrics);
      const mode = resolveEffectiveSecondaryMode(state.setting.secondaryLyricMode, lines);

      if (state.setting.useKRC && state.wordLyrics.length > 0) {
        return LyricParser.toAmLyric(state.wordLyrics, mode);
      }
      if (state.lineLyrics.length > 0) {
        return LyricParser.toAmLyric(state.lineLyrics, mode);
      }
      if (!state.setting.useKRC && state.wordLyrics.length > 0) {
        // 只有逐字源时合并为单词行，让 AM 按整句模式展示，同时保留副歌词字段。
        const mergedLines: LyricLine[] = state.wordLyrics.map((line) => ({
          ...line,
          words: [{ startTime: line.startTime, endTime: line.endTime, word: line.words.map((word) => word.word).join("") }],
        }));
        return LyricParser.toAmLyric(mergedLines, mode);
      }
      return LyricParser.toAmLyric(state.wordLyrics, mode);
    },
    preferredLyricSource(state): PreferredLyricSource {
      if (state.setting.useKRC && state.wordLyrics.length > 0) return "word";
      if (state.lineLyrics.length > 0) return "line";
      if (state.wordLyrics.length > 0) return "word";
      return "none";
    },
    currentIndex(): number {
      return findLyricLineIndex(this.preferredLyrics, this.currentTimeMs);
    },
    currentLine(): LyricLine | null {
      return this.currentIndex >= 0 ? this.preferredLyrics[this.currentIndex] || null : null;
    },
    currentText(): string {
      return getLyricLineText(this.currentLine);
    },
    currentIndexLRC(): number {
      return findLyricLineIndex(this.lineLyrics, this.currentTimeMs);
    },
    currentIndexKRC(): number {
      return findLyricLineIndex(this.wordLyrics, this.currentTimeMs);
    },
    currentLineLRC(): LyricLine | null {
      return this.currentIndexLRC >= 0 ? this.lineLyrics[this.currentIndexLRC] || null : null;
    },
    currentLineKRC(): LyricLine | null {
      return this.currentIndexKRC >= 0 ? this.wordLyrics[this.currentIndexKRC] || null : null;
    },
  },
  actions: {
    setPlaybackSong(song: Song | null, newRound: boolean) {
      const key = song && buildLyricKey(song);
      const keyChanged = key !== (this.currentSong && buildLyricKey(this.currentSong));
      this.currentSong = song;
      if (!newRound && !keyChanged) return;

      const previous = keyChanged ? null : this.rawLyricPayload;
      const matchedSource = this.onlineLyricMatchSource;
      this.resetLyricData();
      if (song && key && previous) {
        this.currentId = song.id;
        this.currentLyricKey = key;
        this.receiveLyricPayload(song, previous, matchedSource);
      }
    },
    async initLyric() {
      if (!this.currentSong) {
        return;
      }

      const song = this.currentSong;
      const lyricKey = buildLyricKey(song);
      if (lyricKey === this.currentLyricKey && (this.lyricLoaded || this.lyricLoading)) return;

      this.currentId = song.id;
      this.currentLyricKey = lyricKey;
      this.lyricLoading = true;

      const revision = ++this.lyricRequestRevision;
      const lyric = await fetchSongLyric(song);
      if (revision !== this.lyricRequestRevision || !this.currentSong || buildLyricKey(this.currentSong) !== lyricKey) {
        return;
      }

      this.receiveLyricPayload(song, lyric.payload, lyric.matchedSource);
      this.lyricLoading = false;
    },

    async reloadLocalSongLyric(target: { id: string; filePath?: string }) {
      const song = this.currentSong;
      const norm = (p?: string) => p ? normalizeLocalPath(p) : "";
      if (!song || song.source !== "local" || (song.id !== target.id && !(target.filePath && norm(song.filePath) === norm(target.filePath)))) return;
      await this.reloadCurrentSongLyric(song);
    },
    async reloadOnlineSongLyric(target: OnlineLyricTarget) {
      const song = this.currentSong;
      if (!song || song.source !== target.source || song.id !== target.id) return;
      // 重播与保存或恢复交错时，从数据库重读最新记录。
      this.rawLyricPayload = null;
      await this.reloadCurrentSongLyric(song, true);
    },
    async reloadCurrentSongLyric(song: Song, resetParser = false) {
      const revision = ++this.lyricRequestRevision;
      const key = buildLyricKey(song);
      const lyric = await fetchSongLyric(song);
      if (revision !== this.lyricRequestRevision || !this.currentSong || buildLyricKey(this.currentSong) !== key) return;
      this.currentId = song.id;
      this.currentLyricKey = key;
      if (resetParser) this.playbackLyricParser = "default";
      this.receiveLyricPayload(song, lyric.payload, lyric.matchedSource);
      this.lyricLoading = false;
    },
    receiveLyricPayload(song: Song, lyric: LyricPayload, matchedSource: LocalLyricSource | null = null) {
      this.rawLyricPayload = lyric;
      this.onlineLyricMatchSource = matchedSource;
      if (!this.applyLyricPayload(song, lyric, this.playbackLyricParser)) {
        this.playbackLyricParser = "default";
        this.applyLyricPayload(song, lyric, "default");
      }
    },
    selectPlaybackLyricParser(parser: PlaybackLyricParser, revision: number) {
      if (revision !== this.playbackLyricRevision || !this.currentSong) return false;
      if (parser === this.playbackLyricParser) return true;
      if (!this.rawLyricPayload || !this.applyLyricPayload(this.currentSong, this.rawLyricPayload, parser)) return false;
      this.playbackLyricParser = parser;
      return true;
    },
    applyLyricPayload(song: Song, lyric: LyricPayload, parser: PlaybackLyricParser) {
      const defaultWordFormat = getWordLyricFormat(song.source, lyric.krc, this.onlineLyricMatchSource !== null);
      const wordFormat = parser === "default" ? defaultWordFormat
        : parser === "kg" ? "krc" : parser === "wy" ? "yrc" : "qrc";
      let wordLyrics = parser === "default" ? parseWordLyrics(lyric.krc, defaultWordFormat)
        : parsePlaybackWordLyrics(parser, lyric.krc, lyric.lrc, (this.onlineLyricMatchSource ?? song.source) === "qq");
      if (parser !== "default" && !wordLyrics.length) return false;
      let lineLyrics = parser === "default"
        ? (lyric.lrc ? LyricParser.parseLrc(lyric.lrc) : [])
        : wordLyrics.map(line => ({
          ...line,
          words: [{ startTime: line.startTime, endTime: line.endTime, word: getLyricLineText(line) }],
        }));

      if (lyric.tlyric || lyric.romalrc || lyric.ytlrc || lyric.yromalrc) {
        const yrcTrans = lyric.ytlrc || lyric.tlyric || "";
        const yrcRoma = lyric.yromalrc || lyric.romalrc || "";
        const lrcTrans = lyric.tlyric || lyric.ytlrc || "";
        const lrcRoma = lyric.romalrc || lyric.yromalrc || "";

        if (wordLyrics.length > 0) {
          wordLyrics = LyricParser.attachSecondaryLyrics(wordLyrics, yrcTrans, "translatedLyric");
          wordLyrics = LyricParser.attachSecondaryLyrics(wordLyrics, yrcRoma, "romanLyric");
        }
        if (lineLyrics.length > 0) {
          lineLyrics = LyricParser.attachSecondaryLyrics(lineLyrics, lrcTrans, "translatedLyric");
          lineLyrics = LyricParser.attachSecondaryLyrics(lineLyrics, lrcRoma, "romanLyric");
        }
      } else if (wordLyrics.length > 0 && lineLyrics.length > 0) {
        const hasWordSecondary = wordLyrics.some(
          (line) => Boolean(line.translatedLyric?.trim() || line.romanLyric?.trim())
        );
        if (hasWordSecondary) {
          lineLyrics = LyricParser.mergeSecondaryFromTimedLines(lineLyrics, wordLyrics);
        }
      }

      if (
        (song.source === "cloud" || song.source === "local")
        && wordLyrics.length === 0
        && lineLyrics.length === 0
        && lyric.lrc.trim()
      ) {
        lineLyrics = LyricParser.parsePlainText(lyric.lrc);
      }

      const preferredLines = resolvePreferredLines(this.setting, wordLyrics, lineLyrics);
      const mode = resolveEffectiveSecondaryMode(this.setting.secondaryLyricMode, preferredLines);

      this.rawWordLyric = lyric.krc;
      this.rawLineLyric = lyric.lrc;
      this.wordLyricFormat = wordFormat;
      this.wordLyrics = wordLyrics;
      this.lineLyrics = lineLyrics;
      this.AMWordLyrics = LyricParser.toAmLyric(wordLyrics, mode);
      this.AMLineLyrics = LyricParser.toAmLyric(lineLyrics, mode);
      this.lyricLoaded = true;
      return true;
    },
    cycleSecondaryLyricMode() {
      const modes = this.availableSecondaryLyricModes;
      if (modes.length <= 1) return;
      const current = this.effectiveSecondaryLyricMode;
      const currentIdx = modes.indexOf(current);
      const nextMode = modes[(currentIdx + 1) % modes.length] ?? "off";
      this.updateSetting({ secondaryLyricMode: nextMode });
    },
    toggleSecondaryLyricMode(target: "translation" | "romanization") {
      if (this.effectiveSecondaryLyricMode === target) {
        this.updateSetting({ secondaryLyricMode: "off" });
        return;
      }
      const supported = target === "translation" ? this.hasTranslation : this.hasRomanization;
      if (supported) {
        this.updateSetting({ secondaryLyricMode: target });
      }
    },
    resetLyricData() {
      this.lyricRequestRevision++;
      this.playbackLyricRevision++;
      this.playbackLyricParser = "default";
      this.rawLyricPayload = null;
      this.onlineLyricMatchSource = null;
      this.rawWordLyric = "";
      this.rawLineLyric = "";
      this.wordLyricFormat = null;
      this.wordLyrics = [];
      this.lineLyrics = [];
      this.AMWordLyrics = [];
      this.AMLineLyrics = [];
      this.currentId = "";
      this.currentLyricKey = "";
      this.lyricLoaded = false;
      this.lyricLoading = false;
    },
    saveSetting() {
      Object.assign(this.setting, normalizeLyricSetting(this.setting));
      localStorage.setItem("pisa-lyric-setting", JSON.stringify(this.setting));
    },
    updateSetting(patch: Partial<LyricSetting>) {
      Object.assign(this.setting, normalizeLyricSetting({ ...this.setting, ...patch }));
      this.saveSetting();
    },
    updateStyleSetting<K extends PlayerLyricStyleId>(style: K, patch: Partial<PlayerLyricStyleConfigMap[K]>) {
      this.updateSetting({ styles: {
        ...this.setting.styles,
        [style]: { ...this.setting.styles[style], ...patch },
      } });
    },
    resetStyleSetting(style: PlayerLyricStyleId) {
      this.updateSetting({ styles: { ...this.setting.styles, [style]: getDefaultPlayerLyricStyles()[style] } });
    },
    updateBackgroundSetting(patch: PlayerBackgroundPatch) {
      const current = this.setting.background;
      this.updateSetting({ background: {
        ...current, ...patch,
        image: { ...current.image, ...patch.image },
        dynamic: { ...current.dynamic, ...patch.dynamic },
        flow: { ...current.flow, ...patch.flow },
      } });
    },
    resetBackgroundToDefault() {
      this.updateSetting({ background: getDefaultBackgroundConfig() });
    },
    loadSetting() {
      try {
        const setting = localStorage.getItem("pisa-lyric-setting");
        Object.assign(this.setting, normalizeLyricSetting(setting ? JSON.parse(setting) : null));
      } catch (error) {
        Object.assign(this.setting, getDefaultLyricSetting());
        void electronAPI.reportError(error, { scope: "lyric", action: "loadSetting" });
      }
    },
  },
});

function getWordLyricFormat(source: Song["source"], rawLyric: string, matched: boolean): Exclude<WordLyricFormat, "qrc"> {
  if (!rawLyric.trim()) return null;
  if (!matched && (source === "kg" || source === "kg-lite")) return "krc";
  if (!matched && source === "wy") return "yrc";
  if (/^\s*\[\d+,\d+\]\(\d+,\d+,\d+\)/m.test(rawLyric)) return "yrc";
  if (matched || source === "cloud" || source === "local" || /^\s*\[\d+,\d+\]<\d+,\d+,\d+>/m.test(rawLyric)) return "krc";
  return null;
}

function parseWordLyrics(rawLyric: string, format: Exclude<WordLyricFormat, "qrc">) {
  if (!rawLyric || !format) return [];
  return format === "yrc" ? LyricParser.parseYrc(rawLyric) : LyricParser.parseKrc(rawLyric);
}

function buildLyricKey(song: Song) {
  return `${song.source}:${song.id}:${song.urlParam || ""}`;
}

async function fetchSongLyric(song: Song): Promise<LoadedLyric> {
  if (song.source !== "local") {
    try {
      const match = await electronAPI.getOnlineLyricMatch?.({ id: song.id, source: song.source });
      if (match) return { payload: match.lyrics, matchedSource: match.sourceType };
    } catch (error) {
      void electronAPI.reportError(error, { scope: "lyric", action: "getOnlineLyricMatch", songId: song.id, source: song.source });
    }
  }
  try {
    const runtimeConfig = useRuntimeConfigStore();
    if (song.source !== "local" && !runtimeConfig.can(song.source, "lyrics")) {
      return { payload: emptyLyric() };
    }
    return { payload: await fetchLyricsByMusicApi(song) };
  } catch (error: any) {
    void electronAPI.reportError(error, {
      scope: "lyric",
      action: "fetchSongLyric",
      songId: song.id,
      source: song.source,
    });
    return { payload: emptyLyric() };
  }
}
