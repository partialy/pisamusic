// 可选：PISA_PLAYWRIGHT_MODULE=本机 playwright-core 模块路径，PISA_CHROMIUM_PATH=Chrome/Edge 可执行文件。
// 仅启动本机隔离 Vite fixture；不接入生产或开发 API 数据。
const assert=require("node:assert/strict");
const path=require("node:path");
const {spawn}=require("node:child_process");
const {chromium}=require(process.env.PISA_PLAYWRIGHT_MODULE||"playwright-core");
const root=path.resolve(__dirname,"../.."),port=5189;
const origin="http://127.0.0.1:"+port;
async function main(){
 const vite=spawn(process.execPath,[path.join(root,"node_modules/vite/bin/vite.js"),"--host","127.0.0.1","--port",String(port),"--strictPort"],{cwd:root,stdio:["ignore","pipe","pipe"],windowsHide:true});
 let logs="",browser,page;
 vite.stdout.on("data",d=>logs+=String(d));vite.stderr.on("data",d=>logs+=String(d));
 try{
  const url=origin+"/partialy/tests/rawRecordSmoke/index.html";
  for(let i=0;i<60;i++){if(vite.exitCode!==null)throw Error(logs);try{if((await fetch(url)).ok)break;}catch{}await new Promise(r=>setTimeout(r,500));}
  browser=await chromium.launch({headless:true,executablePath:process.env.PISA_CHROMIUM_PATH||undefined,args:[]});
  const context=await browser.newContext({viewport:{width:1280,height:800},permissions:["clipboard-read","clipboard-write"]});
  page=await context.newPage();const errors=[];page.setDefaultTimeout(10000);
  page.on("pageerror",e=>errors.push(e.message));
  await page.goto(url);
  const row=id=>page.locator('tr[data-row-key="'+id+'"]');
  const menu=()=>page.locator(".pisa-row-context-menu");
  const right=async id=>{await row(id).locator("td").nth(id.startsWith("user-")?1:0).click({button:"right"});await menu().waitFor({state:"visible"});};
  const open=async id=>{await right(id);await menu().getByRole("menuitem",{name:"原始数据",exact:true}).click();await page.getByRole("dialog").waitFor({state:"visible"});};
  const close=async()=>{await page.keyboard.press("Escape");await page.getByRole("dialog").waitFor({state:"hidden"});};
  await row("user-a").waitFor();
  await row("user-a").getByRole("checkbox").check();
  await right("user-b");assert.equal(await row("user-a").getByRole("checkbox").isChecked(),true);assert.equal(await row("user-b").getByRole("checkbox").isChecked(),false);
  assert.equal(await row("user-b").evaluate(el=>el.classList.contains("pisa-context-row-active")),true);
  await menu().getByRole("menuitem",{name:"原始数据",exact:true}).click();
  const drawer=page.getByRole("dialog");
  await drawer.getByText("users",{exact:true}).waitFor();
  await drawer.getByPlaceholder("搜索字段名、中文含义或字段值").fill("敏感字段");
  await drawer.getByText("安全隐藏",{exact:true}).waitFor();
  assert.equal(await drawer.locator("tbody tr[data-row-key]").count(),1);
  await drawer.getByText("原始 JSON",{exact:true}).click();
  await drawer.locator(".pisa-raw-json").waitFor();
  const raw=JSON.parse(await drawer.locator(".pisa-raw-json").innerText());
  assert.equal(raw.id,"user-b");assert.equal(raw.password_hash,"[安全隐藏]");assert.equal(raw.nullable,null);assert.equal(raw.empty,"");assert.equal(raw.sync_version,0);
  await drawer.getByRole("button",{name:"复制 JSON"}).click();
  const copied=await page.evaluate(()=>navigator.clipboard.readText());assert.equal(JSON.parse(copied).id,"user-b");
  const before=await page.evaluate(()=>window.smoke.requests.filter(x=>x.includes("/raw-records/")).length);
  await drawer.getByRole("button",{name:"刷新"}).click();
  await page.waitForFunction(n=>window.smoke.requests.filter(x=>x.includes("/raw-records/")).length>n,before);
  await close();
  await right("user-b");await menu().getByRole("menuitem",{name:"删除用户",exact:true}).click();
  await page.locator(".ant-modal-confirm-title").filter({hasText:"确认删除该用户？"}).waitFor();await page.getByRole("dialog").getByRole("button",{name:/^取\s*消$/}).click();
  assert.equal(await page.evaluate(()=>window.smoke.events.filter(x=>x.startsWith("delete:")).length),0);
  await right("user-b");await menu().getByRole("menuitem",{name:"编辑资料",exact:true}).click();
  assert.ok(await page.evaluate(()=>window.smoke.events.includes("edit:user-b")));
  await row("user-b").focus();await page.keyboard.press("Shift+F10");await menu().waitFor();await page.keyboard.press("Escape");await menu().waitFor({state:"hidden"});
  await open("user-a");await close();await open("user-b");await drawer.getByText("users",{exact:true}).waitFor();await drawer.getByText("user-b",{exact:true}).first().waitFor();await close();
  await page.getByRole("button",{name:"测试设备页"}).click();await open("same-device");await drawer.getByText("device_info",{exact:true}).waitFor();await close();
  await page.getByText("PC 桌面端",{exact:true}).click();await open("same-device");await drawer.getByText("desktop_device_info",{exact:true}).waitFor();await close();
  await right("same-device");await menu().getByRole("menuitem",{name:"解除设备封禁"}).click();await page.getByRole("button",{name:"确认解封"}).click();
  await page.waitForFunction(()=>window.smoke.events.includes("lock:desktop:same-device:false"));
  await page.getByRole("button",{name:"测试验证码页"}).click();await row("verification-a").waitFor();await right("verification-a");
  assert.equal(await menu().getByRole("menuitem",{name:"查看关联设备（类型未记录）"}).getAttribute("aria-disabled"),"true");
  await menu().getByRole("menuitem",{name:"原始数据",exact:true}).click();await drawer.getByText("verification_code_records",{exact:true}).waitFor();await close();
  await page.getByRole("button",{name:"切换测试主题"}).click();await page.setViewportSize({width:620,height:720});await right("verification-a");
  const box=await menu().boundingBox();assert.ok(box.x>=0&&box.y>=0&&box.x+box.width<=620&&box.y+box.height<=720);
  await menu().getByRole("menuitem",{name:"原始数据",exact:true}).click();await drawer.getByText("verification_code_records",{exact:true}).waitFor();await close();
  await page.getByRole("button",{name:"测试通用表格"}).click();
  await right("cloud-1");await menu().getByRole("menuitem",{name:"查看详情",exact:true}).click();
  assert.ok(await page.evaluate(()=>window.smoke.events.includes("cloud:cloud-1")));
  await open("cloud-1");await drawer.getByText("cloud_music_tracks",{exact:true}).waitFor();
  await drawer.getByText("主键 uuid",{exact:true}).waitFor();await close();
  assert.deepEqual(errors,[]);
  console.log("ADMIN_RAW_RECORD_BROWSER_SMOKE_OK");
 }catch(error){console.error(logs.slice(-2500));if(page){console.error("menu state:",await page.locator(".pisa-row-context-menu").count(),await page.locator(".pisa-row-context-menu").allTextContents());console.error("dialogs:",await page.getByRole("dialog").allTextContents());}throw error;}
 finally{await browser?.close();vite.kill();}
}
main().catch(e=>{console.error(e);process.exitCode=1;});
