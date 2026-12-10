import {readFileSync} from 'node:fs';
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {parseAction,buildAction,parseBinding,selectAction,supportsPlatform,ActionDispatcher} from '../../yixi/src/action/protocol.ts';
const cases=JSON.parse(readFileSync(new URL('./test-cases.json',import.meta.url),'utf8'));
for(const c of cases)test(c.uri,()=>{
 if(c.error){assert.throws(()=>parseAction(c.uri),e=>e.code===c.error);return;}
 const action=parseAction(c.uri);
 assert.equal(action.operation,c.operation);
 assert.deepEqual({...action.params},c.params);
 assert.deepEqual(parseAction(buildAction(c.operation,c.params)),action);
});
test('credential contribution is available on both clients',()=>{
 for(const platform of ['android','desktop']) assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=credential_contribution'),platform),true);
});
test('redemption is available on both clients',()=>{
 for(const platform of ['android','desktop']) assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=redemption'),platform),true);
});
test('platform override',()=>{
 const binding=parseBinding({default:'pm://action/scan',overrides:{desktop:'pm://action/open_page?page=settings'}});
 assert.equal(selectAction(binding,'android'),'pm://action/scan');
 assert.equal(selectAction(binding,'desktop'),'pm://action/open_page?page=settings');
 assert.throws(()=>parseBinding({default:binding.default,overrides:{desktop:'pm://action/scan'}}),e=>e.code==='UNSUPPORTED_PLATFORM');
});
test('dispatcher registration and errors',async()=>{
 const dispatcher=new ActionDispatcher('desktop');
 assert.equal(dispatcher.supports('pm://action/check_update'),false);
 let count=0;
 dispatcher.register('check_update',()=>{count++;});
 assert.equal(dispatcher.supports('pm://action/check_update'),true);
 assert.deepEqual(await dispatcher.execute('pm://action/check_update'),{success:true,code:'SUCCESS'});
 assert.equal(count,1);
 assert.equal((await dispatcher.execute('pm://action/scan')).code,'UNSUPPORTED_PLATFORM');
 assert.throws(()=>dispatcher.register('check_update',()=>{}));
});

test('music and dialog capability publication matches the implemented actions',()=>{
 for(const platform of ['android','desktop']){
  for(const uri of ['pm://action/search?keyword=music&source=kg','pm://action/open_playlist?source=wy&id=1','pm://action/playback_control?command=play','pm://action/open_dialog?dialog=sleep_timer','pm://action/open_dialog?dialog=link_import','pm://action/open_dialog?dialog=theme'])assert.equal(supportsPlatform(parseAction(uri),platform),true,uri);
 }
 assert.throws(()=>parseBinding({default:'pm://action/play_song?source=kg&id=123'}),e=>e.code==='UNKNOWN_ACTION');
});
