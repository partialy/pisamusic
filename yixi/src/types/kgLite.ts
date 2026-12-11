export type KgLiteQualityState = "available" | "locked" | "missing" | "unknown";

export type KgLiteQualityItemDto = {
  key: string;
  value: string;
  state: KgLiteQualityState;
  exists: boolean;
  obtainable: boolean;
  needVip: boolean;
  requireVipType?: string | null;
  freeListen: boolean;
  rawStatus?: number | null;
  failProcess?: number | null;
  bitrate?: number;
  extName?: string;
  size?: number;
};

export type KgLiteSongQualitiesDto = {
  songId: string;
  qualities: KgLiteQualityItemDto[];
};

export type KgLiteSongQualitiesParams = {
  hash: string;
  albumId?: string;
  albumAudioId?: string;
};
