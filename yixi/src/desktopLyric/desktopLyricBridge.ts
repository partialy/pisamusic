import { watch } from "vue";
import type {
  DesktopLyricLine,
  DesktopLyricOutro,
  DesktopLyricPayload,
  DesktopLyricWord,
} from "@/types/desktopLyric";
import { buildLyricOutroLine } from "@/lyricStyles/lyricOutroEffect";
import { useAudioStore } from "@/store/audio";
import { useLyricStore } from "@/store/lyricStore";
import { useDesktopLyricStore } from "@/store/desktopLyric";
import electronAPI from "@/utils/electron";

export function secondsToMilliseconds(seconds: number): number {
  if (!Number.isFinite(seconds) || seconds <= 0) return 0;
  return Math.round(seconds * 1000);
}

/**
 * 判断前后两次播放进度同步是否属于 Seek / 不连续跳变。
 */
export function isClockJumpDiscontinuity(
  prevPosMs: number,
  prevPerfMs: number,
  nextPosMs: number,
  nowPerfMs: number,
  isPlaying: boolean,
  playbackRate: number,
): boolean {
  if (prevPosMs < 0 || !isPlaying) return true;
  const elapsedMs = Math.max(0, nowPerfMs - prevPerfMs);
  const safeRate = Number.isFinite(playbackRate) && playbackRate > 0 ? playbackRate : 1;
  const expected = prevPosMs + elapsedMs * safeRate;
  return Math.abs(nextPosMs - expected) >= 180 || nextPosMs < prevPosMs - 40;
}

function extractSecondaryFields(line: any): Pick<DesktopLyricLine, "translatedText" | "romanText"> {
  const translated = typeof line?.translatedLyric === "string"
    ? line.translatedLyric.trim()
    : typeof line?.translatedText === "string"
      ? line.translatedText.trim()
      : "";
  const roman = typeof line?.romanLyric === "string"
    ? line.romanLyric.trim()
    : typeof line?.romanText === "string"
      ? line.romanText.trim()
      : "";
  return {
    ...(translated ? { translatedText: translated } : {}),
    ...(roman ? { romanText: roman } : {}),
  };
}

export function buildDesktopLyricPayload(options: {
  useWordTiming: boolean;
  lines: any[];
  outro?: DesktopLyricOutro | null;
}): DesktopLyricPayload {
  const { useWordTiming, lines, outro } = options;
  if (!Array.isArray(lines) || lines.length === 0) {
    return {
      kind: "line",
      lines: [],
    };
  }

  if (useWordTiming) {
    const wordLines: DesktopLyricLine[] = [];
    for (const l of lines) {
      if (!l) continue;
      const startTimeMs = Math.round(Number(l.startTime ?? l.startTimeMs ?? 0));
      const endTimeMs = Math.round(Number(l.endTime ?? l.endTimeMs ?? startTimeMs + 3000));
      const rawWords = Array.isArray(l.words) ? l.words : [];
      const words: DesktopLyricWord[] = rawWords.map((w: any) => ({
        text: String(w.word ?? w.text ?? ""),
        startTimeMs: Math.round(Number(w.startTime ?? w.startTimeMs ?? 0)),
        endTimeMs: Math.round(Number(w.endTime ?? w.endTimeMs ?? 0)),
      }));
      const text = l.text ? String(l.text) : words.map((w) => w.text).join("");
      wordLines.push({
        startTimeMs,
        endTimeMs,
        text,
        words,
        ...extractSecondaryFields(l),
      });
    }

    const hasAnyWords = wordLines.some((wl) => wl.words.length > 0);
    if (hasAnyWords) {
      return {
        kind: "word",
        lines: wordLines,
        ...(outro ? { outro } : {}),
      };
    }
  }

  const lineResult: DesktopLyricLine[] = lines.map((l: any) => {
    const startTimeMs = Math.round(Number(l?.startTime ?? l?.startTimeMs ?? 0));
    const endTimeMs = Math.round(Number(l?.endTime ?? l?.endTimeMs ?? startTimeMs + 3000));
    let text = "";
    if (typeof l?.text === "string") {
      text = l.text;
    } else if (Array.isArray(l?.words)) {
      text = l.words.map((w: any) => String(w?.word ?? w?.text ?? "")).join("");
    }
    return {
      startTimeMs,
      endTimeMs,
      text,
      words: [],
      ...extractSecondaryFields(l),
    };
  });

  return {
    kind: "line",
    lines: lineResult,
    ...(outro ? { outro } : {}),
  };
}

