import test from "node:test";
import assert from "node:assert/strict";
import {randomUUID} from "node:crypto";
import {openSqliteClient} from "../db/core/sqliteClient";
import { upgradeSqliteFaqV2 } from "../db/schema/faqV2Migration";
import {FAQ_SQL} from "../db/schema/faqSchema";
import {createFaqBatch} from "./faqService";
import {readFaq} from "../db/faqStore";
import {FaqError} from "./faqContent";

const draft=(overrides:Record<string,unknown>={})=>({id:randomUUID(),title:"问题",type:"text",answerHtml:"<p>正文</p>",content:null,visible:true,sortOrder:0,...overrides});
async function fixture(){
  const db=openSqliteClient(":memory:");
  for(const sql of FAQ_SQL.split(";").filter(s=>s.trim()))await db.execute(sql);
  await db.transaction(upgradeSqliteFaqV2);
  return db;
}
test("批量逐条提交，失败不影响其他条目，正文安全清洗",async()=>{
  const db=await fixture();
  try{
    const a=draft({answerHtml:'<p onclick="alert(1)">正文</p><script>bad</script>'});
    const bad=draft({answerHtml:""}),b=draft({visible:false,sortOrder:2});
    const r=await createFaqBatch({items:[a,bad,b]},db);
    assert.deepEqual(r.results.map(x=>x.status),["created","failed","created"]);
    assert.equal(r.succeeded,2);assert.equal(r.failed,1);
    assert.equal((await readFaq(String(a.id),db))?.answer_html,"<p>正文</p>");
    assert.equal(await readFaq(String(bad.id),db),null);
    assert.equal((await readFaq(String(b.id),db))?.visible,0);
    const retry=await createFaqBatch({items:[{...bad,answerHtml:"<p>补充</p>"}]},db);
    assert.equal(retry.succeeded,1);
  }finally{await db.close();}
});
test("同 UUID 幂等重试、不同正文冲突，不更新旧记录",async()=>{
  const db=await fixture();
  try{
    const a=draft();
    const first=await createFaqBatch({items:[a]},db);
    const second=await createFaqBatch({items:[{...a,title:" 问题 "}]},db);
    assert.equal(second.results[0].status,"already_saved");
    assert.equal((await readFaq(String(a.id),db))?.updated_at,first.results[0].status==="created"?first.results[0].updatedAt:0);
    const conflict=await createFaqBatch({items:[{...a,answerHtml:"<p>新正文</p>"}]},db);
    assert.equal(conflict.results[0].status,"failed");
    assert.equal(conflict.results[0].status==="failed"&&conflict.results[0].code,409);
    assert.equal((await readFaq(String(a.id),db))?.answer_html,"<p>正文</p>");
  }finally{await db.close();}
});
test("结构错误整批拒绝，单条类型和更新语义拒绝",async()=>{
  const db=await fixture();
  try{
    const a=draft();
    await assert.rejects(createFaqBatch({items:[a,a]},db),FaqError);
    await assert.rejects(createFaqBatch({items:[a,draft({id:"bad"})]},db),FaqError);
    await assert.rejects(createFaqBatch({items:Array.from({length:6},()=>draft())},db),FaqError);
    await assert.rejects(createFaqBatch({items:[draft({answerHtml:"a".repeat(530000)})]},db),(e:unknown)=>e instanceof FaqError&&e.status===413);
    assert.equal(await readFaq(String(a.id),db),null);
    const r=await createFaqBatch({items:[draft({type:"article"}),draft({expectedUpdatedAt:1}),a]},db);
    assert.equal(r.failed,2);assert.equal(r.succeeded,1);
  }finally{await db.close();}
});
test("并发同 UUID 只创建一次",async()=>{
  const db=await fixture();
  try{
    const a=draft();
    const results=await Promise.all([createFaqBatch({items:[a]},db),createFaqBatch({items:[a]},db)]);
    assert.deepEqual(results.map(x=>x.results[0].status).sort(),["already_saved","created"]);
    assert.equal((await db.queryOne<{n:number}>("SELECT COUNT(*) AS n FROM faq_items"))?.n,1);
  }finally{await db.close();}
});

test("待确认请求只核对原记录，不复活已删除的问题",async()=>{
  const db=await fixture();
  try{
    const a=draft(),b=draft();
    await createFaqBatch({items:[a]},db);
    const r=await createFaqBatch({items:[a,b],verifyOnlyIds:[a.id,b.id]},db);
    assert.equal(r.results[0].status,"already_saved");
    assert.equal(r.results[1].status==="failed"&&r.results[1].code,404);
    assert.equal(await readFaq(String(b.id),db),null);
    await db.execute("DELETE FROM faq_items WHERE id=?",[String(a.id)]);
    const absent=await createFaqBatch({items:[a],verifyOnlyIds:[a.id]},db);
    assert.equal(absent.results[0].status==="failed"&&absent.results[0].code,404);
    assert.equal(await readFaq(String(a.id),db),null);
    await assert.rejects(createFaqBatch({items:[b],verifyOnlyIds:[randomUUID()]},db),FaqError);
    assert.equal((await createFaqBatch({items:[b]},db)).succeeded,1);
  }finally{await db.close();}
});
