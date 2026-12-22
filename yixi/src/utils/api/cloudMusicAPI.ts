import type {
  CloudMusicSearchResult,
  CloudMusicSummary,
  CloudMusicTrackDto,
} from "@/types/cloudMusic";
import electronAPI from "@/utils/electron";

export async function getCloudSummary(): Promise<CloudMusicSummary> {
  return electronAPI.getCloudMusicSummary();
}

export async function searchCloudMusic(params?: {
  keyword?: string;
  offset?: number;
  limit?: number;
}): Promise<CloudMusicSearchResult> {
  return electronAPI.searchCloudMusic(params);
}

export async function getCloudTrack(uuid: string): Promise<CloudMusicTrackDto> {
  return electronAPI.getCloudMusicTrack(uuid);
}
