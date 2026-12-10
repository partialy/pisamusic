import { describe, expect, it } from "vitest";
import { backupScope, parseLibraryBackup, backupCounts, mergeLibraryBackup } from "./libraryBackup";
import type { AccountLibraryRepository } from "../database/accountLibraryRepository";
const song = { id: "abc", source: "kg", name: "歌曲", singer: "歌手", cover: "https://example.com/a.jpg?token=secret", filePath: "C:/private.mp3", cookie: "secret" };
const raw = () => ({ format: "yixi-library-backup", version: 1, accountScope: backupScope("a"), createdAt: "2026-12-10T00:00:00Z", songs: [song], favoritePlaylists: [], playlists: [{ playlist: { id: "p1", source: "local", name: "歌单" }, tracks: [song] }] });
describe("本地备份", () => {
  it("校验并清除凭据、本地路径与 URL 查询串", () => {
    const backup = parseLibraryBackup(raw(), "a");
    expect(backupCounts(backup)).toEqual({ songs: 1, favoritePlaylists: 0, playlists: 1, tracks: 1 });
    expect(backup.songs[0].cover).toBe("https://example.com/a.jpg");
    expect(backup.songs[0]).not.toHaveProperty("filePath");
    expect(backup.songs[0]).not.toHaveProperty("cookie");
    expect(backupScope("")).toBe("guest");
  });
  it("拒绝跨账号、未知版本、重复歌单和私有云盘", () => {
    expect(() => parseLibraryBackup(raw(), "b")).toThrow();
    expect(() => parseLibraryBackup({ ...raw(), version: 2 }, "a")).toThrow();
    expect(() => parseLibraryBackup({ ...raw(), playlists: [...raw().playlists, ...raw().playlists] }, "a")).toThrow();
    expect(() => parseLibraryBackup({ ...raw(), songs: [{ ...song, id: "pc:kg:1" }] }, "a")).toThrow();
  });
  it("重复导入只补充缺失项", () => {
    const songs = new Set<string>(), tracks = new Set<string>();
    let exists = false;
    const repo = {
      ensureFavoriteSong: (item: { id: string }) => { const fresh = !songs.has(item.id); songs.add(item.id); return fresh; },
      listUserPlaylists: () => exists ? [{ playlistId: "p1", payload: { cover: "", name: "原名称" } }] : [],
      createUserPlaylist: (_: unknown, items: { id: string }[]) => { exists = true; items.forEach(item => tracks.add(item.id)); return { added: items }; },
      addUserPlaylistTracks: (_: string, items: { id: string }[]) => { const added = items.filter(item => !tracks.has(item.id)); added.forEach(item => tracks.add(item.id)); return { added }; },
      updateUserPlaylist: () => {},
    } as unknown as AccountLibraryRepository;
    const backup = parseLibraryBackup(raw(), "a");
    expect(mergeLibraryBackup(repo, backup, x => x)).toEqual({ songs: 1, favoritePlaylists: 0, playlists: 1, tracks: 1 });
    expect(mergeLibraryBackup(repo, backup, x => x)).toEqual({ songs: 0, favoritePlaylists: 0, playlists: 0, tracks: 0 });
  });
});
