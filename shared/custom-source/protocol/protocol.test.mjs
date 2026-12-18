import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
// vm 仅用于仓库可信测试夹具，不是产品运行环境。
test('LX 初始化及取链事件',async()=>{
 const ctx=vm.createContext({}); let registered;
 const factory=vm.runInContext(fs.readFileSync(new URL('./lx-preload.js',import.meta.url),'utf8'),ctx);
 const runtime=factory({emit:(event,data)=>{assert.equal(event,'inited');registered=JSON.parse(data)},request(){throw Error('not implemented')},utils:{}},{name:'fixture'},'desktop','test');
 vm.runInContext(fs.readFileSync(new URL('../fixtures/valid-source.js',import.meta.url),'utf8'),ctx);
 assert.deepEqual(registered.sources.wy.qualitys,['128k']);
 assert.equal(await runtime.dispatch(JSON.stringify({source:'wy',action:'musicUrl',info:{type:'128k',musicInfo:{songmid:'1'}}})), 'https://example.com/test-audio.mp3');
 await assert.rejects(runtime.dispatch(JSON.stringify({source:'kg',action:'musicUrl',info:{type:'128k'}})));
});
