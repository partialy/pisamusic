import { isSongPlayable, resolvePlayableSongs } from "@/utils/songAvailability";
// 统一播放命令层：所有用户主动播放动作的唯一入口。
// 普通模式委托 useAudioStore()；一起听模式委托 useListenTogetherStore()，
// 由其判断连接、权限、本地歌曲与房主/成员路径。任何 UI（按钮、托盘、快捷键、
// MediaSession、歌词点击、右键菜单、列表双击）都不允许绕过本层直接操作播放器。

import type { Song } from "@/types/song";
import { useAudioStore, type QueueAppendResult } from "@/store/audio";
import { useListenTogetherStore } from "@/store/listenTogether";
import {watch} from "vue";
import type {PlaybackTuningConfig} from "@/player/playbackTuning";

function toastInfo(message: string): void {
  window.$message?.info?.(message);
}

export function usePlaybackCommands() {
  const audio = useAudioStore();
  const listenTogether = useListenTogetherStore();

  /**
   * 单曲追加播放：若歌曲已在播放队列中则直接定位播放；若不在则追加到播放队列末尾并播放。
   * 用于搜索结果点击/双击、单曲卡片播放等场景，避免冲掉已有播放列表。
   */
  const playSongAppend = async (song: Song): Promise<void> => {
    const finishIntent = audio.beginPlaybackIntent();
    try {
    [song] = await resolvePlayableSongs([song]);
    if (!isSongPlayable(song)) {
      toastInfo(song.source === "local" ? "本地文件不可用，请在来源设备播放" : "该歌曲已禁用，无法播放");
      return;
    }
    if (listenTogether.playSongInRoom(song)) return;

    const existingSong = audio.playlist.find(
      (item) => item.source === song.source && String(item.id) === String(song.id)
    );
    if (existingSong) {
      void audio.play(existingSong);
    } else {
      void audio.setPlaylist([song], true);
    }
    window.$message?.success?.(`开始播放 ${song.name}`);
    } finally { finishIntent(); }
  };

  /** 单曲点播（右键“播放”、首页卡片点击等追加语义） */
  const playSingle = (song: Song): void => {
    playSongAppend(song);
  };

  /** 列表内点播：普通模式整列表切换后播放该曲；一起听模式只点播该曲 */
  const playSongFromList = async (songs: Song[], song: Song): Promise<void> => {
    const finishIntent = audio.beginPlaybackIntent();
    try {
    [song] = await resolvePlayableSongs([song]);
    if (!isSongPlayable(song)) {
      toastInfo(song.source === "local" ? "本地文件不可用，请在来源设备播放" : "该歌曲已禁用，无法播放");
      return;
    }
    if (listenTogether.playSongInRoom(song)) return;
    const playableSongs = (await resolvePlayableSongs(songs)).filter(isSongPlayable);
    await audio.switchPlayList(playableSongs.length > 0 ? playableSongs : [song], false);
    void audio.play(song);
    } finally { finishIntent(); }
  };

  /**
   * 播放全部：普通模式切换整个播放列表；
   * 一起听模式 PM 协议无批量队列命令，降级为点播首曲并提示。
   * 返回 true 表示普通模式整列表已生效（调用方可据此提示）。
   */
  const playAll = async (songs: Song[], autoPlay: boolean = true): Promise<boolean> => {
    const finishIntent = autoPlay ? audio.beginPlaybackIntent() : () => {};
    try {
    if (songs.length === 0) return false;
    const playableSongs = (await resolvePlayableSongs(songs)).filter(isSongPlayable);
    if (playableSongs.length === 0) {
      toastInfo("列表中没有可播放的歌曲");
      return false;
    }
    if (playableSongs.length < songs.length) {
      toastInfo(`已自动跳过 ${songs.length - playableSongs.length} 首不可播放的歌曲`);
    }
    if (listenTogether.enabled) {
      toastInfo("一起听中暂不支持整列表播放，已为你点播第一首");
      listenTogether.playSongInRoom(playableSongs[0]);
      return false;
    }
    await audio.switchPlayList(playableSongs, autoPlay);
    return true;
    } finally { finishIntent(); }
  };

  /**
   * 添加到播放列表（不播放）：一起听协议无 ADD_ONLY，房间内禁用。
   * 返回 true 表示普通模式已添加（调用方可据此提示）。
   */
  const appendToPlaylist = async (songs: Song[]): Promise<boolean> => {
    if (listenTogether.enabled) {
      toastInfo("一起听中暂不支持仅添加到队列，请直接点播");
      return false;
    }
    const playableSongs = (await resolvePlayableSongs(songs)).filter(isSongPlayable);
    if (playableSongs.length === 0) {
      toastInfo("列表中没有可添加的歌曲");
      return false;
    }
    if (playableSongs.length < songs.length) {
      toastInfo(`已自动跳过 ${songs.length - playableSongs.length} 首不可添加的歌曲`);
    }
    await audio.setPlaylist(playableSongs);
    return true;
  };

  /** 批量添加目标使用：保持一起听与歌曲可用性守卫，按实际提交时的队列去重。 */
  const appendUniqueToPlaylist = async (songs: Song[], canApply: () => boolean = () => true): Promise<QueueAppendResult> => {
    if (listenTogether.enabled) {
      toastInfo("一起听中暂不支持仅添加到队列，请直接点播");
      return { added: [], existing: [], unavailable: [], cancelled: true };
    }
    return audio.appendUniqueToPlaylist(songs, () => !listenTogether.enabled && canApply());
  };

  /** 下一首播放（插播）：一起听协议无 PLAY_NEXT，房间内禁用 */
  const playNext = async (song: Song): Promise<void> => {
    [song] = await resolvePlayableSongs([song]);
    if (!isSongPlayable(song)) {
      toastInfo(song.source === "local" ? "本地文件不可用，请在来源设备播放" : "该歌曲已禁用，无法播放");
      return;
    }
    if (listenTogether.enabled) {
      toastInfo("一起听中暂不支持插播，请直接点播");
      return;
    }
    audio.nextPlay(song);
  };

  /** 播放队列项：一起听按 queueItemId 定位，普通模式按歌曲播放 */
  const playQueueItem = async (queueItemId: string | null, song: Song): Promise<void> => {
    const finishIntent = audio.beginPlaybackIntent();
    try {
    [song] = await resolvePlayableSongs([song]);
    if (!isSongPlayable(song)) {
      toastInfo(song.source === "local" ? "本地文件不可用，请在来源设备播放" : "该歌曲已禁用，无法播放");
      return;
    }
    if (queueItemId && listenTogether.playQueueItemInRoom(queueItemId)) return;
    void audio.play(song);
    } finally { finishIntent(); }
  };

  /** 删除队列项：一起听按 queueItemId 删除，普通模式沿用本地列表删除 */
  const removeQueueItem = (queueItemId: string | null, song: Song): void => {
    if (queueItemId && listenTogether.removeQueueItemInRoom(queueItemId)) return;
    if (listenTogether.enabled) return;
    audio.removeFromPlaylist(song);
  };

  /** 播放/暂停切换 */
  const togglePlayPause = (): void => {
    audio.cancelCommentVoice();
    if (listenTogether.enabled) {
      void listenTogether.setPlayingInRoom(!audio.isPlaying);
      return;
    }
    audio.togglePlay();
  };

  /** 明确设置播放状态（托盘/媒体事件） */
  const setPlaying = (playing: boolean): void => {
    audio.cancelCommentVoice();
    if (listenTogether.enabled) {
      void listenTogether.setPlayingInRoom(playing);
      return;
    }
    if (playing) {
      void audio.play();
    } else {
      audio.pause();
    }
  };

  const next = (): void => {
    audio.cancelCommentVoice();
    if (listenTogether.offsetTrackInRoom(1)) return;
    audio.next();
  };

  const prev = (): void => {
    audio.cancelCommentVoice();
    if (listenTogether.offsetTrackInRoom(-1)) return;
    audio.prev();
  };

  /** 进度跳转（秒）：进度条、歌词点击/拖动共用 */
  const seekSeconds = (seconds: number): void => {
    audio.cancelCommentVoice();
    if (listenTogether.enabled) {
      void listenTogether.seekInRoom(seconds);
      return;
    }
    audio.seek(seconds);
  };

  /** 清空播放队列：一起听房间内禁用 */
  const clearPlaylist = (): boolean => {
    audio.cancelCommentVoice();
    if (listenTogether.enabled) {
      toastInfo("一起听中不支持清空队列");
      return false;
    }
    audio.reset();
    return true;
  };

  return {
    updatePlaybackTuning:(patch:Partial<PlaybackTuningConfig>)=>!listenTogether.enabled&&audio.updatePlaybackTuning(patch),
    playSingle,
    playSongAppend,
    playSongFromList,
    playAll,
    appendToPlaylist,
    appendUniqueToPlaylist,
    playNext,
    playQueueItem,
    removeQueueItem,
    togglePlayPause,
    setPlaying,
    next,
    prev,
    seekSeconds,
    clearPlaylist,
    reorderQueue:(from:number,to:number)=>!listenTogether.enabled&&audio.reorderQueue(from,to),
    reorderPlayNext:(from:number,to:number)=>!listenTogether.enabled&&audio.reorderPlayNext(from,to),
    removePlayNext:(song:Song)=>!listenTogether.enabled&&audio.removePlayNextItem(song),
    clearPlayNext:()=>!listenTogether.enabled&&audio.clearPlayNext(),
    restoreQueueHistory:(songs:Song[],current:Song,position:number,pending:Song[],canApply:()=>boolean)=>!listenTogether.enabled&&audio.restoreQueueHistory(songs,current,position,pending,()=>!listenTogether.enabled&&canApply()),
    playNextItem:async(song:Song)=>{
      if(listenTogether.enabled)return;
      const [resolved]=await resolvePlayableSongs([song]);
      if(listenTogether.enabled||!isSongPlayable(resolved))return;
      if(audio.removePlayNextItem(song))await audio.play(resolved);
    },
  };
}

