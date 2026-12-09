import test from "node:test";
import assert from "node:assert/strict";
import { openSqliteClient } from "./core/sqliteClient";
import { maskContributorNickname, readContributionLeaderboard } from "./musicContributionLeaderboardStore";

test("contributor leaderboard returns ten masked rows, retains historical contributors and uses stable ties", async () => {
  const db = openSqliteClient(":memory:");
  try {
    await db.execute("CREATE TABLE users(id TEXT PRIMARY KEY,display_name TEXT,avatar TEXT,avatar_key TEXT,updated_at INTEGER)");
    await db.execute("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,value_json TEXT)");
    await db.execute("CREATE TABLE music_contributor_growth(user_id TEXT PRIMARY KEY,growth_value_units INTEGER)");
    await db.execute("INSERT INTO music_contributor_growth VALUES('u00',1500000),('u01',5000000)");
    await db.execute("CREATE TABLE music_contributors(user_id TEXT PRIMARY KEY,total_downloads_earned INTEGER,became_at INTEGER)");
    await db.execute("CREATE TABLE music_credential_contributions(credential_id TEXT,user_id TEXT,review_status TEXT,manual_disabled INTEGER,withdrawn_at INTEGER)");
    await db.execute("CREATE TABLE music_source_credentials(id TEXT,enabled INTEGER,status TEXT)");
    for (let i=0;i<12;i++) {
      const id = "u" + String(i).padStart(2,"0");
      const managedPath = "/uploads/account-avatars/managed/12345678-1234-1234-1234-123456789abc";
      await db.execute("INSERT INTO users VALUES(?,?,?,?,?)", [
        id, i === 0 ? "春日萤火" : "用户" + i,
        i === 0 ? managedPath : "https://untrusted.invalid/avatar.jpg",
        i === 0 ? "pisamusic/account-avatars/u00/avatar.jpg" : i === 1 ? "pisamusic/account-avatars/other/avatar.jpg" : "default",
        123,
      ]);
      await db.execute("INSERT INTO music_contributors VALUES(?,?,?)", [id, i === 11 ? 0 : 100 - Math.floor(i / 2), i]);
    }
    await db.execute("INSERT INTO music_contributors VALUES('deleted',1000,0)");
    await db.execute("INSERT INTO music_credential_contributions VALUES('c0','u00','approved',0,NULL)");
    await db.execute("INSERT INTO music_source_credentials VALUES('c0',1,'healthy')");
    const result = await readContributionLeaderboard(db,"u01",123);
    assert.equal(result.list.length,10);
    assert.equal(result.updatedAt,123);
    assert.deepEqual(result.list[0], {rank:1,displayName:"春***火",avatarUrl:"/uploads/account-avatars/managed/12345678-1234-1234-1234-123456789abc",isContributor:true,level:2,levelName:"萤火",totalDownloadsEarned:100,isSelf:false});
    assert.equal(result.list[1].isSelf,true);
    assert.equal(result.list[1].avatarUrl, "/static/account-avatars/default.jpg");
    assert.equal(result.list[2].avatarUrl, "/static/account-avatars/default.jpg");
    assert.equal(result.list[1].isContributor,false);
    assert.equal(result.list.filter(row => row.isSelf).length,1);
    assert.equal(result.list[9].rank,10);
    assert.equal((await readContributionLeaderboard(db,"u11")).list.some(row => row.isSelf),false);
    await db.execute("UPDATE music_source_credentials SET enabled=0");
    assert.equal((await readContributionLeaderboard(db,"u00")).list[0].isContributor,false);
    assert.equal((await readContributionLeaderboard(db,"u00")).list[0].totalDownloadsEarned,100);
  } finally { await db.close(); }
});

test("nickname masking never falls back to contact fields or exposes single-character names", () => {
  assert.equal(maskContributorNickname(null),"***");
  assert.equal(maskContributorNickname(" A "),"***");
  assert.equal(maskContributorNickname("星河"),"星***");
  assert.equal(maskContributorNickname("😀星光"),"😀***光");
  assert.equal(maskContributorNickname("user@example.com"),"***");
  assert.equal(maskContributorNickname("138 0013 8000"),"***");
});
