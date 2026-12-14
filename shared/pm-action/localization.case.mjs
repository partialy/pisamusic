import assert from 'node:assert/strict';
import {test} from 'node:test';
import {schema,buildAction,parseAction,describeAction,parseBinding} from '../../yixi/src/action/protocol.ts';
const chinese=/[\u3400-\u9fff]/u;
test('all actions, fields, placeholders and option labels are Chinese',()=>{
  for(const [op,action] of Object.entries(schema.actions)){
    assert.match(action.label,chinese,op);
    for(const [key,param] of Object.entries(action.params)){
      assert.match(param.label,chinese,op+'.'+key);
      assert.match(param.placeholder,chinese,op+'.'+key);
      for(const [value,label] of Object.entries(param.options??{}))assert.match(label,chinese,op+'.'+key+'.'+value);
    }
  }
});
test('localized labels do not change the wire format',()=>{
  const uri=buildAction('show_message',{type:'success',text:'测试'});
  assert.equal(uri,'pm://action/show_message?type=success&text=%E6%B5%8B%E8%AF%95');
  assert.equal(describeAction(parseAction(uri)),'显示消息 · 类型：成功 · 文本：测试');
  assert.equal(describeAction(parseAction('pm://action/playback_control?command=next')),'播放控制 · 播放操作：下一首');
});
test('invalid input messages are localized without exposing wire parameter names',()=>{
  assert.throws(()=>buildAction('show_message',{text:'测试'}),e=>e.code==='INVALID_PARAMS'&&e.message==='请填写「类型」');
  assert.throws(()=>buildAction('show_message',{type:'bad',text:'测试'}),e=>e.code==='INVALID_PARAMS'&&e.message==='请选择有效的「类型」');
  assert.throws(()=>buildAction('open_url',{mode:'header',url:'ftp://example.com'}),e=>e.code==='INVALID_PARAMS'&&chinese.test(e.message));
  assert.throws(()=>parseBinding({default:'pm://action/scan',overrides:{desktop:'pm://action/scan'}}),e=>e.code==='UNSUPPORTED_PLATFORM'&&chinese.test(e.message));
  assert.throws(()=>parseAction('pm://action/open_page?page=download_settings&tab=faq'),e=>e.code==='INVALID_PARAMS'&&chinese.test(e.message));
  assert.throws(()=>parseAction('pm://action/open_setting?section=playback&item=folder_access'),e=>e.code==='INVALID_PARAMS'&&chinese.test(e.message));
});
