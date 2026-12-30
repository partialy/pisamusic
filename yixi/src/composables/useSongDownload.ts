import { ref } from "vue";
import type { Song } from "@/types/song";
import type DownloadSongDialog from "@/components/player/DownloadSongDialog.vue";
import { useRuntimeConfigStore } from "@/store";
import type { LocalSongDownload } from "@/composables/useLocalSongOrigin";
import { getQualityOptionsForSong } from "@/utils/musicQuality";
import { getQualityAccessLevel } from "@/musicQuality/musicQualityPolicy";
import { useUserStore } from "@/store/user";

export function useSongDownload() {
  const downloadDialogRef = ref<InstanceType<typeof DownloadSongDialog> | null>(null);
  const runtimeConfig = useRuntimeConfigStore();
  const userStore = useUserStore();

  function canDownloadSong(song: Song | null | undefined) {
    return Boolean(song && song.source !== "local" && song.playable !== false && runtimeConfig.downloadEnabled
      && runtimeConfig.can(song.source, "download")
      && getQualityOptionsForSong(song, getQualityAccessLevel(userStore), runtimeConfig.bootstrapSnapshot, true).length);
  }

  function openDownloadDialog(song: Song | null | undefined, local?: LocalSongDownload) {
    if (!runtimeConfig.downloadEnabled) {
      window.$message?.warning?.("当前账号暂无下载权限");
      return;
    }
    void downloadDialogRef.value?.open(song, local);
  }

  return {
    downloadDialogRef,
    canDownloadSong,
    openDownloadDialog,
  };
}
