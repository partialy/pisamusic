import { Button, Card, Input, Select, Space, Typography } from "antd";
import { buildAction, definition, parseAction, parseBinding, schema, supportsPlatform, ProtocolError, type ActionBinding, type ActionParams, type Operation, type Platform } from "../../shared/pmAction/protocol";

export type ActionDraft={operation:Operation;params:Record<string,string>};
export type BindingDraft={default:ActionDraft;overrides?:Partial<Record<Platform,ActionDraft>>};
export const defaultActionDraft=():ActionDraft=>({operation:"open_page",params:{page:"discover"}});
export function toActionDraft(uri:string):ActionDraft {
  const action=parseAction(uri);return {operation:action.operation,params:{...action.params}};
}
export function toBindingDraft(binding:ActionBinding):BindingDraft {
  const clean=parseBinding(binding);
  return {default:toActionDraft(clean.default),overrides:Object.fromEntries(Object.entries(clean.overrides??{}).map(([p,v])=>[p,toActionDraft(v)]))};
}
export function serializeAction(draft:ActionDraft):string {
  return buildAction(draft.operation,draft.params as ActionParams<Operation>);
}
export function serializeBinding(draft:BindingDraft):ActionBinding {
  return parseBinding({default:serializeAction(draft.default),overrides:Object.fromEntries(Object.entries(draft.overrides??{}).map(([p,v])=>[p,serializeAction(v)]))});
}
function preview(draft:ActionDraft,platform?:Platform):{uri:string;error?:string}{
  try{
    const uri=serializeAction(draft);
    if(platform&&!supportsPlatform(parseAction(uri),platform))return {uri,error:"当前平台不支持此动作"};
    return {uri};
  }catch(e){return {uri:"",error:e instanceof ProtocolError?e.message:"动作参数无效"};}
}
function optionsFor(operation:Operation,platform?:Platform){
  const def=definition(operation);
  return Object.fromEntries(Object.entries(def.params).filter(([,p])=>p.type==="enum").map(([key,p])=>[
    key,Object.entries(p.options??{}).filter(([value])=>{
      const supported=def.optionPlatforms?.[key]?.[value]??def.platforms;
      return platform?supported.includes(platform):supported.length>0;
    }).map(([value,label])=>({value,label}))
  ]));
}
export function PmActionEditor({value,onChange,platform}:{value:ActionDraft;onChange:(draft:ActionDraft)=>void;platform?:Platform}){
  const def=definition(value.operation);
  const choices=optionsFor(value.operation,platform);
  const result=preview(value,platform);
  return <Space direction="vertical" size={10} style={{width:"100%"}}>
    <Typography.Text strong>动作类型</Typography.Text>
    <Select style={{width:"100%"}} placeholder="请选择动作类型" value={value.operation}
      options={(Object.keys(schema.actions) as Operation[]).filter(k=>platform?definition(k).platforms.includes(platform):definition(k).platforms.length>0).map(k=>({value:k,label:definition(k).label}))}
      onChange={(operation:Operation)=>onChange({operation,params:{}})}/>
    {Object.entries(def.params).map(([key,p])=><div key={key}>
      <Typography.Text>{p.label}{p.required?" *":""}</Typography.Text>
      {p.type==="enum"?<Select style={{width:"100%"}} value={value.params[key]||undefined} allowClear={!p.required} placeholder={p.placeholder}
        options={choices[key]??[]} onChange={(next:string|undefined)=>{
          const params={...value.params};if(next===undefined)delete params[key];else params[key]=next;onChange({...value,params});
        }}/>:<Input value={value.params[key]??""} maxLength={p.max} placeholder={p.placeholder}
        onChange={e=>{const params={...value.params};if(!p.required&&!e.target.value)delete params[key];else params[key]=e.target.value;onChange({...value,params});}}/>}
    </div>)}
    {result.error?<Typography.Text type="danger">{result.error}</Typography.Text>:<Typography.Paragraph style={{margin:0,overflowWrap:"anywhere"}} copyable={{text:result.uri,tooltips:["复制协议","已复制"]}}><Typography.Text type="secondary">协议预览：</Typography.Text> {result.uri}</Typography.Paragraph>}
  </Space>;
}

export function ActionBindingEditor({value={default:defaultActionDraft()},onChange}:{value?:BindingDraft;onChange:(draft:BindingDraft)=>void}){
  return <Space direction="vertical" style={{width:"100%"}}>
    <Card size="small" title="默认动作"><PmActionEditor value={value.default} onChange={next=>onChange({...value,default:next})}/></Card>
    {(["android","desktop"] as const).map(platform=>{
      const draft=value.overrides?.[platform];const label=platform==="android"?"Android":"PC";
      return draft?<Card key={platform} size="small" title={label+" 独立动作"} extra={<Button size="small" type="link" onClick={()=>{const overrides={...value.overrides};delete overrides[platform];onChange({...value,overrides});}}>恢复默认</Button>}>
        <PmActionEditor value={draft} platform={platform} onChange={next=>onChange({...value,overrides:{...value.overrides,[platform]:next}})}/>
      </Card>:<Button key={platform} block onClick={()=>onChange({...value,overrides:{...value.overrides,[platform]:{operation:value.default.operation,params:{...value.default.params}}}})}>添加 {label} 独立动作</Button>;
    })}
  </Space>;
}
