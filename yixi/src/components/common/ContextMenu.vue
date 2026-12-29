<template>
  <n-dropdown
    class="song-list-menu"
    placement="bottom-start"
    trigger="manual"
    style="border-radius: var(--radius-control); max-width: 220px"
    :x="x"
    :y="y"
    :show="show"
    :options="options"
    @select="show = false"
    @clickoutside="show = false" />
  <ShareDialog ref="shareDialogRef" />
  <SongCommentsDialog v-if="localOriginActions" :song="commentSong" @close="commentSong = null" />
</template>

<script lang="ts" setup>
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { nextTick, onBeforeUnmount, onDeactivated, ref } from "vue";
import { useRouter } from "vue-router";
import { NDropdown, type DropdownOption } from "naive-ui";
import { isPersonalCloudSongId } from "@/types/personalCloud";
import type { CommonPlaylist, Song } from "@/types/song";
import {
  AddToPlaylist,
  CollectIcon,
  DeleteIcon,
  MusicIcon,
  NextPlayIcon,
  PlayStatic,
  PlaylistAdd,
  SingerIcon,
} from "@/icons";
import { Download, Info, MessageSquareText, Share2, SquarePen, Trash2, Search, Unlink } from "lucide-vue-next";
import { useCollectStore, useRuntimeConfigStore, useUserStore, useListenTogetherStore } from "@/store";
import { getQualityOptionsForSong } from "@/utils/musicQuality";
import { getQualityAccessLevel } from "@/musicQuality/musicQualityPolicy";
import { renderIcon } from "@/utils/common";
import { fetchAllPlaylistTracks } from "@/utils/playlistTracks";
import ShareDialog from "@/components/common/ShareDialog.vue";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { openPlaylistDetail, openSongDetail } from "@/share/mediaDetailRoute";
import { canOpenArtistForSong, openSongArtist } from "@/composables/useArtistNavigation";
import { refreshLocalSongOrigin, resolveLocalSongOrigin, type LocalSongDownload } from "@/composables/useLocalSongOrigin";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { isSongCommentSource } from "@/types/songComments";
import type { LocalSongOrigin } from "@/types/localSongOrigin";
import SongCommentsDialog from "@/components/player/SongCommentsDialog.vue";

const x = ref(0);
const y = ref(0);
const show = ref(false);
const options = ref<DropdownOption[]>([]);
const collector = useCollectStore();
const listenTogether = useListenTogetherStore();
const userStore = useUserStore();
const runtimeConfig = useRuntimeConfigStore();
const playbackCommands = usePlaybackCommands();
const router = useRouter();
const shareDialogRef = ref<InstanceType<typeof ShareDialog> | null>(null);
const commentSong = ref<Song | null>(null);
let generation = 0;
function resetMenu() {
  generation++;
  show.value = false;
  commentSong.value = null;
}
const stopIdentity = onLibraryIdentityChanged(resetMenu);
onDeactivated(resetMenu);
onBeforeUnmount(() => {
  resetMenu();
  stopIdentity();
});
const props = withDefaults(defineProps<{
  removable?: boolean;
  lyricMatchEnabled?: boolean;
  privateCloudActions?: boolean;
  isLyricMatched?: (song: Song) => boolean;
  showDownload?: boolean;
  playlistEditable?: boolean;
  publicPlaylistOnly?: boolean;
  localOriginActions?: boolean;
}>(), {
  removable: false,
  showDownload: true,
  playlistEditable: false,
});
const emit = defineEmits<{
  removeSong: [song: Song];
  matchLyric: [song: Song];
  unmatchLyric: [song: Song];
  downloadSong: [song: Song, local?: LocalSongDownload];
  detailSong: [song: Song];
  addToPlaylist: [song: Song];
  editPlaylist: [playlist: CommonPlaylist];
  deletePlaylist: [playlist: CommonPlaylist];
}>();

