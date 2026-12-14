import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { openSqliteClient } from "../db/core/sqliteClient";
import { upgradeSqliteFaqV2 } from "../db/schema/faqV2Migration";
import { FAQ_SQL } from "../db/schema/faqSchema";
import { MYSQL_TABLES, SCHEMA_VERSION, schemaFingerprint, schemaFingerprintV20 } from "../db/schema/runner";
import { faqTables } from "../db/schema/mysql/faqItems";
import { listFaqs,writeFaq,readFaq } from "../db/faqStore";
import { convertLegacyFaq, normalizeFaqV2Blocks } from "./faqV2Content";
import { buildAction } from "../shared/pmAction/protocol";
import { cleanFaqHtml,normalizeFaq,imageIds } from "./faqContent";
import { parseFaqQuery } from "./faqQuery";
import { reserveFaqImage,confirmFaqImage,readFaqUpload,reconcileFaqImages,requestFaqImageDeletion,discardFaqImages,faqImageCandidates,claimFaqImageDeletion,finishFaqImageDeletion,lockFaqImage } from "../db/files/faqImageStore";
import { getBusinessApiManifest } from "../routes/businessApi";

test("HTML 清洗、实体解析、恶意链接及图片标签",()=>{
  const c=cleanFaqHtml('<p onclick="alert(1)">下载 &amp; &copy;</p><script>secret</script><p><a href="javascript:alert(1)">链接</a><img src="https://bad.example/a" /></p>');
  assert.equal(c.text,"下载 & © 链接");
  assert.doesNotMatch(c.html,/onclick|script|javascript|<img|secret/);
  assert.match(cleanFaqHtml('<a href="https://example.com/docs">帮助</a>').html,/https:\/\/example.com\/docs/);
  assert.throws(()=>cleanFaqHtml("<script>bad</script>"));
  assert.throws(()=>cleanFaqHtml("<div>".repeat(40)+"a"+"</div>".repeat(40)));
});
test("V2 块校验保留文字间距和动作，规范排序及默认换行", () => {
  const fileId = randomUUID();
  const binding = { default: buildAction("open_page", { page: "redemption" }) };
  const text = { type: "text", sort: 0, content: " 兑换入口 ", action: binding };
  const blocks = normalizeFaqV2Blocks([{ type: "image", fileId, content: "https://example.test/t", sort: 4 }, text]);
  assert.deepEqual(blocks, [
    { ...text, end_wrap: 0 },
    { type: "image", fileId, alt: "", sort: 4, end_wrap: 1 },
  ]);
  assert.throws(() => normalizeFaqV2Blocks([{ ...text, end_wrap: 4 }]), /换行/);
  assert.throws(() => normalizeFaqV2Blocks([{ ...text, color: "invalid" }]), /颜色/);
  assert.throws(() => normalizeFaqV2Blocks([{ ...text, action: { default: "javascript:alert(1)" } }]), /动作不合法/);
  assert.doesNotThrow(() => normalizeFaqV2Blocks([
    { ...text, action: { default: buildAction("open_page", { page: "home", tab: "cloud" }) } },
    { ...text, action: { default: buildAction("open_setting", { section: "playback", item: "auto_next_no_source" }) } },
    { ...text, action: { default: buildAction("open_faq", { id: "faq_123" }) } },
  ]));
  assert.throws(() => normalizeFaqV2Blocks([{ ...text, action: { default: "pm://action/open_page?page=download_settings&tab=faq" } }]), /动作不合法/);
  assert.throws(() => normalizeFaqV2Blocks([{ ...text, action: { default: "pm://action/open_setting?section=playback&item=folder_access" } }]), /动作不合法/);
  const compacted = convertLegacyFaq("<p>一段</p>".repeat(65), null);
  assert.deepEqual(compacted.map(block => block.content), [Array(65).fill("一段").join("\n")]);
});

