import { Form, Input, InputNumber, Modal, Select, Alert } from "antd";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import type { TaskRow } from "../../api/scheduledTasks";

export type ScheduleDraft = {name:string; scheduleType:"fixed"|"random"; interval?:number; minInterval?:number; maxInterval?:number};
export const scheduleDraft = (row:TaskRow):ScheduleDraft => {
  const unit=row.type==="COOKIE_REFRESH"?3600000:1000;
  return {name:row.name,scheduleType:row.schedule_type==="random"?"random":"fixed",interval:row.interval_ms==null?undefined:Number(row.interval_ms)/unit,minInterval:row.min_interval_ms==null?undefined:Number(row.min_interval_ms)/unit,maxInterval:row.max_interval_ms==null?undefined:Number(row.max_interval_ms)/unit};
};
export const schedulePayload=(row:TaskRow,draft:ScheduleDraft)=>{
  const unit=row.type==="COOKIE_REFRESH"?3600000:1000;
  return {revision:row.revision,name:draft.name.trim(),scheduleType:draft.scheduleType,...(draft.scheduleType==="random"?{minIntervalMs:Number(draft.minInterval)*unit,maxIntervalMs:Number(draft.maxInterval)*unit}:{intervalMs:Number(draft.interval)*unit})};
};
type Props={row:TaskRow;draft:ScheduleDraft;saving:boolean;error?:string;onChange:(d:ScheduleDraft)=>void;onClose:()=>void;onSubmit:(d:ScheduleDraft)=>void};
export default function ScheduledTaskEditModal({row,draft,saving,error,onChange,onClose,onSubmit}:Props){
  const [form]=Form.useForm<ScheduleDraft>();
  const cookie=row.type==="COOKIE_REFRESH",unit=cookie?"小时":"秒",min=cookie?1:5,max=cookie?720:86400;
  const required=[{required:true,message:"请填写执行间隔"}];
  return <Modal open centered width={MODAL_WIDTH.md} title={<ModalTitle title="编辑定时任务"/>} onCancel={onClose} onOk={()=>void form.validateFields().then(onSubmit).catch(()=>{})} okText="保存" cancelText="取消" confirmLoading={saving} maskClosable={!saving} closable={!saving} keyboard={!saving} cancelButtonProps={{disabled:saving}}>
    {error && <Alert type="error" showIcon message={error}/>}
    <Alert type="info" showIcon message="保留原账号、探测链接及执行历史；保存后等待中的任务按新周期重新计时。" className="!mb-4"/>
    <Form form={form} layout="vertical" initialValues={draft} disabled={saving} onValuesChange={(_,v)=>onChange({...draft,...v})}>
      <Form.Item name="name" label="任务名称" rules={[{required:true,whitespace:true,message:"请输入任务名称"}]}><Input maxLength={128}/></Form.Item>
      {cookie && <Form.Item name="scheduleType" label="周期类型"><Select options={[{value:"fixed",label:"固定周期"},{value:"random",label:"随机周期"}]}/></Form.Item>}
      {draft.scheduleType==="random"?<>
        <Form.Item name="minInterval" label="最小间隔（小时）" rules={required}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>
        <Form.Item name="maxInterval" label="最大间隔（小时）" dependencies={["minInterval"]} rules={[...required,({getFieldValue})=>({validator:(_,v)=>v==null||v>=getFieldValue("minInterval")?Promise.resolve():Promise.reject(new Error("最大间隔不能小于最小间隔"))})]}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>
      </>:<Form.Item name="interval" label={"执行间隔（"+unit+"）"} rules={required}><InputNumber min={min} max={max} precision={0} className="w-full"/></Form.Item>}
    </Form>
  </Modal>;
}
