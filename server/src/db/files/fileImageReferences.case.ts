import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { SqliteClient } from "../core/sqliteClient";
import { PLAYLIST_COVER_SQL } from "../schema/playlistCoverSchema";
import { SQLITE_BASELINE_SQL } from "../schema/sqlite/baseline";
import { lockSyncUser } from "../syncStore";
import { findImageReference, replaceImageReference } from "./fileImageReferences";
import { createFileRecord, type FileRecordUsageType } from "./fileRecordStore";

test("压缩替换更新头像、歌单增量同步和网盘封面资产，保留原文件记录", async () => {
  const raw = new DatabaseSync(":memory:");
  raw.exec(SQLITE_BASELINE_SQL + PLAYLIST_COVER_SQL);
  raw.exec("CREATE TABLE IF NOT EXISTS cloud_music_deletions (uuid TEXT PRIMARY KEY)");
  const db = new SqliteClient(raw);
  const now = Date.now();
  const createFile = (id: string, usageType: FileRecordUsageType, assetType = "image") => createFileRecord({
    id, usageType, ownerType: "user", ownerUserId: "u", platform: "", version: "", assetType,
    provider: "qiniu", bucket: "test", objectKey: "pisamusic/account-avatars/u/" + id + ".jpg",
    hash: "", fileName: id + ".jpg", mimeType: "image/jpeg", fileSize: 1024,
  }, db);
  try {
    const avatar = await createFile("avatar", "account-avatar");
    const nextAvatar = await createFile("avatar-compressed", "account-avatar");
    await db.execute(`INSERT INTO users(id,email,username,password_hash,display_name,avatar_key,created_at,updated_at)
      VALUES('u','audit@example.test','tester','','测试用户',?,?,?)`, [avatar.objectKey, now, now]);
    const avatarRef = await findImageReference(db, avatar);
    assert.deepEqual(avatarRef, { kind: "avatar", userId: "u" });
    await db.transaction(async tx => {
      await lockSyncUser(tx, "u");
      await replaceImageReference(tx, avatarRef!, avatar, nextAvatar, "https://example.test/avatar.jpg", {width: 128, height: 128}, now);
    });
    assert.deepEqual({ ...(await db.queryOne<{ avatar: string; avatar_key: string }>("SELECT avatar,avatar_key FROM users WHERE id='u'")) },
      { avatar: "/uploads/account-avatars/managed/avatar-compressed", avatar_key: nextAvatar.objectKey });
    assert.equal(await findImageReference(db, avatar), null);

    const playlist = await createFile("cover", "playlist-cover");
    const nextPlaylist = await createFile("cover-compressed", "playlist-cover");
    const original = { name: "测试歌单", cover: "https://example.test/old.jpg", coverResource: { resourceId: "resource" } };
    await db.execute(`INSERT INTO playlist_cover_resources(id,upload_id,owner_user_id,playlist_id,edit_generation,
      file_record_id,state,public_url,width,height,created_at,expires_at,last_error)
      VALUES('resource','upload','u','list','gen','cover','ready',?,500,400,?,?,'')`, [original.cover, now, now]);
    await db.execute("INSERT INTO playlist_cover_refs (user_id,playlist_id,resource_id) VALUES('u','list','resource')");
    await db.execute(`INSERT INTO user_sync_items (user_id,item_type,item_key,payload_json,deleted,last_op_id,last_device_id,client_updated_at,server_version,server_updated_at)
      VALUES('u','user_playlist','list',?,0,'op','device','2026-01-01T00:00:00Z',0,?)`, [JSON.stringify(original), now]);
    const playlistRef = await findImageReference(db, playlist);
    assert.deepEqual(playlistRef, { kind: "playlist", userId: "u", resourceId: "resource" });
    const newUrl = "https://example.test/new.jpg";
    await db.transaction(async tx => {
      await lockSyncUser(tx, "u");
      await replaceImageReference(tx, playlistRef!, playlist, nextPlaylist, newUrl, {width: 256, height: 200}, now);
    });
    const expected = { ...original, cover: newUrl };
    const [resource, item, change] = await Promise.all([
      db.queryOne<{ file_record_id: string; public_url: string; width: number }>(
        "SELECT file_record_id,public_url,width FROM playlist_cover_resources WHERE id='resource'"),
      db.queryOne<{ payload_json: string }>("SELECT payload_json FROM user_sync_items WHERE item_key='list'"),
      db.queryOne<{ payload_json: string; version: number }>("SELECT payload_json,version FROM user_sync_change_log WHERE user_id='u'"),
    ]);
    assert.deepEqual({ ...resource }, { file_record_id: nextPlaylist.id, public_url: newUrl, width: 256 });
    assert.deepEqual(JSON.parse(item!.payload_json), expected);
    assert.deepEqual(JSON.parse(change!.payload_json), expected);
    assert.equal(change!.version, 1);

    const cloud = await createFile("cloud-cover", "cloud-music", "cover-uploaded");
    const nextCloud = await createFile("cloud-compressed", "cloud-music", "cover-uploaded");
    await db.execute(`INSERT INTO cloud_music_tracks(uuid,title,status,created_at,updated_at) VALUES('track','歌曲','active',?,?)`, [now, now]);
    await db.execute(`INSERT INTO cloud_music_assets(id,track_uuid,file_record_id,kind,state,is_current,created_at,updated_at)
      VALUES('asset','track','cloud-cover','cover-uploaded','uploaded',1,?,?)`, [now, now]);
    const cloudRef = await findImageReference(db, cloud);
    assert.deepEqual(cloudRef, { kind: "cloud", assetId: "asset", trackId: "track" });
    await db.transaction(tx => replaceImageReference(tx, cloudRef!, cloud, nextCloud, newUrl, {width: 256, height: 256}, now));
    assert.equal((await db.queryOne<{ file_record_id: string }>("SELECT file_record_id FROM cloud_music_assets WHERE id='asset'"))?.file_record_id, nextCloud.id);
    assert.ok(await db.queryOne("SELECT value_json FROM runtime_configs WHERE `key`='internal.cloudMusic.publicCacheRevision'"));
    assert.equal((await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM file_records WHERE status='uploaded'"))?.total, 6);
  } finally {
    await db.close();
  }
});
