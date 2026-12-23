import { toRaw } from "vue";
import electronAPI from "@/utils/electron";
import type { Song } from "@/types/song";
import { reportError } from "@/utils/errorReporter";
import { normalizeSong } from "@/utils/song";
import { toSafeDownloadSong } from "@/utils/downloadSong";

export type DownloadTaskSnapshot = Awaited<ReturnType<ElectronIpc["listDownloadTasks"]>>[number];
export type DownloadRecordItem = Awaited<ReturnType<ElectronIpc["listDownloadRecords"]>>[number];

export async function startSongDownload(song: Song, qualityKey?: string, directory?: string) {
  const payload = {
    song: toDownloadSongDto(song),
    qualityKey,
    directory: directory || "",
  };
  try {
    return await electronAPI.startDownloadTask(payload);
  } catch (error) {
    void reportError(error, {
      scope: "download",
      action: "startSongDownload",
      songId: payload.song.id,
      source: payload.song.source,
      qualityKey,
    });
    throw error;
  }
}

export async function listDownloadTasks() {
  return electronAPI.listDownloadTasks();
}

export async function listDownloadRecords() {
  return electronAPI.listDownloadRecords();
}

export async function listDownloadedSongs() {
  return electronAPI.listDownloadedSongs();
}

export async function downloadCurrentSong(song: Song, qualityKey?: string, directory?: string) {
  return startSongDownload(song, qualityKey, directory);
}

function toDownloadSongDto(song: Song) {
  const normalized = normalizeSong(toRaw(song));
  return toSafeDownloadSong(normalized);
}

/** 单批持久化入队，任务传输由 main FIFO 调度。 */
export async function enqueueDownloads(items: import("@/types/download").DownloadEnqueueItem[], options?: import("@/types/download").DownloadEnqueueOptions) {
  return electronAPI.enqueueDownloads(items.map(item => ({ ...item, song: toSafeDownloadSong(toRaw(item.song)) })),options);
}
export const pauseDownload = (id: string) => electronAPI.pauseDownload(id);
export const resumeDownload = (id: string) => electronAPI.resumeDownload(id);
export const cancelDownload = (id: string) => electronAPI.cancelDownload(id);
export const retryDownload = (id: string) => electronAPI.retryDownload(id);
export const pauseAllDownloads = () => electronAPI.pauseAllDownloads();
export const resumeAllDownloads = () => electronAPI.resumeAllDownloads();
export const getDownloadDetail = (id: string) => electronAPI.getDownloadDetail(id);
export const selectDownloadTaskDirectory = (id: string) => electronAPI.selectDownloadTaskDirectory(id);
export const listDownloadFiles = () => electronAPI.listDownloadFiles();
export const previewDownloadDelete = (input: { targets?: import("@/types/download").DownloadFileTarget[]; all?: boolean }) => electronAPI.previewDownloadDelete(input);
export const deleteDownloads = (input: { previewId: string; deleteFiles: boolean; confirmed?: boolean }) => electronAPI.deleteDownloads(input);
export const getDownloadFileDetail = (target: import("@/types/download").DownloadFileTarget) => electronAPI.getDownloadFileDetail(target);
export const revealDownloadFile = (target: import("@/types/download").DownloadFileTarget) => electronAPI.revealDownloadFile(target);
export const openDownloadDirectory = (target: import("@/types/download").DownloadFileTarget) => electronAPI.openDownloadDirectory(target);
export const repairDownloadFile = (target: import("@/types/download").DownloadFileTarget) => electronAPI.repairDownloadFile(target);
export const repairDownloadFiles = (targets: import("@/types/download").DownloadFileTarget[]) => electronAPI.repairDownloadFiles(targets);
export const onDownloadChanged = (callback: (event: import("@/types/download").DownloadChangeEvent) => void) =>
  electronAPI?.onDownloadChanged ? electronAPI.onDownloadChanged(callback) : () => {};