const openContextMenu = (
  e: MouseEvent,
  prop: {
    type: "song" | "playlist";
    data: Song | CommonPlaylist | null;
  }
) => {
  e.preventDefault();
  const request = ++generation;
  const needsLocalOrigin = prop.type === "song" && props.localOriginActions && (prop.data as Song | null)?.source === "local";
  if (needsLocalOrigin) show.value = false;
  nextTick().then(async () => {
    if (request !== generation || !prop.data) return;
    if (needsLocalOrigin) {
      // 先完成本地文件/下载索引解析再弹出菜单，避免高度变化跳动；不发起网络请求。
      const song = prop.data as Song;
      const original = await resolveLocalSongOrigin(song).catch(() => null);
      if (request !== generation) return;
      options.value = createSongOptions(song, original ?? undefined, request);
      x.value = e.clientX;
      y.value = e.clientY;
      show.value = true;
      return;
    }
    options.value = prop.type === "song"
      ? createSongOptions(prop.data as Song)
      : createPlaylistOptions(prop.data as CommonPlaylist);
    x.value = e.clientX;
    y.value = e.clientY;
    show.value = true;
  });
};

const createSongOptions = (song: Song, origin?: LocalSongOrigin, request = generation) => {
  if (isPersonalCloudSongId(song.id)) {
    const canPlay = !listenTogether.enabled && song.playable !== false && runtimeConfig.can(song.source, "play");
    const privateOptions: DropdownOption[] = [
      {label:song.name,key:"music",disabled:true,icon:renderIcon(MusicIcon,{}, {size:24})},
      {label:song.singer,key:"singer",disabled:true,icon:renderIcon(SingerIcon,{}, {size:24})},
      {type:"divider",key:"divider"},
      {label:"播放",key:"play",disabled:!canPlay,icon:renderIcon(PlayStatic,{}, {size:24}),props:{onClick:()=>playbackCommands.playSingle(song)}},
      {label:"下一首播放",key:"nextplay",disabled:!canPlay,icon:renderIcon(NextPlayIcon,{}, {size:24}),props:{onClick:()=>playbackCommands.playNext(song)}},
      {label:"添加到播放队列",key:"add",disabled:!canPlay,icon:renderIcon(AddToPlaylist,{}, {size:24}),props:{onClick:()=>void playbackCommands.appendToPlaylist([song])}},
    ];
    if(props.privateCloudActions&&props.showDownload&&runtimeConfig.can(song.source,"download"))privateOptions.push({label:"下载云盘文件",key:"private-download",icon:renderIcon(Download,{}, {size:22}),props:{onClick:()=>emit("downloadSong",song)}});
    if(props.privateCloudActions&&props.removable)privateOptions.push({label:"删除云盘文件",key:"private-remove",icon:renderIcon(Trash2,{}, {size:22}),props:{onClick:()=>emit("removeSong",song)}});
    return privateOptions;
  }
  const canPlay = song.playable !== false && (song.source === "local" || runtimeConfig.can(song.source, "play"));
  const canFavorite = song.source === "local" || runtimeConfig.can(song.source, "favorite");
  const canPlaylist = song.source === "local" || runtimeConfig.can(song.source, "playlist");
  const online = origin?.song ?? song;
  const canShare = runtimeConfig.canShareSong(online.source, online.id);
  const canDownload =
    props.showDownload
    && online.source !== "local"
    && runtimeConfig.downloadEnabled
    && runtimeConfig.can(online.source, "download")
    && getQualityOptionsForSong(online, getQualityAccessLevel(userStore), runtimeConfig.bootstrapSnapshot, true).length > 0;

  const songOptions: DropdownOption[] = [
    {
      label: song.name,
      disabled: true,
      props: { title: song.name },
      icon: renderIcon(MusicIcon, {}, { size: 24 }),
      key: "music",
    },
    {
      label: song.singer,
      disabled: true,
      props: { title: song.singer },
      icon: renderIcon(SingerIcon, {}, { size: 24 }),
      key: "singer",
    },
    { type: "divider", key: "divider" },
    {
      label: "播放",
      disabled: !canPlay,
      props: {
        title: !canPlay ? "该歌曲不可播放" : "播放",
        onClick: () => {
          playbackCommands.playSingle(song);
        },
      },
      icon: renderIcon(PlayStatic, {}, { size: 24 }),
      key: "play",
    },
    {
      label: "下一首播放",
      disabled: !canPlay,
      props: {
        title: !canPlay ? "该歌曲不可播放" : "下一首播放",
        onClick: () => {
          playbackCommands.playNext(song);
        },
      },
      icon: renderIcon(NextPlayIcon, {}, { size: 24 }),
      key: "nextplay",
    },
  ];

  if (canShare) {
    songOptions.push({
      label: origin ? "分享原曲" : "分享",
      props: {
        title: "分享",
        onClick: async () => {
          const original = origin
            ? (await refreshLocalSongOrigin(song, origin, () => request === generation))?.song
            : song;
          if (original && runtimeConfig.canShareSong(original.source, original.id)) {
            shareDialogRef.value?.openForSong(original);
          }
        },
      },
      icon: renderIcon(Share2, {}, { size: 22 }),
      key: "share",
    });
  }

  if (origin && isSongCommentSource(online.source) && !runtimeConfig.localMode) {
    songOptions.push({
      label: "查看原曲评论",
      icon: renderIcon(MessageSquareText, {}, { size: 22 }),
      key: "original-comments",
      props: { onClick: async () => {
        const original = await refreshLocalSongOrigin(song, origin, () => request === generation);
        if (original && isSongCommentSource(original.song.source)) commentSong.value = original.song;
      } },
    });
  }

  if (canFavorite) {
    songOptions.push({
      label: collector.containsSong(song) ? "取消收藏" : "添加到收藏",
      props: {
        title: collector.containsSong(song) ? "取消收藏" : "添加到收藏",
        onClick: () => {
          collector.collectSong(song);
          window.$message.success(
            collector.containsSong(song)
              ? `已将 ${song.name} 从收藏中移除`
              : `已将 ${song.name} 添加到收藏`
          );
        },
      },
      icon: renderIcon(
        CollectIcon,
        {},
        { size: 24, color: collector.containsSong(song) ? "#ff5d6c" : "var(--text-secondary)" }
      ),
      key: "collect",
    });
  }

  if (canPlaylist) {
    songOptions.push({
      label: "添加到歌单",
      props: {
        title: "添加到歌单",
        onClick: () => emit("addToPlaylist", song),
      },
      icon: renderIcon(PlaylistAdd, {}, { size: 24 }),
      key: "add-to-mine-playlist",
    });
  }

  songOptions.push({
    label: "添加到播放队列",
    disabled: !canPlay,
    props: {
      title: !canPlay ? "该歌曲不可播放" : "添加到播放队列",
      onClick: async () => {
        if (await playbackCommands.appendToPlaylist([song])) {
          window.$message.success(`已将 ${song.name} 添加到播放队列`);
        }
      },
    },
    icon: renderIcon(AddToPlaylist, {}, { size: 24 }),
    key: "add",
  });

  if (canDownload) {
    songOptions.push({
      label: origin ? "下载其他音质" : "下载",
      disabled: song.playable === false,
      props: {
        title: song.playable === false ? "该歌曲已禁用" : "下载",
        onClick: () => emit("downloadSong", online, origin ? { localSong: song, origin } : undefined),
      },
      icon: renderIcon(Download, {}, { size: 22 }),
      key: "download",
    });
  }

  if (canOpenArtistForSong(song)) {
    songOptions.push({
      label: "查看歌手",
      props: {
        title: "查看歌手",
        onClick: () => void openSongArtist(song, router),
      },
      icon: renderIcon(SingerIcon, {}, { size: 22 }),
      key: "view-artist",
    });
  }

  songOptions.push({
    label: "详情",
    props: {
      title: "详情",
      onClick: () => void openSongDetail(router, song),
    },
    icon: renderIcon(Info, {}, { size: 22 }),
    key: "detail",
  });

  if (props.lyricMatchEnabled && song.source === "local") {
    songOptions.push({label:"匹配歌词",key:"match-lyric",icon:renderIcon(Search,{}, {size:22}),props:{onClick:()=>emit("matchLyric",song)}});
    if (props.isLyricMatched?.(song)) songOptions.push({label:"解除匹配",key:"unmatch-lyric",icon:renderIcon(Unlink,{}, {size:22}),props:{onClick:()=>emit("unmatchLyric",song)}});
  }
  if (props.removable) {
    songOptions.push(
      { type: "divider", key: "remove-divider" },
      {
        label: "移除",
        props: {
          title: "移除",
          onClick: () => emit("removeSong", song),
        },
        icon: renderIcon(DeleteIcon, {}, { size: 24 }),
        key: "remove",
      }
    );
  }

  return songOptions;
};

