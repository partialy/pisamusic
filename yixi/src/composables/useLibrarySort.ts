import { computed, onScopeDispose, ref, shallowRef, watch } from "vue";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { emptyLibrarySort, libraryTrackKey, type LibrarySortMode } from "@/utils/librarySort";
import type { Song } from "@/types/song";
import electronAPI from "@/utils/electron";

/** 歌单、收藏按主进程排序读取；设备曲库由扫描与下载合并后在本机排序。 */
export function useLibrarySort(scope: () => string, songs: () => Song[]) {
  const state = shallowRef(emptyLibrarySort());
  const ready = ref(false), saving = ref(false);
  let generation = 0, identity = -1;
  function report(error: unknown) {
    window.$message.error("歌曲排序失败，请刷新后重试");
    void electronAPI.reportError(error, { scope: "library-sort", action: "update" });
  }
  async function load(reset = false) {
    const current = ++generation, key = scope();
    if (reset) {
      ready.value = false;
      saving.value = false;
      state.value = emptyLibrarySort();
    }
    if (!key) return;
    try {
      const revision = await captureLibraryRevision();
      if (generation !== current) return;
      const value = await electronAPI.getLibrarySort(key);
      if (generation !== current || !isCurrentLibraryRevision(revision)) return;
      identity = revision;
      state.value = value;
      ready.value = true;
    } catch (error) {
      if (current === generation) report(error);
    }
  }
  async function save(mode: LibrarySortMode, keys?: string[]) {
    const key = scope(), current = generation;
    if (!key || !ready.value || saving.value || !isCurrentLibraryRevision(identity)) return;
    if (!keys && mode === state.value.mode) return;
    // 首次主动选择手动时固定当前可见顺序；之后切回手动恢复上次拖动结果。
    if (mode === "manual" && !keys && !state.value.orderedKeys.length) keys = songs().map(libraryTrackKey);
    saving.value = true;
    try {
      const value = await electronAPI.setLibrarySort({
        scope: key, identityRevision: identity, revision: state.value.revision, mode, orderedKeys: keys,
      });
      if (generation === current) state.value = value;
    } catch (error) {
      if (generation === current) {
        report(error);
        void load();
      }
    } finally {
      if (scope() === key) saving.value = false;
    }
  }
  watch(scope, () => { void load(true); }, { immediate: true });
  const stopIdentity = onLibraryIdentityChanged(() => { void load(true); });
  const stopFavorites = electronAPI.onFavoritesChanged(() => {
    if (scope() === "favorites" && !saving.value) void load();
  });
  const stopPlaylist = electronAPI.onMineLibraryChanged(() => {
    if (scope().startsWith("local:") && !saving.value) void load();
  });
  onScopeDispose(() => { generation++; stopFavorites(); stopPlaylist(); stopIdentity(); });
  return {
    state, disabled: computed(() => !ready.value || saving.value),
    choose: (mode: LibrarySortMode) => save(mode),
    reorder: (keys: string[]) => save("manual", keys),
  };
}
