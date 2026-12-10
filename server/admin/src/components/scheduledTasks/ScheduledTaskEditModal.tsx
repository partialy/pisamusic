import { Form, Input, InputNumber, Modal, Select, Alert } from "antd";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { TaskRow } from "../../api/scheduledTasks";

export type ScheduleDraft = {name:string; scheduleType:"fixed"|"random"; interval?:number; minInterval?:number; maxInterval?:number; url?:string};
export const scheduleDraft = (row:TaskRow, probeUrl?:string|null):ScheduleDraft => {
  const unit=row.type==="COOKIE_REFRESH"?3600000:1000;
  return {name:row.name,scheduleType:row.schedule_type==="random"?"random":"fixed",interval:row.interval_ms==null?undefined:Number(row.interval_ms)/unit,minInterval:row.min_interval_ms==null?undefined:Number(row.min_interval_ms)/unit,maxInterval:row.max_interval_ms==null?undefined:Number(row.max_interval_ms)/unit,url:probeUrl??undefined};
};
export const schedulePayload=(row:TaskRow,draft:ScheduleDraft)=>{
  const unit=row.type==="COOKIE_REFRESH"?3600000:1000;
  const scheduleType=row.type==="LINK_HEALTH_CHECK"?"fixed":draft.scheduleType;
  return {revision:row.revision,name:draft.name.trim(),scheduleType,...(scheduleType==="random"?{minIntervalMs:Number(draft.minInterval)*unit,maxIntervalMs:Number(draft.maxInterval)*unit}:{intervalMs:Number(draft.interval)*unit}),...(row.type==="LINK_HEALTH_CHECK"&&draft.url?.trim()?{url:draft.url.trim()}:{})};
};
type Props={row:TaskRow;draft:ScheduleDraft;saving:boolean;error?:string;onChange:(d:ScheduleDraft)=>void;onClose:()=>void;onSubmit:(d:ScheduleDraft)=>void};
export default function ScheduledTaskEditModal({row,draft,saving,error,onChange,onClose,onSubmit}:Props){
  const [form]=Form.useForm<ScheduleDraft>();
  const cookie=row.type==="COOKIE_REFRESH",unit=cookie?"小时":"秒",min=cookie?1:5,max=cookie?720:86400;
  const required=[{required:true,message:"请填写执行间隔"}];
  return <Modal open centered width={MODAL_WIDTH.md} title={<ModalTitle title="编辑定时任务"/>} onCancel={onClose} onOk={()=>void form.validateFields().then(values=>onSubmit({...draft,...values})).catch(()=>{})} okText="保存" cancelText="取消" confirmLoading={saving} maskClosable={!saving} closable={!saving} keyboard={!saving} cancelButtonProps={{disabled:saving}}>
    {error && <Alert type="error" showIcon message={error}/>}
    <Alert type="info" showIcon message={cookie?"保留原账号及执行历史；等待中的任务按新周期重新计时。":"只改周期保留当前探测；更换链接会重新统计有效时长，保留执行流水。已结束任务更换链接后重新启动。"} className="!mb-4"/>
    <Form form={form} layout="vertical" initialValues={draft} disabled={saving} onValuesChange={(_,v)=>onChange({...draft,...v})}>
      <Form.Item name="name" label="任务名称" rules={[{required:true,whitespace:true,message:"请输入任务名称"}]}><Input maxLength={128}/></Form.Item>
      {!cookie && <Form.Item name="url" label="原始音频链接（可修改）" extra="留空则不修改链接；尚未取链的歌曲任务可直接指定新链接。" rules={[{max:8192,message:"链接过长"},{validator:(_,v)=>!v?.trim()||/^https?:\/\//i.test(v.trim())?Promise.resolve():Promise.reject(new Error("请输入 HTTP 或 HTTPS 音频链接"))}]}><Input.TextArea rows={4} placeholder="输入完整媒体链接"/></Form.Item>}
      {cookie && <Form.Item name="scheduleType" label="周期类型"><Select options={[{value:"fixed",label:"固定周期"},{value:"random",label:"随机周期"}]}/></Form.Item>}
      {draft.scheduleType==="random"?<>
        <Form.Item name="minInterval" label="最小间隔（小时）" rules={required}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>
        <Form.Item name="maxInterval" label="最大间隔（小时）" dependencies={["minInterval"]} rules={[...required,({getFieldValue})=>({validator:(_,v)=>v==null||v>=getFieldValue("minInterval")?Promise.resolve():Promise.reject(new Error("最大间隔不能小于最小间隔"))})]}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>
      </>:<Form.Item name="interval" label={"执行间隔（"+unit+"）"} rules={required}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>}
    </Form>
  </Modal>;
}