const createPlaylistOptions = (playlist: CommonPlaylist) => {
  const playlistOptions: DropdownOption[] = [
    {
      label: "播放全部",
      props: {
        title: "播放全部",
        onClick: () => handlePlayPlaylist(playlist),
      },
      icon: renderIcon(PlayStatic, {}, { size: 24 }),
      key: "playlist-play-all",
    },
    {
      label: "添加到播放列表",
      props: {
        title: "添加到播放列表",
        onClick: () => handleAddPlaylist(playlist),
      },
      icon: renderIcon(AddToPlaylist, {}, { size: 24 }),
      key: "playlist-add",
    },
    {
      label: collector.containsPlaylist(playlist) ? "取消收藏" : "添加到收藏",
      props: {
        title: collector.containsPlaylist(playlist) ? "取消收藏" : "添加到收藏",
        onClick: () => collector.collectList(playlist),
      },
      icon: renderIcon(
        CollectIcon,
        {},
        { size: 24, color: collector.containsPlaylist(playlist) ? "#ff5d6c" : "var(--text-secondary)" }
      ),
      key: "playlist-collect",
    },
    {
      label: "分享",
      props: {
        title: "分享",
        onClick: () => shareDialogRef.value?.openForPlaylist(playlist),
      },
      icon: renderIcon(Share2, {}, { size: 22 }),
      key: "playlist-share",
    },
    {
      label: "详情",
      props: {
        title: "详情",
        onClick: () => void openPlaylistDetail(router, playlist),
      },
      icon: renderIcon(Info, {}, { size: 22 }),
      key: "playlist-detail",
    },
  ];

  if (props.playlistEditable) {
    if (playlist.source === "local") {
      playlistOptions.push(
        { type: "divider", key: "playlist-divider" },
        {
          label: "编辑",
          props: {
            title: "编辑",
            onClick: () => emit("editPlaylist", playlist),
          },
          icon: renderIcon(SquarePen, {}, { size: 20 }),
          key: "playlist-edit",
        },
        {
          label: "删除",
          props: {
            title: "删除",
            onClick: () => emit("deletePlaylist", playlist),
          },
          icon: renderIcon(Trash2, {}, { size: 20 }),
          key: "playlist-delete",
        }
      );
    } else {
      playlistOptions.push(
        { type: "divider", key: "playlist-divider" },
        {
          label: "移除歌单",
          props: {
            title: "移除歌单",
            onClick: () => emit("deletePlaylist", playlist),
          },
          icon: renderIcon(Trash2, {}, { size: 20 }),
          key: "playlist-delete",
        }
      );
    }
  }

  return playlistOptions;
};

