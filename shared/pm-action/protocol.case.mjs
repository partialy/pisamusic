import {readFileSync} from 'node:fs';
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {parseAction,buildAction,parseBinding,selectAction,supportsPlatform,allowedParamValues,ActionDispatcher} from '../../yixi/src/action/protocol.ts';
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

test('v2 page tabs, settings, faq and platform constraints',()=>{
 for(const platform of ['android','desktop']){
  for(const uri of [
   'pm://action/open_page?page=playback_settings',
   'pm://action/open_page?page=data_management',
   'pm://action/open_page?page=third_party_accounts',
   'pm://action/open_page?page=playlist_management',
   'pm://action/open_page?page=library',
   'pm://action/open_page?page=listening_footprint',
   'pm://action/open_page?page=home&tab=cloud',
   'pm://action/open_page?page=discover&tab=checkin',
   'pm://action/open_setting?section=playback&item=auto_next_no_source',
   'pm://action/open_faq?id=123',
   'pm://action/open_dialog?dialog=listen_together',
   'pm://action/open_dialog?dialog=play_queue'
  ]) assert.equal(supportsPlatform(parseAction(uri),platform),true,platform+':'+uri);
 }
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=nfc_center'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=nfc_center'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_dialog?dialog=mini_player_water_settings'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_dialog?dialog=mini_player_water_settings'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=mine&tab=overview'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=mine&tab=overview'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=mine&tab=download'),'desktop'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=mine&tab=download'),'android'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=download&item=folder_access'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=download&item=folder_access'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=playback&item=source_policy'),'desktop'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=playback&item=source_policy'),'android'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=shortcut_settings'),'desktop'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=shortcut_settings'),'android'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=register'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=register'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=labs_settings'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_page?page=labs_settings'),'desktop'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=playback&item=keep_screen_on'),'android'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=playback&item=keep_screen_on'),'desktop'),false);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=appearance&item=perf_panel'),'desktop'),true);
 assert.equal(supportsPlatform(parseAction('pm://action/open_setting?section=appearance&item=perf_panel'),'android'),false);
 assert.deepEqual(allowedParamValues('open_page','tab',{page:'discover'},'android'),['feed','checkin','faq']);
 assert.deepEqual(allowedParamValues('open_page','tab',{page:'download_settings'},'android'),[]);
});
