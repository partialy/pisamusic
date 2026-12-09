import { defineStore } from "pinia";
import { computed, ref } from "vue";
import electronAPI from "@/utils/electron";
import {
  artistKey,
  isArtistSource,
  type ArtistRef,
  type ArtistSource,
  type FavoriteArtistItem,
} from "@/types/artist";
import {
  addFavoriteArtist,
  listFavoriteArtists,
  removeFavoriteArtist,
  toggleFavoriteArtist,
} from "@/utils/api/artistAPI";
import {
  captureLibraryRevision,
  isCurrentLibraryRevision,
  onLibraryIdentityChanged,
} from "@/utils/libraryIdentity";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export const useFavoriteArtistsStore = defineStore("favoriteArtists", () => {
  const artistMap = ref(new Map<string, FavoriteArtistItem>());
  const loaded = ref(false);
  let reloadGeneration = 0;
  let stopChangedListener: (() => void) | null = null;

  onLibraryIdentityChanged(() => {
    reloadGeneration++;
    artistMap.value = new Map();
    loaded.value = false;
    void reload();
  });

  const artists = computed(() => Array.from(artistMap.value.values()));

  async function initStore() {
    await reload();
    if (!stopChangedListener && electronAPI.onFavoriteArtistsChanged) {
      stopChangedListener = electronAPI.onFavoriteArtistsChanged(() => {
        void reload();
      });
    }
  }

  async function reload() {
    const revision = await captureLibraryRevision();
    const generation = ++reloadGeneration;
    try {
      const items = await listFavoriteArtists();
      if (!isCurrentLibraryRevision(revision) || generation !== reloadGeneration) return;
      const next = new Map<string, FavoriteArtistItem>();
      for (const item of items) {
        if (!item || !isArtistSource(item.source) || !item.artistId) continue;
        next.set(artistKey(item.source, item.artistId), item);
      }
      artistMap.value = next;
      loaded.value = true;
    } catch (error) {
      if (!isCurrentLibraryRevision(revision) || generation !== reloadGeneration) return;
      void electronAPI.reportError(error, {
        scope: "favoriteArtists",
        action: "reload",
      });
      artistMap.value = new Map();
    }
  }

  function isFavorited(source: ArtistSource, artistId: string): boolean {
    return artistMap.value.has(artistKey(source, artistId));
  }

  async function toggleFavorite(refItem: ArtistRef): Promise<boolean | null> {
    const revision = await captureLibraryRevision();
    try {
      const result = await toggleFavoriteArtist({
        source: refItem.source,
        id: refItem.id,
        name: refItem.name,
        avatarUrl: refItem.avatarUrl,
      });
      if (!isCurrentLibraryRevision(revision)) return null;
      const key = artistKey(refItem.source, refItem.id);
      const next = new Map(artistMap.value);
      if (result.collected && result.item) {
        next.delete(key);
        const reordered = new Map<string, FavoriteArtistItem>([[key, result.item], ...next]);
        artistMap.value = reordered;
        window.$message?.success?.("已收藏歌手");
        return true;
      }
      next.delete(key);
      artistMap.value = next;
      window.$message?.success?.("已取消收藏");
      return false;
    } catch (error) {
      void electronAPI.reportError(error, {
        scope: "favoriteArtists",
        action: "toggleFavorite",
        source: refItem.source,
        artistId: refItem.id,
      });
      window.$message?.error?.(getUserErrorMessage(error));
      return null;
    }
  }

  async function addFavorite(refItem: ArtistRef): Promise<boolean> {
    const revision = await captureLibraryRevision();
    try {
      const saved = await addFavoriteArtist(refItem);
      if (!isCurrentLibraryRevision(revision)) return false;
      const key = artistKey(saved.source, saved.artistId);
      const next = new Map(artistMap.value);
      next.delete(key);
      artistMap.value = new Map([[key, saved], ...next]);
      return true;
    } catch (error) {
      window.$message?.error?.(getUserErrorMessage(error));
      return false;
    }
  }

  async function removeFavorite(source: ArtistSource, artistId: string): Promise<boolean> {
    const revision = await captureLibraryRevision();
    try {
      const removed = await removeFavoriteArtist({ source, artistId });
      if (!isCurrentLibraryRevision(revision)) return false;
      if (removed) {
        const next = new Map(artistMap.value);
        next.delete(artistKey(source, artistId));
        artistMap.value = next;
        window.$message?.success?.("已取消收藏");
      }
      return removed;
    } catch (error) {
      window.$message?.error?.(getUserErrorMessage(error));
      return false;
    }
  }

  return {
    artists,
    loaded,
    initStore,
    reload,
    isFavorited,
    toggleFavorite,
    addFavorite,
    removeFavorite,
  };
});

export default useFavoriteArtistsStore;
