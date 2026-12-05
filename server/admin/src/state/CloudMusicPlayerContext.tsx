import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode, type RefObject } from "react";
import { fetchCloudMusicPreviewUrl } from "../api/cloudMusic";
import type { CloudMusicTrack } from "../types/cloudMusic";

type Track = { uuid: string; title: string; artist: string; coverUrl: string };
type PlayerState = {
  track: Track | null;
  audioUrl: string;
  loading: boolean;
  playing: boolean;
  error: string;
};

type Player = PlayerState & {
  audioRef: RefObject<HTMLAudioElement>;
  playTrack: (track: CloudMusicTrack) => void;
  toggle: () => void;
  retry: () => void;
  stop: (uuid?: string) => void;
  updatePlaying: (playing: boolean) => void;
  reportAudioError: () => void;
};

const EMPTY: PlayerState = { track: null, audioUrl: "", loading: false, playing: false, error: "" };
const CloudMusicPlayerContext = createContext<Player | null>(null);

export function CloudMusicPlayerProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<PlayerState>(EMPTY);
  const audioRef = useRef<HTMLAudioElement>(null);
  const request = useRef<AbortController>();
  const activeUuid = useRef<string>();

  useEffect(() => () => request.current?.abort(), []);

  const reportAudioError = useCallback(() => {
    setState(previous => ({ ...previous, playing: false, error: "试听播放失败，请重试" }));
  }, []);

  function toggle() {
    const audio = audioRef.current;
    if (!audio || !state.audioUrl || state.error) return;
    if (!audio.paused) {
      audio.pause();
      return;
    }
    if (audio.ended) audio.currentTime = 0;
    void audio.play().catch((error: unknown) => {
      if (audioRef.current === audio && !(error instanceof DOMException && error.name === "AbortError")) reportAudioError();
    });
  }

  async function load(track: Track) {
    request.current?.abort();
    audioRef.current?.pause();
    activeUuid.current = track.uuid;
    const controller = new AbortController();
    request.current = controller;
    setState({ ...EMPTY, track, loading: true });
    try {
      const urls = await fetchCloudMusicPreviewUrl(track.uuid, controller.signal);
      if (controller.signal.aborted) return;
      if (!urls.audioUrl) throw new Error("当前曲目没有可用的试听地址");
      setState({ ...EMPTY, audioUrl: urls.audioUrl, track: { ...track, coverUrl: urls.coverUrl || track.coverUrl } });
    } catch (error) {
      if (!controller.signal.aborted) setState({ ...EMPTY, track, error: error instanceof Error ? error.message : "读取试听地址失败" });
    }
  }

  function playTrack(track: CloudMusicTrack) {
    if (activeUuid.current === track.uuid && !state.error) {
      if (state.audioUrl) toggle();
      return;
    }
    void load({ uuid: track.uuid, title: track.title, artist: track.artist, coverUrl: track.cover?.url ?? "" });
  }

  function stop(uuid?: string) {
    if (uuid && activeUuid.current !== uuid) return;
    request.current?.abort();
    audioRef.current?.pause();
    activeUuid.current = undefined;
    setState(EMPTY);
  }

  return <CloudMusicPlayerContext.Provider value={{
    ...state, audioRef, playTrack, toggle, stop,
    retry: () => { if (state.track) void load(state.track); },
    updatePlaying: playing => setState(previous => previous.playing === playing ? previous : { ...previous, playing }),
    reportAudioError,
  }}>{children}</CloudMusicPlayerContext.Provider>;
}

export function useCloudMusicPlayer() {
  const player = useContext(CloudMusicPlayerContext);
  if (!player) throw new Error("缺少网盘音乐播放器上下文");
  return player;
}