const handlePlayPlaylist = async (playlist: CommonPlaylist) => {
  const loading = window.$message.loading("正在获取歌单歌曲...");
  try {
    const songs = await fetchAllPlaylistTracks(playlist, props.publicPlaylistOnly === true);
    if (!songs.length) {
      window.$message.warning("歌单暂无可播放歌曲");
      return;
    }

    if (await playbackCommands.playAll(songs)) {
      window.$message.success(`已开始播放 ${songs.length} 首歌曲`);
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    loading.close();
  }
};

const handleAddPlaylist = async (playlist: CommonPlaylist) => {
  const loading = window.$message.loading("正在获取歌单歌曲...");
  try {
    const songs = await fetchAllPlaylistTracks(playlist, props.publicPlaylistOnly === true);
    if (!songs.length) {
      window.$message.warning("歌单暂无可添加歌曲");
      return;
    }

    if (await playbackCommands.appendToPlaylist(songs)) {
      window.$message.success(`已添加 ${songs.length} 首歌曲到播放列表`);
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    loading.close();
  }
};


defineExpose({ openContextMenu, handlePlayPlaylist });
</script>

<style>
.song-list-menu {
  max-width: 220px;
  overflow: hidden;
}

.song-list-menu .n-dropdown-option {
  max-width: 220px;
}

.song-list-menu .n-dropdown-option-body {
  max-width: 220px;
  min-width: 0;
  box-sizing: border-box;
  overflow: hidden;
}

.song-list-menu .n-dropdown-option-body__prefix {
  flex: 0 0 auto;
}

.song-list-menu .n-dropdown-option-body__label {
  display: block;
  flex: 1 1 auto;
  min-width: 0;
  max-width: 160px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
