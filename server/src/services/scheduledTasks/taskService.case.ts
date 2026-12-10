import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { initializeDatabase } from "../../db/appDb";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { encryptCredential } from "../musicCredentials/secret";
import { createScheduledTask, publicTask, readProbeUrl, updateScheduledTask } from "./taskService";

test("探测任务详情解密原始链接，周期编辑及换链不泄漏密文", async () => {
  const filename = path.resolve("data", `scheduled-probe-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  process.env.MUSIC_CREDENTIALS_KEY = "a".repeat(64);
  const db = await initializeDatabase();
  try {
    const store = new ScheduledTaskStore(db);
    const oldUrl = "https://cdn.example.com/old.mp3?token=old";
    const newUrl = "https://cdn.example.com/new.mp3?token=new";
    const created = await createScheduledTask({name:"探测",type:"LINK_HEALTH_CHECK",source:"migu",url:oldUrl,intervalMs:5000,enabled:false});
    const row = (await store.read(created.id))!;
    assert.equal(await readProbeUrl(row),oldUrl);
    assert.ok(!JSON.stringify(publicTask(row)).includes(oldUrl));
    assert.ok(!JSON.stringify(publicTask(row)).includes("urlEncrypted"));
    await db.execute("INSERT INTO link_probe_sessions(id,task_id,source,url_encrypted,success_count,failure_count,consecutive_failures,gaps_json) VALUES(?,?,?,?,?,?,?,?)",
      [row.id,row.id,"migu",encryptCredential(oldUrl,"link-probe:"+row.id),1,0,0,"[]"]);
    const draft = {revision:row.revision,name:"探测",intervalMs:9000};
    const edited = await updateScheduledTask(row.id,{...draft,url:oldUrl});
    assert.equal(edited.interval_ms,9000);
    assert.ok(await db.queryOne("SELECT id FROM link_probe_sessions WHERE task_id=?",[row.id]));
    await assert.rejects(updateScheduledTask(row.id,{...draft,revision:edited.revision,url:"file:///private"}),/媒体链接格式无效/);
    const changed = await updateScheduledTask(row.id,{...draft,revision:edited.revision,url:newUrl});
    const updated = (await store.read(row.id))!;
    assert.equal(changed.status,"paused");
    assert.equal(await readProbeUrl(updated),newUrl);
    assert.ok(!JSON.stringify(changed).includes(newUrl));
    assert.equal(await db.queryOne("SELECT id FROM link_probe_sessions WHERE task_id=?",[row.id]),null);
  } finally {
    await db.close();
    for (const suffix of ["","-wal","-shm"]) rmSync(filename+suffix,{force:true});
  }
});
