import { useEffect, useRef, useState } from "react";
import { Alert, Button, Card, Form, Input, InputNumber, Space, Switch, Tag, Typography, message } from "antd";
import type { TextAreaRef } from "antd/es/input/TextArea";
import { getFireflyActivitySettings, saveFireflyActivitySettings, type FireflyActivitySettings } from "../../api/musicCredentials";

const variableLabels: Record<string,string> = {
  leaderboardLimit:"榜单人数", rewardRatio:"奖励比例", settlementTime:"结算时间", dailyMin:"每日保底",
  dailyCap:"每日上限", nicknamePrivacy:"昵称隐私", avatarPrivacy:"头像隐私", rewardPrivacy:"奖励隐私", growthRatio:"成长值比例",
};
const token = (key:string) => "{{"+key+"}}";
async function copyVariable(value:string) {
  try { if(navigator.clipboard) { await navigator.clipboard.writeText(value); return; } } catch { /* HTTP 环境回退到选区复制。 */ }
  const node=document.createElement("textarea");node.value=value;node.style.position="fixed";node.style.opacity="0";document.body.appendChild(node);
  try { node.select();if(!document.execCommand("copy"))throw Error("复制失败"); } finally { node.remove(); }
}
export default function FireflyActivitySettingsPanel({version}:{version:number}) {
  const [form] = Form.useForm<FireflyActivitySettings>();
  const [saved,setSaved] = useState<FireflyActivitySettings>();
  const [saving,setSaving] = useState(false);
  const editor = useRef<TextAreaRef>(null);
  const cursor = useRef<{start:number;end:number}>();
  const draft = Form.useWatch([],form) as Partial<FireflyActivitySettings> | undefined;
  useEffect(()=>{
    let active=true;
    getFireflyActivitySettings().then(data=>{if(active){setSaved(data);form.setFieldsValue(data);}}).catch(e=>message.error(e.message));
    return ()=>{active=false;};
  },[version,form]);
  const remember=()=>{
    const el=editor.current?.resizableTextArea?.textArea;
    if(el)cursor.current={start:el.selectionStart,end:el.selectionEnd};
  };
  function insert(key:string) {
    const value=String(form.getFieldValue("rulesText")??"");
    const {start,end}=cursor.current??{start:value.length,end:value.length};
    const t=token(key);
    form.setFieldValue("rulesText",value.slice(0,start)+t+value.slice(end));
    const next=start+t.length;cursor.current={start:next,end:next};
    requestAnimationFrame(()=>{editor.current?.focus();editor.current?.resizableTextArea?.textArea?.setSelectionRange(next,next);});
  }
  const variables={...saved?.variables,
    leaderboardLimit:String(draft?.leaderboardLimit??saved?.leaderboardLimit??10),
    nicknamePrivacy:draft?.maskNickname?"脱敏昵称":"公开昵称",
    avatarPrivacy:draft?.maskAvatar?"匿名头像":"公开头像",
    rewardPrivacy:draft?.maskRewardCount?"隐藏":"公开",
  };
  const preview=String(draft?.rulesText??"").replace(/\{\{([^{}]+)\}\}/g,(full,key)=>variables[key as keyof typeof variables]??full);
  const flag=(name:keyof FireflyActivitySettings,label:string,disabled=false)=><Form.Item name={name} label={label} valuePropName="checked"><Switch disabled={disabled}/></Form.Item>;
  return <Form form={form} layout="vertical" disabled={!saved||saving} onFinish={async values=>{
    if(!saved)return;
    setSaving(true);
    try {const data=await saveFireflyActivitySettings({...saved,...values,revision:saved.revision});setSaved(data);form.setFieldsValue(data);message.success("活动配置已保存");}
    catch(e){message.error(e instanceof Error?e.message:"保存失败");}finally{setSaving(false);}
  }}>
    <Typography.Title level={5}>排行榜展示</Typography.Title>
    <Space wrap>
      {flag("leaderboardEnabled","展示贡献榜")}
      <Form.Item name="leaderboardLimit" label="排行榜展示数量" rules={[{required:true}]}><InputNumber min={3} max={100} precision={0}/></Form.Item>
      {flag("includeHistorical","展示历史贡献者")}
      {flag("showRankGap","展示入榜差距",!!draft?.maskRewardCount)}
    </Space>
    <Typography.Title level={5}>隐私保护</Typography.Title>
    <Space wrap>{flag("maskNickname","昵称脱敏")}{flag("maskAvatar","头像脱敏")}{flag("maskRewardCount","奖励次数脱敏")}</Space>
    {draft?.maskRewardCount&&<Alert type="info" showIcon message="开启次数脱敏后自动隐藏入榜差距，旧版客户端不返回榜单。"/>}
    <Card size="small" title="榜单预览（示例）" style={{marginBottom:16}}>{draft?.leaderboardEnabled===false?"贡献榜已关闭":<Space wrap><Tag>TOP {draft?.leaderboardLimit??10}</Tag><Tag>{draft?.maskAvatar?"匿名头像":"公开头像"}</Tag><span>{draft?.maskNickname?"音***家":"音乐玩家"}</span><Tag>萤火 Lv.5</Tag><Typography.Text strong>{draft?.maskRewardCount?"****":"2,850"} 次</Typography.Text></Space>}</Card>
    <Typography.Title level={5}>活动规则</Typography.Title>
    <Space wrap style={{marginBottom:8}}>{Object.entries(variableLabels).map(([key,label])=><Space.Compact key={key}>
      <Button size="small" onMouseDown={e=>e.preventDefault()} onClick={()=>insert(key)}>{label} · 插入</Button>
      <Button size="small" onClick={async()=>{try{await copyVariable(token(key));message.success("已复制 "+token(key));}catch{message.error("复制失败");}}}>复制</Button>
    </Space.Compact>)}</Space>
    <Form.Item name="rulesText" rules={[{required:true,whitespace:true,max:12000}]}><Input.TextArea ref={editor} rows={8} onSelect={remember} onBlur={remember} maxLength={12000} showCount/></Form.Item>
    <Card size="small" title="实时预览" style={{marginBottom:16}}><Typography.Paragraph style={{whiteSpace:"pre-wrap",margin:0}}>{preview}</Typography.Paragraph></Card>
    <Typography.Title level={5}>授权说明</Typography.Title>
    <Alert type="warning" showIcon message="修改授权说明将更新授权版本，客户端需重新确认；请保留凭据用途、安全存储和撤回说明。" style={{marginBottom:12}}/>
    <Form.Item name="consentText" rules={[{required:true,whitespace:true,max:12000}]}><Input.TextArea rows={6} maxLength={12000} showCount/></Form.Item>
    {saved&&<Tag>配置版本 {saved.revision}</Tag>}
    <Space><Button type="primary" htmlType="submit" loading={saving}>保存活动配置</Button><Button onClick={()=>{if(saved)form.setFieldsValue(saved);}}>撤销未保存修改</Button></Space>
  </Form>;
}