test("内容判别、查询参数与业务 Manifest",()=>{
  const id=randomUUID(),fileId=randomUUID();
  const item=normalizeFaq(id,{title:"图文",type:"article",visible:true,sortOrder:0,content:{schemaVersion:1,blocks:[{type:"image",fileId,alt:"说明",url:"https://bad.example"}]}});
  assert.deepEqual(imageIds(item.content),[fileId]);
  assert.doesNotMatch(JSON.stringify(item.content),/bad.example/);
  assert.equal(item.plainText,"说明");
  assert.equal(parseFaqQuery({limit:"100"}).limit,20);
  assert.throws(()=>parseFaqQuery({id:"wrong"}));
  assert.throws(()=>parseFaqQuery({offset:["0","1"]}));
  assert.throws(()=>parseFaqQuery({offset:"-1"}));
  const paths=getBusinessApiManifest().filter(x=>x.kind==="business");
  assert.ok(paths.some(x=>x.path==="/api/v1/biss/faq/list"&&x.auth==="none"));
  assert.ok(paths.some(x=>x.path==="/api/v1/biss/faq/detail"&&x.auth==="none"));
  assert.ok(SCHEMA_VERSION>=21);assert.notEqual(schemaFingerprint,schemaFingerprintV20);
  assert.equal(MYSQL_TABLES.filter(t=>t.name==="faq_items").length,1);
});
test("SQLite 分页、正文搜索、隐藏过滤与字面通配符",async()=>{
  const db=openSqliteClient(":memory:");
  try{
    for(const sql of FAQ_SQL.split(";").filter(x=>x.trim()))await db.execute(sql);
    await db.transaction(upgradeSqliteFaqV2);
    for(let i=0;i<24;i++){
      const id=randomUUID(),item=normalizeFaq(id,{title:"问题"+i,type:"text",answerHtml:i===0?"<p>下载 100%_成功</p>":"<p>说明 ABC</p>",visible:i!==23,sortOrder:i});
      await db.transaction(tx=>writeFaq(tx,item,null));
    }
    const page=await listFaqs(parseFaqQuery({}),db);
    assert.equal(page.total,23);assert.equal(page.list.length,20);assert.equal(page.hasMore,true);
    const next=await listFaqs(parseFaqQuery({offset:"20"}),db);assert.equal(next.list.length,3);
    const found=await listFaqs(parseFaqQuery({keyword:"100%_"}),db);assert.equal(found.total,1);
    const all=await listFaqs(parseFaqQuery({keyword:"abc"}),db);assert.equal(all.total,22);
    assert.equal((await readFaq(found.list[0].id,db))?.title,"问题0");
  }finally{await db.close();}
});
test("图片归属、引用保护、事务回滚与删除 lease",async()=>{
  const db=openSqliteClient(":memory:");
  try{
    // 与生产 file_records 相同字段，隔离内存数据库。
    await db.execute("CREATE TABLE file_records(id TEXT PRIMARY KEY,usage_type TEXT,owner_type TEXT,owner_user_id TEXT,owner_snapshot_json TEXT,platform TEXT,version TEXT,asset_type TEXT,provider TEXT,bucket TEXT,object_key TEXT,hash TEXT,file_name TEXT,mime_type TEXT,file_size INTEGER,download_url TEXT,status TEXT,referenced_by TEXT,created_at INTEGER,deleted_at INTEGER)");
    const owner=randomUUID(),id=randomUUID(),now=Date.now(),key="pisamusic/faqs/"+owner+"/"+id+".png";
    await reserveFaqImage({id,faqId:owner,bucket:"test",key,expiresAt:now+60000,fileName:"test.png",mimeType:"image/png",fileSize:123},db);
    assert.equal((await readFaqUpload(id,owner,db)).ready,false);
    await assert.rejects(readFaqUpload(id,randomUUID(),db));
    await confirmFaqImage(id,owner,"hash",db);
    await db.transaction(tx=>reconcileFaqImages(tx,owner,[],[id]));
    await assert.rejects(requestFaqImageDeletion(id,db));
    await discardFaqImages(owner,[id],db);
    assert.equal((await lockFaqImage(db,id,false)).status,"uploaded");
    await assert.rejects(db.transaction(async tx=>{await reconcileFaqImages(tx,owner,[id],[]);throw new Error("rollback");}));
    assert.equal((await lockFaqImage(db,id,false)).status,"uploaded");
    await db.transaction(tx=>reconcileFaqImages(tx,owner,[id],[]));
    assert.equal((await lockFaqImage(db,id,false)).status,"pending");
    await assert.rejects(db.transaction(tx=>reconcileFaqImages(tx,owner,[],[id])));
    assert.equal(await claimFaqImageDeletion(id,now,db),null);
    const future=now+60000+6*60000;
    assert.ok((await faqImageCandidates(future,db)).includes(id));
    const claim=await claimFaqImageDeletion(id,future,db);assert.ok(claim);
    assert.equal(await claimFaqImageDeletion(id,future,db),null);
    await finishFaqImageDeletion(id,"wrong",undefined,db);assert.equal((await lockFaqImage(db,id,false)).status,"pending");
    await finishFaqImageDeletion(id,claim.leaseId,undefined,db);assert.equal((await lockFaqImage(db,id,false)).status,"deleted");
  }finally{await db.close();}
});
