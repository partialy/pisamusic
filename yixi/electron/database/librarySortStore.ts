import { randomUUID } from "node:crypto";
import type { DatabaseSync } from "node:sqlite";
import { emptyLibrarySort, isLibrarySortMode, type LibrarySortState, type LibrarySortWrite } from "../../src/utils/librarySort";
import type { AccountLibraryRepository } from "./accountLibraryRepository";

// 排序与原收藏时间、歌单自带顺序分开，复用账号复合主键和库清理流程。
const type = "library_sort";
const local = "local:";
const logicalId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
const onlineKey = /^[a-z0-9_-]+:[^\s\\/?#\x00-\x1f\x7f]+$/;
function assertScope(scope: string, device = false) {
  if (scope === "favorites" || (device && scope === "device")) return;
  if (typeof scope !== "string" || !/^local:[^\s\\/?#|\x00-\x1f\x7f]{1,250}$/.test(scope)) throw new Error("排序范围无效");
}
function assertKeys(keys: unknown): asserts keys is string[] {
  if (!Array.isArray(keys) || keys.some(key => typeof key !== "string" || !key || key.length > 4096)
    || new Set(keys).size !== keys.length) throw new Error("排序中的歌曲标识无效");
}

export class LibrarySortStore {
  private readonly db: DatabaseSync;
  private readonly repo: AccountLibraryRepository;
  constructor(db: DatabaseSync, repo: AccountLibraryRepository) {
    this.db = db;
    this.repo = repo;
  }
  private account(scope: string) { return scope === "device" ? "" : this.repo.scope.accountId; }

  read(scope: string): LibrarySortState {
    assertScope(scope, true);
    const row = this.db.prepare("SELECT payload_json FROM account_library_items WHERE account_id=? AND item_type=? AND item_key=?")
      .get(this.account(scope), type, scope) as { payload_json: string } | undefined;
    return row ? JSON.parse(row.payload_json) : emptyLibrarySort();
  }

  private store(scope: string, mode: LibrarySortState["mode"], orderedKeys: string[]) {
    const state = { mode, orderedKeys, revision: randomUUID() };
    const now = new Date().toISOString();
    this.db.prepare("INSERT OR REPLACE INTO account_library_items VALUES (?,?,?,?,?,?)")
      .run(this.account(scope), type, scope, JSON.stringify(state), now, now);
    return state;
  }

  private publicKeys(scope: string, keys: string[]) {
    const safe: string[] = [];
    for (const key of keys) {
      if (key.startsWith(local)) {
        if (scope === "favorites") continue;
        const id = key.slice(local.length);
        const logical = logicalId.test(id) ? id : this.repo.identities.ensure(key, this.repo.scope.deviceIdentity).sync_track_id;
        if (logicalId.test(logical)) safe.push(local + logical);
      } else if (key.length <= 256 && onlineKey.test(key)) safe.push(key);
    }
    const result = Array.from(new Set(safe));
    if (result.length > 100000 || Buffer.byteLength(JSON.stringify(result)) > 1536 * 1024) throw new Error("手动排序歌曲数量超过同步上限");
    return result;
  }

  /** 由上层账号事务包裹。切换模式不覆盖已保存的手动顺序。 */
  save(input: LibrarySortWrite) {
    const { scope, mode, orderedKeys } = input;
    const previous = this.read(scope);
    if (!isLibrarySortMode(mode) || input.revision !== previous.revision) throw new Error("歌曲排序已变化，请重试");
    if (scope.startsWith(local)) this.repo.getLocalPlaylist(scope.slice(local.length));
    if (orderedKeys !== undefined) {
      if (mode !== "manual") throw new Error("仅手动排序支持调整位置");
      assertKeys(orderedKeys);
      if (scope !== "device") {
        const current = scope === "favorites"
          ? this.repo.listFavoriteSongs().map(row => row.favoriteKey)
          : this.repo.listUserPlaylistTracks(scope.slice(local.length)).map(row => row.trackKey);
        const keys = new Set(current);
        if (keys.size !== orderedKeys.length || orderedKeys.some(key => !keys.has(key))) throw new Error("歌曲列表已变化，请重试");
      }
    }
    if (this.account(scope)) {
      const payload = orderedKeys === undefined ? { mode } : { mode, orderedKeys: this.publicKeys(scope, orderedKeys) };
      this.repo.enqueueSyncOp({ itemType: type, itemKey: scope, action: "upsert", payload });
    }
    return this.store(scope, mode, orderedKeys ?? previous.orderedKeys);
  }

  apply(scope: string, payload: unknown) {
    assertScope(scope);
    const { mode, orderedKeys = [] } = payload as Partial<LibrarySortState>;
    if (!isLibrarySortMode(mode)) throw new Error("同步排序方式无效");
    assertKeys(orderedKeys);
    const keys: string[] = [];
    for (const key of orderedKeys) {
      if (!key.startsWith(local)) {
        if (key.length <= 256 && onlineKey.test(key)) keys.push(key);
      } else if (scope !== "favorites" && logicalId.test(key.slice(local.length))) {
        keys.push(this.repo.identities.findBySyncId(key.slice(local.length))?.local_song_key ?? key);
      }
    }
    if (scope === "favorites") {
      // 收藏中的本机歌曲不参与同步，按上一次本机位置插回。
      this.read(scope).orderedKeys.forEach((key, index) => {
        if (key.startsWith(local)) keys.splice(index, 0, key);
      });
    }
    this.store(scope, mode, keys);
  }

  remove(scope: string) {
    assertScope(scope);
    const account = this.account(scope);
    this.db.prepare("DELETE FROM account_library_items WHERE account_id=? AND item_type=? AND item_key=?").run(account, type, scope);
    this.repo.syncState.markOpHistoryCoalesced(account, type, scope);
    this.db.prepare("DELETE FROM sync_outbox WHERE account_id=? AND item_type=? AND item_key=?").run(account, type, scope);
  }

  forget(scope: string, keys: string[]) {
    const state = this.read(scope);
    if (!state.orderedKeys.length) return;
    const removed = new Set(keys);
    const remaining = state.orderedKeys.filter(key => !removed.has(key));
    if (remaining.length !== state.orderedKeys.length) this.store(scope, state.mode, remaining);
  }

  listScopes() {
    const rows = this.db.prepare("SELECT item_key FROM account_library_items WHERE account_id=? AND item_type=? AND item_key<>'device'")
      .all(this.repo.scope.accountId, type) as { item_key: string }[];
    return rows.map(row => row.item_key);
  }

  hasSnapshot() {
    return Boolean(this.db.prepare("SELECT 1 FROM account_library_items WHERE account_id=? AND item_type='sync_marker' AND item_key=?")
      .get(this.repo.scope.accountId, type));
  }
  markSnapshot() {
    const now = new Date().toISOString();
    this.db.prepare("INSERT OR REPLACE INTO account_library_items VALUES (?,'sync_marker',?,'{}',?,?)")
      .run(this.repo.scope.accountId, type, now, now);
  }
}
