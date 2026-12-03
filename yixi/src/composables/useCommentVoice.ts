import { Howl } from "howler";
import { ref, watch } from "vue";
import { useAudioStore } from "@/store/audio";
import { useListenTogetherStore } from "@/store/listenTogether";
import { fetchCommentMedia } from "@/utils/commentMedia";
import type { CommentVoiceState, SongComment } from "@/types/songComments";
import electronAPI from "@/utils/electron";

let activeStop: ((restore: boolean) => void) | null = null;
export function stopActiveCommentVoice(restore = true) { activeStop?.(restore); }

export function useCommentVoice(songKey: string) {
  const audio = useAudioStore();
  const room = useListenTogetherStore();
  const state = ref<CommentVoiceState>("IDLE");
  const activeId = ref<string | null>(null);
  const elapsedSec = ref(0);
  let generation = 0;
  let instance: Howl | null = null;
  let controller: AbortController | null = null;
  let objectUrl: string | null = null;
  let timeout: ReturnType<typeof setTimeout> | null = null;
  let tickTimer: ReturnType<typeof setInterval> | null = null;
  let token: ReturnType<typeof audio.beginCommentVoice> = null;
  let disposed = false;
  let requestedPlay = false;

  function stopProgress() {
    if (tickTimer !== null) {
      clearInterval(tickTimer);
      tickTimer = null;
    }
  }
  function startProgress(g: number, player: Howl) {
    stopProgress();
    tickTimer = setInterval(() => {
      if (g !== generation || instance !== player || state.value !== "PLAYING") {
        stopProgress();
        return;
      }
      const pos = player.seek();
      if (typeof pos === "number" && Number.isFinite(pos)) {
        elapsedSec.value = Math.max(0, Math.floor(pos));
      }
    }, 500);
  }
  function clearMedia() {
    generation++;
    requestedPlay = false;
    stopProgress();
    if (timeout !== null) clearTimeout(timeout);
    timeout = null;
    controller?.abort();
    controller = null;
    const player = instance;
    instance = null;
    player?.unload();
    if (objectUrl) URL.revokeObjectURL(objectUrl);
    objectUrl = null;
  }
  function finish(restore: boolean, error = false) {
    clearMedia();
    const captured = token;
    token = null;
    if (activeStop === stop) activeStop = null;
    if (captured) audio.endCommentVoice(captured, restore);
    elapsedSec.value = 0;
    if (!error) activeId.value = null;
    state.value = error ? "ERROR" : "IDLE";
  }
  function stop(restore = true) { finish(restore); }
  function statusFor(comment: SongComment): CommentVoiceState {
    return activeId.value === comment.id ? state.value : "IDLE";
  }
  function elapsedFor(comment: SongComment): number {
    return activeId.value === comment.id ? elapsedSec.value : 0;
  }
  function fail(g: number) {
    if (g === generation) finish(true, true);
  }
  function requestStart(g: number) {
    if (!instance || g !== generation) return;
    requestedPlay = true;
    state.value = "LOADING";
    if (timeout !== null) clearTimeout(timeout);
    timeout = setTimeout(() => fail(g), 15_000);
    try { instance.play(); } catch { fail(g); }
  }
  async function toggle(comment: SongComment) {
    if (disposed || !comment.audioUrl) return;
    if (room.enabled || room.joining) { window.$message?.info?.("一起听期间暂不支持播放语音评论"); return; }
    if (activeId.value === comment.id) {
      if (state.value === "LOADING") { stop(true); return; }
      if (state.value === "PLAYING" && instance) {
        requestedPlay = false;
        stopProgress();
        instance.pause();
        state.value = "PAUSED";
        return;
      }
      if (state.value === "PAUSED" && instance) { requestStart(generation); return; }
    }
    if (!token) {
      if (activeStop && activeStop !== stop) activeStop(true);
      token = audio.beginCommentVoice(() => finish(false));
      if (!token) { window.$message?.info?.("歌曲加载中，请稍后再试"); return; }
      activeStop = stop;
    }
    clearMedia();
    activeId.value = comment.id;
    elapsedSec.value = 0;
    state.value = "LOADING";
    const g = generation;
    const aborter = new AbortController();
    controller = aborter;
    timeout = setTimeout(() => fail(g), 15_000);
    try {
      const blob = await fetchCommentMedia(comment.audioUrl, "voice", aborter.signal);
      if (g !== generation || disposed || !token) return;
      objectUrl = URL.createObjectURL(blob);
      const player = new Howl({
        src: [objectUrl], format: ["m4a", "aac"], html5: true, volume: audio.volume,
        onplay: () => {
          if (g !== generation || instance !== player) return;
          if (!requestedPlay) { player.pause(); return; }
          if (timeout !== null) clearTimeout(timeout);
          timeout = null;
          state.value = "PLAYING";
          startProgress(g, player);
        },
        onpause: () => { if (g === generation && instance === player && !requestedPlay) { stopProgress(); state.value = "PAUSED"; } },
        onend: () => { if (g === generation && instance === player) stop(true); },
        onloaderror: () => fail(g),
        onplayerror: () => fail(g),
      });
      instance = player;
      requestStart(g);
    } catch { fail(g); }
  }
  const offRoom = watch(() => room.enabled || room.joining, (joined) => {
    if (joined) stop(false);
  }, { flush: "sync" });
  const offVolume = watch(() => audio.volume, (volume) => instance?.volume(volume));
  const offSong = watch(() => audio.currentSong ? audio.currentSong.source + ":" + audio.currentSong.id : "", (next) => {
    if (next !== songKey) stop(false);
  }, { flush: "sync" });
  const offHide = electronAPI.onHideWindow?.(() => stop(true));
  const offMinimize = electronAPI.onWindowMinimized?.(() => stop(true));
  const beforeUnload = () => stop(false);
  window.addEventListener("beforeunload", beforeUnload);
  function release() {
    disposed = true;
    stop(true);
    offRoom(); offVolume(); offSong(); offHide?.(); offMinimize?.();
    window.removeEventListener("beforeunload", beforeUnload);
  }
  return { state, activeId, elapsedSec, statusFor, elapsedFor, toggle, stop, release };
}
