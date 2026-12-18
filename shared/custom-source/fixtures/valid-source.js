/**
 * @name 合法测试源
 * @version 1.0.0
 */
const {on,send,EVENT_NAMES}=lx;
on(EVENT_NAMES.request, async ({source,action,info})=>{
  if(source!=="wy"||action!=="musicUrl"||info.type!=="128k") throw Error("unsupported");
  return "https://example.com/test-audio.mp3";
});
send(EVENT_NAMES.inited,{sources:{wy:{name:"WY",type:"music",actions:["musicUrl"],qualitys:["128k"]}}});