export type PlaybackCommands = ReturnType<typeof usePlaybackCommands>;

/**
 * 安装播放器内部旁路桥接：MediaSession、自然结束续播、失败自动跳过
 * 这三类不是用户直接点击的入口，由 audio store 在内部回调本桥接，
 * 一起听模式下交给房间状态机接管。应用启动时调用一次。
 */
export function setupPlaybackBridge(): void {
  const audio = useAudioStore();
  const listenTogether = useListenTogetherStore();
  listenTogether.ensureListeners();
  watch(()=>listenTogether.enabled,active=>audio.setTuningRoomActive(active),{immediate:true,flush:"sync"});
  audio.setPlaybackBridge({
    onTrackEnded: () => listenTogether.onTrackEndedInRoom(),
    // 一起听中播放失败不允许本地自动跳到下一曲，避免成员与房间脱节
    onPlaybackFailureAutoSkip: () => listenTogether.enabled,
    mediaPlay: () => {
      if (!listenTogether.enabled) return false;
      void listenTogether.setPlayingInRoom(true);
      return true;
    },
    mediaPause: () => {
      if (!listenTogether.enabled) return false;
      void listenTogether.setPlayingInRoom(false);
      return true;
    },
    mediaNext: () => listenTogether.offsetTrackInRoom(1),
    mediaPrev: () => listenTogether.offsetTrackInRoom(-1),
    mediaSeek: (seconds: number) => {
      if (!listenTogether.enabled) return false;
      void listenTogether.seekInRoom(seconds);
      return true;
    },
  });
}
