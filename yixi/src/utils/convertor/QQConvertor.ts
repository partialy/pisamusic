import type {
  QQSearchSong,
  QQNewSong,
  QQSongListSong,
  QQRecommendDailySong,
} from "@/utils/webapi";
import type { Song } from "@/types/song";
import { artistKey, createArtistRef, type ArtistRef } from "@/types/artist";

function extractQqArtists(rows: unknown): ArtistRef[] | undefined {
  if (!Array.isArray(rows)) return undefined;
  const seen = new Set<string>();
  const result: ArtistRef[] = [];
  for (const raw of rows) {
    if (!raw || typeof raw !== "object") continue;
    const row = raw as Record<string, unknown>;
    const ref = createArtistRef("qq", row.mid, row.name);
    if (ref && !seen.has(artistKey(ref.source, ref.id))) {
      seen.add(artistKey(ref.source, ref.id));
      result.push(ref);
    }
  }
  return result.length ? result : undefined;
}

const convertQQSearchSong = (item: QQSearchSong): Song => {
  return {
    id: item.songmid,
    urlParam: item.strMediaMid,
    name: item.songname,
    singer: item.singer.map((s) => s.name).join("、"),
    album: item.albumname,
    duration: item.interval > 6000 ? item.interval : item.interval * 1000,
    cover: "",
    size: {
      size128: item.size128,
      size320: item.size320,
      sizeape: item.sizeape,
      sizeflac: item.sizeflac,
      sizeogg: item.sizeogg,
    },
    url: "",
    source: "qq",
    vip:item.pay.payplay == 1,
    artists: extractQqArtists(item.singer),
  };
};

const convertQQNewSong = (item: QQNewSong): Song => {
  return {
    id: item.mid,
    urlParam: item.id.toString(),
    name: item.name,
    singer: item.singer.map((s) => s.name).join("、"),
    album: item.album.name,
    duration: item.interval > 6000 ? item.interval : item.interval * 1000,
    cover: "",
    url: "",
    source: "qq",
    vip:item.pay.pay_play == 1,
    artists: extractQqArtists(item.singer),
  };
};

const convertQQSongListSong = (item: QQSongListSong): Song => {
  return {
    id: item.songmid,
    urlParam: item.strMediaMid,
    name: item.songname,
    singer: item.singer.map((s) => s.name).join("、"),
    album: item.albumname,
    duration: item.interval > 6000 ? item.interval : item.interval * 1000,
    cover: "",
    size: {
      size128: item.size128,
      size320: item.size320,
      sizeape: item.sizeape,
      sizeflac: item.sizeflac,
      sizeogg: item.sizeogg,
    },
    url: "",
    source: "qq",
    vip:item.pay.payplay == 1,
    artists: extractQqArtists(item.singer),
  };
};

const convertQQRecommendDailySong = (item: QQRecommendDailySong): Song => {
  return {
    id: item.songmid,
    urlParam: item.strMediaMid,
    name: item.songname,
    singer: item.singer.map((s) => s.name).join("、"),
    album: item.albumname,
    duration: item.interval > 6000 ? item.interval : item.interval * 1000,
    cover: "",
    size: {
      size128: item.size128,
      size320: item.size320,
      sizeape: item.sizeape,
      sizeflac: item.sizeflac,
      sizeogg: item.sizeogg,
    },
    url: "",
    source: "qq",
    vip:item.pay.payplay == 1,
    artists: extractQqArtists(item.singer),
  };
};

const convertQQSearchSongToSong = (item: QQSearchSong): Song => {
  return {
    id: item.songmid,
    urlParam: item.strMediaMid,
    name: item.songname,
    singer: item.singer.map((s) => s.name).join("、"),
    album: item.albumname,
    duration: item.interval > 6000 ? item.interval : item.interval * 1000,
    cover: "",
    size: {
      size128: item.size128,
      size320: item.size320,
      sizeape: item.sizeape,
      sizeflac: item.sizeflac,
      sizeogg: item.sizeogg,
    },
    url: "",
    source: "qq",
    vip:item.pay.payplay == 1,
    artists: extractQqArtists(item.singer),
  };
};

export const QQConverter = {
  convertQQSearchSong,
  convertQQNewSong,
  convertQQSongListSong,
  convertQQRecommendDailySong,
  convertQQSearchSongToSong,
};
