import { describe, expect, it } from "vitest";
import {
  resolveBackupUpdaterFeedCandidates,
  resolveUpdaterFeedCandidates,
} from "./updaterConfig";

const HTTPS = "https" + "://";
const HTTP = "http" + "://";

describe("resolveUpdaterFeedCandidates", () => {
  it("bootstrap feed 优先并与发现配置去重", () => {
    expect(resolveUpdaterFeedCandidates(
      `${HTTPS}updates.example.invalid/feed/`,
      [`${HTTPS}updates.example.invalid/feed`, `${HTTPS}backup.example.invalid/feed`],
    )).toEqual([
      `${HTTPS}updates.example.invalid/feed`,
      `${HTTPS}backup.example.invalid/feed`,
    ]);
  });

  it("bootstrap 不可用时仍返回发现配置 feed", () => {
    expect(resolveUpdaterFeedCandidates("", [`${HTTPS}updates.example.invalid/feed`]))
      .toEqual([`${HTTPS}updates.example.invalid/feed`]);
  });

  it("跳过非法 bootstrap feed 并继续使用有效 discovery fallback", () => {
    expect(resolveUpdaterFeedCandidates(
      `${HTTPS}user:password@updates.example.invalid/feed?channel=stable#fragment`,
      [`${HTTPS}backup.example.invalid/releases/win32/x64`],
    )).toEqual([`${HTTPS}backup.example.invalid/releases/win32/x64`]);
  });

  it("逐个跳过非法候选，全部非法时返回空数组", () => {
    expect(resolveUpdaterFeedCandidates(
      "not-a-url",
      [
        `${HTTP}updates.example.invalid/feed`,
        `${HTTPS}updates.example.invalid/feed?channel=stable`,
      ],
    )).toEqual([]);
  });
});

describe("resolveBackupUpdaterFeedCandidates", () => {
  it("优先使用服务端下发的 backupFeedBaseUrl 并与推导结果去重", () => {
    expect(resolveBackupUpdaterFeedCandidates(
      `${HTTPS}api.example.invalid/api/config/desktop-updates/backup/win32/x64/`,
      [
        `${HTTPS}api.example.invalid/api/config/desktop-updates/win32/x64`,
        `${HTTPS}fallback.example.invalid/api/config/desktop-updates/win32/x64`,
      ],
    )).toEqual([
      `${HTTPS}api.example.invalid/api/config/desktop-updates/backup/win32/x64`,
      `${HTTPS}fallback.example.invalid/api/config/desktop-updates/backup/win32/x64`,
    ]);
  });

  it("未显式下发 backupFeedBaseUrl 时可从受管主 feed 推导并忽略非受管 feed", () => {
    expect(resolveBackupUpdaterFeedCandidates(
      "",
      [
        `${HTTPS}cdn.example.invalid/releases/win32/x64`,
        `${HTTPS}api.example.invalid/api/config/desktop-updates/win32/x64`,
      ],
    )).toEqual([
      `${HTTPS}api.example.invalid/api/config/desktop-updates/backup/win32/x64`,
    ]);
  });

  it("忽略非法 backupFeedBaseUrl", () => {
    expect(resolveBackupUpdaterFeedCandidates(
      `${HTTP}api.example.invalid/api/config/desktop-updates/backup/win32/x64`,
      [],
    )).toEqual([]);
  });
});
