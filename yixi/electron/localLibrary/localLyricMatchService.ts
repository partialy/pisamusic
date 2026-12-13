import path from "node:path";
import { getAppDatabase } from "../database";
import { captureAccountLibrary } from "../account/accountLibraryContext";
import { resolveLocalTrack } from "./localTrackAccess";
import type { TrackSnapshot } from "../database/types";
import type { LocalLyricTarget, OnlineLyricTarget, SaveLocalLyricMatchPayload, SaveOnlineLyricMatchPayload } from "../../src/types/localLyricMatch";

export function normalizeLyricPath(filePath: string) {
  const value = path.resolve(filePath);
  return process.platform === "win32" ? value.toLowerCase() : value;
}

function resolveTarget(input: LocalLyricTarget) {
  if (!input || typeof input.id !== "string" || !input.id || input.id.length > 32768) throw new Error("本地歌曲标识无效");
  const track = resolveLocalTrack({ source: "local", id: input.id } as TrackSnapshot, captureAccountLibrary().repo);
  if (!track.playable || !track.filePath) throw new Error("本地歌曲不可用");
  return { key: "local:" + track.id, path: normalizeLyricPath(track.filePath) };
}

export function listLocalLyricMatchKeys() {
  return getAppDatabase().localLyricMatches.listKeys();
}

export function saveLocalLyricMatch(input: SaveLocalLyricMatchPayload) {
  const target = resolveTarget(input);
  return getAppDatabase().localLyricMatches.save(target.key, target.path, input);
}

export function removeLocalLyricMatch(input: LocalLyricTarget) {
  const target = resolveTarget(input);
  return getAppDatabase().localLyricMatches.remove(target.key, target.path);
}

export function getOnlineLyricMatch(target: OnlineLyricTarget) {
  return getAppDatabase().localLyricMatches.findOnline(target);
}

export function saveOnlineLyricMatch(input: SaveOnlineLyricMatchPayload) {
  getAppDatabase().localLyricMatches.saveOnline(input);
}

export function removeOnlineLyricMatch(target: OnlineLyricTarget) {
  return getAppDatabase().localLyricMatches.removeOnline(target);
}