export function setupDesktopLyricBridge(): () => void {
  const audioStore = useAudioStore();
  const lyricStore = useLyricStore();
  const desktopLyricStore = useDesktopLyricStore();

  void desktopLyricStore.initialize();

  const unwatchLyric = watch(
    [
      () => lyricStore.preferredLyrics,
      () => lyricStore.isKaraokeLyricEnabled,
      () => lyricStore.setting.outroEffect,
      () => audioStore.duration,
      () => audioStore.currentSong,
    ],
    ([lines, useWordTiming, outroEffect, durationSec, song]) => {
      const basePayload = buildDesktopLyricPayload({
        useWordTiming: Boolean(useWordTiming),
        lines,
      });
      const outro = buildLyricOutroLine({
        enabled: outroEffect !== false,
        hasTimedEnds: basePayload.kind === "word",
        songDurationMs: secondsToMilliseconds(Number(durationSec || 0)),
        songName: song?.name,
        songArtist: song?.singer,
        lines: basePayload.lines,
      });
      const payload = buildDesktopLyricPayload({
        useWordTiming: Boolean(useWordTiming),
        lines,
        outro,
      });
      electronAPI?.setDesktopLyricPayload?.(payload);
    },
    { immediate: true, deep: false },
  );

  const readLivePositionMs = (): number => {
    const seek = audioStore.player?.seek();
    if (typeof seek === "number" && Number.isFinite(seek)) {
      return secondsToMilliseconds(seek);
    }
    return secondsToMilliseconds(audioStore.currentTime);
  };

  let lastTimeMs = -1;
  let lastSyncPerfMs = 0;
  const nowPerf = () => (typeof performance !== "undefined" ? performance.now() : Date.now());

  const unwatchTime = watch(
    () => audioStore.currentTime,
    (timeSec) => {
      const posMs = secondsToMilliseconds(timeSec);
      if (Math.abs(posMs - lastTimeMs) < 20) return;
      const perfMs = nowPerf();
      const rate = audioStore.effectivePlaybackRate;
      const discontinuity = isClockJumpDiscontinuity(
        lastTimeMs,
        lastSyncPerfMs,
        posMs,
        perfMs,
        audioStore.isPlaying,
        rate,
      );
      lastTimeMs = posMs;
      lastSyncPerfMs = perfMs;
      electronAPI?.syncDesktopLyricClock?.({
        positionMs: posMs,
        isPlaying: audioStore.isPlaying,
        playbackRate: rate,
        discontinuity,
      });
    },
  );

  const unwatchPlaying = watch(
    () => audioStore.isPlaying,
    (isPlaying) => {
      const posMs = readLivePositionMs();
      lastTimeMs = posMs;
      lastSyncPerfMs = nowPerf();
      electronAPI?.syncDesktopLyricClock?.({
        positionMs: posMs,
        isPlaying,
        playbackRate: audioStore.effectivePlaybackRate,
        discontinuity: true,
      });
    },
  );

  const unwatchRate = watch(
    () => audioStore.effectivePlaybackRate,
    (rate) => {
      const positionMs = readLivePositionMs();
      lastTimeMs = positionMs;
      lastSyncPerfMs = nowPerf();
      electronAPI?.syncDesktopLyricClock?.({
        positionMs,
        isPlaying: audioStore.isPlaying,
        playbackRate: rate,
        discontinuity: true,
      });
    },
  );

  const unwatchSong = watch(
    () => audioStore.currentSong,
    () => {
      const positionMs = readLivePositionMs();
      lastTimeMs = positionMs;
      lastSyncPerfMs = nowPerf();
      electronAPI?.syncDesktopLyricClock?.({
        positionMs,
        isPlaying: audioStore.isPlaying,
        playbackRate: audioStore.effectivePlaybackRate,
        discontinuity: true,
      });
    },
  );

  return () => {
    unwatchLyric();
    unwatchTime();
    unwatchPlaying();
    unwatchRate();
    unwatchSong();
    desktopLyricStore.dispose();
  };
}
