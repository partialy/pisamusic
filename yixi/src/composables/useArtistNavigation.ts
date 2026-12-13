import { reactive } from "vue";
import type { Router } from "vue-router";
import {
  artistKey,
  isArtistSource,
  type ArtistAlbum,
  type ArtistRef,
  type ArtistSource,
  type ArtistStats,
  type ArtistSummary,
} from "@/types/artist";
import type { Song } from "@/types/song";
import { resolveSongArtists } from "@/utils/api/artistAPI";
import { useCommonStore, useRuntimeConfigStore } from "@/store";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export interface ArtistPickerOption {
  ref: ArtistRef;
  subtitle?: string;
}

interface ArtistPickerState {
  show: boolean;
  title: string;
  options: ArtistPickerOption[];
  currentKey: string | null;
  onSelect: ((ref: ArtistRef) => void) | null;
}

const pickerState = reactive<ArtistPickerState>({
  show: false,
  title: "选择歌手",
  options: [],
  currentKey: null,
  onSelect: null,
});

const artistRefCache = new Map<string, ArtistRef>();
const artistCandidatesCache = new Map<string, ArtistSummary[]>();
const albumPreviewCache = new Map<string, ArtistAlbum>();

export function useArtistPickerState() {
  return pickerState;
}

export function closeArtistPicker() {
  pickerState.show = false;
  pickerState.onSelect = null;
}

export function openArtistPicker(params: {
  title: string;
  options: ArtistPickerOption[];
  currentKey?: string | null;
  onSelect: (ref: ArtistRef) => void;
}) {
  pickerState.title = params.title;
  pickerState.options = params.options;
  pickerState.currentKey = params.currentKey ?? null;
  pickerState.onSelect = params.onSelect;
  pickerState.show = true;
}

export function stashArtistPreview(ref: ArtistRef, candidates?: ArtistSummary[]) {
  const key = artistKey(ref.source, ref.id);
  artistRefCache.set(key, { ...ref });
  if (candidates && candidates.length > 0) {
    artistCandidatesCache.set(key, candidates);
  }
}

export function getStashedArtistPreview(source: ArtistSource, id: string): ArtistRef | null {
  return artistRefCache.get(artistKey(source, id)) ?? null;
}

export function getStashedArtistCandidates(source: ArtistSource, id: string): ArtistSummary[] {
  return artistCandidatesCache.get(artistKey(source, id)) ?? [];
}

export function stashAlbumPreview(album: ArtistAlbum) {
  albumPreviewCache.set(`${album.source}:${album.id}`, { ...album });
}

export function getStashedAlbumPreview(source: ArtistSource, id: string): ArtistAlbum | null {
  return albumPreviewCache.get(`${source}:${id}`) ?? null;
}

export function formatArtistCount(count: number | null | undefined): string {
  if (typeof count !== "number" || !Number.isFinite(count) || count < 0) return "";
  if (count >= 100_000_000) return `${(count / 100_000_000).toFixed(1).replace(/\.0$/, "")}亿`;
  if (count >= 10_000) return `${(count / 10_000).toFixed(1).replace(/\.0$/, "")}万`;
  return String(Math.trunc(count));
}

export function formatArtistStats(stats?: ArtistStats | null): string {
  if (!stats) return "";
  const parts: string[] = [];
  if (typeof stats.fanCount === "number" && stats.fanCount > 0) {
    parts.push(`${formatArtistCount(stats.fanCount)} 粉丝`);
  }
  if (typeof stats.songCount === "number" && stats.songCount > 0) {
    parts.push(`${formatArtistCount(stats.songCount)} 首`);
  }
  if (typeof stats.albumCount === "number" && stats.albumCount > 0) {
    parts.push(`${formatArtistCount(stats.albumCount)} 专辑`);
  }
  return parts.join(" · ");
}

export function resolveArtistImageUrl(url?: string | null, size = 480): string {
  if (!url) return "";
  const trimmed = url.trim();
  if (!trimmed) return "";
  if (trimmed.includes("{size}")) {
    return trimmed.replace(/\{size\}/g, String(size));
  }
  if (/music\.126\.net/i.test(trimmed)) {
    try {
      const parsed = new URL(trimmed);
      parsed.searchParams.set("param", `${size}y${size}`);
      return parsed.toString();
    } catch {
      return trimmed;
    }
  }
  return trimmed;
}

export function canOpenArtistForSong(song?: Song | null): boolean {
  if (!song) return false;
  const artistSource = song.source === "kg-lite" ? "kg" : song.source;
  if (!isArtistSource(artistSource)) return false;
  if (/^pc:(kg|wy):/.test(String(song.id ?? ""))) return false;
  const runtimeConfig = useRuntimeConfigStore();
  return runtimeConfig.can(song.source, "search") && runtimeConfig.can(artistSource, "search");
}

export async function navigateToArtist(
  router: Router,
  ref: ArtistRef,
  options?: { candidates?: ArtistSummary[]; closePlayer?: boolean },
) {
  stashArtistPreview(ref, options?.candidates);
  if (options?.closePlayer !== false) {
    const commonStore = useCommonStore();
    if (commonStore.showPlayer) {
      await commonStore.hidePlayer();
    }
  }
  await router.push({
    name: "ArtistProfile",
    params: { source: ref.source, id: ref.id },
  });
}

export async function navigateToAlbum(router: Router, album: ArtistAlbum) {
  stashAlbumPreview(album);
  const commonStore = useCommonStore();
  if (commonStore.showPlayer) {
    await commonStore.hidePlayer();
  }
  await router.push({
    name: "AlbumDetail",
    params: { source: album.source, id: album.id },
  });
}

let songResolveSeq = 0;

export async function openSongArtist(song: Song, router: Router): Promise<void> {
  if (!canOpenArtistForSong(song)) return;
  const seq = ++songResolveSeq;
  try {
    const refs = await resolveSongArtists(song);
    if (seq !== songResolveSeq) return;
    if (!refs.length) {
      window.$message?.warning?.("未找到对应歌手主页");
      return;
    }
    if (refs.length === 1) {
      await navigateToArtist(router, refs[0]);
      return;
    }
    openArtistPicker({
      title: "选择歌手",
      options: refs.map((ref) => ({ ref })),
      onSelect: (picked) => {
        void navigateToArtist(router, picked);
      },
    });
  } catch (error) {
    if (seq !== songResolveSeq) return;
    window.$message?.error?.(getUserErrorMessage(error));
  }
}
