import { ref } from "vue";
import type { Song } from "@/types/song";
import type DownloadSongDialog from "@/components/player/DownloadSongDialog.vue";
import { useRuntimeConfigStore } from "@/store";

export function useSongDownload() {
  const downloadDialogRef = ref<InstanceType<typeof DownloadSongDialog> | null>(null);
  const runtimeConfig = useRuntimeConfigStore();

  function openDownloadDialog(song: Song | null | undefined) {
    if (!runtimeConfig.downloadEnabled) {
      window.$message?.warning?.("当前账号暂无下载权限");
      return;
    }
    void downloadDialogRef.value?.open(song);
  }

  return {
    downloadDialogRef,
    openDownloadDialog,
  };
}
