import assert from 'node:assert/strict';
import {test} from 'node:test';
import {createRequire} from 'node:module';
const require=createRequire(import.meta.url);
const {migrateAnnouncementAction,migrateAnnouncementContent,migrateAnnouncementGoto,migrateSidebarItem,migrateSidebarConfig}=require('../../build/pm-action-tests/ts/migrationMapper.js');
test('legacy announcement action and content',()=>{
 assert.deepEqual(migrateAnnouncementAction({type:'page',page:'discover'}),{default:'pm://action/open_page?page=discover'});
 assert.equal(migrateAnnouncementAction({type:'none'}),null);
 assert.deepEqual(migrateAnnouncementAction({type:'copy',value:'A+B'}),{default:'pm://action/copy_text?text=A%2BB'});
 const c={schemaVersion:1,blocks:[{type:'text',text:'hello'},{type:'highlight',color:'primary',text:'x',action:{type:'page',page:'settings'}}]};
 const next=migrateAnnouncementContent(c);
 assert.equal(next.schemaVersion,2);
 assert.deepEqual(next.blocks[0],c.blocks[0]);
 assert.deepEqual(next.blocks[1].action,{default:'pm://action/open_page?page=settings'});
 assert.deepEqual(migrateAnnouncementContent(next),next);
});
test('legacy external links',()=>{
 assert.deepEqual(migrateAnnouncementAction({type:'protocol',value:'pisamusic://scan?type=listen-together-join&roomId=1234'}),{default:'pm://action/join_room?room_id=1234'});
 assert.throws(()=>migrateAnnouncementAction({type:'protocol',value:'pisamusic://evil?type=listen-together-join&roomId=1234'}));
 assert.deepEqual(migrateAnnouncementGoto(null,'https://example.com'),{default:'pm://action/open_url?mode=header&url=https%3A%2F%2Fexample.com',overrides:{android:'pm://action/open_url?mode=browser&url=https%3A%2F%2Fexample.com'}});
});
test('legacy sidebar migration preserves non-action fields',()=>{
 const item={id:'a',name:'A',badgeVersion:9,openType:'app_action',actionKey:'check_update',url:''};
 const next=migrateSidebarItem(item);
 assert.deepEqual(next,{id:'a',name:'A',badgeVersion:9,action:{default:'pm://action/check_update'}});
 assert.deepEqual(migrateSidebarItem(next),next);
 const cfg={listSections:[{id:'s',items:[item]}],gridSection:{items:[]}};
 const result=migrateSidebarConfig(cfg);
 assert.deepEqual(result.listSections[0].items,[next]);
 assert.deepEqual(migrateSidebarConfig(result),result);
 assert.throws(()=>migrateSidebarItem({...item,actionKey:'unknown'}));
 assert.deepEqual(migrateSidebarItem({...item,openType:'fullscreen_web',url:'http://localhost:5174/h5/#/quota'}).action,{default:'pm://action/open_url?mode=no_header&url=http%3A%2F%2Flocalhost%3A5174%2Fh5%2F%23%2Fquota&title=A'});
 assert.throws(()=>migrateSidebarItem({...item,openType:'web',url:'javascript:alert(1)'}));
});
