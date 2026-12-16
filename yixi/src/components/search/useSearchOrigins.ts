import { computed, h } from "vue";
import type { SelectGroupOption, SelectOption } from "naive-ui";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { ARTIST_SOURCES } from "@/types/artist";
import {
  getSourceTagLabel,
  isMusicServiceSource,
  MUSIC_SERVICE_SOURCES,
  getSourceTagColor,
  TRIAL_MUSIC_SOURCES,
  type OnlineMusicSource,
} from "@/musicQuality/musicSourceRuntime";

export type SearchOrigin = Exclude<OnlineMusicSource, "cloud"> | "kw:ms";
export type PlaylistOrigin = Exclude<SearchOrigin, "kw:ms" | "kg-lite">;
export type SearchType = "song" | "playlist" | "artist";

export type SearchOriginOption = {
  label: string;
  value: SearchOrigin;
  color: string;
};

export function renderSearchOriginLabel(option: SelectOption | SelectGroupOption) {
  const item = option as unknown as SearchOriginOption;
  return h("span", {
    style: `display: inline-block; min-width: 22px; padding: 0 4px; text-align: center; border-radius: 4px; font-size: 11px; font-weight: 700; line-height: 16px; color: ${item.color}; border: 1px solid ${item.color};`,
  }, item.label);
}

export function useSearchOrigins() {
  const runtime = useRuntimeConfigStore();

  function makeOption(value: SearchOrigin): SearchOriginOption {
    const source = value === "kw:ms" ? "kw" : value;
    return {
      value,
      label: source === "qianqian" ? "QIAN" : getSourceTagLabel(source, value === "kw:ms"),
      color: getSourceTagColor(source),
    };
  }

  function isPlaylistOrigin(value: string): value is PlaylistOrigin {
    return value === "kg" || value === "wy"
      ? runtime.can(value, "playlist")
      : isMusicServiceSource(value) && runtime.can(value, "playlistSearch") && runtime.can(value, "playlistTracks");
  }

  const songOrigins = computed(() => {
    const options = (["kg", "kg-lite", "wy"] as const)
      .filter((source) => runtime.can(source, "search"))
      .map((source) => makeOption(source));
    if (runtime.can("kw", "search")) {
      const kuwo = runtime.kuwoRoutes();
      if (kuwo.legacySearch) options.push(makeOption("kw"));
      if (kuwo.musicServiceSearch) options.push(makeOption("kw:ms"));
    }
    for (const source of TRIAL_MUSIC_SOURCES) {
      if (runtime.can(source, "search")) options.push(makeOption(source));
    }
    return options;
  });
  const playlistOrigins = computed(() => (["kg", "wy", ...MUSIC_SERVICE_SOURCES])
    .filter(isPlaylistOrigin).map((source) => makeOption(source)));
  const artistOrigins = computed(() => ARTIST_SOURCES.filter((source) => runtime.can(source, "search"))
    .map((source) => makeOption(source)));

  function optionsFor(type: SearchType): SearchOriginOption[] {
    if (type === "playlist") return playlistOrigins.value;
    if (type === "artist") return artistOrigins.value;
    return songOrigins.value;
  }

  function resolveOrigin(type: SearchType, preferred: unknown): SearchOrigin | undefined {
    const options = optionsFor(type);
    return options.find((option) => option.value === preferred)?.value ?? options[0]?.value;
  }

  function resolveType(query: { type?: unknown; actionSearch?: unknown }): SearchType {
    if (query.actionSearch) return "song";
    if (query.type === "playlist") return "playlist";
    if (query.type === "artist" && artistOrigins.value.length) return "artist";
    return "song";
  }

  return { isPlaylistOrigin, optionsFor, resolveOrigin, resolveType };
}
